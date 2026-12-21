package com.mangalivetranslator.app.hq.metadata

import android.content.Context
import android.net.Uri
import com.mangalivetranslator.app.hq.archive.HqComicInfoReader
import com.mangalivetranslator.app.hq.archive.HqMagicBytes
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.data.HqLocalDatabase
import com.mangalivetranslator.app.hq.data.HqSeriesOrganizer
import com.mangalivetranslator.app.hq.data.HqSettingsStore
import com.mangalivetranslator.app.hq.model.HqMetadataMatchStatus
import com.mangalivetranslator.app.hq.model.HqMetronCandidate
import com.mangalivetranslator.app.hq.model.HqSeriesMetadata
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

class HqMetadataService(
    context: Context,
    private val db: HqLocalDatabase,
    private val repo: HqLibraryRepository,
    private val settingsStore: HqSettingsStore,
) {
    private val appContext = context.applicationContext
    private val cacheDir = File(appContext.cacheDir, "hq_metadata").apply { mkdirs() }
    private val httpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .build()
    private val metron = HqMetronClient(httpClient)

    fun hasApiKey(): Boolean = settingsStore.hasMetronApiKey()

    suspend fun testConnection(): Result<Boolean> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = requireApiKey()
            metron.testConnection(apiKey)
        }
    }

    suspend fun searchCandidates(
        seriesId: String,
        customQuery: String? = null,
        customYear: Int? = null,
    ): Result<List<HqMetronCandidate>> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = requireApiKey()
            val series = db.getSeriesSummary(seriesId)
                ?: throw IllegalStateException("Série não encontrada.")

            val comicInfo = if (customQuery.isNullOrBlank()) {
                val firstIssue = db.listIssuesForSeries(seriesId).firstOrNull()
                if (firstIssue != null) {
                    HqComicInfoReader.readFromZipUri(
                        appContext,
                        Uri.parse(firstIssue.documentUri),
                        firstIssue.format,
                    )
                } else {
                    null
                }
            } else {
                null
            }

            val rawInput = customQuery?.trim()?.takeIf { it.isNotEmpty() }
                ?: comicInfo?.series
                ?: series.title
            val queryUsed = HqTitleTranslator.resolveEnglishTitle(rawInput, httpClient)
            val yearUsed = customYear ?: comicInfo?.year ?: series.detectedYear

            var rawMatches = if (yearUsed != null) {
                metron.searchSeries(apiKey, queryUsed, yearUsed)
            } else {
                emptyList()
            }
            if (rawMatches.isEmpty()) {
                rawMatches = metron.searchSeries(apiKey, queryUsed, null)
            }
            if (rawMatches.isEmpty() && queryUsed.startsWith("The ", ignoreCase = true)) {
                val stripped = queryUsed.substring(4).trim()
                rawMatches = if (yearUsed != null) {
                    metron.searchSeries(apiKey, stripped, yearUsed)
                } else {
                    emptyList()
                }
                if (rawMatches.isEmpty()) {
                    rawMatches = metron.searchSeries(apiKey, stripped, null)
                }
            }

            if (rawMatches.isEmpty()) return@runCatching emptyList()

            val top = rawMatches
                .map { item ->
                    var score = scoreCandidate(
                        queryTitle = queryUsed,
                        targetYear = yearUsed,
                        localIssueCount = series.issueCount,
                        candidateName = item.series,
                        candidateYear = item.yearBegan,
                        candidateIssueCount = item.issueCount,
                    )
                    if (comicInfo?.volume != null && item.volume == comicInfo.volume) {
                        score = (score + 10).coerceAtMost(100)
                    }
                    item to score
                }
                .sortedByDescending { it.second }
                .take(6)

            val enriched = ArrayList<HqMetronCandidate>(top.size)
            for ((item, baseScore) in top) {
                val candidate = runCatching {
                    val detail = metron.getSeriesDetail(apiKey, item.id)
                    val coverUrl = metron.getSeriesFirstIssueCoverUrl(apiKey, item.id)
                        ?.takeIf { isAllowedRemoteImageUrl(it) }
                    var score = baseScore
                    if (comicInfo?.publisher != null && detail.publisherName != null &&
                        HqSeriesOrganizer.normalizeLookupKey(detail.publisherName)
                            .contains(HqSeriesOrganizer.normalizeLookupKey(comicInfo.publisher))
                    ) {
                        score = (score + 8).coerceAtMost(100)
                    }
                    HqMetronCandidate(
                        externalSeriesId = detail.id,
                        name = detail.name.ifBlank { item.series },
                        volume = detail.volume ?: item.volume,
                        yearBegan = detail.yearBegan ?: item.yearBegan,
                        publisher = detail.publisherName,
                        issueCount = detail.issueCount ?: item.issueCount,
                        description = detail.description,
                        previewCoverUrl = coverUrl,
                        confidenceScore = score,
                    )
                }.getOrElse {
                    HqMetronCandidate(
                        externalSeriesId = item.id,
                        name = item.series,
                        volume = item.volume,
                        yearBegan = item.yearBegan,
                        publisher = null,
                        issueCount = item.issueCount,
                        description = null,
                        previewCoverUrl = null,
                        confidenceScore = baseScore,
                    )
                }
                enriched.add(candidate)
            }
            enriched.sortedByDescending { it.confidenceScore }
        }
    }

    suspend fun syncSeriesAutomatically(seriesId: String): Boolean = withContext(Dispatchers.IO) {
        val series = db.getSeriesSummary(seriesId) ?: return@withContext false
        val candidates = searchCandidates(seriesId).getOrElse { throw it }

        if (candidates.isEmpty()) {
            recordUnmatched(series, HqMetadataMatchStatus.NOT_FOUND)
            return@withContext false
        }

        val top = candidates.first()
        val second = candidates.getOrNull(1)
        val clearWinner =
            top.confidenceScore >= 65 && (second == null || top.confidenceScore - second.confidenceScore >= 10)
        val singleGood = candidates.size == 1 && top.confidenceScore >= 60

        if (clearWinner || singleGood) {
            selectMetronSeries(seriesId, top.externalSeriesId, locked = false, allowAutoMerge = true)
            return@withContext true
        }

        recordUnmatched(series, HqMetadataMatchStatus.PENDING)
        false
    }

    suspend fun syncAllUnsynced(
        forceRetryPending: Boolean = false,
        onSeriesUpdated: () -> Unit,
    ): Pair<Int, Int> = withContext(Dispatchers.IO) {
        if (!hasApiKey()) return@withContext (0 to 0)
        val now = System.currentTimeMillis()
        val all = db.listSeriesSummaries()
        var matched = 0
        var pending = 0

        for (s in all) {
            if (s.metadata?.locked == true) continue
            if (s.metadata?.matchStatus == HqMetadataMatchStatus.MATCHED) continue
            if (!forceRetryPending && s.metadata != null &&
                now - s.metadata.updatedAtMs < RETRY_COOLDOWN_MS
            ) {
                continue
            }

            try {
                if (syncSeriesAutomatically(s.id)) {
                    matched += 1
                } else {
                    pending += 1
                }
                onSeriesUpdated()
            } catch (e: HqMetronApiException) {
                if (e.statusCode in listOf(401, 403, 429, 502)) {
                    break
                }
            } catch (_: Exception) {
                // Continua próxima série
            }
        }
        matched to pending
    }

    suspend fun selectMetronSeries(
        seriesId: String,
        externalSeriesId: Int,
        locked: Boolean = true,
        allowAutoMerge: Boolean = false,
    ): Result<HqSeriesSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val apiKey = requireApiKey()
            val series = db.getSeriesSummary(seriesId)
                ?: throw IllegalStateException("Série não encontrada.")

            val detail = metron.getSeriesDetail(apiKey, externalSeriesId)
            val coverUrl = metron.getSeriesFirstIssueCoverUrl(apiKey, externalSeriesId)
            val existing = db.getSeriesMetadata(seriesId)

            var coverPath = existing?.coverCachePath
            if (coverUrl != null && isAllowedRemoteImageUrl(coverUrl)) {
                val downloaded = downloadAndCacheImage(coverUrl, "${seriesId}_poster")
                if (downloaded != null) {
                    if (coverPath != null && coverPath != downloaded) File(coverPath).delete()
                    coverPath = downloaded
                }
            }

            var logoPath = existing?.logoCachePath
            runCatching {
                val logoUrl = HqLogoFinder.findSeriesLogoUrl(
                    detail.name.ifBlank { HqTitleTranslator.cleanSeriesSearchName(series.title) },
                    detail.publisherName,
                    httpClient,
                )
                if (logoUrl != null && isAllowedRemoteImageUrl(logoUrl)) {
                    val downloadedLogo = downloadAndCacheImage(logoUrl, "${seriesId}_logo")
                    if (downloadedLogo != null) {
                        if (logoPath != null && logoPath != downloadedLogo) File(logoPath).delete()
                        logoPath = downloadedLogo
                    }
                }
            }

            val meta = HqSeriesMetadata(
                provider = "metron",
                matchStatus = HqMetadataMatchStatus.MATCHED,
                externalSeriesId = detail.id,
                canonicalTitle = detail.name.ifBlank { series.title },
                volume = detail.volume,
                yearBegan = detail.yearBegan ?: series.detectedYear,
                publisher = detail.publisherName,
                description = detail.description,
                coverCachePath = coverPath,
                logoCachePath = logoPath,
                locked = locked,
                updatedAtMs = System.currentTimeMillis(),
            )
            db.upsertSeriesMetadata(seriesId, meta)

            // Camada 2: fusão automática se duas pastas resolverem para o mesmo Metron Series ID
            if (allowAutoMerge && settingsStore.load().autoOrganizeCentral) {
                val mergedId = tryAutoMergeByExternalId(seriesId, detail.id)
                if (mergedId != null) {
                    db.getSeriesSummary(mergedId)?.let { return@runCatching it }
                }
            }

            db.getSeriesSummary(seriesId) ?: series
        }
    }

    suspend fun saveCustomMetadata(
        seriesId: String,
        canonicalTitle: String,
        publisher: String?,
        volume: Int?,
        yearBegan: Int?,
        description: String?,
        clearRemotePoster: Boolean = false,
    ): Result<HqSeriesSummary> = withContext(Dispatchers.IO) {
        runCatching {
            val series = db.getSeriesSummary(seriesId)
                ?: throw IllegalStateException("Série não encontrada.")
            val existing = db.getSeriesMetadata(seriesId)
            var coverPath = existing?.coverCachePath
            if (clearRemotePoster && coverPath != null) {
                File(coverPath).delete()
                coverPath = null
            }
            val meta = HqSeriesMetadata(
                provider = existing?.provider ?: "manual",
                matchStatus = HqMetadataMatchStatus.MATCHED,
                externalSeriesId = existing?.externalSeriesId,
                canonicalTitle = canonicalTitle.trim(),
                volume = volume,
                yearBegan = yearBegan,
                publisher = publisher?.trim()?.takeIf { it.isNotEmpty() },
                description = description?.trim()?.takeIf { it.isNotEmpty() },
                coverCachePath = coverPath,
                logoCachePath = existing?.logoCachePath,
                locked = true,
                updatedAtMs = System.currentTimeMillis(),
            )
            db.upsertSeriesMetadata(seriesId, meta)
            db.getSeriesSummary(seriesId) ?: series
        }
    }

    private suspend fun tryAutoMergeByExternalId(currentSeriesId: String, externalSeriesId: Int): String? {
        val matchingIds = db.findSeriesIdsByExternalId(externalSeriesId)
        if (matchingIds.size < 2) return null

        val summaries = matchingIds.mapNotNull { db.getSeriesSummary(it) }
        if (summaries.size < 2) return null

        val sorted = summaries.sortedWith(
            compareByDescending<HqSeriesSummary> { it.metadata?.locked == true }
                .thenByDescending { it.issueCount },
        )
        var targetId = sorted.first().id
        for (source in sorted.drop(1)) {
            if (source.id == targetId) continue
            repo.mergeSeries(source.id, targetId).onSuccess { (resolvedTarget, _) ->
                targetId = resolvedTarget
            }
        }
        return if (targetId != currentSeriesId) targetId else null
    }

    private fun recordUnmatched(series: HqSeriesSummary, status: HqMetadataMatchStatus) {
        val existing = db.getSeriesMetadata(series.id)
        if (existing?.locked == true || existing?.matchStatus == HqMetadataMatchStatus.MATCHED) return
        db.upsertSeriesMetadata(
            series.id,
            HqSeriesMetadata(
                provider = "metron",
                matchStatus = status,
                externalSeriesId = null,
                canonicalTitle = series.title,
                volume = null,
                yearBegan = series.detectedYear,
                publisher = null,
                description = null,
                coverCachePath = existing?.coverCachePath,
                logoCachePath = existing?.logoCachePath,
                locked = false,
                updatedAtMs = System.currentTimeMillis(),
            ),
        )
    }

    private fun downloadAndCacheImage(rawUrl: String, baseFileName: String): String? {
        if (!isAllowedRemoteImageUrl(rawUrl)) return null
        return runCatching {
            val bytes = fetchSafeImageBytes(rawUrl) ?: return@runCatching null
            val sig = HqMagicBytes.detectImageSignature(bytes) ?: return@runCatching null
            val target = File(cacheDir, "$baseFileName.${sig.ext}")
            target.writeBytes(bytes)
            target.absolutePath
        }.getOrNull()
    }

    private fun fetchSafeImageBytes(url: String, allowRedirect: Boolean = true): ByteArray? {
        if (!isAllowedRemoteImageUrl(url)) return null
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .build()
        httpClient.newCall(req).execute().use { res ->
            if (res.code in 300..399 && allowRedirect) {
                val loc = res.header("Location") ?: return null
                val resolved = URI(url).resolve(loc).toString()
                return fetchSafeImageBytes(resolved, allowRedirect = false)
            }
            if (!res.isSuccessful) return null
            val contentLength = res.body?.contentLength() ?: -1L
            if (contentLength > MAX_IMAGE_BYTES) return null
            val bytes = res.body?.bytes() ?: return null
            if (bytes.isEmpty() || bytes.size > MAX_IMAGE_BYTES) return null
            return bytes
        }
    }

    private fun requireApiKey(): String {
        val key = settingsStore.loadMetronApiKey().trim()
        if (key.isEmpty()) {
            throw HqMetronApiException(
                400,
                "Configure sua chave API do Metron em Configurações HQ.",
            )
        }
        return key
    }

    companion object {
        private const val USER_AGENT = "HQReaderAndroid/0.1 (local comic reader)"
        private const val MAX_IMAGE_BYTES = 6 * 1024 * 1024
        private const val RETRY_COOLDOWN_MS = 12L * 60L * 60L * 1000L

        private val ALLOWED_HOSTS = setOf(
            "static.metron.cloud",
            "metron.cloud",
            "static.wikia.nocookie.net",
            "upload.wikimedia.org",
        )

        fun isAllowedRemoteImageUrl(rawUrl: String): Boolean =
            runCatching {
                val uri = URI(rawUrl)
                uri.scheme.equals("https", ignoreCase = true) &&
                    ALLOWED_HOSTS.contains((uri.host ?: "").lowercase(Locale.ROOT))
            }.getOrDefault(false)

        fun scoreCandidate(
            queryTitle: String,
            targetYear: Int?,
            localIssueCount: Int,
            candidateName: String,
            candidateYear: Int?,
            candidateIssueCount: Int?,
        ): Int {
            val qNorm = HqSeriesOrganizer.normalizeLookupKey(queryTitle)
            val cNorm = HqSeriesOrganizer.normalizeLookupKey(candidateName)
            val qNoArt = qNorm.removePrefix("the ")
            val cNoArt = cNorm.removePrefix("the ")

            var score = when {
                cNorm == qNorm || cNoArt == qNoArt -> 62
                cNoArt.startsWith(qNoArt) || qNoArt.startsWith(cNoArt) -> 44
                else -> {
                    val qWords = qNoArt.split(' ').filter { it.length >= 2 }.toSet()
                    val cWords = cNoArt.split(' ').filter { it.length >= 2 }.toSet()
                    val shared = qWords.count { it in cWords }
                    val union = (qWords + cWords).size.coerceAtLeast(1)
                    ((shared.toFloat() / union.toFloat()) * 42f).toInt()
                }
            }

            if (targetYear != null && candidateYear != null) {
                val diff = abs(candidateYear - targetYear)
                score += when {
                    diff == 0 -> 34
                    diff == 1 -> 20
                    diff <= 3 -> 6
                    else -> -minOf(25, diff)
                }
            } else if (targetYear == null && candidateYear != null && candidateYear >= 2020) {
                score += 6
            }

            if (candidateIssueCount != null && candidateIssueCount >= localIssueCount && localIssueCount > 0) {
                score += 4
            }

            return score.coerceIn(0, 100)
        }
    }
}
