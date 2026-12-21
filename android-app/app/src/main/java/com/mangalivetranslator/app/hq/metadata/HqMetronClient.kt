package com.mangalivetranslator.app.hq.metadata

import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

class HqMetronApiException(
    val statusCode: Int,
    override val message: String,
) : Exception(message)

data class MetronSeriesListItem(
    val id: Int,
    val series: String,
    val yearBegan: Int?,
    val volume: Int?,
    val issueCount: Int?,
)

data class MetronSeriesDetail(
    val id: Int,
    val name: String,
    val volume: Int?,
    val yearBegan: Int?,
    val publisherName: String?,
    val description: String?,
    val issueCount: Int?,
)

class HqMetronClient(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build(),
) {
    private val rateMutex = Mutex()
    private var lastRequestAtMs = 0L

    private suspend fun throttle() {
        rateMutex.withLock {
            val now = System.currentTimeMillis()
            val elapsed = now - lastRequestAtMs
            if (elapsed < MIN_INTERVAL_MS) {
                delay(MIN_INTERVAL_MS - elapsed)
            }
            lastRequestAtMs = System.currentTimeMillis()
        }
    }

    private suspend fun requestJson(endpointPath: String, apiKey: String): JSONObject {
        throttle()
        val request = Request.Builder()
            .url("$BASE_URL$endpointPath")
            .header("Authorization", "Bearer ${apiKey.trim()}")
            .header("Accept", "application/json")
            .header("User-Agent", USER_AGENT)
            .build()

        val response = try {
            httpClient.newCall(request).execute()
        } catch (_: IOException) {
            throw HqMetronApiException(
                502,
                "Não foi possível conectar ao Metron. Verifique a internet ou aguarde 1-2 minutos.",
            )
        }

        response.use { res ->
            val code = res.code
            if (code == 401 || code == 403) {
                throw HqMetronApiException(
                    code,
                    "Chave API do Metron recusada. Verifique sua METRON_API_KEY nas Configurações.",
                )
            }
            if (code == 429) {
                throw HqMetronApiException(
                    429,
                    "Limite temporário do Metron atingido. Aguarde alguns segundos.",
                )
            }
            if (code == 404) {
                throw HqMetronApiException(404, "Registro não encontrado no Metron.")
            }
            if (!res.isSuccessful) {
                throw HqMetronApiException(code, "Erro HTTP $code ao consultar o Metron.")
            }
            val body = res.body?.string() ?: "{}"
            return JSONObject(body)
        }
    }

    suspend fun testConnection(apiKey: String): Boolean {
        requestJson("/publisher/?name=DC", apiKey)
        return true
    }

    suspend fun searchSeries(
        apiKey: String,
        name: String,
        yearBegan: Int?,
    ): List<MetronSeriesListItem> {
        val encodedName = URLEncoder.encode(name, "UTF-8")
        val yearPart = if (yearBegan != null) "&year_began=$yearBegan" else ""
        val json = requestJson("/series/?name=$encodedName$yearPart", apiKey)
        val results = json.optJSONArray("results") ?: return emptyList()

        val list = ArrayList<MetronSeriesListItem>(results.length())
        for (i in 0 until results.length()) {
            val raw = results.optJSONObject(i) ?: continue
            val id = raw.optInt("id", -1)
            val rawName = raw.optString("series").ifBlank { raw.optString("name") }.trim()
            if (id <= 0 || rawName.isEmpty()) continue

            var year = if (raw.isNull("year_began")) null else raw.optInt("year_began").takeIf { it > 1900 }
            if (year == null) {
                year = YEAR_SUFFIX_RE.find(rawName)?.groupValues?.getOrNull(1)?.toIntOrNull()
            }
            val cleanTitle = YEAR_SUFFIX_RE.replace(rawName, "").trim()
            val volume = if (raw.isNull("volume")) null else raw.optInt("volume").takeIf { it > 0 }
            val issueCount = if (raw.isNull("issue_count")) null else raw.optInt("issue_count").takeIf { it >= 0 }

            list.add(
                MetronSeriesListItem(
                    id = id,
                    series = cleanTitle.ifEmpty { rawName },
                    yearBegan = year,
                    volume = volume,
                    issueCount = issueCount,
                ),
            )
        }
        return list
    }

    suspend fun getSeriesDetail(apiKey: String, seriesId: Int): MetronSeriesDetail {
        val raw = requestJson("/series/$seriesId/", apiKey)
        val publisherName = raw.optJSONObject("publisher")
            ?.optString("name")
            ?.trim()
            ?.takeIf { it.isNotEmpty() }

        return MetronSeriesDetail(
            id = raw.optInt("id", seriesId),
            name = raw.optString("name").ifBlank { raw.optString("series") }.trim(),
            volume = if (raw.isNull("volume")) null else raw.optInt("volume").takeIf { it > 0 },
            yearBegan = if (raw.isNull("year_began")) null else raw.optInt("year_began").takeIf { it > 1900 },
            publisherName = publisherName,
            description = raw.optString("desc").trim().takeIf { it.isNotEmpty() },
            issueCount = if (raw.isNull("issue_count")) null else raw.optInt("issue_count").takeIf { it >= 0 },
        )
    }

    suspend fun getSeriesFirstIssueCoverUrl(apiKey: String, seriesId: Int): String? {
        runCatching {
            val json = requestJson("/issue/?series_id=$seriesId&number=1", apiKey)
            val arr = json.optJSONArray("results")
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val img = arr.optJSONObject(i)?.optString("image")?.trim()
                    if (!img.isNullOrEmpty()) return img
                }
            }
        }

        return runCatching {
            val json = requestJson("/series/$seriesId/issue_list/", apiKey)
            val arr = json.optJSONArray("results") ?: return@runCatching null
            for (i in 0 until arr.length()) {
                val img = arr.optJSONObject(i)?.optString("image")?.trim()
                if (!img.isNullOrEmpty()) return@runCatching img
            }
            null
        }.getOrNull()
    }

    companion object {
        private const val BASE_URL = "https://metron.cloud/api"
        private const val USER_AGENT = "HQReaderAndroid/0.1 (local comic reader)"
        private const val MIN_INTERVAL_MS = 1500L
        private val YEAR_SUFFIX_RE = Regex("""\s*\(((?:19|20)\d{2})\)\s*$""")
    }
}
