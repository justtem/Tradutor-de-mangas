package com.mangalivetranslator.app.hq.archive

import android.content.Context
import android.net.Uri
import com.mangalivetranslator.app.hq.data.HqLocalDatabase
import com.mangalivetranslator.app.hq.model.HqCacheStats
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.hq.model.HqComicIssue
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap

data class HqExtractedManifest(
    val comicId: String,
    val format: HqComicFormat,
    val pageFiles: List<File>,
)

/**
 * Gerencia extração sob demanda, capas e política de cache LRU em cacheDir/hq_cache/.
 * - Para RAR/ZIP: copia o arquivo SAF temporariamente se necessário, extrai páginas sanitizadas (0001.jpg...)
 *   e remove o temporário imediatamente.
 * - Para PDF: renderiza capa e páginas sob demanda usando HqPdfHelper (PdfRenderer nativo).
 */
class HqArchiveCacheManager(
    context: Context,
    private val db: HqLocalDatabase,
) {
    private val appContext = context.applicationContext
    private val rootCacheDir = File(appContext.cacheDir, "hq_cache")
    private val pagesCacheDir = File(rootCacheDir, "pages")
    private val coversCacheDir = File(rootCacheDir, "covers")
    private val tempDir = File(rootCacheDir, "tmp")

    private val comicLocks = ConcurrentHashMap<String, Mutex>()
    private val coverLocks = ConcurrentHashMap<String, Mutex>()

    init {
        pagesCacheDir.mkdirs()
        coversCacheDir.mkdirs()
        tempDir.mkdirs()
    }

    private fun lockForComic(comicId: String): Mutex =
        comicLocks.computeIfAbsent(comicId) { Mutex() }

    private fun lockForCover(comicId: String): Mutex =
        coverLocks.computeIfAbsent(comicId) { Mutex() }

    suspend fun prepareComicPages(
        issue: HqComicIssue,
        cacheLimitMb: Int,
    ): HqExtractedManifest = withContext(Dispatchers.IO) {
        if (issue.format == HqComicFormat.PDF) {
            val count = HqPdfHelper.getPageCount(appContext, issue.documentUri)
            if (count > 0 && count != issue.pageCount) {
                db.updateComicPageCount(issue.id, count)
            }
            val comicDir = File(pagesCacheDir, issue.id).apply { mkdirs() }
            val placeholders = (0 until count).map { idx ->
                File(comicDir, "%04d.jpg".format(idx + 1))
            }
            return@withContext HqExtractedManifest(
                comicId = issue.id,
                format = HqComicFormat.PDF,
                pageFiles = placeholders,
            )
        }

        lockForComic(issue.id).withLock {
            val cached = readValidCachedManifest(issue)
            if (cached != null) return@withLock cached

            val stagingDir = File(tempDir, "${issue.id}_${System.currentTimeMillis()}")
            stagingDir.mkdirs()
            val tempArchive = copyUriToTempFile(issue.documentUri, issue.id)
            try {
                val extracted = HqArchiveExtractor.extractPagesToDirectory(
                    archiveFile = tempArchive,
                    format = issue.format,
                    targetDir = stagingDir,
                )

                val manifestJson = JSONObject().apply {
                    put("version", 1)
                    put("mtimeMs", issue.mtimeMs)
                    put("fileSize", issue.fileSize)
                    val arr = JSONArray()
                    for (p in extracted) {
                        arr.put(p.fileName)
                    }
                    put("pages", arr)
                }
                File(stagingDir, "manifest.json").writeText(manifestJson.toString())

                val finalDir = File(pagesCacheDir, issue.id)
                if (finalDir.exists()) finalDir.deleteRecursively()
                if (!stagingDir.renameTo(finalDir)) {
                    stagingDir.copyRecursively(finalDir, overwrite = true)
                    stagingDir.deleteRecursively()
                }

                // Aproveita pág 0 como capa se ainda não estiver cacheada
                val firstName = extracted.firstOrNull()?.fileName
                if (firstName != null && findCachedCover(issue.id) == null) {
                    val src = File(finalDir, firstName)
                    val ext = src.extension.ifEmpty { "jpg" }
                    val dst = File(coversCacheDir, "${issue.id}.$ext")
                    runCatching { src.copyTo(dst, overwrite = true) }
                }

                if (extracted.size != issue.pageCount) {
                    db.updateComicPageCount(issue.id, extracted.size)
                }

                enforceLruBudget(cacheLimitMb, keepComicId = issue.id)
                HqExtractedManifest(
                    comicId = issue.id,
                    format = issue.format,
                    pageFiles = extracted.map { File(finalDir, it.fileName) },
                )
            } catch (err: Exception) {
                stagingDir.deleteRecursively()
                throw err
            } finally {
                tempArchive.delete()
            }
        }
    }

    suspend fun ensurePdfPageRendered(
        issue: HqComicIssue,
        pageIndex: Int,
        targetWidthPx: Int = 1440,
    ): File? = withContext(Dispatchers.IO) {
        val comicDir = File(pagesCacheDir, issue.id).apply { mkdirs() }
        val outFile = File(comicDir, "%04d.jpg".format(pageIndex + 1))
        if (outFile.exists() && outFile.length() > 0L) {
            outFile.setLastModified(System.currentTimeMillis())
            return@withContext outFile
        }
        val ok = HqPdfHelper.renderPageToFile(
            context = appContext,
            uriString = issue.documentUri,
            pageIndex = pageIndex,
            outputFile = outFile,
            targetWidthPx = targetWidthPx,
        )
        if (ok && outFile.exists()) outFile else null
    }

    suspend fun getOrExtractCover(issue: HqComicIssue): File? = withContext(Dispatchers.IO) {
        findCachedCover(issue.id)?.let { return@withContext it }

        lockForCover(issue.id).withLock {
            findCachedCover(issue.id)?.let { return@withLock it }

            if (issue.format == HqComicFormat.PDF) {
                val dst = File(coversCacheDir, "${issue.id}.jpg")
                val ok = HqPdfHelper.renderPageToFile(
                    context = appContext,
                    uriString = issue.documentUri,
                    pageIndex = 0,
                    outputFile = dst,
                    targetWidthPx = 420,
                    quality = 85,
                )
                return@withLock if (ok && dst.exists()) dst else null
            }

            // Se já extraiu páginas, reaproveita pág 0
            val existingPages = readValidCachedManifest(issue)?.pageFiles?.firstOrNull()
            if (existingPages != null && existingPages.exists()) {
                val ext = existingPages.extension.ifEmpty { "jpg" }
                val dst = File(coversCacheDir, "${issue.id}.$ext")
                existingPages.copyTo(dst, overwrite = true)
                return@withLock dst
            }

            val tempArchive = copyUriToTempFile(issue.documentUri, "cov_${issue.id}")
            try {
                val cover = HqArchiveExtractor.extractCoverBytes(tempArchive, issue.format)
                    ?: return@withLock null
                val dst = File(coversCacheDir, "${issue.id}.${cover.signature.ext}")
                dst.writeBytes(cover.bytes)
                dst
            } catch (_: Exception) {
                null
            } finally {
                tempArchive.delete()
            }
        }
    }

    fun findCachedCover(comicId: String): File? {
        for (ext in listOf("jpg", "png", "webp", "gif", "avif")) {
            val f = File(coversCacheDir, "$comicId.$ext")
            if (f.exists() && f.length() > 0L) return f
        }
        return null
    }

    fun getCacheStats(): HqCacheStats {
        val pages = measureDir(pagesCacheDir)
        val covers = measureDir(coversCacheDir)
        return HqCacheStats(
            pagesCacheBytes = pages.first,
            pagesCacheFiles = pages.second,
            coversCacheBytes = covers.first,
            coversCacheFiles = covers.second,
            dbBytes = db.getDatabaseSizeBytes(),
        )
    }

    fun clearCache(includeCovers: Boolean) {
        pagesCacheDir.deleteRecursively()
        pagesCacheDir.mkdirs()
        tempDir.deleteRecursively()
        tempDir.mkdirs()
        if (includeCovers) {
            coversCacheDir.deleteRecursively()
            coversCacheDir.mkdirs()
        }
    }

    private fun readValidCachedManifest(issue: HqComicIssue): HqExtractedManifest? {
        val dir = File(pagesCacheDir, issue.id)
        val manifestFile = File(dir, "manifest.json")
        if (!manifestFile.exists()) return null
        return try {
            val obj = JSONObject(manifestFile.readText())
            if (obj.optInt("version") != 1) return null
            if (obj.optLong("mtimeMs") != issue.mtimeMs) return null
            if (obj.optLong("fileSize") != issue.fileSize) return null
            val arr = obj.getJSONArray("pages")
            val files = ArrayList<File>(arr.length())
            for (i in 0 until arr.length()) {
                val f = File(dir, arr.getString(i))
                if (!f.exists()) return null
                files.add(f)
            }
            manifestFile.setLastModified(System.currentTimeMillis())
            HqExtractedManifest(comicId = issue.id, format = issue.format, pageFiles = files)
        } catch (_: Exception) {
            null
        }
    }

    private fun copyUriToTempFile(uriString: String, prefix: String): File {
        val uri = Uri.parse(uriString)
        val tempFile = File(tempDir, "${prefix}_${System.nanoTime()}.arc")
        appContext.contentResolver.openInputStream(uri)?.use { input ->
            FileOutputStream(tempFile).use { output ->
                input.copyTo(output, bufferSize = 32 * 1024)
            }
        } ?: throw IllegalStateException("Não foi possível abrir o arquivo selecionado.")
        return tempFile
    }

    private fun enforceLruBudget(cacheLimitMb: Int, keepComicId: String) {
        val budgetBytes = cacheLimitMb.coerceAtLeast(128).toLong() * 1024L * 1024L
        val dirs = pagesCacheDir.listFiles()?.filter { it.isDirectory } ?: return

        data class Entry(val dir: File, val bytes: Long, val mtime: Long)
        val measured = dirs.map { dir ->
            val size = measureDir(dir).first
            val manifest = File(dir, "manifest.json")
            val mtime = if (manifest.exists()) manifest.lastModified() else dir.lastModified()
            Entry(dir, size, mtime)
        }

        var total = measured.sumOf { it.bytes }
        if (total <= budgetBytes) return

        for (item in measured.sortedBy { it.mtime }) {
            if (total <= budgetBytes) break
            if (item.dir.name == keepComicId) continue
            item.dir.deleteRecursively()
            total -= item.bytes
        }
    }

    private fun measureDir(dir: File): Pair<Long, Int> {
        if (!dir.exists()) return 0L to 0
        var bytes = 0L
        var count = 0
        dir.walkTopDown().forEach { f ->
            if (f.isFile) {
                bytes += f.length()
                count += 1
            }
        }
        return bytes to count
    }
}
