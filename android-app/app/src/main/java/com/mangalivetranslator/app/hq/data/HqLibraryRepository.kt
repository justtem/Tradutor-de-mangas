package com.mangalivetranslator.app.hq.data

import android.content.Context
import android.net.Uri
import androidx.documentfile.provider.DocumentFile
import com.mangalivetranslator.app.hq.archive.HqMagicBytes
import com.mangalivetranslator.app.hq.archive.HqNaturalSort
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqReadingHistoryItem
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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

/**
 * Varredura incremental da Pasta Central via Android SAF (Storage Access Framework).
 * Somente leitura: nunca modifica, renomeia ou move os arquivos originais do usuário.
 */
class HqLibraryRepository(
    private val context: Context,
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

        val collected = LinkedHashMap<DocumentFile, List<DocumentFile>>()
        collectFoldersRecursive(rootDoc, 0, collected)

        val validSeriesIds = HashSet<String>()
        var comicsFound = 0

        for ((folderDoc, comicDocs) in collected) {
            val folderUriStr = folderDoc.uri.toString()
            val seriesId = HqLocalDatabase.deterministicId("ser", folderUriStr)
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

            if (discovered.isEmpty()) continue

            discovered.sortWith { a, b ->
                HqNaturalSort.compareIssues(
                    a.issueNumber,
                    a.displayTitle,
                    a.fileName,
                    b.issueNumber,
                    b.displayTitle,
                    b.fileName,
                )
            }

            val isRootFolder = folderDoc.uri == rootDoc.uri
            val seriesTitle = if (isRootFolder) {
                "HQs Avulsas (Pasta Central)"
            } else {
                folderDoc.name?.trim().takeUnless { it.isNullOrEmpty() } ?: "Série"
            }

            db.upsertSeries(
                id = seriesId,
                folderUri = folderUriStr,
                title = seriesTitle,
                coverComicId = discovered.firstOrNull()?.id,
                updatedAtMs = System.currentTimeMillis(),
            )
            validSeriesIds.add(seriesId)

            val validComicIds = HashSet<String>(discovered.size)
            for (comic in discovered) {
                db.upsertComic(
                    id = comic.id,
                    seriesId = seriesId,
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

            db.pruneComicsForSeries(seriesId, validComicIds)
        }

        db.pruneSeries(validSeriesIds)
        HqScanResult(seriesFound = validSeriesIds.size, comicsFound = comicsFound)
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
                if (!SKIP_DIRS.contains(name.lowercase())) {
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
