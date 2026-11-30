package com.mangalivetranslator.app.translation

import com.mangalivetranslator.app.model.AppSettings
import com.mangalivetranslator.app.model.GlossaryEntry
import com.mangalivetranslator.app.model.OcrBubble
import com.mangalivetranslator.app.model.ProviderSlotConfig
import com.mangalivetranslator.app.model.ProviderType
import com.mangalivetranslator.app.security.UrlSafety
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class BatchPageInput(
    val pageIndex: Int,
    val bubbles: List<OcrBubble>,
)

data class BatchTranslationOutput(
    val translatedByPageAndId: Map<Pair<Int, Int>, String>,
    val newGlossaryEntries: List<GlossaryEntry>,
    val providerLabel: String,
)

class TranslationException(
    val isRateLimit: Boolean,
    val isDailyQuotaExhausted: Boolean,
    message: String,
) : Exception(message)

/**
 * Traduz lotes inteiros de páginas (apenas TEXTO extraído pelo MLKit) em 1 ÚNICA requisição.
 * Suporta múltiplos provedores (Google Gemini + OpenAI-compatible: Groq, OpenRouter, custom HTTPS)
 * com fallback automático e circuit breaker inteligente (diferencia RPM de cota diária).
 */
class BatchTranslator(
    private val httpClient: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(24, TimeUnit.SECONDS)
        .writeTimeout(12, TimeUnit.SECONDS)
        .callTimeout(28, TimeUnit.SECONDS)
        .build(),
) {
    private val providerCooldownUntilMs = ConcurrentHashMap<String, Long>()

    fun resetCooldowns() {
        providerCooldownUntilMs.clear()
    }

    /**
     * Envia uma micro-tradução de 1 frase ("Hello") para validar na hora se a chave + modelo
     * deste provedor estão funcionando.
     */
    suspend fun testSingleProvider(slot: ProviderSlotConfig): Result<String> = withContext(Dispatchers.IO) {
        if (slot.apiKey.isBlank()) {
            return@withContext Result.failure(IllegalArgumentException("Cole a API Key primeiro."))
        }

        val testPrompt = buildBatchPrompt(
            pages = listOf(
                BatchPageInput(
                    pageIndex = 0,
                    bubbles = listOf(
                        OcrBubble(1, com.mangalivetranslator.app.model.NormalizedBox2D(0, 0, 100, 100), "Hello!", "#FFFFFF", "#111111"),
                    ),
                ),
            ),
            mangaTitle = "Teste",
            sourceLanguage = "en",
            glossary = emptyList(),
        )

        return@withContext try {
            val raw = when (slot.type) {
                ProviderType.GEMINI -> callGeminiTextApi(slot, testPrompt)
                ProviderType.GROQ,
                ProviderType.OPENROUTER,
                ProviderType.CUSTOM_OPENAI,
                -> callOpenAiCompatibleApi(slot, testPrompt)
            }
            val (translations, _) = parseBatchResponseJson(raw)
            val sample = translations[0 to 1] ?: "OK"
            Result.success("Conectado (${slot.effectiveModel()}) → \"$sample\"")
        } catch (err: Exception) {
            Result.failure(err)
        }
    }

    suspend fun translateBatch(
        pages: List<BatchPageInput>,
        mangaTitle: String,
        sourceLanguage: String?,
        glossary: List<GlossaryEntry>,
        settings: AppSettings,
        onAttemptingProvider: (suspend (String) -> Unit)? = null,
    ): BatchTranslationOutput = withContext(Dispatchers.IO) {
        val nonEmptyPages = pages.filter { it.bubbles.isNotEmpty() }
        if (nonEmptyPages.isEmpty()) {
            return@withContext BatchTranslationOutput(emptyMap(), emptyList(), "none")
        }

        val configuredSlots = buildOrderedProviders(settings)
        if (configuredSlots.isEmpty()) {
            throw TranslationException(
                isRateLimit = false,
                isDailyQuotaExhausted = false,
                message = "Configure uma chave de API (Gemini, Groq ou OpenRouter) nas Configurações.",
            )
        }

        val prompt = buildBatchPrompt(
            pages = nonEmptyPages,
            mangaTitle = mangaTitle,
            sourceLanguage = sourceLanguage,
            glossary = if (settings.useGlossary) glossary else emptyList(),
        )

        var lastError: TranslationException? = null
        val now = System.currentTimeMillis()

        for (slot in configuredSlots) {
            val slotKey = "${slot.type.id}:${slot.effectiveModel()}"
            onAttemptingProvider?.invoke("${slot.type.shortName} (${slot.effectiveModel()})")
            try {
                val rawJsonText = when (slot.type) {
                    ProviderType.GEMINI -> callGeminiTextApi(slot, prompt)
                    ProviderType.GROQ,
                    ProviderType.OPENROUTER,
                    ProviderType.CUSTOM_OPENAI,
                    -> callOpenAiCompatibleApi(slot, prompt)
                }

                val parsed = parseBatchResponseJson(rawJsonText)
                providerCooldownUntilMs.remove(slotKey)
                return@withContext BatchTranslationOutput(
                    translatedByPageAndId = parsed.first,
                    newGlossaryEntries = parsed.second,
                    providerLabel = "${slot.type.shortName} (${slot.effectiveModel()})",
                )
            } catch (err: TranslationException) {
                lastError = err
                if (err.isRateLimit) {
                    val cooldown = if (err.isDailyQuotaExhausted) {
                        DAILY_QUOTA_COOLDOWN_MS
                    } else {
                        RPM_COOLDOWN_MS
                    }
                    providerCooldownUntilMs[slotKey] = now + cooldown
                }
            } catch (timeout: SocketTimeoutException) {
                // Se um provedor demorar demais (timeout), coloca em cooldown breve e tenta o próximo!
                providerCooldownUntilMs[slotKey] = now + RPM_COOLDOWN_MS
                lastError = TranslationException(
                    isRateLimit = true,
                    isDailyQuotaExhausted = false,
                    message = "Tempo limite excedido em ${slot.type.shortName} (${slot.effectiveModel()}).",
                )
            } catch (io: IOException) {
                providerCooldownUntilMs[slotKey] = now + RPM_COOLDOWN_MS
                lastError = TranslationException(
                    isRateLimit = true,
                    isDailyQuotaExhausted = false,
                    message = "Falha de conexão com ${slot.type.shortName}: ${io.javaClass.simpleName}.",
                )
            }
        }

        throw lastError ?: TranslationException(
            isRateLimit = false,
            isDailyQuotaExhausted = false,
            message = "Nenhum provedor de tradução conseguiu responder.",
        )
    }

    private fun buildOrderedProviders(settings: AppSettings): List<ProviderSlotConfig> {
        val rawSlots = settings.configuredActiveSlotsInOrder()

        // Expande automaticamente modelos Gemini Flash (3.5-flash-lite / 3.6-flash / 3.8-flash)
        // antes de cair para os demais provedores configurados (Groq / OpenRouter / Custom).
        val expanded = mutableListOf<ProviderSlotConfig>()
        val seenKeys = mutableSetOf<String>()

        fun addUnique(slot: ProviderSlotConfig) {
            val k = "${slot.type.id}:${slot.effectiveModel()}:${slot.effectiveEndpoint()}"
            if (seenKeys.add(k)) expanded.add(slot)
        }

        for (slot in rawSlots) {
            if (slot.type == ProviderType.GEMINI) {
                for (model in geminiFallbackOrder(slot.effectiveModel())) {
                    addUnique(slot.copy(model = model))
                }
            } else {
                addUnique(slot)
            }
        }

        val now = System.currentTimeMillis()
        val healthy = mutableListOf<ProviderSlotConfig>()
        val cooling = mutableListOf<ProviderSlotConfig>()

        for (slot in expanded) {
            val slotKey = "${slot.type.id}:${slot.effectiveModel()}"
            val until = providerCooldownUntilMs[slotKey] ?: 0L
            if (until > now) cooling.add(slot) else healthy.add(slot)
        }
        return healthy + cooling
    }

    private fun geminiFallbackOrder(primaryModel: String): List<String> = when (primaryModel) {
        "gemini-3.5-flash-lite" -> listOf("gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash")
        "gemini-3.6-flash" -> listOf("gemini-3.6-flash", "gemini-3.5-flash-lite", "gemini-3.8-flash")
        "gemini-3.8-flash" -> listOf("gemini-3.8-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite")
        "gemini-3.5-flash" -> listOf("gemini-3.5-flash", "gemini-3.6-flash", "gemini-3.5-flash-lite")
        else -> listOf(primaryModel, "gemini-3.5-flash-lite", "gemini-3.6-flash", "gemini-3.8-flash").distinct()
    }

    private fun buildGeminiThinkingConfig(model: String): JSONObject? = when (model) {
        "gemini-3.5-flash-lite", "gemini-3.6-flash" -> JSONObject().put("thinkingLevel", "minimal")
        "gemini-3.8-flash", "gemini-3.5-flash" -> JSONObject().put("thinkingLevel", "low")
        else -> null
    }

    private fun callGeminiTextApi(slot: ProviderSlotConfig, prompt: String): String {
        val model = slot.effectiveModel()
        val encodedModel = URLEncoder.encode(model, "UTF-8")
        val endpoint = "${ProviderType.GEMINI.defaultBaseUrl}/$encodedModel:generateContent"

        val bodyJson = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject().apply {
                        put("role", "user")
                        put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    },
                ),
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", 0.2)
                    put("responseMimeType", "application/json")
                    buildGeminiThinkingConfig(model)?.let { put("thinkingConfig", it) }
                },
            )
        }

        val request = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .header("x-goog-api-key", slot.apiKey.trim())
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw mapHttpException("Gemini", response.code, raw, listOf(slot.apiKey))
            }

            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates")
            val first = candidates?.optJSONObject(0)
            val parts = first?.optJSONObject("content")?.optJSONArray("parts")
            val combined = buildString {
                if (parts != null) {
                    for (i in 0 until parts.length()) {
                        val part = parts.optJSONObject(i) ?: continue
                        if (part.optBoolean("thought", false)) continue
                        append(part.optString("text", ""))
                    }
                }
            }.trim()

            if (combined.isEmpty()) {
                throw TranslationException(false, false, "Gemini retornou resposta vazia.")
            }
            return combined
        }
    }

    private fun callOpenAiCompatibleApi(slot: ProviderSlotConfig, prompt: String): String {
        val endpoint = slot.effectiveEndpoint()
        if (!UrlSafety.isSafeHttpsUrl(endpoint)) {
            throw TranslationException(
                isRateLimit = false,
                isDailyQuotaExhausted = false,
                message = "URL do provedor ${slot.type.displayName} precisa ser HTTPS pública válida.",
            )
        }

        val messages = JSONArray()
            .put(
                JSONObject()
                    .put("role", "system")
                    .put(
                        "content",
                        "Você é um tradutor profissional de mangás para Português do Brasil (PT-BR). Responda estritamente com JSON válido.",
                    ),
            )
            .put(
                JSONObject()
                    .put("role", "user")
                    .put("content", prompt),
            )

        val bodyJson = JSONObject().apply {
            val modelId = slot.effectiveModel()
            put("model", modelId)
            put("temperature", 0.2)
            put("messages", messages)
            if (slot.type == ProviderType.GROQ) {
                put("response_format", JSONObject().put("type", "json_object"))
                if (modelId.contains("gpt-oss", ignoreCase = true)) {
                    put("reasoning_effort", "low")
                }
            }
        }

        val reqBuilder = Request.Builder()
            .url(endpoint)
            .header("Content-Type", "application/json")
            .header("Authorization", "Bearer ${slot.apiKey.trim()}")
            .post(bodyJson.toString().toRequestBody(JSON_MEDIA_TYPE))

        if (slot.type == ProviderType.OPENROUTER) {
            reqBuilder.header("X-Title", "Manga Live Reader")
        }

        httpClient.newCall(reqBuilder.build()).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                throw mapHttpException(slot.type.displayName, response.code, raw, listOf(slot.apiKey))
            }

            val root = JSONObject(raw)
            val content = root
                .optJSONArray("choices")
                ?.optJSONObject(0)
                ?.optJSONObject("message")
                ?.optString("content", "")
                .orEmpty()
                .trim()

            if (content.isEmpty()) {
                throw TranslationException(false, false, "${slot.type.displayName} retornou resposta vazia.")
            }
            return content
        }
    }

    private fun mapHttpException(
        providerName: String,
        code: Int,
        rawBody: String,
        secrets: List<String>,
    ): TranslationException {
        val detail = extractSafeErrorDetail(rawBody, secrets)
        val suffix = if (detail.isNotEmpty()) " ($detail)" else ""

        if (code == 429) {
            val lower = rawBody.lowercase()
            val isDaily = lower.contains("quota") ||
                lower.contains("resource_exhausted") ||
                lower.contains("per day") ||
                lower.contains("daily")
            return TranslationException(
                isRateLimit = true,
                isDailyQuotaExhausted = isDaily,
                message = "Limite atingido em $providerName (HTTP 429)$suffix.",
            )
        }

        if (code == 401 || code == 403) {
            return TranslationException(
                isRateLimit = false,
                isDailyQuotaExhausted = false,
                message = "Chave da API inválida ou sem permissão em $providerName (HTTP $code).",
            )
        }

        return TranslationException(
            isRateLimit = code in 500..599,
            isDailyQuotaExhausted = false,
            message = "$providerName retornou erro HTTP $code$suffix.",
        )
    }

    private fun extractSafeErrorDetail(rawBody: String, secrets: List<String>): String {
        val extracted = try {
            val obj = JSONObject(rawBody)
            val errObj = obj.optJSONObject("error")
            val msg = errObj?.optString("message", "").orEmpty().ifEmpty { obj.optString("message", "") }
            msg
        } catch (_: Exception) {
            ""
        }
        return UrlSafety.sanitizeErrorMessage(extracted, secrets, maxLength = 120)
    }

    companion object {
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()
        private const val RPM_COOLDOWN_MS = 60_000L
        private const val DAILY_QUOTA_COOLDOWN_MS = 15 * 60_000L

        fun buildBatchPrompt(
            pages: List<BatchPageInput>,
            mangaTitle: String,
            sourceLanguage: String?,
            glossary: List<GlossaryEntry>,
        ): String {
            val langLabel = when (sourceLanguage?.lowercase()) {
                "ja" -> "japonês"
                "en" -> "inglês"
                else -> "inglês/japonês"
            }

            val itemsArray = JSONArray()
            for (page in pages) {
                for (bubble in page.bubbles) {
                    itemsArray.put(
                        JSONObject()
                            .put("k", "${page.pageIndex}:${bubble.id}")
                            .put("t", bubble.rawText),
                    )
                }
            }

            val glossaryBlock = if (glossary.isNotEmpty()) {
                val lines = glossary.take(30).joinToString("\n") { "- ${it.term} => ${it.translation}" }
                "\nGlossário deste mangá (mantenha estes nomes/termos consistentes):\n$lines\n"
            } else {
                ""
            }

            return """
Você é um tradutor profissional de mangás ($langLabel → Português do Brasil / PT-BR).
Mangá: "$mangaTitle".
Os textos abaixo foram extraídos por OCR local de balões em sequência de leitura.
Corrija pequenos erros óbvios de OCR pelo contexto da conversa e faça traduções naturais, concisas (para caber dentro de balões) e fiéis ao tom dos personagens.
$glossaryBlock
Entrada JSON (cada item tem chave "k" = "pagina:id" e texto OCR "t"):
$itemsArray

Responda ESTRITAMENTE com um objeto JSON válido neste formato:
{
  "translations": {
    "0:1": "texto traduzido em PT-BR",
    "0:2": "outro balão traduzido"
  },
  "glossary": [
    {"term": "NomeOuTecnicaOriginal", "translation": "ComoFicouEmPTBR"}
  ]
}
Regras:
- Inclua TODAS as chaves "k" recebidas dentro de "translations".
- Use acentuação UTF-8 normal, nunca entidades HTML.
- Em "glossary", inclua no máximo 5 nomes próprios ou termos recorrentes relevantes (ou lista vazia []).
            """.trimIndent()
        }

        fun stripCodeFence(text: String): String {
            val trimmed = text.trim()
            val fenceRegex = Regex("""^```(?:json)?\s*([\s\S]*?)\s*```$""", RegexOption.IGNORE_CASE)
            val match = fenceRegex.matchEntire(trimmed)
            return match?.groupValues?.get(1)?.trim() ?: trimmed
        }

        fun parseBatchResponseJson(
            rawText: String,
        ): Pair<Map<Pair<Int, Int>, String>, List<GlossaryEntry>> {
            val cleaned = stripCodeFence(rawText)
            val jsonStart = cleaned.indexOf('{')
            val jsonEnd = cleaned.lastIndexOf('}')
            if (jsonStart == -1 || jsonEnd <= jsonStart) {
                throw TranslationException(false, false, "Modelo não retornou um JSON válido.")
            }

            val root = try {
                JSONObject(cleaned.substring(jsonStart, jsonEnd + 1))
            } catch (_: Exception) {
                throw TranslationException(false, false, "Não foi possível interpretar o JSON da tradução.")
            }

            val translationsObj = root.optJSONObject("translations")
                ?: throw TranslationException(false, false, "Campo 'translations' ausente na resposta.")

            val map = mutableMapOf<Pair<Int, Int>, String>()
            val keys = translationsObj.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val parts = key.split(":")
                if (parts.size != 2) continue
                val pageIdx = parts[0].toIntOrNull() ?: continue
                val bubbleId = parts[1].toIntOrNull() ?: continue
                val translated = translationsObj.optString(key, "").trim()
                if (translated.isNotEmpty()) {
                    map[pageIdx to bubbleId] = translated
                }
            }

            val glossaryList = mutableListOf<GlossaryEntry>()
            val glossaryArr = root.optJSONArray("glossary")
            if (glossaryArr != null) {
                for (i in 0 until minOf(glossaryArr.length(), 10)) {
                    val item = glossaryArr.optJSONObject(i) ?: continue
                    val term = item.optString("term", "").trim()
                    val trans = item.optString("translation", "").trim()
                    if (term.length >= 2 && trans.isNotEmpty()) {
                        glossaryList.add(GlossaryEntry(term, trans))
                    }
                }
            }

            return map to glossaryList
        }
    }
}
