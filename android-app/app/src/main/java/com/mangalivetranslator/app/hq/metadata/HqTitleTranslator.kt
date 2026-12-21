package com.mangalivetranslator.app.hq.metadata

import com.mangalivetranslator.app.hq.data.HqSeriesOrganizer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.net.URLEncoder

object HqTitleTranslator {
    private const val USER_AGENT = "HQReaderAndroid/0.1 (local comic reader)"

    private val PT_TO_EN: List<Pair<String, String>> = listOf(
        "o espantoso homem aranha" to "The Amazing Spider-Man",
        "espantoso homem aranha" to "The Amazing Spider-Man",
        "o espetacular homem aranha" to "The Amazing Spider-Man",
        "espetacular homem aranha" to "The Amazing Spider-Man",
        "o surpreendente homem aranha" to "The Amazing Spider-Man",
        "homem aranha superior" to "The Superior Spider-Man",
        "o homem aranha superior" to "The Superior Spider-Man",
        "ultimate homem aranha" to "Ultimate Spider-Man",
        "homem aranha ultimate" to "Ultimate Spider-Man",
        "homem aranha" to "Spider-Man",
        "o incrivel hulk" to "The Incredible Hulk",
        "incrivel hulk" to "The Incredible Hulk",
        "o imortal hulk" to "The Immortal Hulk",
        "imortal hulk" to "The Immortal Hulk",
        "demolidor" to "Daredevil",
        "os vingadores" to "Avengers",
        "vingadores" to "Avengers",
        "novos vingadores" to "New Avengers",
        "quarteto fantastico" to "Fantastic Four",
        "o quarteto fantastico" to "Fantastic Four",
        "capitao america" to "Captain America",
        "o invencivel homem de ferro" to "The Invincible Iron Man",
        "invencivel homem de ferro" to "The Invincible Iron Man",
        "homem de ferro" to "Iron Man",
        "liga da justica" to "Justice League",
        "a liga da justica" to "Justice League",
        "mulher maravilha" to "Wonder Woman",
        "lanterna verde" to "Green Lantern",
        "arqueiro verde" to "Green Arrow",
        "cavaleiro da lua" to "Moon Knight",
        "motoqueiro fantasma" to "Ghost Rider",
        "o justiceiro" to "The Punisher",
        "justiceiro" to "The Punisher",
        "doutor estranho" to "Doctor Strange",
        "dr estranho" to "Doctor Strange",
        "pantera negra" to "Black Panther",
        "viuva negra" to "Black Widow",
        "guardioes da galaxia" to "Guardians of the Galaxy",
        "esquadrao suicida" to "Suicide Squad",
        "jovens titas" to "Teen Titans",
        "novos titas" to "The New Teen Titans",
        "asa noturna" to "Nightwing",
        "capuz vermelho" to "Red Hood",
        "mulher gato" to "Catwoman",
        "arlequina" to "Harley Quinn",
        "coringa" to "The Joker",
        "o coringa" to "The Joker",
        "surfista prateado" to "Silver Surfer",
        "invencivel" to "Invincible",
        "os mortos vivos" to "The Walking Dead",
        "sandman" to "The Sandman",
        "legado do demonio" to "Batman: Legacy",
        "bane do demonio" to "Batman: Bane of the Demon",
        "asilo arkham" to "Arkham Asylum",
        "batman a piada mortal" to "Batman: The Killing Joke",
        "batman a piada mortal edicao especial de luxo" to "Batman: The Killing Joke",
        "batman morte em familia" to "Batman: A Death in the Family",
        "batman veneno" to "Batman: Venom",
    )

    private val PT_HINT_RE = Regex(
        """[áàâãéêíóôõúç]|\b(?:o|a|os|as|do|da|dos|das|de|homem|mulher|capitao|cavaleiro|vingadores|liga|quarteto|espantoso|espetacular|incrivel|imortal|arqueiro|lanterna|doutor|pantera|esquadrao|guardioes|legado|demonio|asilo|piada|morte|veneno)\b""",
        RegexOption.IGNORE_CASE,
    )

    fun cleanSeriesSearchName(rawTitle: String): String =
        rawTitle
            .replace(Regex("""\([^)]*\)|\[[^\]]*]"""), " ")
            .replace(Regex("""\bvol\.?\s*\d+\b""", RegexOption.IGNORE_CASE), " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun lookupCuratedTranslation(rawTitle: String): String? {
        val cleaned = cleanSeriesSearchName(rawTitle)
        val norm = HqSeriesOrganizer.normalizeLookupKey(cleaned)
        if (norm.isEmpty()) return null

        for ((ptKey, enTitle) in PT_TO_EN) {
            if (norm == ptKey) return enTitle
        }

        for (prefix in listOf("absolute", "ultimate", "all new", "immortal")) {
            if (norm.startsWith("$prefix ")) {
                val rest = norm.removePrefix("$prefix ").trim()
                for ((ptKey, enTitle) in PT_TO_EN) {
                    if (rest == ptKey) {
                        val formattedPrefix = prefix.split(' ')
                            .joinToString("-") { w -> w.replaceFirstChar { it.uppercaseChar() } }
                        val baseEn = enTitle.replace(Regex("""^The\s+""", RegexOption.IGNORE_CASE), "")
                        return "$formattedPrefix $baseEn"
                    }
                }
            }
        }
        return null
    }

    fun resolveEnglishTitle(rawTitle: String, httpClient: OkHttpClient?): String {
        val cleaned = cleanSeriesSearchName(rawTitle).ifEmpty { rawTitle.trim() }
        val curated = lookupCuratedTranslation(cleaned)
        if (curated != null) return curated

        if (httpClient != null && PT_HINT_RE.containsMatchIn(cleaned)) {
            val wiki = queryWikidataEnglishLabel(cleaned, httpClient)
            if (!wiki.isNullOrBlank() &&
                HqSeriesOrganizer.normalizeLookupKey(wiki) != HqSeriesOrganizer.normalizeLookupKey(cleaned)
            ) {
                return wiki
            }
        }
        return cleaned
    }

    private fun queryWikidataEnglishLabel(ptTitle: String, client: OkHttpClient): String? =
        runCatching {
            val q = URLEncoder.encode(ptTitle, "UTF-8")
            val searchReq = Request.Builder()
                .url("https://www.wikidata.org/w/api.php?action=wbsearchentities&search=$q&language=pt&format=json&limit=4")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()

            val entityId = client.newCall(searchReq).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val json = JSONObject(res.body?.string() ?: return@use null)
                val arr = json.optJSONArray("search") ?: return@use null
                var fallbackId: String? = null
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
                    if (fallbackId == null) fallbackId = id
                    val desc = item.optString("description")
                    if (Regex("""quadrinh|comic|revista|super-her|personagem|series|marvel|dc""", RegexOption.IGNORE_CASE)
                            .containsMatchIn(desc)
                    ) {
                        return@use id
                    }
                }
                fallbackId
            } ?: return@runCatching null

            val entityReq = Request.Builder()
                .url("https://www.wikidata.org/w/api.php?action=wbgetentities&ids=$entityId&props=labels&languages=en&format=json")
                .header("User-Agent", USER_AGENT)
                .header("Accept", "application/json")
                .build()

            client.newCall(entityReq).execute().use { res ->
                if (!res.isSuccessful) return@use null
                val json = JSONObject(res.body?.string() ?: return@use null)
                json.optJSONObject("entities")
                    ?.optJSONObject(entityId)
                    ?.optJSONObject("labels")
                    ?.optJSONObject("en")
                    ?.optString("value")
                    ?.trim()
                    ?.takeIf { it.isNotEmpty() }
            }
        }.getOrNull()
}
