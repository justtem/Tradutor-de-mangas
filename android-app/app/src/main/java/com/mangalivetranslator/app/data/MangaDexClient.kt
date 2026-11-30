package com.mangalivetranslator.app.data

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapRegionDecoder
import android.graphics.Color
import android.graphics.Rect
import android.os.Build
import com.mangalivetranslator.app.model.ChapterPagesManifest
import com.mangalivetranslator.app.model.MangaChapter
import com.mangalivetranslator.app.model.MangaSummary
import com.mangalivetranslator.app.security.UrlSafety
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

data class PageImageSlice(
    val bitmap: Bitmap,
    val yOffsetPx: Int,
    val fullWidthPx: Int,
    val fullHeightPx: Int,
)

data class DiskImageCacheStats(
    val totalBytes: Long,
    val pageCount: Int,
)

data class OptimizedSliceMeta(
    val fullWidthPx: Int,
    val fullHeightPx: Int,
    val offsetsPx: List<Int>,
)

/**
 * Cliente oficial da API REST do MangaDex (https://api.mangadex.org).
 * Usa exclusivamente HTTPS, limites de payload e cache local em disco com otimização
 * assíncrona em fatias WebP (zero pico de RAM em Webtoons e zero atraso na leitura).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MangaDexClient(
    private val pageCacheDir: File,
    private val extraImageCacheDir: File? = null,
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build(),
) {
    private val optimizationScope = CoroutineScope(
        SupervisorJob() + Dispatchers.IO.limitedParallelism(1),
    )
    private val inFlightOptimizations = ConcurrentHashMap.newKeySet<String>()
    private val cacheGeneration = AtomicLong(0L)

    suspend fun searchManga(
        query: String,
        languages: List<String>,
        sortByLatest: Boolean = true,
        limit: Int = 24,
    ): List<MangaSummary> = withContext(Dispatchers.IO) {
        val urlBuilder = "$API_BASE/manga".toHttpUrl().newBuilder()
            .addQueryParameter("limit", limit.coerceIn(1, 40).toString())
            .addQueryParameter("includes[]", "cover_art")
            .addQueryParameter("contentRating[]", "safe")
            .addQueryParameter("contentRating[]", "suggestive")
            .addQueryParameter("hasAvailableChapters", "true")

        val cleanQuery = query.trim()
        if (cleanQuery.isNotEmpty()) {
            urlBuilder.addQueryParameter("title", cleanQuery)
            urlBuilder.addQueryParameter("order[relevance]", "desc")
        } else if (sortByLatest) {
            urlBuilder.addQueryParameter("order[latestUploadedChapter]", "desc")
        } else {
            urlBuilder.addQueryParameter("order[followedCount]", "desc")
        }

        for (lang in languages) {
            if (lang == "en" || lang == "ja") {
                urlBuilder.addQueryParameter("availableTranslatedLanguage[]", lang)
            }
        }

        val json = executeJsonGet(urlBuilder.build().toString())
        parseMangaList(json.optJSONArray("data") ?: JSONArray())
    }

    /**
     * Busca TODOS os capítulos hospedados no MangaDex (paginando em blocos de 500 até o final,
     * com teto seguro de 2.500 capítulos), evitando que mangás longos parem no meio.
     */
    suspend fun getChapters(
        mangaId: String,
        languages: List<String>,
        maxChapters: Int = 2500,
    ): List<MangaChapter> = withContext(Dispatchers.IO) {
        require(UrlSafety.isValidUuid(mangaId)) { "ID de mangá inválido." }

        val allChapters = mutableListOf<MangaChapter>()
        var offset = 0
        val pageSize = 500

        while (offset < maxChapters) {
            val urlBuilder = "$API_BASE/manga/$mangaId/feed".toHttpUrl().newBuilder()
                .addQueryParameter("limit", pageSize.toString())
                .addQueryParameter("offset", offset.toString())
                .addQueryParameter("includes[]", "scanlation_group")
                .addQueryParameter("order[chapter]", "desc")
                .addQueryParameter("contentRating[]", "safe")
                .addQueryParameter("contentRating[]", "suggestive")
                .addQueryParameter("contentRating[]", "erotica")
                .addQueryParameter("includeEmptyPages", "0")
                .addQueryParameter("includeExternalUrl", "0")

            // Quando languages está vazio, busca todos os idiomas hospedados no MangaDex.
            for (lang in languages) {
                val clean = lang.trim()
                if (clean.isNotEmpty()) {
                    urlBuilder.addQueryParameter("translatedLanguage[]", clean)
                }
            }

            val json = executeJsonGet(urlBuilder.build().toString())
            val dataArray = json.optJSONArray("data") ?: JSONArray()
            val total = json.optInt("total", dataArray.length())

            allChapters.addAll(parseChapterList(mangaId, dataArray))

            offset += dataArray.length()
            if (dataArray.length() == 0 || offset >= total) {
                break
            }
        }

        allChapters
    }

    suspend fun getChapterPages(
        chapterId: String,
        dataSaver: Boolean,
    ): ChapterPagesManifest = withContext(Dispatchers.IO) {
        require(UrlSafety.isValidUuid(chapterId)) { "ID de capítulo inválido." }

        val json = executeJsonGet("$API_BASE/at-home/server/$chapterId")
        val baseUrl = json.optString("baseUrl", "").trimEnd('/')
        if (!UrlSafety.isSafeHttpsUrl(baseUrl)) {
            throw IllegalStateException("Servidor de páginas inválido retornado pelo MangaDex.")
        }

        val chapterObj = json.optJSONObject("chapter")
            ?: throw IllegalStateException("Manifesto do capítulo ausente.")
        val hash = chapterObj.optString("hash", "").trim()
        val dataSaverFiles = jsonArrayToStrings(chapterObj.optJSONArray("dataSaver"))
        val fullFiles = jsonArrayToStrings(chapterObj.optJSONArray("data"))

        val useSaver = dataSaver && dataSaverFiles.isNotEmpty()
        val files = if (useSaver) dataSaverFiles else fullFiles
        if (hash.isEmpty() || files.isEmpty()) {
            throw IllegalStateException("Este capítulo não possui páginas disponíveis no MangaDex.")
        }

        ChapterPagesManifest(
            chapterId = chapterId,
            baseUrl = baseUrl,
            hash = hash,
            qualityPath = if (useSaver) "data-saver" else "data",
            files = files,
        )
    }

    /**
     * Baixa (com cache em disco) e decodifica a página preservando 100% da nitidez na largura.
     * - Se já houver fatias WebP otimizadas em disco (<hash>.meta), carrega direto (mais rápido).
     * - Caso contrário, exibe imediatamente e agenda compressão assíncrona em WebP em baixa prioridade.
     */
    suspend fun loadPageSlices(
        imageUrl: String,
        maxWidthPx: Int = 1440,
        maxSliceHeightPx: Int = 2200,
    ): List<PageImageSlice> = withContext(Dispatchers.IO) {
        if (!UrlSafety.isSafeHttpsUrl(imageUrl)) {
            throw IllegalArgumentException("URL de página bloqueada por segurança.")
        }

        val hash = sha256Hex(imageUrl)
        tryLoadOptimizedWebpSlices(hash)?.let { return@withContext it }

        val cachedFile = ensurePageFileCached(imageUrl, hash)
        val decoded = decodeFileIntoCrispSlices(cachedFile, maxWidthPx, maxSliceHeightPx)
            .ifEmpty { throw IllegalStateException("Não foi possível decodificar a imagem da página.") }

        enqueueAsyncWebpOptimization(hash, cachedFile, maxWidthPx, maxSliceHeightPx)
        decoded
    }

    private fun ensurePageFileCached(imageUrl: String, hash: String): File {
        if (!pageCacheDir.exists()) {
            pageCacheDir.mkdirs()
        }

        val cachedFile = File(pageCacheDir, "$hash.img")
        if (!cachedFile.exists() || cachedFile.length() == 0L) {
            val request = Request.Builder()
                .url(imageUrl)
                .header("User-Agent", USER_AGENT)
                .get()
                .build()

            httpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IllegalStateException("Falha ao baixar página (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IllegalStateException("Resposta vazia ao baixar página.")
                val contentLength = body.contentLength()
                if (contentLength > MAX_IMAGE_BYTES) {
                    throw IllegalStateException("Imagem excede o limite de 15 MB.")
                }
                val bytes = body.bytes()
                if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) {
                    throw IllegalStateException("Imagem vazia ou acima do limite permitido.")
                }
                val tempFile = File(pageCacheDir, "${cachedFile.name}.tmp")
                tempFile.writeBytes(bytes)
                if (!tempFile.renameTo(cachedFile)) {
                    cachedFile.writeBytes(bytes)
                    tempFile.delete()
                }
            }
        }
        return cachedFile
    }

    fun getDiskImageCacheStats(): DiskImageCacheStats {
        var totalBytes = 0L
        val uniquePageHashes = mutableSetOf<String>()

        if (pageCacheDir.exists()) {
            pageCacheDir.listFiles()?.forEach { file ->
                if (!file.isFile) return@forEach
                totalBytes += file.length()
                val name = file.name
                when {
                    name.endsWith(".img") -> uniquePageHashes.add(name.removeSuffix(".img"))
                    name.endsWith(".meta") -> uniquePageHashes.add(name.removeSuffix(".meta"))
                }
            }
        }

        if (extraImageCacheDir != null && extraImageCacheDir.exists()) {
            totalBytes += computeDirectoryBytes(extraImageCacheDir)
        }

        return DiskImageCacheStats(
            totalBytes = totalBytes,
            pageCount = uniquePageHashes.size,
        )
    }

    fun clearDiskImageCache() {
        cacheGeneration.incrementAndGet()
        inFlightOptimizations.clear()
        if (pageCacheDir.exists()) {
            pageCacheDir.listFiles()?.forEach { it.delete() }
        }
        if (extraImageCacheDir != null && extraImageCacheDir.exists()) {
            extraImageCacheDir.listFiles()?.forEach { it.deleteRecursively() }
        }
    }

    private fun computeDirectoryBytes(dir: File): Long {
        var sum = 0L
        dir.listFiles()?.forEach { f ->
            sum += if (f.isDirectory) computeDirectoryBytes(f) else f.length()
        }
        return sum
    }

    private fun tryLoadOptimizedWebpSlices(hash: String): List<PageImageSlice>? {
        val metaFile = File(pageCacheDir, "$hash.meta")
        if (!metaFile.exists()) return null

        val meta = runCatching { parseSliceMetaJson(metaFile.readText()) }.getOrNull() ?: return null
        if (meta.offsetsPx.isEmpty()) return null

        val loaded = mutableListOf<PageImageSlice>()
        for (i in meta.offsetsPx.indices) {
            val sliceFile = File(pageCacheDir, "${hash}_s$i.webp")
            if (!sliceFile.exists() || sliceFile.length() == 0L) {
                loaded.forEach { it.bitmap.recycle() }
                return null
            }
            val opts = BitmapFactory.Options().apply { inPreferredConfig = Bitmap.Config.ARGB_8888 }
            val bmp = BitmapFactory.decodeFile(sliceFile.absolutePath, opts)
            if (bmp == null) {
                loaded.forEach { it.bitmap.recycle() }
                return null
            }
            loaded.add(
                PageImageSlice(
                    bitmap = bmp,
                    yOffsetPx = meta.offsetsPx[i],
                    fullWidthPx = meta.fullWidthPx,
                    fullHeightPx = meta.fullHeightPx,
                ),
            )
        }
        return loaded
    }

    private fun enqueueAsyncWebpOptimization(
        hash: String,
        rawFile: File,
        maxWidthPx: Int,
        maxSliceHeightPx: Int,
    ) {
        val metaFile = File(pageCacheDir, "$hash.meta")
        if (metaFile.exists() || !rawFile.exists()) return
        if (!inFlightOptimizations.add(hash)) return

        val genAtStart = cacheGeneration.get()
        optimizationScope.launch {
            try {
                optimizeSinglePageToWebpSlices(hash, rawFile, maxWidthPx, maxSliceHeightPx, genAtStart)
            } catch (_: Exception) {
                // Otimização em segundo plano nunca deve quebrar a leitura.
            } finally {
                inFlightOptimizations.remove(hash)
            }
        }
    }

    /**
     * Comprime 1 fatia por vez em WebP qualidade 84 (evita pico de RAM em Webtoons de 14.000+ px
     * e nunca excede o limite de 16.383 px do WebP). Só substitui arquivos únicos se reduzir >= 15%.
     */
    private fun optimizeSinglePageToWebpSlices(
        hash: String,
        rawFile: File,
        maxWidthPx: Int,
        maxSliceHeightPx: Int,
        expectedGeneration: Long,
    ) {
        if (cacheGeneration.get() != expectedGeneration || !rawFile.exists()) return
        val originalBytes = rawFile.length()
        if (originalBytes <= 0L) return

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(rawFile.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return

        var sampleSize = 1
        while (rawW / (sampleSize * 2) >= maxWidthPx) {
            sampleSize *= 2
        }

        val effectiveH = (rawH / sampleSize).coerceAtLeast(1)
        val isLongWebtoon = effectiveH > maxSliceHeightPx + 400

        // Página normal já pequena (<= 180 KB): não desperdiça CPU re-comprimindo.
        if (!isLongWebtoon && originalBytes <= MIN_BYTES_TO_RECOMPRESS) {
            return
        }

        val tempSliceFiles = mutableListOf<File>()
        val offsets = mutableListOf<Int>()
        var refWidth = (rawW / sampleSize).coerceAtLeast(1)
        var accHeight = 0
        var totalCompressedBytes = 0L

        fun cleanupTemps() {
            tempSliceFiles.forEach { it.delete() }
        }

        if (!isLongWebtoon) {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(rawFile.absolutePath, opts) ?: return
            try {
                refWidth = bmp.width
                accHeight = bmp.height
                offsets.add(0)
                val tmp = File(pageCacheDir, "${hash}_s0.webp.tmp")
                if (!writeBitmapAsWebp(bmp, tmp, WEBP_QUALITY)) {
                    tmp.delete()
                    return
                }
                tempSliceFiles.add(tmp)
                totalCompressedBytes = tmp.length()
            } finally {
                bmp.recycle()
            }

            // Só substitui página única se realmente economizar >= 15% em disco.
            if (totalCompressedBytes == 0L || totalCompressedBytes > (originalBytes * 0.85).toLong()) {
                cleanupTemps()
                return
            }
        } else {
            val rawSliceH = maxSliceHeightPx * sampleSize
            val decoder = try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    BitmapRegionDecoder.newInstance(rawFile.absolutePath)
                } else {
                    @Suppress("DEPRECATION")
                    BitmapRegionDecoder.newInstance(rawFile.absolutePath, false)
                }
            } catch (_: Exception) {
                null
            } ?: return

            try {
                var rawY = 0
                var sliceIdx = 0
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                while (rawY < rawH) {
                    if (cacheGeneration.get() != expectedGeneration) {
                        cleanupTemps()
                        return
                    }
                    val targetBottom = (rawY + rawSliceH).coerceAtMost(rawH)
                    val bottom = if (targetBottom < rawH) {
                        findCleanCutRow(decoder, rawW, rawY, targetBottom, sampleSize)
                    } else {
                        rawH
                    }
                    val bmp = decoder.decodeRegion(Rect(0, rawY, rawW, bottom), opts)
                    if (bmp != null) {
                        try {
                            if (sliceIdx == 0) refWidth = bmp.width
                            offsets.add(accHeight)
                            val tmp = File(pageCacheDir, "${hash}_s$sliceIdx.webp.tmp")
                            if (!writeBitmapAsWebp(bmp, tmp, WEBP_QUALITY)) {
                                tmp.delete()
                                cleanupTemps()
                                return
                            }
                            tempSliceFiles.add(tmp)
                            totalCompressedBytes += tmp.length()
                            accHeight += bmp.height
                            sliceIdx += 1
                        } finally {
                            bmp.recycle()
                        }
                    }
                    rawY = bottom
                }
            } finally {
                decoder.recycle()
            }
        }

        if (tempSliceFiles.isEmpty() || accHeight <= 0 || cacheGeneration.get() != expectedGeneration) {
            cleanupTemps()
            return
        }

        // Troca atômica: promove os .webp.tmp -> .webp, grava .meta e remove o .img original.
        val promoted = mutableListOf<File>()
        for (i in tempSliceFiles.indices) {
            val tmp = tempSliceFiles[i]
            val finalSlice = File(pageCacheDir, "${hash}_s$i.webp")
            if (finalSlice.exists()) finalSlice.delete()
            if (!tmp.renameTo(finalSlice)) {
                cleanupTemps()
                promoted.forEach { it.delete() }
                return
            }
            promoted.add(finalSlice)
        }

        val meta = OptimizedSliceMeta(
            fullWidthPx = refWidth,
            fullHeightPx = accHeight,
            offsetsPx = offsets,
        )
        val metaTmp = File(pageCacheDir, "$hash.meta.tmp")
        val metaFinal = File(pageCacheDir, "$hash.meta")
        metaTmp.writeText(encodeSliceMetaJson(meta))
        if (metaFinal.exists()) metaFinal.delete()
        if (!metaTmp.renameTo(metaFinal)) {
            metaTmp.delete()
            promoted.forEach { it.delete() }
            return
        }

        // Se o cache foi limpo bem durante o rename, limpa os arquivos recém-promovidos.
        if (cacheGeneration.get() != expectedGeneration) {
            metaFinal.delete()
            promoted.forEach { it.delete() }
            return
        }

        rawFile.delete()
    }

    private fun writeBitmapAsWebp(bitmap: Bitmap, target: File, quality: Int): Boolean {
        return try {
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            FileOutputStream(target).use { out ->
                bitmap.compress(format, quality, out)
            } && target.length() > 0L
        } catch (_: Exception) {
            false
        }
    }

    private fun executeJsonGet(url: String): JSONObject {
        if (!UrlSafety.isSafeHttpsUrl(url)) {
            throw IllegalArgumentException("URL não permitida.")
        }
        val request = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .get()
            .build()

        httpClient.newCall(request).execute().use { response ->
            val rawBody = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw IllegalStateException("MangaDex retornou erro HTTP ${response.code}.")
            }
            return JSONObject(rawBody)
        }
    }

    private fun parseMangaList(array: JSONArray): List<MangaSummary> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id", "").trim()
            if (id.isEmpty()) continue

            val attrs = item.optJSONObject("attributes") ?: continue
            val titleObj = attrs.optJSONObject("title")
            val title = pickLocalizedText(titleObj, listOf("en", "pt-br", "ja-ro", "ja"))
                ?: "Sem título"
            val descObj = attrs.optJSONObject("description")
            val desc = pickLocalizedText(descObj, listOf("pt-br", "en", "ja"))
                .orEmpty()
                .replace(Regex("""\s+"""), " ")
                .trim()

            val origLang = attrs.optString("originalLanguage", "ja")
            val status = attrs.optString("status", "")
            val available = jsonArrayToStrings(attrs.optJSONArray("availableTranslatedLanguages"))

            var coverFile: String? = null
            val rels = item.optJSONArray("relationships")
            if (rels != null) {
                for (r in 0 until rels.length()) {
                    val rel = rels.optJSONObject(r) ?: continue
                    if (rel.optString("type") == "cover_art") {
                        val f = rel.optJSONObject("attributes")?.optString("fileName", "").orEmpty()
                        if (f.isNotEmpty()) {
                            coverFile = f
                            break
                        }
                    }
                }
            }

            val coverUrl = coverFile?.let { "$UPLOADS_BASE/covers/$id/$it.256.jpg" }
            add(
                MangaSummary(
                    id = id,
                    title = title,
                    description = desc,
                    coverUrl = coverUrl,
                    originalLanguage = origLang,
                    availableLanguages = available,
                    status = status,
                ),
            )
        }
    }

    private fun parseChapterList(mangaId: String, array: JSONArray): List<MangaChapter> = buildList {
        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val id = item.optString("id", "").trim()
            if (id.isEmpty()) continue
            val attrs = item.optJSONObject("attributes") ?: continue
            val pages = attrs.optInt("pages", 0)
            if (pages <= 0) continue

            // Ignora capítulos hospedados externamente (sem imagens no MangaDex).
            if (!attrs.isNull("externalUrl") && attrs.optString("externalUrl", "").isNotBlank()) {
                continue
            }

            var groupName: String? = null
            val rels = item.optJSONArray("relationships")
            if (rels != null) {
                for (r in 0 until rels.length()) {
                    val rel = rels.optJSONObject(r) ?: continue
                    if (rel.optString("type") == "scanlation_group") {
                        val name = rel.optJSONObject("attributes")?.optString("name", "").orEmpty()
                        if (name.isNotBlank()) {
                            groupName = name
                            break
                        }
                    }
                }
            }

            add(
                MangaChapter(
                    id = id,
                    mangaId = mangaId,
                    volume = attrs.optString("volume", "").takeIf { it.isNotBlank() && it != "null" },
                    chapter = attrs.optString("chapter", "").takeIf { it.isNotBlank() && it != "null" },
                    title = attrs.optString("title", "").takeIf { it.isNotBlank() && it != "null" },
                    language = attrs.optString("translatedLanguage", "en"),
                    pages = pages,
                    scanlationGroup = groupName,
                    publishedAt = attrs.optString("publishAt", "").takeIf { it.isNotBlank() },
                ),
            )
        }
    }

    private fun pickLocalizedText(obj: JSONObject?, preferredKeys: List<String>): String? {
        if (obj == null) return null
        for (key in preferredKeys) {
            val v = obj.optString(key, "").trim()
            if (v.isNotEmpty()) return v
        }
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k, "").trim()
            if (v.isNotEmpty()) return v
        }
        return null
    }

    private fun jsonArrayToStrings(arr: JSONArray?): List<String> {
        if (arr == null) return emptyList()
        return buildList {
            for (i in 0 until arr.length()) {
                val s = arr.optString(i, "").trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }

    private fun decodeFileIntoCrispSlices(
        file: File,
        maxWidthPx: Int,
        maxSliceHeightPx: Int,
    ): List<PageImageSlice> {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        val rawW = bounds.outWidth
        val rawH = bounds.outHeight
        if (rawW <= 0 || rawH <= 0) return emptyList()

        // Limita sampleSize apenas pela LARGURA (nunca pela altura de uma tira Webtoon!).
        var sampleSize = 1
        while (rawW / (sampleSize * 2) >= maxWidthPx) {
            sampleSize *= 2
        }

        val effectiveW = (rawW / sampleSize).coerceAtLeast(1)
        val effectiveH = (rawH / sampleSize).coerceAtLeast(1)

        // Página de mangá normal (não é tira longa): decodifica inteira com nitidez total.
        if (effectiveH <= maxSliceHeightPx + 400) {
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return emptyList()
            return listOf(
                PageImageSlice(
                    bitmap = bmp,
                    yOffsetPx = 0,
                    fullWidthPx = bmp.width,
                    fullHeightPx = bmp.height,
                ),
            )
        }

        // Tira longa (Webtoon/Manhwa): usa BitmapRegionDecoder para fatiar sem perder nitidez!
        val rawSliceH = maxSliceHeightPx * sampleSize
        val decoder = try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                BitmapRegionDecoder.newInstance(file.absolutePath)
            } else {
                @Suppress("DEPRECATION")
                BitmapRegionDecoder.newInstance(file.absolutePath, false)
            }
        } catch (_: Exception) {
            null
        }

        if (decoder != null) {
            try {
                val slices = mutableListOf<PageImageSlice>()
                var rawY = 0
                var accY = 0
                val opts = BitmapFactory.Options().apply {
                    inSampleSize = sampleSize
                    inPreferredConfig = Bitmap.Config.ARGB_8888
                }
                while (rawY < rawH) {
                    val targetBottom = (rawY + rawSliceH).coerceAtMost(rawH)
                    val bottom = if (targetBottom < rawH) {
                        findCleanCutRow(decoder, rawW, rawY, targetBottom, sampleSize)
                    } else {
                        rawH
                    }
                    val rect = Rect(0, rawY, rawW, bottom)
                    val bmp = decoder.decodeRegion(rect, opts)
                    if (bmp != null) {
                        slices.add(
                            PageImageSlice(
                                bitmap = bmp,
                                yOffsetPx = accY,
                                fullWidthPx = effectiveW,
                                fullHeightPx = effectiveH,
                            ),
                        )
                        accY += bmp.height
                    }
                    rawY = bottom
                }
                if (slices.isNotEmpty()) {
                    val totalH = accY.coerceAtLeast(1)
                    val refW = slices.first().bitmap.width.coerceAtLeast(1)
                    return slices.map { it.copy(fullWidthPx = refW, fullHeightPx = totalH) }
                }
            } finally {
                decoder.recycle()
            }
        }

        // Fallback caso o formato não suporte BitmapRegionDecoder: decodifica e fatia em memória.
        val fallbackOpts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val fullBmp = BitmapFactory.decodeFile(file.absolutePath, fallbackOpts) ?: return emptyList()
        val result = mutableListOf<PageImageSlice>()
        var y = 0
        while (y < fullBmp.height) {
            val h = maxSliceHeightPx.coerceAtMost(fullBmp.height - y)
            val sub = Bitmap.createBitmap(fullBmp, 0, y, fullBmp.width, h)
            result.add(PageImageSlice(sub, y, fullBmp.width, fullBmp.height))
            y += h
        }
        fullBmp.recycle()
        return result
    }

    /**
     * Procura uma linha horizontal quase uniforme (espaço entre quadros de Webtoon)
     * perto do ponto de corte desejado para nunca partir um balão ao meio entre duas fatias.
     */
    private fun findCleanCutRow(
        decoder: BitmapRegionDecoder,
        rawW: Int,
        rawStartY: Int,
        targetBottomY: Int,
        sampleSize: Int,
    ): Int {
        val searchSpan = (320 * sampleSize).coerceAtMost((targetBottomY - rawStartY) / 3)
        if (searchSpan < 32) return targetBottomY

        val bandTop = (targetBottomY - searchSpan).coerceAtLeast(rawStartY + 64)
        val bandOpts = BitmapFactory.Options().apply {
            inSampleSize = (sampleSize * 2).coerceAtLeast(2)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }

        val bandBmp = try {
            decoder.decodeRegion(Rect(0, bandTop, rawW, targetBottomY), bandOpts)
        } catch (_: Exception) {
            null
        } ?: return targetBottomY

        return try {
            val w = bandBmp.width
            val h = bandBmp.height
            if (w < 8 || h < 4) return targetBottomY

            val stepX = (w / 24).coerceAtLeast(1)
            var bestRow = h - 1
            var bestVariance = Long.MAX_VALUE

            for (y in 0 until h) {
                val first = bandBmp.getPixel(0, y)
                val r0 = Color.red(first)
                val g0 = Color.green(first)
                val b0 = Color.blue(first)
                var diffSum = 0L
                var x = stepX
                while (x < w) {
                    val c = bandBmp.getPixel(x, y)
                    diffSum += kotlin.math.abs(Color.red(c) - r0) +
                        kotlin.math.abs(Color.green(c) - g0) +
                        kotlin.math.abs(Color.blue(c) - b0)
                    x += stepX
                }
                if (diffSum < bestVariance) {
                    bestVariance = diffSum
                    bestRow = y
                }
            }

            val mappedY = bandTop + ((bestRow.toFloat() / h) * (targetBottomY - bandTop)).toInt()
            mappedY.coerceIn(bandTop, targetBottomY)
        } finally {
            bandBmp.recycle()
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(32)
    }

    companion object {
        private const val API_BASE = "https://api.mangadex.org"
        private const val UPLOADS_BASE = "https://uploads.mangadex.org"
        private const val USER_AGENT = "MangaLiveReader/0.1.0 (Android; Personal Reader)"
        private const val MAX_IMAGE_BYTES = 15 * 1024 * 1024
        private const val MIN_BYTES_TO_RECOMPRESS = 180L * 1024L
        private const val WEBP_QUALITY = 84

        fun encodeSliceMetaJson(meta: OptimizedSliceMeta): String {
            val offsetsArr = JSONArray()
            meta.offsetsPx.forEach { offsetsArr.put(it) }
            return JSONObject()
                .put("w", meta.fullWidthPx)
                .put("h", meta.fullHeightPx)
                .put("offsets", offsetsArr)
                .toString()
        }

        fun parseSliceMetaJson(raw: String): OptimizedSliceMeta? {
            return try {
                val obj = JSONObject(raw)
                val w = obj.optInt("w", 0)
                val h = obj.optInt("h", 0)
                val arr = obj.optJSONArray("offsets") ?: return null
                if (w <= 0 || h <= 0 || arr.length() == 0) return null
                val offsets = buildList {
                    for (i in 0 until arr.length()) {
                        add(arr.optInt(i, 0))
                    }
                }
                OptimizedSliceMeta(w, h, offsets)
            } catch (_: Exception) {
                null
            }
        }
    }
}
