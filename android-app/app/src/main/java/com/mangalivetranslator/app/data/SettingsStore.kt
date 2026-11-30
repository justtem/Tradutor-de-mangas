package com.mangalivetranslator.app.data

import android.content.Context
import com.mangalivetranslator.app.model.AppSettings
import com.mangalivetranslator.app.model.OcrLanguageMode
import com.mangalivetranslator.app.model.ProviderSlotConfig
import com.mangalivetranslator.app.model.ProviderType
import com.mangalivetranslator.app.model.ReadingMode
import com.mangalivetranslator.app.security.SecureKeyStore

/**
 * Salva cada provedor (Gemini, Groq, OpenRouter, Custom) com sua PRÓPRIA API Key
 * criptografada separadamente via AndroidKeyStore.
 */
class SettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureKeys = SecureKeyStore(context)

    fun load(): AppSettings {
        val primaryType = ProviderType.fromId(
            prefs.getString("primary_provider_type", prefs.getString("primary_type", ProviderType.GEMINI.id)),
        )

        // Migra suavemente a chave antiga (se existir) para o slot do provedor correspondente.
        val legacyPrimaryKey = secureKeys.readSecret(LEGACY_KEY_PRIMARY)
        val legacyFallbackKey = secureKeys.readSecret(LEGACY_KEY_FALLBACK)
        val legacyFallbackType = ProviderType.fromId(prefs.getString("fallback_type", ProviderType.GROQ.id))

        val providers = ProviderType.entries.associateWith { type ->
            val keyName = secretKeyName(type)
            var savedKey = secureKeys.readSecret(keyName)
            if (savedKey.isEmpty() && type == primaryType && legacyPrimaryKey.isNotEmpty()) {
                savedKey = legacyPrimaryKey
                secureKeys.saveSecret(keyName, savedKey)
                secureKeys.saveSecret(LEGACY_KEY_PRIMARY, "")
            } else if (savedKey.isEmpty() && type == legacyFallbackType && legacyFallbackKey.isNotEmpty()) {
                savedKey = legacyFallbackKey
                secureKeys.saveSecret(keyName, savedKey)
                secureKeys.saveSecret(LEGACY_KEY_FALLBACK, "")
            }

            val defaultEnabled = type != ProviderType.CUSTOM_OPENAI
            val enabled = prefs.getBoolean("prov_${type.id}_enabled", defaultEnabled)
            val model = prefs.getString("prov_${type.id}_model", type.defaultModel)
                ?.takeIf { it.isNotBlank() }
                ?: type.defaultModel
            val customUrl = prefs.getString("prov_${type.id}_url", "") ?: ""

            ProviderSlotConfig(
                enabled = enabled,
                type = type,
                apiKey = savedKey,
                model = model,
                customBaseUrl = customUrl,
            )
        }

        val langsRaw = prefs.getString("lang_filter", "en,ja") ?: "en,ja"
        val langs = langsRaw.split(",").map { it.trim() }.filter { it == "en" || it == "ja" }
            .ifEmpty { listOf("en", "ja") }

        return AppSettings(
            primaryProviderType = primaryType,
            providers = providers,
            ocrLanguageMode = OcrLanguageMode.fromId(prefs.getString("ocr_lang", OcrLanguageMode.AUTO.id)),
            batchSizePages = prefs.getInt("batch_size_pages", 10).coerceIn(1, 25),
            useGlossary = prefs.getBoolean("use_glossary", true),
            prefetchNextChapter = prefs.getBoolean("prefetch_next_chapter", true),
            dataSaver = prefs.getBoolean("data_saver", false),
            readingMode = ReadingMode.fromId(prefs.getString("reading_mode", ReadingMode.VERTICAL_STRIP.id)),
            lockPortrait = prefs.getBoolean("lock_portrait", true),
            dimLevel = prefs.getFloat("dim_level", 0f).coerceIn(0f, 0.7f),
            defaultLanguagesFilter = langs,
        )
    }

    fun save(settings: AppSettings) {
        val editor = prefs.edit()
            .putString("primary_provider_type", settings.primaryProviderType.id)
            .putString("ocr_lang", settings.ocrLanguageMode.id)
            .putInt("batch_size_pages", settings.batchSizePages.coerceIn(1, 25))
            .putBoolean("use_glossary", settings.useGlossary)
            .putBoolean("prefetch_next_chapter", settings.prefetchNextChapter)
            .putBoolean("data_saver", settings.dataSaver)
            .putString("reading_mode", settings.readingMode.id)
            .putBoolean("lock_portrait", settings.lockPortrait)
            .putFloat("dim_level", settings.dimLevel.coerceIn(0f, 0.7f))
            .putString("lang_filter", settings.defaultLanguagesFilter.joinToString(","))

        for (type in ProviderType.entries) {
            val slot = settings.slotFor(type)
            secureKeys.saveSecret(secretKeyName(type), slot.apiKey)
            editor.putBoolean("prov_${type.id}_enabled", slot.enabled)
            editor.putString("prov_${type.id}_model", slot.model.trim())
            editor.putString("prov_${type.id}_url", slot.customBaseUrl.trim())
        }

        editor.apply()
    }

    private fun secretKeyName(type: ProviderType): String = "api_key_${type.id}"

    companion object {
        private const val PREFS_NAME = "mlt_app_settings_v1"
        private const val LEGACY_KEY_PRIMARY = "primary_api_key"
        private const val LEGACY_KEY_FALLBACK = "fallback_api_key"
    }
}
