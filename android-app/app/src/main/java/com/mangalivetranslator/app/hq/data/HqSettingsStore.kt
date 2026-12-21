package com.mangalivetranslator.app.hq.data

import android.content.Context
import com.mangalivetranslator.app.hq.model.HqFitMode
import com.mangalivetranslator.app.hq.model.HqReaderSettings
import com.mangalivetranslator.app.hq.model.HqReadingDirection
import com.mangalivetranslator.app.hq.model.HqReadingMode
import com.mangalivetranslator.app.security.SecureKeyStore
import com.mangalivetranslator.app.ui.theme.AppSpace

class HqSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val secureKeys = SecureKeyStore(context.applicationContext)

    fun loadMetronApiKey(): String = secureKeys.readSecret(KEY_METRON_API_KEY)

    fun saveMetronApiKey(apiKey: String) {
        secureKeys.saveSecret(KEY_METRON_API_KEY, apiKey)
    }

    fun hasMetronApiKey(): Boolean = loadMetronApiKey().isNotBlank()

    fun loadAppSpace(): AppSpace =
        AppSpace.fromId(prefs.getString("last_app_space", AppSpace.MANGA.id))

    fun saveAppSpace(space: AppSpace) {
        prefs.edit().putString("last_app_space", space.id).apply()
    }

    fun load(): HqReaderSettings = HqReaderSettings(
        centralFolderUri = prefs.getString("central_folder_uri", "") ?: "",
        centralFolderLabel = prefs.getString("central_folder_label", "") ?: "",
        autoOrganizeCentral = prefs.getBoolean("auto_organize_central", true),
        readingMode = HqReadingMode.fromId(prefs.getString("reading_mode", HqReadingMode.VERTICAL.id)),
        fitMode = HqFitMode.fromId(prefs.getString("fit_mode", HqFitMode.WIDTH.id)),
        direction = HqReadingDirection.fromId(prefs.getString("direction", HqReadingDirection.LTR.id)),
        dimLevel = prefs.getFloat("dim_level", 0f).coerceIn(0f, 0.75f),
        doublePageCoverAlone = prefs.getBoolean("double_cover_alone", true),
        lockPortrait = prefs.getBoolean("lock_portrait", true),
        cacheLimitMb = prefs.getInt("cache_limit_mb", 512).coerceIn(128, 2048),
    )

    fun save(settings: HqReaderSettings) {
        prefs.edit()
            .putString("central_folder_uri", settings.centralFolderUri)
            .putString("central_folder_label", settings.centralFolderLabel)
            .putBoolean("auto_organize_central", settings.autoOrganizeCentral)
            .putString("reading_mode", settings.readingMode.id)
            .putString("fit_mode", settings.fitMode.id)
            .putString("direction", settings.direction.id)
            .putFloat("dim_level", settings.dimLevel.coerceIn(0f, 0.75f))
            .putBoolean("double_cover_alone", settings.doublePageCoverAlone)
            .putBoolean("lock_portrait", settings.lockPortrait)
            .putInt("cache_limit_mb", settings.cacheLimitMb.coerceIn(128, 2048))
            .apply()
    }

    companion object {
        private const val PREFS_NAME = "hq_reader_prefs"
        private const val KEY_METRON_API_KEY = "hq_metron_api_key"
    }
}
