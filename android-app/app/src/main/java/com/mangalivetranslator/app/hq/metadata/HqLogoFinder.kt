package com.mangalivetranslator.app.hq.metadata

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale

object HqLogoFinder {
    private const val USER_AGENT = "HQReaderAndroid/0.1 (local comic reader)"

    private data class Candidate(
        val url: String,
        val score: Int,
    )

    private fun endpointsForPublisher(publisher: String?): List<String> {
        val pub = (publisher ?: "").lowercase(Locale.ROOT)
        return when {
            pub.contains("marvel") -> listOf(
                "https://marvel.fandom.com/api.php",
                "https://commons.wikimedia.org/w/api.php",
            )
            pub.contains("dc") -> listOf(
                "https://dc.fandom.com/api.php",
                "https://commons.wikimedia.org/w/api.php",
            )
            pub.contains("image") -> listOf(
                "https://imagecomics.fandom.com/api.php",
                "https://commons.wikimedia.org/w/api.php",
            )
            else -> listOf(
                "https://dc.fandom.com/api.php",
                "https://marvel.fandom.com/api.php",
                "https://commons.wikimedia.org/w/api.php",
            )
        }
    }

    fun findSeriesLogoUrl(
        canonicalTitle: String,
        publisher: String?,
        client: OkHttpClient,
    ): String? {
        val cleanTitle = canonicalTitle
            .replace(Regex("""^the\s+""", RegexOption.IGNORE_CASE), "")
            .replace(Regex("""[^a-zA-Z0-9\s-]"""), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()
        if (cleanTitle.isEmpty()) return null

        val keywords = cleanTitle
            .lowercase(Locale.ROOT)
            .split(Regex("""[\s-]+"""))
            .filter { it.length >= 2 && it !in setOf("the", "of", "and") }
        if (keywords.isEmpty()) return null

        val all = mutableListOf<Candidate>()
        for (endpoint in endpointsForPublisher(publisher)) {
            val found = searchWikiLogos(endpoint, "$cleanTitle logo", keywords, client)
            all.addAll(found)
            if (found.isNotEmpty() && found.first().score >= 70) {
                return found.first().url
            }
        }
        all.sortByDescending { it.score }
        return all.firstOrNull()?.takeIf { it.score >= 55 }?.url
    }

    private fun searchWikiLogos(
        apiBase: String,
        searchTerm: String,
        keywords: List<String>,
        client: OkHttpClient,
    ): List<Candidate> = runCatching {
        val q = URLEncoder.encode(searchTerm, "UTF-8")
        val searchReq = Request.Builder()
            .url("$apiBase?action=query&list=search&srnamespace=6&srsearch=$q&srlimit=8&format=json&formatversion=2")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()

        val titles = client.newCall(searchReq).execute().use { res ->
            if (!res.isSuccessful) return@use emptyList()
            val json = JSONObject(res.body?.string() ?: return@use emptyList())
            val arr = json.optJSONObject("query")?.optJSONArray("search") ?: return@use emptyList()
            val out = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val t = arr.optJSONObject(i)?.optString("title") ?: continue
                // Prioriza PNG/WebP (renderização raster transparente nativa no Android/Coil)
                if (Regex("""\.(png|webp)$""", RegexOption.IGNORE_CASE).containsMatchIn(t)) {
                    out.add(t)
                }
            }
            out
        }
        if (titles.isEmpty()) return@runCatching emptyList()

        val encodedTitles = URLEncoder.encode(titles.take(6).joinToString("|"), "UTF-8")
        val infoReq = Request.Builder()
            .url("$apiBase?action=query&titles=$encodedTitles&prop=imageinfo&iiprop=url|mime|size&format=json&formatversion=2")
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")
            .build()

        val candidates = mutableListOf<Candidate>()
        client.newCall(infoReq).execute().use { res ->
            if (!res.isSuccessful) return@use
            val json = JSONObject(res.body?.string() ?: return@use)
            val pages = json.optJSONObject("query")?.optJSONArray("pages") ?: return@use
            for (i in 0 until pages.length()) {
                val page = pages.optJSONObject(i) ?: continue
                val title = page.optString("title")
                val info = page.optJSONArray("imageinfo")?.optJSONObject(0) ?: continue
                val url = info.optString("url").trim()
                val mime = info.optString("mime").trim()
                val width = info.optInt("width", 0)
                val height = info.optInt("height", 0)

                if (url.isEmpty() || mime !in setOf("image/png", "image/webp")) continue
                if (width in 1..139) continue

                val lower = title.lowercase(Locale.ROOT)
                if (Regex("""cover|vol_\d+_\d+|textless|variant""").containsMatchIn(lower)) continue

                var score = 0
                if (Regex("""logo|title|masthead""").containsMatchIn(lower)) score += 35
                if (mime == "image/png") score += 20
                if (width > 0 && height > 0 && width.toFloat() / height.toFloat() >= 1.35f) score += 20

                val matchedWords = keywords.count { kw -> lower.contains(kw) }
                if (matchedWords == 0) continue
                score += ((matchedWords.toFloat() / keywords.size.toFloat()) * 40f).toInt()

                candidates.add(Candidate(url = url, score = score))
            }
        }
        candidates.sortByDescending { it.score }
        candidates
    }.getOrDefault(emptyList())
}
