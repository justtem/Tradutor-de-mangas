package com.mangalivetranslator.app.hq.data

import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.documentfile.provider.DocumentFile
import com.mangalivetranslator.app.hq.archive.HqMagicBytes
import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqReadingHistoryItem
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

data class HqScanResult(
    val seriesFound: Int,
    val comicsFound: Int,
)

private data class DiscoveredComic(
    val id: String,
    val documentUri: String,
    val fileName: String,
    val displayTitle: String,
    val issueNumber: Double?,
    val format: HqComicFormat,
    val pageCount: Int,
    val fileSize: Long,
    val mtimeMs: Long,
)

private data class SeriesBucket(
    val seriesId: String,
    val folderUri: String,
    val title: String,
    val comics: MutableList<DiscoveredComic> = mutableListOf(),
)

private data class MigratedProgressRecord(
    val newDocumentUri: String,
    val progress: HqRawProgress,
)

/**
 * Varredura incremental + Auto-organização inteligente da Pasta Central via Android SAF.
 * - Quando "Auto-organizar Pasta Central" está ativo e a pasta SAF tem permissão de escrita,
 *   move HQs soltas da raiz para subpastas por série (sem sobrescrever arquivos existentes)
 *   e limpa extensões redundantes (.cbr.cbr -> .cbr).
 * - Se a árvore SAF for somente leitura ou o provedor não suportar moveDocument, aplica
 *   agrupamento virtual automático sem erro nem perda de dados.
 */
class HqLibraryRepository(
    context: Context,
    private val db: HqLocalDatabase,
    private val settingsStore: HqSettingsStore,
) {
    private val appContext = context.applicationContext

    fun listSeries(): List<HqSeriesSummary> = db.listSeriesSummaries()

    fun listHistory(limit: Int = 16): List<HqReadingHistoryItem> = db.listReadingHistory(limit)

    fun listIssues(seriesId: String): List<HqComicIssue> = db.listIssuesForSeries(seriesId)

    fun getSeries(seriesId: String): HqSeriesSummary? = db.getSeriesSummary(seriesId)

    fun getComic(comicId: String): HqComicIssue? = db.getComicById(comicId)

    fun saveProgress(
        comicId: String,
        seriesId: String,
        lastPageIndex: Int,
        totalPages: Int,
        completed: Boolean,
    ) {
        db.saveProgress(comicId, seriesId, lastPageIndex, totalPages, completed)
    }

    fun resolveFolderDisplayName(treeUri: Uri): String {
        val doc = DocumentFile.fromTreeUri(appContext, treeUri)
        val name = doc?.name?.trim()
        if (!name.isNullOrEmpty()) return name
        val last = treeUri.lastPathSegment?.substringAfterLast(':')?.substringAfterLast('/')
        return last?.takeIf { it.isNotBlank() } ?: "Pasta Central"
    }

    suspend fun rescanCentralFolder(): HqScanResult = withContext(Dispatchers.IO) {
        val settings = settingsStore.load()
        if (settings.centralFolderUri.isBlank()) {
            return@withContext HqScanResult(0, 0)
        }

        val rootUri = Uri.parse(settings.centralFolderUri)
        val rootDoc = DocumentFile.fromTreeUri(appContext, rootUri)
            ?: return@withContext HqScanResult(0, 0)
        if (!rootDoc.exists() || !rootDoc.isDirectory) {
            return@withContext HqScanResult(0, 0)
        }

        val migratedProgress = if (settings.autoOrganizeCentral) {
            organizeCentralLooseFilesPhysically(rootDoc)
        } else {
            emptyList()
        }

        val collected = LinkedHashMap<DocumentFile, List<DocumentFile>>()
        collectFoldersRecursive(rootDoc, 0, collected)

        val buckets = LinkedHashMap<String, SeriesBucket>()
        val physicalSeriesByNormTitle = HashMap<String, String>()
        val existingSubdirNames = ArrayList<String>()

        // 1. Primeiro processa todas as subpastas físicas (depth >= 1)
        for ((folderDoc, comicDocs) in collected) {
            if (folderDoc.uri == rootDoc.uri) continue
            val folderUriStr = folderDoc.uri.toString()
            val seriesId = HqLocalDatabase.deterministicId("ser", folderUriStr)
            val title = folderDoc.name?.trim().takeUnless { it.isNullOrEmpty() } ?: "Série"
            existingSubdirNames.add(title)

            val discovered = discoverComicsInList(seriesId, comicDocs)
            if (discovered.isEmpty()) continue

            val bucket = SeriesBucket(
                seriesId = seriesId,
                folderUri = folderUriStr,
                title = title,
                comics = discovered.toMutableList(),
            )
            buckets[seriesId] = bucket
            physicalSeriesByNormTitle.putIfAbsent(HqSeriesOrganizer.normalizeLookupKey(title), seriesId)
        }

        // 2. Processa arquivos soltos que permaneceram na raiz (modo manual ou fallback virtual)
        val rootEntry = collected.entries.firstOrNull { it.key.uri == rootDoc.uri }
        if (rootEntry != null && rootEntry.value.isNotEmpty()) {
            if (settings.autoOrganizeCentral) {
                val aliases = db.getSeriesAliases()
                val rawTitles = rootEntry.value.mapNotNull { doc ->
                    doc.name?.let { HqSeriesOrganizer.extractSeriesTitleFromFileName(it) }
                }
                val knownFolders = HqSeriesOrganizer.buildKnownFolderPool(
                    existingSubdirNames,
                    rawTitles,
                    aliases,
                )

                for (fileDoc in rootEntry.value) {
                    val fileName = fileDoc.name ?: continue
                    val rawTitle = HqSeriesOrganizer.extractSeriesTitleFromFileName(fileName)
                    val targetTitle = HqSeriesOrganizer.resolveTargetSeriesFolderName(
                        rawTitle,
                        knownFolders,
                        aliases,
                    )
                    if (HqSeriesOrganizer.normalizeLookupKey(rawTitle) !=
                        HqSeriesOrganizer.normalizeLookupKey(targetTitle)
                    ) {
                        db.saveSeriesAlias(HqSeriesOrganizer.normalizeLookupKey(rawTitle), targetTitle)
                        db.saveSeriesAlias(HqSeriesOrganizer.compactAlnum(rawTitle), targetTitle)
                    }

                    val targetNorm = HqSeriesOrganizer.normalizeLookupKey(targetTitle)
                    val existingPhysicalId = physicalSeriesByNormTitle[targetNorm]
                    val targetSeriesId = existingPhysicalId
                        ?: HqLocalDatabase.deterministicId("ser_v", "${rootDoc.uri}::$targetNorm")
                    val targetFolderUri = existingPhysicalId?.let { buckets[it]?.folderUri }
                        ?: "virtual://${rootDoc.uri}::$targetNorm"

                    val discovered = discoverComicsInList(targetSeriesId, listOf(fileDoc))
                    if (discovered.isEmpty()) continue

                    val bucket = buckets.getOrPut(targetSeriesId) {
                        SeriesBucket(
                            seriesId = targetSeriesId,
                            folderUri = targetFolderUri,
                            title = targetTitle,
                        )
                    }
                    bucket.comics.addAll(discovered)
                }
            } else {
                val rootUriStr = rootDoc.uri.toString()
                val seriesId = HqLocalDatabase.deterministicId("ser", rootUriStr)
                val discovered = discoverComicsInList(seriesId, rootEntry.value)
                if (discovered.isNotEmpty()) {
                    buckets[seriesId] = SeriesBucket(
                        seriesId = seriesId,
                        folderUri = rootUriStr,
                        title = "HQs Avulsas (Pasta Central)",
                        comics = discovered.toMutableList(),
                    )
                }
            }
        }

        // 3. Persiste no SQLite e remove entradas obsoletas
        val validSeriesIds = HashSet<String>(buckets.size)
        var comicsFound = 0

        for (bucket in buckets.values) {
            if (bucket.comics.isEmpty()) continue
            bucket.comics.sortWith { a, b ->
                HqNaturalSort.compareIssues(
                    a.issueNumber,
                    a.displayTitle,
                    a.fileName,
                    b.issueNumber,
                    b.displayTitle,
                    b.fileName,
                )
            }

            val years = bucket.comics.mapNotNull { c ->
                HqNaturalSort.extractComicYear(c.fileName)?.let { c.issueNumber to it }
            }
            val firstIssueYear = years.firstOrNull { it.first == 1.0 }?.second
            val folderYear = HqNaturalSort.extractComicYear(bucket.title)
            val minIssueYear = years.minOfOrNull { it.second }
            val detectedYear = folderYear ?: firstIssueYear ?: minIssueYear

            db.upsertSeries(
                id = bucket.seriesId,
                folderUri = bucket.folderUri,
                title = bucket.title,
                detectedYear = detectedYear,
                coverComicId = bucket.comics.firstOrNull()?.id,
                updatedAtMs = System.currentTimeMillis(),
            )
            validSeriesIds.add(bucket.seriesId)

            val validComicIds = HashSet<String>(bucket.comics.size)
            for (comic in bucket.comics) {
                db.upsertComic(
                    id = comic.id,
                    seriesId = bucket.seriesId,
                    documentUri = comic.documentUri,
                    fileName = comic.fileName,
                    displayTitle = comic.displayTitle,
                    issueNumber = comic.issueNumber,
                    format = comic.format,
                    pageCount = comic.pageCount,
                    fileSize = comic.fileSize,
                    mtimeMs = comic.mtimeMs,
                )
                validComicIds.add(comic.id)
                comicsFound += 1
            }

            db.pruneComicsForSeries(bucket.seriesId, validComicIds)
        }

        db.pruneSeries(validSeriesIds)

        // 4. Restaura progresso migrado de arquivos fisicamente movidos
        for (record in migratedProgress) {
            val newComicId = HqLocalDatabase.deterministicId("com", record.newDocumentUri)
            val newComic = db.getComicById(newComicId)
            if (newComic != null) {
                db.saveProgress(
                    comicId = newComic.id,
                    seriesId = newComic.seriesId,
                    lastPageIndex = record.progress.lastPageIndex,
                    totalPages = record.progress.totalPages,
                    completed = record.progress.completed,
                )
            }
        }

        HqScanResult(seriesFound = validSeriesIds.size, comicsFound = comicsFound)
    }

    /**
     * Renomeia uma série (fisicamente via SAF quando gravável + alias permanente para downloads futuros
     * e modo virtual). Preserva todo o progresso de leitura das edições.
     */
    suspend fun renameSeries(seriesId: String, rawNewTitle: String): Result<String> =
        withContext(Dispatchers.IO) {
            runCatching {
                val series = db.getSeriesSummary(seriesId)
                    ?: throw IllegalStateException("Série não encontrada.")
                val safeTitle = HqSeriesOrganizer.sanitizeFolderName(rawNewTitle)
                if (safeTitle.equals(series.title, ignoreCase = false)) {
                    return@runCatching series.id
                }

                val oldComics = db.listIssuesForSeries(seriesId)
                val savedProgressByFile = HashMap<String, HqRawProgress>()
                for (comic in oldComics) {
                    val prog = db.getRawProgress(comic.id)
                    if (prog != null) {
                        val key = HqSeriesOrganizer.cleanDuplicateComicExtension(comic.fileName)
                            .lowercase(Locale.ROOT)
                        savedProgressByFile[key] = prog
                    }
                }

                // Persiste apelidos permanentes (título antigo + títulos extraídos dos arquivos)
                saveAliasesForTitle(series.title, safeTitle)
                for (comic in oldComics) {
                    val raw = HqSeriesOrganizer.extractSeriesTitleFromFileName(comic.fileName)
                    saveAliasesForTitle(raw, safeTitle)
                }

                // Se for subpasta física e o SAF permitir escrita, renomeia/move fisicamente
                val settings = settingsStore.load()
                if (settings.centralFolderUri.isNotBlank()) {
                    val rootDoc = DocumentFile.fromTreeUri(appContext, Uri.parse(settings.centralFolderUri))
                    if (rootDoc != null &&
                        rootDoc.canWrite() &&
                        !series.folderUri.startsWith("virtual://") &&
                        series.folderUri != rootDoc.uri.toString()
                    ) {
                        val sourceDoc = findSubdirByUri(rootDoc, series.folderUri)
                        if (sourceDoc != null) {
                            val existingTarget = rootDoc.findFile(safeTitle)
                                ?.takeIf { it.isDirectory && it.uri != sourceDoc.uri }
                            if (existingTarget != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                                moveAllComicsBetweenDirs(sourceDoc, existingTarget, oldComics)
                                if (sourceDoc.listFiles().isEmpty()) {
                                    runCatching { sourceDoc.delete() }
                                }
                            } else {
                                runCatching { sourceDoc.renameTo(safeTitle) }
                            }
                        }
                    }
                }

                rescanCentralFolder()

                val targetNorm = HqSeriesOrganizer.normalizeLookupKey(safeTitle)
                val resolvedSeries = db.listSeriesSummaries()
                    .firstOrNull { HqSeriesOrganizer.normalizeLookupKey(it.title) == targetNorm }
                val finalSeriesId = resolvedSeries?.id ?: seriesId

                restoreProgressByCleanedFileName(finalSeriesId, savedProgressByFile)
                finalSeriesId
            }
        }

    /**
     * Junta duas séries em uma só (movendo arquivos fisicamente quando possível e salvando alias
     * permanente para que downloads futuros com o nome antigo caiam direto na série de destino).
     */
    suspend fun mergeSeries(
        sourceSeriesId: String,
        targetSeriesId: String,
    ): Result<Pair<String, Int>> = withContext(Dispatchers.IO) {
        runCatching {
            if (sourceSeriesId == targetSeriesId) {
                throw IllegalArgumentException("Escolha uma série de destino diferente.")
            }
            val source = db.getSeriesSummary(sourceSeriesId)
                ?: throw IllegalStateException("Série de origem não encontrada.")
            val target = db.getSeriesSummary(targetSeriesId)
                ?: throw IllegalStateException("Série de destino não encontrada.")

            val sourceComics = db.listIssuesForSeries(sourceSeriesId)
            val savedProgressByFile = HashMap<String, HqRawProgress>()
            for (comic in sourceComics) {
                val prog = db.getRawProgress(comic.id)
                if (prog != null) {
                    val key = HqSeriesOrganizer.cleanDuplicateComicExtension(comic.fileName)
                        .lowercase(Locale.ROOT)
                    savedProgressByFile[key] = prog
                }
            }

            // Salva apelidos permanentes apontando origem -> destino
            saveAliasesForTitle(source.title, target.title)
            for (comic in sourceComics) {
                val raw = HqSeriesOrganizer.extractSeriesTitleFromFileName(comic.fileName)
                saveAliasesForTitle(raw, target.title)
            }

            // Move fisicamente via SAF se gravável
            val settings = settingsStore.load()
            if (settings.centralFolderUri.isNotBlank() && Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                val rootDoc = DocumentFile.fromTreeUri(appContext, Uri.parse(settings.centralFolderUri))
                if (rootDoc != null && rootDoc.canWrite()) {
                    val sourceDir = if (source.folderUri.startsWith("virtual://") ||
                        source.folderUri == rootDoc.uri.toString()
                    ) {
                        rootDoc
                    } else {
                        findSubdirByUri(rootDoc, source.folderUri)
                    }

                    val targetDir = if (!target.folderUri.startsWith("virtual://") &&
                        target.folderUri != rootDoc.uri.toString()
                    ) {
                        findSubdirByUri(rootDoc, target.folderUri)
                    } else {
                        rootDoc.findFile(target.title)?.takeIf { it.isDirectory }
                            ?: rootDoc.createDirectory(target.title)
                    }

                    if (sourceDir != null && targetDir != null && sourceDir.uri != targetDir.uri) {
                        moveAllComicsBetweenDirs(sourceDir, targetDir, sourceComics)
                        if (sourceDir.uri != rootDoc.uri && sourceDir.listFiles().isEmpty()) {
                            runCatching { sourceDir.delete() }
                        }
                    }
                }
            }

            rescanCentralFolder()

            val targetNorm = HqSeriesOrganizer.normalizeLookupKey(target.title)
            val resolvedTarget = db.listSeriesSummaries()
                .firstOrNull { HqSeriesOrganizer.normalizeLookupKey(it.title) == targetNorm }
            val resolvedTargetId = resolvedTarget?.id ?: targetSeriesId

            restoreProgressByCleanedFileName(resolvedTargetId, savedProgressByFile)
            resolvedTargetId to sourceComics.size
        }
    }

    private fun organizeCentralLooseFilesPhysically(rootDoc: DocumentFile): List<MigratedProgressRecord> {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N || !rootDoc.canWrite()) {
            return emptyList()
        }

        val children = try {
            rootDoc.listFiles()
        } catch (_: Exception) {
            return emptyList()
        }

        val existingSubdirs = ArrayList<String>()
        val looseFiles = ArrayList<Pair<DocumentFile, String>>() // doc -> rawTitle

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                if (!SKIP_DIRS.contains(name.lowercase(Locale.ROOT))) {
                    existingSubdirs.add(name)
                }
            } else if (child.isFile && HqMagicBytes.isSupportedComicFileName(name)) {
                if (child.length() <= 0L) continue
                if (detectFormatFromUri(child.uri) == null) continue
                looseFiles.add(child to HqSeriesOrganizer.extractSeriesTitleFromFileName(name))
            }
        }

        if (looseFiles.isEmpty()) return emptyList()

        val aliases = db.getSeriesAliases()
        val knownFolders = HqSeriesOrganizer.buildKnownFolderPool(
            existingSubdirs,
            looseFiles.map { it.second },
            aliases,
        )

        val dirCache = HashMap<String, DocumentFile>()
        val migrated = ArrayList<MigratedProgressRecord>()

        for ((fileDoc, rawTitle) in looseFiles) {
            val fileName = fileDoc.name ?: continue
            val targetFolderName = HqSeriesOrganizer.resolveTargetSeriesFolderName(
                rawTitle,
                knownFolders,
                aliases,
            )
            val cleanFileName = HqSeriesOrganizer.cleanDuplicateComicExtension(fileName)

            val targetDir = dirCache[targetFolderName] ?: run {
                val found = rootDoc.findFile(targetFolderName)?.takeIf { it.isDirectory }
                val resolved = found ?: rootDoc.createDirectory(targetFolderName)
                if (resolved != null) {
                    dirCache[targetFolderName] = resolved
                }
                resolved
            } ?: continue

            // Nunca sobrescreve arquivo existente
            if (targetDir.findFile(cleanFileName) != null || targetDir.findFile(fileName) != null) {
                continue
            }

            val oldComicId = HqLocalDatabase.deterministicId("com", fileDoc.uri.toString())
            val oldProgress = db.getRawProgress(oldComicId)

            val movedUri = runCatching {
                DocumentsContract.moveDocument(
                    appContext.contentResolver,
                    fileDoc.uri,
                    rootDoc.uri,
                    targetDir.uri,
                )
            }.getOrNull() ?: continue

            val finalUri = if (cleanFileName != fileName) {
                runCatching {
                    DocumentsContract.renameDocument(
                        appContext.contentResolver,
                        movedUri,
                        cleanFileName,
                    )
                }.getOrNull() ?: movedUri
            } else {
                movedUri
            }

            if (HqSeriesOrganizer.normalizeLookupKey(rawTitle) !=
                HqSeriesOrganizer.normalizeLookupKey(targetFolderName)
            ) {
                saveAliasesForTitle(rawTitle, targetFolderName)
            }

            if (oldProgress != null) {
                migrated.add(MigratedProgressRecord(finalUri.toString(), oldProgress))
            }
        }

        return migrated
    }

    private fun moveAllComicsBetweenDirs(
        sourceDir: DocumentFile,
        targetDir: DocumentFile,
        comics: List<HqComicIssue>,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return
        for (comic in comics) {
            val cleanName = HqSeriesOrganizer.cleanDuplicateComicExtension(comic.fileName)
            if (targetDir.findFile(cleanName) != null || targetDir.findFile(comic.fileName) != null) {
                continue
            }
            val srcUri = Uri.parse(comic.documentUri)
            val movedUri = runCatching {
                DocumentsContract.moveDocument(
                    appContext.contentResolver,
                    srcUri,
                    sourceDir.uri,
                    targetDir.uri,
                )
            }.getOrNull() ?: continue

            if (cleanName != comic.fileName) {
                runCatching {
                    DocumentsContract.renameDocument(appContext.contentResolver, movedUri, cleanName)
                }
            }
        }
    }

    private fun findSubdirByUri(rootDoc: DocumentFile, targetUriStr: String): DocumentFile? {
        val queue = ArrayDeque<Pair<DocumentFile, Int>>()
        queue.add(rootDoc to 0)
        while (queue.isNotEmpty()) {
            val (dir, depth) = queue.removeFirst()
            if (dir.uri.toString() == targetUriStr) return dir
            if (depth >= MAX_SCAN_DEPTH) continue
            val children = try {
                dir.listFiles()
            } catch (_: Exception) {
                continue
            }
            for (child in children) {
                if (child.isDirectory) {
                    queue.add(child to depth + 1)
                }
            }
        }
        return null
    }

    private fun saveAliasesForTitle(rawTitle: String, targetTitle: String) {
        val norm = HqSeriesOrganizer.normalizeLookupKey(rawTitle)
        val compact = HqSeriesOrganizer.compactAlnum(rawTitle)
        val cleanTarget = HqSeriesOrganizer.sanitizeFolderName(targetTitle)
        if (norm.isNotBlank() && norm != HqSeriesOrganizer.normalizeLookupKey(cleanTarget)) {
            db.saveSeriesAlias(norm, cleanTarget)
        }
        if (compact.isNotBlank() && compact != HqSeriesOrganizer.compactAlnum(cleanTarget)) {
            db.saveSeriesAlias(compact, cleanTarget)
        }
    }

    private fun restoreProgressByCleanedFileName(
        seriesId: String,
        savedProgressByFile: Map<String, HqRawProgress>,
    ) {
        if (savedProgressByFile.isEmpty()) return
        val newIssues = db.listIssuesForSeries(seriesId)
        for (issue in newIssues) {
            val key = HqSeriesOrganizer.cleanDuplicateComicExtension(issue.fileName)
                .lowercase(Locale.ROOT)
            val prog = savedProgressByFile[key] ?: continue
            db.saveProgress(
                comicId = issue.id,
                seriesId = issue.seriesId,
                lastPageIndex = prog.lastPageIndex,
                totalPages = prog.totalPages,
                completed = prog.completed,
            )
        }
    }

    private fun discoverComicsInList(
        seriesId: String,
        comicDocs: List<DocumentFile>,
    ): List<DiscoveredComic> {
        val existingMeta = db.getExistingComicMetaBySeries(seriesId)
        val discovered = ArrayList<DiscoveredComic>(comicDocs.size)

        for (fileDoc in comicDocs) {
            val fileName = fileDoc.name ?: continue
            val fileSize = fileDoc.length()
            if (fileSize <= 0L) continue
            val mtimeMs = fileDoc.lastModified()
            val docUriStr = fileDoc.uri.toString()
            val comicId = HqLocalDatabase.deterministicId("com", docUriStr)

            val prev = existingMeta[comicId]
            val format: HqComicFormat?
            val pageCount: Int
            if (prev != null && prev.fileSize == fileSize && prev.mtimeMs == mtimeMs) {
                format = prev.format
                pageCount = prev.pageCount
            } else {
                format = detectFormatFromUri(fileDoc.uri)
                pageCount = 0
            }
            if (format == null) continue

            discovered.add(
                DiscoveredComic(
                    id = comicId,
                    documentUri = docUriStr,
                    fileName = fileName,
                    displayTitle = HqNaturalSort.cleanIssueDisplayTitle(fileName),
                    issueNumber = HqNaturalSort.extractIssueNumber(fileName),
                    format = format,
                    pageCount = pageCount,
                    fileSize = fileSize,
                    mtimeMs = mtimeMs,
                ),
            )
        }
        return discovered
    }

    private fun detectFormatFromUri(uri: Uri): HqComicFormat? =
        try {
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                HqMagicBytes.detectComicFormat(stream)
            }
        } catch (_: Exception) {
            null
        }

    private fun collectFoldersRecursive(
        dir: DocumentFile,
        depth: Int,
        out: MutableMap<DocumentFile, List<DocumentFile>>,
    ) {
        if (depth > MAX_SCAN_DEPTH) return
        val children = try {
            dir.listFiles()
        } catch (_: Exception) {
            return
        }

        val comics = ArrayList<DocumentFile>()
        val subDirs = ArrayList<DocumentFile>()

        for (child in children) {
            val name = child.name ?: continue
            if (name.startsWith(".")) continue
            if (child.isDirectory) {
                if (!SKIP_DIRS.contains(name.lowercase(Locale.ROOT))) {
                    subDirs.add(child)
                }
            } else if (child.isFile && HqMagicBytes.isSupportedComicFileName(name)) {
                comics.add(child)
            }
        }

        if (comics.isNotEmpty()) {
            out[dir] = comics
        }
        for (sub in subDirs) {
            collectFoldersRecursive(sub, depth + 1, out)
        }
    }

    companion object {
        private const val MAX_SCAN_DEPTH = 4
        private val SKIP_DIRS = setOf("__macosx", ".thumbnails", "android", "lost.dir")
    }
}
