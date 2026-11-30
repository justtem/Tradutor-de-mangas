package com.mangalivetranslator.app.ui.screens

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewCarousel
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.data.LocalDatabase
import com.mangalivetranslator.app.data.MangaDexClient
import com.mangalivetranslator.app.data.PageImageSlice
import com.mangalivetranslator.app.model.AppSettings
import com.mangalivetranslator.app.model.ChapterPagesManifest
import com.mangalivetranslator.app.model.MangaChapter
import com.mangalivetranslator.app.model.MangaSummary
import com.mangalivetranslator.app.model.PageTranslation
import com.mangalivetranslator.app.model.ReadingHistoryItem
import com.mangalivetranslator.app.model.ReadingMode
import com.mangalivetranslator.app.translation.ChapterPipeline
import com.mangalivetranslator.app.translation.ChapterProgressStatus
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.CoralAccent
import com.mangalivetranslator.app.ui.theme.ErrorRed
import com.mangalivetranslator.app.ui.theme.SuccessGreen
import com.mangalivetranslator.app.ui.theme.SurfaceCard
import com.mangalivetranslator.app.ui.theme.SurfaceDark
import com.mangalivetranslator.app.ui.theme.TextMuted
import com.mangalivetranslator.app.ui.theme.TextPrimary
import com.mangalivetranslator.app.ui.theme.WarningAmber
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

@Composable
fun ReaderScreen(
    manga: MangaSummary,
    chapter: MangaChapter,
    allChapters: List<MangaChapter>,
    initialPageIndex: Int,
    settings: AppSettings,
    mangaDexClient: MangaDexClient,
    localDb: LocalDatabase,
    pipeline: ChapterPipeline,
    onUpdateSettings: (AppSettings) -> Unit,
    onSelectChapter: (MangaChapter) -> Unit,
    onOpenSettings: () -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var manifest by remember(chapter.id) { mutableStateOf<ChapterPagesManifest?>(null) }
    var manifestError by remember(chapter.id) { mutableStateOf<String?>(null) }
    var showChrome by remember { mutableStateOf(true) }
    var showDimmerSlider by remember { mutableStateOf(false) }
    var showTranslation by remember { mutableStateOf(true) }
    var currentPageIndex by remember(chapter.id) { mutableIntStateOf(initialPageIndex.coerceAtLeast(0)) }
    var retranslateTrigger by remember(chapter.id) { mutableIntStateOf(0) }

    val translationsMap = remember(chapter.id) { mutableStateMapOf<Int, PageTranslation>() }
    var progressStatus by remember(chapter.id) {
        mutableStateOf(
            ChapterProgressStatus(
                phaseLabel = "Carregando capítulo...",
                translatedPages = 0,
                totalPages = chapter.pages,
                apiRequestsUsed = 0,
            ),
        )
    }

    // Próximo capítulo (a lista do MangaDex vem em ordem decrescente).
    val currentChapterPos = remember(chapter.id, allChapters) {
        allChapters.indexOfFirst { it.id == chapter.id }
    }
    val nextChapter = remember(currentChapterPos, allChapters) {
        if (currentChapterPos > 0) allChapters[currentChapterPos - 1] else null
    }

    LaunchedEffect(chapter.id, settings.dataSaver) {
        manifest = null
        manifestError = null
        try {
            manifest = mangaDexClient.getChapterPages(chapter.id, settings.dataSaver)
        } catch (err: Exception) {
            manifestError = err.message ?: "Não foi possível abrir o capítulo."
        }
    }

    val configSignature = remember(settings) { settings.translationConfigSignature() }
    var showDonePill by remember(chapter.id) { mutableStateOf(false) }
    var nextPrefetchTriggered by remember(chapter.id, nextChapter?.id) { mutableStateOf(false) }
    var nextPrefetchState by remember(chapter.id, nextChapter?.id) { mutableStateOf("idle") }

    LaunchedEffect(manifest, retranslateTrigger, configSignature) {
        val loadedManifest = manifest ?: return@LaunchedEffect
        val force = retranslateTrigger > 0
        if (force) {
            translationsMap.clear()
        }
        showDonePill = true
        pipeline.translateChapterInBatches(
            mangaId = manga.id,
            mangaTitle = manga.title,
            chapterId = chapter.id,
            chapterLanguage = chapter.language,
            manifest = loadedManifest,
            settings = settings,
            forceRetranslate = force,
            onPageReady = { pageIdx, trans ->
                translationsMap[pageIdx] = trans
            },
            onStatusChanged = { status ->
                progressStatus = status
            },
        )
    }

    // Depois que terminar com sucesso, mantém o balão de confirmação visível por 4s e recolhe.
    LaunchedEffect(progressStatus.isRunning, progressStatus.errorMessage, progressStatus.phaseLabel) {
        if (!progressStatus.isRunning && progressStatus.errorMessage == null) {
            showDonePill = true
            delay(4_500)
            showDonePill = false
        }
    }

    // Pré-traduz silenciosamente o próximo capítulo ao passar de 50% do capítulo atual.
    LaunchedEffect(
        chapter.id,
        nextChapter?.id,
        currentPageIndex,
        progressStatus.isRunning,
        progressStatus.errorMessage,
        settings.prefetchNextChapter,
    ) {
        val targetNext = nextChapter ?: return@LaunchedEffect
        val total = manifest?.files?.size ?: return@LaunchedEffect
        if (!settings.prefetchNextChapter || nextPrefetchTriggered) return@LaunchedEffect
        if (progressStatus.isRunning || progressStatus.errorMessage != null) return@LaunchedEffect
        if (!ChapterPipeline.shouldTriggerNextChapterPrefetch(currentPageIndex, total)) return@LaunchedEffect

        nextPrefetchTriggered = true
        nextPrefetchState = "running"
        scope.launch {
            val ok = pipeline.prefetchNextChapterSilently(
                mangaId = manga.id,
                mangaTitle = manga.title,
                chapterId = targetNext.id,
                chapterLanguage = targetNext.language,
                settings = settings,
            )
            nextPrefetchState = if (ok) "ready" else "idle"
        }
    }

    // Salva progresso de leitura ("Continuar lendo").
    LaunchedEffect(chapter.id, currentPageIndex, manifest) {
        val total = manifest?.files?.size ?: chapter.pages
        localDb.upsertHistory(
            ReadingHistoryItem(
                mangaId = manga.id,
                title = manga.title,
                coverUrl = manga.coverUrl,
                lastChapterId = chapter.id,
                lastChapterLabel = chapter.displayLabel,
                lastPageIndex = currentPageIndex,
                totalPages = total,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack),
    ) {
        val activeManifest = manifest
        if (manifestError != null) {
            Column(
                modifier = Modifier
                    .align(Alignment.Center)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(manifestError ?: "", color = WarningAmber, fontSize = 14.sp)
                Spacer(Modifier.height(12.dp))
                Button(onClick = onBack) {
                    Text("Voltar")
                }
            }
        } else if (activeManifest == null) {
            CircularProgressIndicator(
                color = CoralAccent,
                modifier = Modifier.align(Alignment.Center),
            )
        } else {
            val totalPages = activeManifest.files.size

            if (settings.readingMode == ReadingMode.VERTICAL_STRIP) {
                val listState = rememberLazyListState(
                    initialFirstVisibleItemIndex = initialPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0)),
                )

                LaunchedEffect(listState) {
                    snapshotFlow { listState.firstVisibleItemIndex }
                        .distinctUntilChanged()
                        .collect { idx ->
                            currentPageIndex = idx.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                        }
                }

                LazyColumn(
                    state = listState,
                    modifier = Modifier
                        .fillMaxSize()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                        ) {
                            showChrome = !showChrome
                            if (!showChrome) showDimmerSlider = false
                        },
                ) {
                    items(totalPages, key = { "${chapter.id}:$it" }) { pageIdx ->
                        val pageUrl = activeManifest.pageUrl(pageIdx)
                        MangaPageItem(
                            pageIndex = pageIdx,
                            imageUrl = pageUrl,
                            translation = translationsMap[pageIdx],
                            showTranslation = showTranslation,
                            mangaDexClient = mangaDexClient,
                            pipeline = pipeline,
                            zoomable = false,
                        )
                    }

                    if (nextChapter != null) {
                        item {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 32.dp, horizontal = 20.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                val suffix = when (nextPrefetchState) {
                                    "ready" -> " (pronto)"
                                    "running" -> " (preparando...)"
                                    else -> ""
                                }
                                Button(onClick = { onSelectChapter(nextChapter) }) {
                                    Text("Próximo: ${nextChapter.displayLabel}$suffix")
                                }
                            }
                        }
                    }
                }
            } else {
                // Modo Página Única: toque nas bordas (uma mão só) + pinça para zoom!
                val safeIdx = currentPageIndex.coerceIn(0, (totalPages - 1).coerceAtLeast(0))
                val pageUrl = activeManifest.pageUrl(safeIdx)
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(totalPages, safeIdx) {
                            detectTapGestures { offset ->
                                val third = size.width / 3f
                                when {
                                    offset.x < third -> {
                                        if (safeIdx > 0) currentPageIndex = safeIdx - 1
                                    }
                                    offset.x > third * 2f -> {
                                        if (safeIdx + 1 < totalPages) {
                                            currentPageIndex = safeIdx + 1
                                        } else if (nextChapter != null) {
                                            onSelectChapter(nextChapter)
                                        }
                                    }
                                    else -> {
                                        showChrome = !showChrome
                                        if (!showChrome) showDimmerSlider = false
                                    }
                                }
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    MangaPageItem(
                        pageIndex = safeIdx,
                        imageUrl = pageUrl,
                        translation = translationsMap[safeIdx],
                        showTranslation = showTranslation,
                        mangaDexClient = mangaDexClient,
                        pipeline = pipeline,
                        zoomable = true,
                    )
                }
            }
        }

        // Camada extra de escurecimento para ler no escuro deitado sem arder os olhos.
        if (settings.dimLevel > 0.01f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = settings.dimLevel.coerceIn(0f, 0.7f))),
            )
        }

        // Barra superior (aparece/desaparece ao tocar no centro).
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(SurfaceDark.copy(alpha = 0.92f))
                    .statusBarsPadding()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Voltar",
                            tint = TextPrimary,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = manga.title,
                            color = TextPrimary,
                            fontWeight = FontWeight.SemiBold,
                            fontSize = 14.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        val total = manifest?.files?.size ?: chapter.pages
                        Text(
                            text = "${chapter.displayLabel} • ${currentPageIndex + 1}/$total",
                            color = TextMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    // Trava de rotação (essencial para ler deitado de lado!).
                    IconButton(onClick = {
                        onUpdateSettings(settings.copy(lockPortrait = !settings.lockPortrait))
                    }) {
                        Icon(
                            imageVector = if (settings.lockPortrait) {
                                Icons.Default.ScreenLockPortrait
                            } else {
                                Icons.Default.ScreenRotation
                            },
                            contentDescription = "Travar rotação retrato",
                            tint = if (settings.lockPortrait) CoralAccent else TextMuted,
                        )
                    }

                    // Alterna Rolagem Contínua vs Página Única.
                    IconButton(onClick = {
                        val nextMode = if (settings.readingMode == ReadingMode.VERTICAL_STRIP) {
                            ReadingMode.SINGLE_PAGE
                        } else {
                            ReadingMode.VERTICAL_STRIP
                        }
                        onUpdateSettings(settings.copy(readingMode = nextMode))
                    }) {
                        Icon(
                            imageVector = if (settings.readingMode == ReadingMode.VERTICAL_STRIP) {
                                Icons.Default.ViewAgenda
                            } else {
                                Icons.Default.ViewCarousel
                            },
                            contentDescription = "Alternar modo de leitura",
                            tint = TextPrimary,
                        )
                    }

                    // Escurecimento extra para leitura noturna.
                    IconButton(onClick = { showDimmerSlider = !showDimmerSlider }) {
                        Icon(
                            imageVector = Icons.Default.Brightness4,
                            contentDescription = "Brilho noturno",
                            tint = if (settings.dimLevel > 0.01f) CoralAccent else TextPrimary,
                        )
                    }

                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configurações",
                            tint = TextPrimary,
                        )
                    }
                }

                // Linha discreta de status do pipeline (OCR local / Lote / Cache / Erro).
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val statusColor = when {
                        progressStatus.errorMessage != null -> ErrorRed
                        progressStatus.translatedPages >= progressStatus.totalPages && progressStatus.totalPages > 0 -> SuccessGreen
                        else -> WarningAmber
                    }
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .clip(CircleShape)
                            .background(statusColor),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = progressStatus.errorMessage ?: progressStatus.phaseLabel,
                        color = if (progressStatus.errorMessage != null) ErrorRed else TextMuted,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    IconButton(
                        onClick = { retranslateTrigger += 1 },
                        modifier = Modifier.size(30.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Refresh,
                            contentDescription = "Retraduzir capítulo",
                            tint = TextMuted,
                            modifier = Modifier.size(16.dp),
                        )
                    }
                }

                if (showDimmerSlider) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Escurecer", color = TextMuted, fontSize = 12.sp)
                        Spacer(Modifier.width(10.dp))
                        Slider(
                            value = settings.dimLevel,
                            onValueChange = { value ->
                                onUpdateSettings(settings.copy(dimLevel = value))
                            },
                            valueRange = 0f..0.7f,
                            modifier = Modifier.weight(1f),
                        )
                    }
                }
            }
        }

        // Balão flutuante de status / erro — sempre visível durante o OCR/tradução ou quando há erro.
        val hasError = progressStatus.errorMessage != null
        val shouldShowStatusPill = hasError || progressStatus.isRunning || showDonePill
        AnimatedVisibility(
            visible = shouldShowStatusPill,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomStart)
                .navigationBarsPadding()
                .padding(start = 12.dp, end = 96.dp, bottom = 16.dp),
        ) {
            if (hasError) {
                Column(
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xEE1C1214))
                        .border(1.dp, ErrorRed.copy(alpha = 0.65f), RoundedCornerShape(12.dp))
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                ) {
                    Text(
                        text = progressStatus.errorMessage ?: "",
                        color = Color(0xFFFECACA),
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            text = "Tentar de novo",
                            color = CoralAccent,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { retranslateTrigger += 1 }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                        Text(
                            text = "Configurações",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { onOpenSettings() }
                                .padding(horizontal = 6.dp, vertical = 4.dp),
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SurfaceCard.copy(alpha = 0.90f))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (progressStatus.isRunning) {
                        CircularProgressIndicator(
                            color = CoralAccent,
                            modifier = Modifier.size(13.dp),
                            strokeWidth = 2.dp,
                        )
                    } else {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(SuccessGreen),
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(
                        text = progressStatus.phaseLabel,
                        color = TextPrimary,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        // Botão flutuante PT / ORG (sempre acessível com o polegar no canto inferior direito).
        Row(
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .navigationBarsPadding()
                .padding(end = 14.dp, bottom = 16.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(SurfaceCard.copy(alpha = 0.88f))
                .border(1.dp, Color.White.copy(alpha = 0.16f), RoundedCornerShape(999.dp))
                .clickable {
                    scope.launch { showTranslation = !showTranslation }
                }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val dotColor = when {
                !showTranslation -> TextMuted
                progressStatus.errorMessage != null -> ErrorRed
                progressStatus.translatedPages < progressStatus.totalPages -> WarningAmber
                else -> SuccessGreen
            }
            Box(
                modifier = Modifier
                    .size(8.dp)
                    .clip(CircleShape)
                    .background(dotColor),
            )
            Spacer(Modifier.width(7.dp))
            Text(
                text = if (showTranslation) "PT" else "ORG",
                color = TextPrimary,
                fontWeight = FontWeight.Bold,
                fontSize = 13.sp,
            )
        }
    }
}

@Composable
private fun MangaPageItem(
    pageIndex: Int,
    imageUrl: String?,
    translation: PageTranslation?,
    showTranslation: Boolean,
    mangaDexClient: MangaDexClient,
    pipeline: ChapterPipeline,
    zoomable: Boolean,
) {
    var slices by remember(imageUrl) { mutableStateOf<List<PageImageSlice>>(emptyList()) }
    var overlays by remember(imageUrl, translation) { mutableStateOf<List<Bitmap?>>(emptyList()) }
    var loadError by remember(imageUrl) { mutableStateOf<String?>(null) }

    var scale by remember(imageUrl) { mutableFloatStateOf(1f) }
    var offset by remember(imageUrl) { mutableStateOf(Offset.Zero) }

    LaunchedEffect(imageUrl) {
        if (imageUrl == null) return@LaunchedEffect
        loadError = null
        try {
            slices = mangaDexClient.loadPageSlices(imageUrl)
        } catch (err: Exception) {
            loadError = err.message ?: "Erro ao carregar pág. ${pageIndex + 1}"
        }
    }

    LaunchedEffect(slices, translation) {
        if (slices.isEmpty()) return@LaunchedEffect
        val oldOverlays = overlays
        overlays = slices.map { slice ->
            pipeline.renderOverlayForSlice(slice, translation)
        }
        oldOverlays.forEach { it?.recycle() }
    }

    DisposableEffect(imageUrl) {
        onDispose {
            overlays.forEach { it?.recycle() }
            overlays = emptyList()
            slices.forEach { it.bitmap.recycle() }
            slices = emptyList()
        }
    }

    if (loadError != null) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(220.dp)
                .background(SurfaceDark),
            contentAlignment = Alignment.Center,
        ) {
            Text(loadError ?: "", color = WarningAmber, fontSize = 12.sp)
        }
        return
    }

    if (slices.isEmpty()) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(340.dp)
                .background(AmoledBlack),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = CoralAccent,
                modifier = Modifier.size(28.dp),
                strokeWidth = 2.5.dp,
            )
        }
        return
    }

    val zoomModifier = if (zoomable) {
        Modifier
            .pointerInput(imageUrl) {
                detectTransformGestures { _, pan, zoom, _ ->
                    val nextScale = (scale * zoom).coerceIn(1f, 3.2f)
                    scale = nextScale
                    offset = if (nextScale > 1.02f) offset + pan else Offset.Zero
                }
            }
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
                translationX = offset.x
                translationY = offset.y
            }
    } else {
        Modifier
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(zoomModifier),
    ) {
        slices.forEachIndexed { sliceIdx, slice ->
            val bmp = slice.bitmap
            val ratio = (bmp.width.toFloat() / bmp.height.toFloat()).coerceAtLeast(0.05f)
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(ratio),
            ) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = "Página ${pageIndex + 1}",
                    contentScale = ContentScale.FillBounds,
                    modifier = Modifier.fillMaxSize(),
                )

                val ov = overlays.getOrNull(sliceIdx)
                if (showTranslation && ov != null) {
                    Image(
                        bitmap = ov.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.FillBounds,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
            }
        }
    }
}
