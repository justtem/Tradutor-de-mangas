package com.mangalivetranslator.app

import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.mangalivetranslator.app.data.LocalDatabase
import com.mangalivetranslator.app.data.MangaDexClient
import com.mangalivetranslator.app.data.SettingsStore
import com.mangalivetranslator.app.model.CacheStorageStats
import com.mangalivetranslator.app.model.MangaChapter
import com.mangalivetranslator.app.model.MangaSummary
import com.mangalivetranslator.app.ocr.LocalMangaOcr
import com.mangalivetranslator.app.translation.BatchTranslator
import com.mangalivetranslator.app.translation.ChapterPipeline
import com.mangalivetranslator.app.ui.screens.LibrarySearchScreen
import com.mangalivetranslator.app.ui.screens.MangaDetailScreen
import com.mangalivetranslator.app.ui.screens.ReaderScreen
import com.mangalivetranslator.app.ui.screens.SettingsScreen
import com.mangalivetranslator.app.ui.theme.MangaLiveTheme
import java.io.File

private sealed interface AppRoute {
    data object Library : AppRoute
    data class MangaDetail(val manga: MangaSummary) : AppRoute
    data class Reader(
        val manga: MangaSummary,
        val chapter: MangaChapter,
        val allChapters: List<MangaChapter>,
        val initialPageIndex: Int = 0,
    ) : AppRoute
    data class Settings(val returnTo: AppRoute) : AppRoute
}

class MainActivity : ComponentActivity() {
    private lateinit var localDb: LocalDatabase
    private lateinit var settingsStore: SettingsStore
    private lateinit var mangaDexClient: MangaDexClient
    private lateinit var localOcr: LocalMangaOcr
    private lateinit var batchTranslator: BatchTranslator
    private lateinit var pipeline: ChapterPipeline

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        localDb = LocalDatabase(applicationContext)
        settingsStore = SettingsStore(applicationContext)
        mangaDexClient = MangaDexClient(
            pageCacheDir = File(cacheDir, "mangadex_pages"),
            extraImageCacheDir = File(cacheDir, "image_cache"),
        )
        localOcr = LocalMangaOcr()
        batchTranslator = BatchTranslator()
        pipeline = ChapterPipeline(mangaDexClient, localDb, localOcr, batchTranslator)

        setContent {
            MangaLiveTheme {
                var settings by remember { mutableStateOf(settingsStore.load()) }
                var route by remember { mutableStateOf<AppRoute>(AppRoute.Library) }
                var history by remember { mutableStateOf(localDb.getRecentHistory()) }

                // Aplica trava de rotação em retrato no leitor quando ativada (ideal para ler deitado).
                LaunchedEffect(route, settings.lockPortrait) {
                    requestedOrientation = if (route is AppRoute.Reader && settings.lockPortrait) {
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    } else {
                        ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                    }
                }

                // Atualiza histórico sempre que volta para a tela inicial.
                LaunchedEffect(route) {
                    if (route is AppRoute.Library) {
                        history = localDb.getRecentHistory()
                    }
                }

                BackHandler(enabled = route !is AppRoute.Library) {
                    route = when (val current = route) {
                        is AppRoute.Library -> AppRoute.Library
                        is AppRoute.MangaDetail -> AppRoute.Library
                        is AppRoute.Reader -> AppRoute.MangaDetail(current.manga)
                        is AppRoute.Settings -> current.returnTo
                    }
                }

                when (val current = route) {
                    is AppRoute.Library -> {
                        LibrarySearchScreen(
                            mangaDexClient = mangaDexClient,
                            settings = settings,
                            history = history,
                            onSelectManga = { manga ->
                                route = AppRoute.MangaDetail(manga)
                            },
                            onResumeHistory = { item ->
                                val summary = MangaSummary(
                                    id = item.mangaId,
                                    title = item.title,
                                    description = "",
                                    coverUrl = item.coverUrl,
                                    originalLanguage = "ja",
                                    availableLanguages = listOf("en", "ja"),
                                    status = "",
                                )
                                val resumedChapter = MangaChapter(
                                    id = item.lastChapterId,
                                    mangaId = item.mangaId,
                                    volume = null,
                                    chapter = null,
                                    title = item.lastChapterLabel,
                                    language = "en",
                                    pages = item.totalPages,
                                    scanlationGroup = null,
                                    publishedAt = null,
                                )
                                route = AppRoute.Reader(
                                    manga = summary,
                                    chapter = resumedChapter,
                                    allChapters = listOf(resumedChapter),
                                    initialPageIndex = item.lastPageIndex,
                                )
                            },
                            onOpenSettings = {
                                route = AppRoute.Settings(returnTo = AppRoute.Library)
                            },
                        )
                    }

                    is AppRoute.MangaDetail -> {
                        MangaDetailScreen(
                            manga = current.manga,
                            mangaDexClient = mangaDexClient,
                            localDb = localDb,
                            onBack = { route = AppRoute.Library },
                            onOpenChapter = { chapter, chapters ->
                                route = AppRoute.Reader(
                                    manga = current.manga,
                                    chapter = chapter,
                                    allChapters = chapters,
                                    initialPageIndex = 0,
                                )
                            },
                        )
                    }

                    is AppRoute.Reader -> {
                        ReaderScreen(
                            manga = current.manga,
                            chapter = current.chapter,
                            allChapters = current.allChapters,
                            initialPageIndex = current.initialPageIndex,
                            settings = settings,
                            mangaDexClient = mangaDexClient,
                            localDb = localDb,
                            pipeline = pipeline,
                            onUpdateSettings = { updated ->
                                settings = updated
                                settingsStore.save(updated)
                            },
                            onSelectChapter = { nextChapter, updatedList ->
                                route = current.copy(
                                    chapter = nextChapter,
                                    allChapters = updatedList,
                                    initialPageIndex = 0,
                                )
                            },
                            onOpenSettings = {
                                route = AppRoute.Settings(returnTo = current)
                            },
                            onBack = {
                                route = AppRoute.MangaDetail(current.manga)
                            },
                        )
                    }

                    is AppRoute.Settings -> {
                        SettingsScreen(
                            initialSettings = settings,
                            initialStorageStats = readCacheStorageStats(),
                            batchTranslator = batchTranslator,
                            onSave = { updated ->
                                settings = updated
                                settingsStore.save(updated)
                                batchTranslator.resetCooldowns()
                            },
                            onClearImagesOnly = {
                                mangaDexClient.clearDiskImageCache()
                                readCacheStorageStats()
                            },
                            onClearAllCache = {
                                localDb.clearAllTranslations()
                                mangaDexClient.clearDiskImageCache()
                                readCacheStorageStats()
                            },
                            onBack = { route = current.returnTo },
                        )
                    }
                }
            }
        }
    }

    private fun readCacheStorageStats(): CacheStorageStats {
        val imgStats = mangaDexClient.getDiskImageCacheStats()
        return CacheStorageStats(
            imageCacheBytes = imgStats.totalBytes,
            imageCachedPages = imgStats.pageCount,
            translationDbBytes = localDb.getDatabaseSizeBytes(),
            translatedPages = localDb.countCachedPages(),
            translatedChapters = localDb.countCachedChapters(),
        )
    }

    override fun onDestroy() {
        super.onDestroy()
        if (::localOcr.isInitialized) localOcr.close()
        if (::localDb.isInitialized) localDb.close()
    }
}
