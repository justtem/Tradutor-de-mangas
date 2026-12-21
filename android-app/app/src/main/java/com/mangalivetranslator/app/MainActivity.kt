package com.mangalivetranslator.app

import android.content.Intent
import android.content.pm.ActivityInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mangalivetranslator.app.data.LocalDatabase
import com.mangalivetranslator.app.data.MangaDexClient
import com.mangalivetranslator.app.data.SettingsStore
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.data.HqLocalDatabase
import com.mangalivetranslator.app.hq.data.HqSettingsStore
import com.mangalivetranslator.app.hq.metadata.HqMetadataService
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.hq.ui.screens.HqLibraryScreen
import com.mangalivetranslator.app.hq.ui.screens.HqReaderScreen
import com.mangalivetranslator.app.hq.ui.screens.HqSeriesDetailScreen
import com.mangalivetranslator.app.hq.ui.screens.HqSettingsScreen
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
import com.mangalivetranslator.app.ui.theme.AppSpace
import com.mangalivetranslator.app.ui.theme.MangaLiveTheme
import kotlinx.coroutines.launch
import java.io.File

private sealed interface AppRoute {
    // --- Universo Manga Live ---
    data object Library : AppRoute
    data class MangaDetail(val manga: MangaSummary) : AppRoute
    data class Reader(
        val manga: MangaSummary,
        val chapter: MangaChapter,
        val allChapters: List<MangaChapter>,
        val initialPageIndex: Int = 0,
    ) : AppRoute
    data class Settings(val returnTo: AppRoute) : AppRoute

    // --- Universo HQ Reader ---
    data object HqLibrary : AppRoute
    data class HqSeriesDetail(val seriesId: String) : AppRoute
    data class HqReader(
        val seriesId: String,
        val comicId: String,
        val returnToLibrary: Boolean = false,
    ) : AppRoute
    data class HqSettings(val returnTo: AppRoute) : AppRoute
}

private fun AppRoute.space(): AppSpace = when (this) {
    is AppRoute.Library,
    is AppRoute.MangaDetail,
    is AppRoute.Reader,
    is AppRoute.Settings,
    -> AppSpace.MANGA

    is AppRoute.HqLibrary,
    is AppRoute.HqSeriesDetail,
    is AppRoute.HqReader,
    is AppRoute.HqSettings,
    -> AppSpace.HQ
}

class MainActivity : ComponentActivity() {
    private lateinit var localDb: LocalDatabase
    private lateinit var settingsStore: SettingsStore
    private lateinit var mangaDexClient: MangaDexClient
    private lateinit var localOcr: LocalMangaOcr
    private lateinit var batchTranslator: BatchTranslator
    private lateinit var pipeline: ChapterPipeline

    private lateinit var hqDb: HqLocalDatabase
    private lateinit var hqSettingsStore: HqSettingsStore
    private lateinit var hqRepo: HqLibraryRepository
    private lateinit var hqCache: HqArchiveCacheManager
    private lateinit var hqMetadataService: HqMetadataService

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

        hqDb = HqLocalDatabase(applicationContext)
        hqSettingsStore = HqSettingsStore(applicationContext)
        hqRepo = HqLibraryRepository(applicationContext, hqDb, hqSettingsStore)
        hqCache = HqArchiveCacheManager(applicationContext, hqDb)
        hqMetadataService = HqMetadataService(applicationContext, hqDb, hqRepo, hqSettingsStore)

        val initialSpace = hqSettingsStore.loadAppSpace()

        setContent {
            val scope = rememberCoroutineScope()
            var settings by remember { mutableStateOf(settingsStore.load()) }
            var hqSettings by remember { mutableStateOf(hqSettingsStore.load()) }
            var route by remember {
                mutableStateOf<AppRoute>(
                    if (initialSpace == AppSpace.HQ) AppRoute.HqLibrary else AppRoute.Library,
                )
            }

            var history by remember { mutableStateOf(localDb.getRecentHistory()) }
            var hqSeries by remember { mutableStateOf(hqRepo.listSeries()) }
            var hqHistory by remember { mutableStateOf(hqRepo.listHistory()) }
            var hqScanning by remember { mutableStateOf(false) }
            var hqAutoSyncingMetron by remember { mutableStateOf(false) }
            var hqStatusMsg by remember { mutableStateOf<String?>(null) }

            fun refreshHqStateFromDb() {
                hqSeries = hqRepo.listSeries()
                hqHistory = hqRepo.listHistory()
            }

            fun runHqMetronAutoSync(forceRetryPending: Boolean = false) {
                if (hqAutoSyncingMetron || !hqMetadataService.hasApiKey()) return
                scope.launch {
                    hqAutoSyncingMetron = true
                    try {
                        hqMetadataService.syncAllUnsynced(
                            forceRetryPending = forceRetryPending,
                            onSeriesUpdated = {
                                scope.launch { refreshHqStateFromDb() }
                            },
                        )
                        refreshHqStateFromDb()
                    } finally {
                        hqAutoSyncingMetron = false
                    }
                }
            }

            fun runHqRescan(showMessage: Boolean = false) {
                if (hqSettings.centralFolderUri.isBlank() || hqScanning) return
                scope.launch {
                    hqScanning = true
                    try {
                        val res = hqRepo.rescanCentralFolder()
                        refreshHqStateFromDb()
                        if (showMessage) {
                            hqStatusMsg = "Pasta atualizada: ${res.seriesFound} séries · ${res.comicsFound} edições."
                        }
                        runHqMetronAutoSync(forceRetryPending = false)
                    } catch (_: Exception) {
                        if (showMessage) {
                            hqStatusMsg = "Não foi possível ler a Pasta Central. Tente selecioná-la novamente."
                        }
                    } finally {
                        hqScanning = false
                    }
                }
            }

            // Seletor nativo Android SAF para a Pasta Central de HQs (tenta R/W para auto-organização física)
            val pickCentralFolderLauncher = rememberLauncherForActivityResult(
                contract = ActivityResultContracts.OpenDocumentTree(),
            ) { uri ->
                if (uri != null) {
                    val rwFlags = Intent.FLAG_GRANT_READ_URI_PERMISSION or
                        Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                    runCatching {
                        contentResolver.takePersistableUriPermission(uri, rwFlags)
                    }.onFailure {
                        runCatching {
                            contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )
                        }
                    }
                    val label = hqRepo.resolveFolderDisplayName(uri)
                    val updated = hqSettings.copy(
                        centralFolderUri = uri.toString(),
                        centralFolderLabel = label,
                    )
                    hqSettings = updated
                    hqSettingsStore.save(updated)
                    hqStatusMsg = null
                    runHqRescan(showMessage = true)
                }
            }

            fun switchSpace(target: AppSpace) {
                hqSettingsStore.saveAppSpace(target)
                route = if (target == AppSpace.HQ) AppRoute.HqLibrary else AppRoute.Library
            }

            // Re-escaneia Pasta Central automaticamente ao voltar para o app (ex.: após baixar HQ no navegador)
            val lifecycleOwner = LocalLifecycleOwner.current
            DisposableEffect(lifecycleOwner, route, hqSettings.centralFolderUri) {
                val observer = LifecycleEventObserver { _, event ->
                    if (event == Lifecycle.Event.ON_RESUME && route is AppRoute.HqLibrary) {
                        runHqRescan(showMessage = false)
                    }
                }
                lifecycleOwner.lifecycle.addObserver(observer)
                onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
            }

            // Trava de rotação em retrato no leitor (Manga Live e HQ Reader)
            LaunchedEffect(route, settings.lockPortrait, hqSettings.lockPortrait) {
                requestedOrientation = when {
                    route is AppRoute.Reader && settings.lockPortrait ->
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    route is AppRoute.HqReader && hqSettings.lockPortrait ->
                        ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                    else -> ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
                }
            }

            // Atualiza dados ao voltar para as telas iniciais
            LaunchedEffect(route) {
                when (route) {
                    is AppRoute.Library -> history = localDb.getRecentHistory()
                    is AppRoute.HqLibrary -> {
                        refreshHqStateFromDb()
                        runHqRescan(showMessage = false)
                    }
                    else -> Unit
                }
            }

            val isHomeRoute = route is AppRoute.Library || route is AppRoute.HqLibrary
            BackHandler(enabled = !isHomeRoute) {
                route = when (val current = route) {
                    is AppRoute.Library -> AppRoute.Library
                    is AppRoute.MangaDetail -> AppRoute.Library
                    is AppRoute.Reader -> AppRoute.MangaDetail(current.manga)
                    is AppRoute.Settings -> current.returnTo
                    is AppRoute.HqLibrary -> AppRoute.HqLibrary
                    is AppRoute.HqSeriesDetail -> AppRoute.HqLibrary
                    is AppRoute.HqReader -> if (current.returnToLibrary) {
                        AppRoute.HqLibrary
                    } else {
                        AppRoute.HqSeriesDetail(current.seriesId)
                    }
                    is AppRoute.HqSettings -> current.returnTo
                }
            }

            MangaLiveTheme(space = route.space()) {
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
                            onSwitchSpace = ::switchSpace,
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

                    is AppRoute.HqLibrary -> {
                        HqLibraryScreen(
                            settings = hqSettings,
                            series = hqSeries,
                            history = hqHistory,
                            scanning = hqScanning,
                            autoSyncingMetron = hqAutoSyncingMetron,
                            statusMessage = hqStatusMsg,
                            repository = hqRepo,
                            cacheManager = hqCache,
                            onSwitchSpace = ::switchSpace,
                            onPickCentralFolder = { pickCentralFolderLauncher.launch(null) },
                            onSelectSeries = { s: HqSeriesSummary ->
                                route = AppRoute.HqSeriesDetail(s.id)
                            },
                            onResumeHistory = { item ->
                                route = AppRoute.HqReader(
                                    seriesId = item.seriesId,
                                    comicId = item.comicId,
                                    returnToLibrary = true,
                                )
                            },
                            onOpenSettings = {
                                route = AppRoute.HqSettings(returnTo = AppRoute.HqLibrary)
                            },
                        )
                    }

                    is AppRoute.HqSeriesDetail -> {
                        var seriesState by remember(current.seriesId) {
                            mutableStateOf(hqRepo.getSeries(current.seriesId))
                        }
                        var issuesState by remember(current.seriesId) {
                            mutableStateOf(hqRepo.listIssues(current.seriesId))
                        }
                        val seriesObj = seriesState
                        if (seriesObj == null) {
                            LaunchedEffect(Unit) { route = AppRoute.HqLibrary }
                        } else {
                            HqSeriesDetailScreen(
                                series = seriesObj,
                                issues = issuesState,
                                repository = hqRepo,
                                cacheManager = hqCache,
                                onBack = {
                                    refreshHqStateFromDb()
                                    route = AppRoute.HqLibrary
                                },
                                onOpenSettings = {
                                    route = AppRoute.HqSettings(returnTo = current)
                                },
                                onOpenIssue = { issue: HqComicIssue, _ ->
                                    route = AppRoute.HqReader(
                                        seriesId = issue.seriesId,
                                        comicId = issue.id,
                                        returnToLibrary = false,
                                    )
                                },
                                onToggleCompleted = { issue ->
                                    val nextDone = !issue.completed
                                    hqRepo.saveProgress(
                                        comicId = issue.id,
                                        seriesId = issue.seriesId,
                                        lastPageIndex = if (nextDone && issue.pageCount > 0) {
                                            issue.pageCount - 1
                                        } else {
                                            0
                                        },
                                        totalPages = issue.pageCount,
                                        completed = nextDone,
                                    )
                                    seriesState = hqRepo.getSeries(current.seriesId)
                                    issuesState = hqRepo.listIssues(current.seriesId)
                                    refreshHqStateFromDb()
                                },
                            )
                        }
                    }

                    is AppRoute.HqReader -> {
                        val issue = remember(current.comicId) { hqRepo.getComic(current.comicId) }
                        val allIssues = remember(current.seriesId) { hqRepo.listIssues(current.seriesId) }
                        if (issue == null) {
                            LaunchedEffect(Unit) { route = AppRoute.HqLibrary }
                        } else {
                            HqReaderScreen(
                                issue = issue,
                                allIssues = allIssues,
                                settings = hqSettings,
                                repository = hqRepo,
                                cacheManager = hqCache,
                                onUpdateSettings = { updated ->
                                    hqSettings = updated
                                    hqSettingsStore.save(updated)
                                },
                                onSelectIssue = { nextIssue ->
                                    route = current.copy(comicId = nextIssue.id)
                                },
                                onBack = {
                                    refreshHqStateFromDb()
                                    route = if (current.returnToLibrary) {
                                        AppRoute.HqLibrary
                                    } else {
                                        AppRoute.HqSeriesDetail(current.seriesId)
                                    }
                                },
                            )
                        }
                    }

                    is AppRoute.HqSettings -> {
                        HqSettingsScreen(
                            settings = hqSettings,
                            seriesList = hqSeries,
                            initialStats = hqCache.getCacheStats(),
                            initialMetronApiKey = remember { hqSettingsStore.loadMetronApiKey() },
                            metadataService = hqMetadataService,
                            onUpdateSettings = { updated ->
                                hqSettings = updated
                                hqSettingsStore.save(updated)
                            },
                            onSaveMetronApiKey = { key ->
                                hqSettingsStore.saveMetronApiKey(key)
                                if (key.isNotBlank()) {
                                    runHqMetronAutoSync(forceRetryPending = false)
                                }
                            },
                            onPickCentralFolder = { pickCentralFolderLauncher.launch(null) },
                            onRescan = { runHqRescan(showMessage = true) },
                            onReprocessMetron = { runHqMetronAutoSync(forceRetryPending = true) },
                            onRefreshSeries = { refreshHqStateFromDb() },
                            onClearPagesCache = {
                                hqCache.clearCache(includeCovers = false)
                                hqCache.getCacheStats()
                            },
                            onClearAllCache = {
                                hqCache.clearCache(includeCovers = true)
                                hqCache.getCacheStats()
                            },
                            onBack = {
                                refreshHqStateFromDb()
                                route = current.returnTo
                            },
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
        if (::hqDb.isInitialized) hqDb.close()
    }
}
