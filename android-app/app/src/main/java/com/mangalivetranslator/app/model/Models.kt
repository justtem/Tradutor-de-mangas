package com.mangalivetranslator.app.model

data class MangaSummary(
    val id: String,
    val title: String,
    val description: String,
    val coverUrl: String?,
    val originalLanguage: String,
    val availableLanguages: List<String>,
    val status: String,
)

data class MangaChapter(
    val id: String,
    val mangaId: String,
    val volume: String?,
    val chapter: String?,
    val title: String?,
    val language: String,
    val pages: Int,
    val scanlationGroup: String?,
    val publishedAt: String?,
) {
    val displayLabel: String
        get() {
            val chPart = if (!chapter.isNullOrBlank()) "Cap. $chapter" else "One-shot"
            val titlePart = if (!title.isNullOrBlank()) " — $title" else ""
            return "$chPart$titlePart"
        }
}

data class ChapterPagesManifest(
    val chapterId: String,
    val baseUrl: String,
    val hash: String,
    val qualityPath: String,
    val files: List<String>,
) {
    fun pageUrl(index: Int): String? {
        val file = files.getOrNull(index) ?: return null
        return "$baseUrl/$qualityPath/$hash/$file"
    }
}

data class NormalizedBox2D(
    val ymin: Int,
    val xmin: Int,
    val ymax: Int,
    val xmax: Int,
) {
    fun isValid(): Boolean =
        ymin in 0..1000 &&
            xmin in 0..1000 &&
            ymax in 0..1000 &&
            xmax in 0..1000 &&
            ymin < ymax &&
            xmin < xmax
}

data class OcrBubble(
    val id: Int,
    val box: NormalizedBox2D,
    val rawText: String,
    val bgColorHex: String,
    val textColorHex: String,
)

data class TranslatedBubble(
    val box: NormalizedBox2D,
    val originalText: String,
    val translatedText: String,
    val bgColorHex: String,
    val textColorHex: String,
)

data class PageTranslation(
    val chapterId: String,
    val pageIndex: Int,
    val bubbles: List<TranslatedBubble>,
    val providerUsed: String,
)

data class GlossaryEntry(
    val term: String,
    val translation: String,
)

data class ReadingHistoryItem(
    val mangaId: String,
    val title: String,
    val coverUrl: String?,
    val lastChapterId: String,
    val lastChapterLabel: String,
    val lastPageIndex: Int,
    val totalPages: Int,
    val updatedAtMs: Long,
)

data class CacheStorageStats(
    val imageCacheBytes: Long,
    val imageCachedPages: Int,
    val translationDbBytes: Long,
    val translatedPages: Int,
    val translatedChapters: Int,
) {
    val totalBytes: Long get() = imageCacheBytes + translationDbBytes

    companion object {
        fun formatBytes(bytes: Long): String {
            val safe = bytes.coerceAtLeast(0L)
            return when {
                safe < 1024L -> "$safe B"
                safe < 1024L * 1024L -> String.format("%.1f KB", safe / 1024.0)
                safe < 1024L * 1024L * 1024L -> String.format("%.1f MB", safe / (1024.0 * 1024.0))
                else -> String.format("%.2f GB", safe / (1024.0 * 1024.0 * 1024.0))
            }
        }
    }
}

enum class ProviderType(
    val id: String,
    val displayName: String,
    val shortName: String,
    val defaultBaseUrl: String,
    val defaultModel: String,
    val suggestedModels: List<String>,
) {
    GEMINI(
        id = "gemini",
        displayName = "Google Gemini",
        shortName = "Gemini",
        defaultBaseUrl = "https://generativelanguage.googleapis.com/v1beta/models",
        defaultModel = "gemini-3.5-flash-lite",
        suggestedModels = listOf(
            "gemini-3.5-flash-lite",
            "gemini-3.6-flash",
            "gemini-3.8-flash",
            "gemini-3.5-flash",
            "gemini-2.5-flash-lite",
        ),
    ),
    GROQ(
        id = "groq",
        displayName = "Groq (Texto rápido)",
        shortName = "Groq",
        defaultBaseUrl = "https://api.groq.com/openai/v1/chat/completions",
        defaultModel = "openai/gpt-oss-120b",
        suggestedModels = listOf(
            "openai/gpt-oss-120b",
            "qwen/qwen3.8-27b",
            "openai/gpt-oss-20b",
        ),
    ),
    OPENROUTER(
        id = "openrouter",
        displayName = "OpenRouter",
        shortName = "OpenRouter",
        defaultBaseUrl = "https://openrouter.ai/api/v1/chat/completions",
        defaultModel = "openrouter/free",
        suggestedModels = listOf(
            "openrouter/free",
            "qwen/qwen-2.5-72b-instruct:free",
            "meta-llama/llama-3.3-70b-instruct:free",
        ),
    ),
    CUSTOM_OPENAI(
        id = "custom_openai",
        displayName = "Outro (OpenAI HTTPS)",
        shortName = "Outro",
        defaultBaseUrl = "",
        defaultModel = "",
        suggestedModels = emptyList(),
    );

    companion object {
        fun fromId(id: String?): ProviderType =
            entries.firstOrNull { it.id == id } ?: GEMINI
    }
}

enum class OcrLanguageMode(val id: String, val label: String) {
    AUTO("auto", "Automático (Inglês + Japonês)"),
    LATIN("en", "Inglês (MLKit Latin)"),
    JAPANESE("ja", "Japonês (MLKit Japanese)");

    companion object {
        fun fromId(id: String?): OcrLanguageMode =
            entries.firstOrNull { it.id == id } ?: AUTO
    }
}

enum class ReadingMode(val id: String, val label: String) {
    VERTICAL_STRIP("vertical", "Rolagem contínua"),
    SINGLE_PAGE("single", "Página única");

    companion object {
        fun fromId(id: String?): ReadingMode =
            entries.firstOrNull { it.id == id } ?: VERTICAL_STRIP
    }
}

data class ProviderSlotConfig(
    val enabled: Boolean,
    val type: ProviderType,
    val apiKey: String,
    val model: String,
    val customBaseUrl: String = "",
) {
    fun effectiveEndpoint(): String =
        if (type == ProviderType.CUSTOM_OPENAI) customBaseUrl.trim() else type.defaultBaseUrl

    fun effectiveModel(): String =
        model.trim().ifEmpty { type.defaultModel }
}

data class AppSettings(
    val primaryProviderType: ProviderType = ProviderType.GEMINI,
    val providers: Map<ProviderType, ProviderSlotConfig> = defaultProvidersMap(),
    val ocrLanguageMode: OcrLanguageMode = OcrLanguageMode.AUTO,
    val batchSizePages: Int = 10,
    val useGlossary: Boolean = true,
    val prefetchNextChapter: Boolean = true,
    val dataSaver: Boolean = false,
    val readingMode: ReadingMode = ReadingMode.VERTICAL_STRIP,
    val lockPortrait: Boolean = true,
    val dimLevel: Float = 0f,
    val defaultLanguagesFilter: List<String> = listOf("en", "ja"),
) {
    fun slotFor(type: ProviderType): ProviderSlotConfig =
        providers[type] ?: ProviderSlotConfig(
            enabled = true,
            type = type,
            apiKey = "",
            model = type.defaultModel,
        )

    fun withUpdatedSlot(slot: ProviderSlotConfig): AppSettings =
        copy(providers = providers + (slot.type to slot))

    fun configuredActiveSlotsInOrder(): List<ProviderSlotConfig> {
        val orderedTypes = listOf(primaryProviderType) +
            ProviderType.entries.filter { it != primaryProviderType }
        return orderedTypes.mapNotNull { type ->
            val slot = slotFor(type)
            if (slot.enabled && slot.apiKey.isNotBlank()) slot else null
        }
    }

    fun hasAnyConfiguredApiKey(): Boolean = configuredActiveSlotsInOrder().isNotEmpty()

    /** Assinatura leve (sem expor chaves) usada pelo leitor para detectar quando o usuário salvou/trocou provedores. */
    fun translationConfigSignature(): String =
        buildString {
            append(primaryProviderType.id)
            append('|')
            append(ocrLanguageMode.id)
            append('|')
            append(batchSizePages)
            for (slot in configuredActiveSlotsInOrder()) {
                append('|')
                append(slot.type.id)
                append(':')
                append(slot.effectiveModel())
                append(':')
                append(slot.apiKey.hashCode())
            }
        }

    companion object {
        fun defaultProvidersMap(): Map<ProviderType, ProviderSlotConfig> = mapOf(
            ProviderType.GEMINI to ProviderSlotConfig(
                enabled = true,
                type = ProviderType.GEMINI,
                apiKey = "",
                model = ProviderType.GEMINI.defaultModel,
            ),
            ProviderType.GROQ to ProviderSlotConfig(
                enabled = true,
                type = ProviderType.GROQ,
                apiKey = "",
                model = ProviderType.GROQ.defaultModel,
            ),
            ProviderType.OPENROUTER to ProviderSlotConfig(
                enabled = true,
                type = ProviderType.OPENROUTER,
                apiKey = "",
                model = ProviderType.OPENROUTER.defaultModel,
            ),
            ProviderType.CUSTOM_OPENAI to ProviderSlotConfig(
                enabled = false,
                type = ProviderType.CUSTOM_OPENAI,
                apiKey = "",
                model = "",
                customBaseUrl = "",
            ),
        )
    }
}
