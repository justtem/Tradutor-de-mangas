package com.mangalivetranslator.app.translation

import android.graphics.Bitmap
import com.mangalivetranslator.app.data.LocalDatabase
import com.mangalivetranslator.app.data.MangaDexClient
import com.mangalivetranslator.app.data.PageImageSlice
import com.mangalivetranslator.app.inpaint.BubbleInpainter
import com.mangalivetranslator.app.model.AppSettings
import com.mangalivetranslator.app.model.ChapterPagesManifest
import com.mangalivetranslator.app.model.PageTranslation
import com.mangalivetranslator.app.model.TranslatedBubble
import com.mangalivetranslator.app.ocr.LocalMangaOcr
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

data class ChapterProgressStatus(
    val phaseLabel: String,
    val translatedPages: Int,
    val totalPages: Int,
    val totalBubbles: Int = 0,
    val apiRequestsUsed: Int = 0,
    val isRunning: Boolean = false,
    val providerLabel: String? = null,
    val errorMessage: String? = null,
)

/**
 * Orquestra o pipeline completo de um capítulo:
 * Cache SQLite -> Download de imagens -> OCR local MLKit -> Tradução em lote (1 req = N páginas) -> Inpainting.
 * Todos os callbacks de UI são entregues na Main Thread para atualização segura do Compose.
 */
class ChapterPipeline(
    private val mangaDexClient: MangaDexClient,
    private val localDb: LocalDatabase,
    private val ocr: LocalMangaOcr,
    private val translator: BatchTranslator,
) {
    private val activePrefetchJobs = ConcurrentHashMap<String, Job>()

    /**
     * Pré-baixa e traduz o próximo capítulo silenciosamente em segundo plano (sem mostrar erros na tela).
     * Retorna true se o capítulo ficou pronto em cache, false se foi cancelado ou falhou.
     */
    suspend fun prefetchNextChapterSilently(
        mangaId: String,
        mangaTitle: String,
        chapterId: String,
        chapterLanguage: String,
        settings: AppSettings,
    ): Boolean = withContext(Dispatchers.IO) {
        if (!settings.prefetchNextChapter || !settings.hasAnyConfiguredApiKey()) {
            return@withContext false
        }

        val currentJob = coroutineContext[Job]
        if (currentJob != null) {
            val previous = activePrefetchJobs.putIfAbsent(chapterId, currentJob)
            if (previous != null && previous.isActive) {
                return@withContext false
            }
            activePrefetchJobs[chapterId] = currentJob
        }

        try {
            val manifest = mangaDexClient.getChapterPages(chapterId, settings.dataSaver)
            if (chapterLanguage.equals("pt-br", ignoreCase = true) || chapterLanguage.equals("pt", ignoreCase = true)) {
                // Já está em português: pré-aquece apenas as 2 primeiras páginas no cache em disco.
                for (i in 0 until minOf(2, manifest.files.size)) {
                    val url = manifest.pageUrl(i) ?: continue
                    runCatching {
                        val slices = mangaDexClient.loadPageSlices(url)
                        slices.forEach { it.bitmap.recycle() }
                    }
                }
                return@withContext true
            }

            var succeeded = true
            translateChapterInBatches(
                mangaId = mangaId,
                mangaTitle = mangaTitle,
                chapterId = chapterId,
                chapterLanguage = chapterLanguage,
                manifest = manifest,
                settings = settings,
                forceRetranslate = false,
                isBackgroundPrefetch = true,
                onPageReady = { _, _ -> },
                onStatusChanged = { status ->
                    if (status.errorMessage != null) {
                        succeeded = false
                    }
                },
            )
            succeeded
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Exception) {
            false
        } finally {
            if (currentJob != null) {
                activePrefetchJobs.remove(chapterId, currentJob)
            }
        }
    }

    suspend fun translateChapterInBatches(
        mangaId: String,
        mangaTitle: String,
        chapterId: String,
        chapterLanguage: String,
        manifest: ChapterPagesManifest,
        settings: AppSettings,
        forceRetranslate: Boolean,
        isBackgroundPrefetch: Boolean = false,
        onPageReady: (Int, PageTranslation) -> Unit,
        onStatusChanged: (ChapterProgressStatus) -> Unit,
    ) = withContext(Dispatchers.IO) {
        // Se o usuário acabou de abrir este capítulo enquanto um prefetch silencioso ainda rodava,
        // cancela o prefetch (os lotes já concluídos seguem salvos no SQLite e serão reaproveitados).
        if (!isBackgroundPrefetch) {
            activePrefetchJobs.remove(chapterId)?.cancel()
        }
        suspend fun emitPage(pageIdx: Int, trans: PageTranslation) {
            withContext(Dispatchers.Main) { onPageReady(pageIdx, trans) }
        }

        suspend fun emitStatus(status: ChapterProgressStatus) {
            withContext(Dispatchers.Main) { onStatusChanged(status) }
        }

        val total = manifest.files.size
        if (chapterLanguage.equals("pt-br", ignoreCase = true) || chapterLanguage.equals("pt", ignoreCase = true)) {
            emitStatus(
                ChapterProgressStatus(
                    phaseLabel = "Capítulo já está em Português (0 req)",
                    translatedPages = total,
                    totalPages = total,
                    totalBubbles = 0,
                    apiRequestsUsed = 0,
                    isRunning = false,
                ),
            )
            return@withContext
        }

        if (forceRetranslate) {
            localDb.deleteChapterTranslations(chapterId)
        }

        val cached = localDb.getChapterTranslations(chapterId)
        var totalBubbles = 0
        for ((pageIdx, translation) in cached) {
            totalBubbles += translation.bubbles.size
            emitPage(pageIdx, translation)
        }

        val missingIndices = (0 until total).filter { it !in cached }
        if (missingIndices.isEmpty()) {
            emitStatus(
                ChapterProgressStatus(
                    phaseLabel = "Pronto (cache • $totalBubbles balões)",
                    translatedPages = total,
                    totalPages = total,
                    totalBubbles = totalBubbles,
                    apiRequestsUsed = 0,
                    isRunning = false,
                ),
            )
            return@withContext
        }

        if (!settings.hasAnyConfiguredApiKey()) {
            emitStatus(
                ChapterProgressStatus(
                    phaseLabel = "Sem API Key configurada",
                    translatedPages = cached.size,
                    totalPages = total,
                    totalBubbles = totalBubbles,
                    apiRequestsUsed = 0,
                    isRunning = false,
                    errorMessage = "Nenhuma API Key configurada. Abra Configurações para colar sua chave do Gemini, Groq ou OpenRouter.",
                ),
            )
            return@withContext
        }

        var translatedCount = cached.size
        var apiCalls = 0
        var lastProvider: String? = null
        val batchSize = settings.batchSizePages.coerceIn(1, 25)
        val batches = missingIndices.chunked(batchSize)

        for ((batchIdx, batchPages) in batches.withIndex()) {
            val ocrInputs = mutableListOf<BatchPageInput>()
            val emptyPages = mutableListOf<PageTranslation>()

            for (pageIndex in batchPages) {
                emitStatus(
                    ChapterProgressStatus(
                        phaseLabel = "MLKit OCR local: pág. ${pageIndex + 1}/$total...",
                        translatedPages = translatedCount,
                        totalPages = total,
                        totalBubbles = totalBubbles,
                        apiRequestsUsed = apiCalls,
                        isRunning = true,
                    ),
                )

                val url = manifest.pageUrl(pageIndex) ?: continue
                val slices = try {
                    mangaDexClient.loadPageSlices(url)
                } catch (_: Exception) {
                    continue
                }

                val ocrBubbles = try {
                    ocr.recognizePageSlices(slices, chapterLanguage, settings.ocrLanguageMode)
                } catch (_: Exception) {
                    emptyList()
                } finally {
                    slices.forEach { it.bitmap.recycle() }
                }

                if (ocrBubbles.isEmpty()) {
                    val emptyTrans = PageTranslation(
                        chapterId = chapterId,
                        pageIndex = pageIndex,
                        bubbles = emptyList(),
                        providerUsed = "mlkit-empty",
                    )
                    emptyPages.add(emptyTrans)
                    emitPage(pageIndex, emptyTrans)
                    translatedCount += 1
                } else {
                    ocrInputs.add(BatchPageInput(pageIndex, ocrBubbles))
                }
            }

            if (emptyPages.isNotEmpty()) {
                localDb.savePageTranslations(emptyPages)
            }

            if (ocrInputs.isEmpty()) continue

            // Quebra automaticamente lotes muito cheios (ex.: 90 balões) em sub-lotes rápidos (~40 balões)
            // para evitar timeouts, estouro de TPM ou JSON truncado em mangás com muito diálogo.
            val subBatches = splitByBubbleLimit(ocrInputs, MAX_BUBBLES_PER_BATCH)

            for (subBatch in subBatches) {
                val subBubbleCount = subBatch.sumOf { it.bubbles.size }
                emitStatus(
                    ChapterProgressStatus(
                        phaseLabel = "Traduzindo ${subBatch.size} págs ($subBubbleCount balões)...",
                        translatedPages = translatedCount,
                        totalPages = total,
                        totalBubbles = totalBubbles,
                        apiRequestsUsed = apiCalls,
                        isRunning = true,
                    ),
                )

                try {
                    val glossary = if (settings.useGlossary) localDb.getGlossary(mangaId) else emptyList()
                    val batchResult = translator.translateBatch(
                        pages = subBatch,
                        mangaTitle = mangaTitle,
                        sourceLanguage = chapterLanguage,
                        glossary = glossary,
                        settings = settings,
                        onAttemptingProvider = { providerAttempt ->
                            emitStatus(
                                ChapterProgressStatus(
                                    phaseLabel = "Traduzindo ${subBatch.size} págs ($subBubbleCount balões) • $providerAttempt...",
                                    translatedPages = translatedCount,
                                    totalPages = total,
                                    totalBubbles = totalBubbles,
                                    apiRequestsUsed = apiCalls,
                                    isRunning = true,
                                ),
                            )
                        },
                    )
                    apiCalls += 1
                    lastProvider = batchResult.providerLabel

                    if (settings.useGlossary && batchResult.newGlossaryEntries.isNotEmpty()) {
                        localDb.upsertGlossary(mangaId, batchResult.newGlossaryEntries)
                    }

                    val savedList = mutableListOf<PageTranslation>()
                    for (input in subBatch) {
                        val translatedBubbles = input.bubbles.map { ocrBubble ->
                            val translated = batchResult.translatedByPageAndId[input.pageIndex to ocrBubble.id]
                                ?: ocrBubble.rawText
                            TranslatedBubble(
                                box = ocrBubble.box,
                                originalText = ocrBubble.rawText,
                                translatedText = translated,
                                bgColorHex = ocrBubble.bgColorHex,
                                textColorHex = ocrBubble.textColorHex,
                            )
                        }
                        totalBubbles += translatedBubbles.size
                        val pageTrans = PageTranslation(
                            chapterId = chapterId,
                            pageIndex = input.pageIndex,
                            bubbles = translatedBubbles,
                            providerUsed = batchResult.providerLabel,
                        )
                        savedList.add(pageTrans)
                        emitPage(input.pageIndex, pageTrans)
                        translatedCount += 1
                    }

                    localDb.savePageTranslations(savedList)
                    emitStatus(
                        ChapterProgressStatus(
                            phaseLabel = "Traduzido: $translatedCount/$total págs ($apiCalls req) • ${batchResult.providerLabel}",
                            translatedPages = translatedCount,
                            totalPages = total,
                            totalBubbles = totalBubbles,
                            apiRequestsUsed = apiCalls,
                            isRunning = translatedCount < total,
                            providerLabel = batchResult.providerLabel,
                        ),
                    )
                } catch (err: Exception) {
                    emitStatus(
                        ChapterProgressStatus(
                            phaseLabel = "Erro na tradução",
                            translatedPages = translatedCount,
                            totalPages = total,
                            totalBubbles = totalBubbles,
                            apiRequestsUsed = apiCalls,
                            isRunning = false,
                            errorMessage = err.message ?: "Falha inesperada ao traduzir lote.",
                        ),
                    )
                    return@withContext
                }
            }
        }

        val finalLabel = if (totalBubbles == 0) {
            "Concluído — nenhum texto detectado pelo OCR"
        } else {
            val via = lastProvider?.let { " • $it" }.orEmpty()
            "Pronto! $totalBubbles balões ($apiCalls req)$via"
        }
        emitStatus(
            ChapterProgressStatus(
                phaseLabel = finalLabel,
                translatedPages = translatedCount,
                totalPages = total,
                totalBubbles = totalBubbles,
                apiRequestsUsed = apiCalls,
                isRunning = false,
                providerLabel = lastProvider,
            ),
        )
    }

    suspend fun renderOverlayForSlice(
        slice: PageImageSlice,
        translation: PageTranslation?,
    ): Bitmap? = withContext(Dispatchers.Default) {
        if (translation == null || translation.bubbles.isEmpty()) return@withContext null
        BubbleInpainter.renderOverlayForSlice(slice, translation.bubbles)
    }

    companion object {
        const val PREFETCH_READ_THRESHOLD = 0.50f
        const val MAX_BUBBLES_PER_BATCH = 40

        fun shouldTriggerNextChapterPrefetch(
            currentPageIndex: Int,
            totalPages: Int,
        ): Boolean {
            if (totalPages <= 0) return false
            val progress = (currentPageIndex + 1).toFloat() / totalPages.toFloat()
            return progress >= PREFETCH_READ_THRESHOLD
        }

        fun splitByBubbleLimit(
            inputs: List<BatchPageInput>,
            maxBubbles: Int = MAX_BUBBLES_PER_BATCH,
        ): List<List<BatchPageInput>> {
            if (inputs.isEmpty()) return emptyList()
            val groups = mutableListOf<List<BatchPageInput>>()
            var current = mutableListOf<BatchPageInput>()
            var currentCount = 0

            for (page in inputs) {
                val pageBubbles = page.bubbles.size
                if (current.isNotEmpty() && currentCount + pageBubbles > maxBubbles) {
                    groups.add(current)
                    current = mutableListOf()
                    currentCount = 0
                }
                current.add(page)
                currentCount += pageBubbles
            }
            if (current.isNotEmpty()) {
                groups.add(current)
            }
            return groups
        }
    }
}
