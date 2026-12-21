package com.mangalivetranslator.app.hq.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Brightness4
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.ScreenLockPortrait
import androidx.compose.material.icons.filled.ScreenRotation
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.archive.HqExtractedManifest
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqComicFormat
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqFitMode
import com.mangalivetranslator.app.hq.model.HqReaderSettings
import com.mangalivetranslator.app.hq.model.HqReadingDirection
import com.mangalivetranslator.app.hq.model.HqReadingMode
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.ErrorRed
import com.mangalivetranslator.app.ui.theme.HqBorderStrong
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqGreenBright
import com.mangalivetranslator.app.ui.theme.HqGreenPrimary
import com.mangalivetranslator.app.ui.theme.HqSurfaceBorder
import com.mangalivetranslator.app.ui.theme.HqSurfaceCard
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import com.mangalivetranslator.app.ui.theme.HqTextPrimary
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch
import java.io.File

private fun buildDoubleSpreads(totalPages: Int, coverAlone: Boolean): List<List<Int>> {
    if (totalPages <= 0) return emptyList()
    val spreads = mutableListOf<List<Int>>()
    var i = 0
    if (coverAlone) {
        spreads.add(listOf(0))
        i = 1
    }
    while (i < totalPages) {
        if (i + 1 < totalPages) {
            spreads.add(listOf(i, i + 1))
            i += 2
        } else {
            spreads.add(listOf(i))
            i += 1
        }
    }
    return spreads
}

@Composable
fun HqReaderScreen(
    issue: HqComicIssue,
    allIssues: List<HqComicIssue>,
    settings: HqReaderSettings,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onUpdateSettings: (HqReaderSettings) -> Unit,
    onSelectIssue: (HqComicIssue) -> Unit,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var manifest by remember(issue.id) { mutableStateOf<HqExtractedManifest?>(null) }
    var loading by remember(issue.id) { mutableStateOf(true) }
    var errorText by remember(issue.id) { mutableStateOf<String?>(null) }
    var currentPage by remember(issue.id) { mutableIntStateOf(issue.lastPageIndex.coerceAtLeast(0)) }

    var showChrome by remember { mutableStateOf(true) }
    var showDimmer by remember { mutableStateOf(false) }
    var showDrawer by remember { mutableStateOf(false) }

    var zoomScale by remember(issue.id) { mutableFloatStateOf(1f) }
    var panOffset by remember(issue.id) { mutableStateOf(Offset.Zero) }

    val listState = rememberLazyListState()

    val totalPages = manifest?.pageFiles?.size ?: 0
    val spreads = remember(totalPages, settings.doublePageCoverAlone) {
        buildDoubleSpreads(totalPages, settings.doublePageCoverAlone)
    }
    val currentSpreadIdx = remember(spreads, currentPage) {
        spreads.indexOfFirst { currentPage in it }.coerceAtLeast(0)
    }

    val currentIssueIdx = remember(allIssues, issue.id) {
        allIssues.indexOfFirst { it.id == issue.id }
    }
    val prevIssue = if (currentIssueIdx > 0) allIssues[currentIssueIdx - 1] else null
    val nextIssue = if (currentIssueIdx in 0 until allIssues.lastIndex) allIssues[currentIssueIdx + 1] else null

    // Extrai/prepara páginas da edição
    LaunchedEffect(issue.id) {
        loading = true
        errorText = null
        manifest = null
        zoomScale = 1f
        panOffset = Offset.Zero
        try {
            val prepared = cacheManager.prepareComicPages(issue, settings.cacheLimitMb)
            manifest = prepared
            val initial = if (prepared.pageFiles.isNotEmpty()) {
                issue.lastPageIndex.coerceIn(0, prepared.pageFiles.lastIndex)
            } else {
                0
            }
            currentPage = initial
            if (settings.readingMode == HqReadingMode.VERTICAL && initial > 0) {
                listState.scrollToItem(initial)
            }
        } catch (err: Exception) {
            errorText = err.message ?: "Não foi possível abrir esta HQ."
        } finally {
            loading = false
        }
    }

    // Sincroniza página atual na rolagem vertical
    LaunchedEffect(listState, settings.readingMode, totalPages) {
        if (settings.readingMode != HqReadingMode.VERTICAL || totalPages <= 0) return@LaunchedEffect
        snapshotFlow { listState.firstVisibleItemIndex }
            .distinctUntilChanged()
            .collect { idx ->
                currentPage = idx.coerceIn(0, totalPages - 1)
            }
    }

    // Pré-renderiza próximas 2 páginas em PDF
    LaunchedEffect(manifest, currentPage) {
        val m = manifest ?: return@LaunchedEffect
        if (m.format != HqComicFormat.PDF || totalPages <= 0) return@LaunchedEffect
        val neighbors = listOf(currentPage, currentPage + 1, currentPage + 2)
            .filter { it in 0 until totalPages }
        for (idx in neighbors) {
            runCatching { cacheManager.ensurePdfPageRendered(issue, idx) }
        }
    }

    // Auto-save com debounce
    LaunchedEffect(issue.id, currentPage, totalPages) {
        if (totalPages <= 0) return@LaunchedEffect
        delay(450L)
        repository.saveProgress(
            comicId = issue.id,
            seriesId = issue.seriesId,
            lastPageIndex = currentPage,
            totalPages = totalPages,
            completed = currentPage >= totalPages - 1,
        )
    }

    // Garante salvamento ao sair da tela ou trocar de edição
    DisposableEffect(issue.id) {
        onDispose {
            val total = manifest?.pageFiles?.size ?: 0
            if (total > 0) {
                repository.saveProgress(
                    comicId = issue.id,
                    seriesId = issue.seriesId,
                    lastPageIndex = currentPage,
                    totalPages = total,
                    completed = currentPage >= total - 1,
                )
            }
        }
    }

    fun jumpToPage(target: Int) {
        if (totalPages <= 0) return
        val clamped = target.coerceIn(0, totalPages - 1)
        currentPage = clamped
        zoomScale = 1f
        panOffset = Offset.Zero
        if (settings.readingMode == HqReadingMode.VERTICAL) {
            scope.launch { listState.scrollToItem(clamped) }
        }
    }

    fun stepForward() {
        if (totalPages <= 0) return
        if (settings.readingMode == HqReadingMode.DOUBLE) {
            val next = spreads.getOrNull(currentSpreadIdx + 1)
            if (next != null) jumpToPage(next.first()) else nextIssue?.let(onSelectIssue)
        } else {
            if (currentPage < totalPages - 1) jumpToPage(currentPage + 1) else nextIssue?.let(onSelectIssue)
        }
    }

    fun stepBackward() {
        if (totalPages <= 0) return
        if (settings.readingMode == HqReadingMode.DOUBLE) {
            val prev = spreads.getOrNull(currentSpreadIdx - 1)
            if (prev != null) jumpToPage(prev.first()) else prevIssue?.let(onSelectIssue)
        } else {
            if (currentPage > 0) jumpToPage(currentPage - 1) else prevIssue?.let(onSelectIssue)
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(AmoledBlack),
    ) {
        // Conteúdo principal do leitor
        when {
            loading -> {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircularProgressIndicator(color = HqGreenBright)
                    Text("Preparando páginas da HQ...", color = HqTextMuted, fontSize = 13.sp)
                }
            }

            errorText != null -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(24.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(errorText ?: "Erro", color = ErrorRed, fontSize = 14.sp)
                }
            }

            manifest != null && totalPages > 0 -> {
                val m = manifest!!
                if (settings.readingMode == HqReadingMode.VERTICAL) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (zoomScale * zoom).coerceIn(1f, 3f)
                                    zoomScale = nextScale
                                    panOffset = if (nextScale > 1.02f) {
                                        panOffset + pan
                                    } else {
                                        Offset.Zero
                                    }
                                }
                            }
                            .pointerInput(Unit) {
                                detectTapGestures(
                                    onTap = {
                                        showChrome = !showChrome
                                        showDimmer = false
                                    },
                                    onDoubleTap = {
                                        zoomScale = if (zoomScale > 1.1f) 1f else 2f
                                        panOffset = Offset.Zero
                                    },
                                )
                            }
                            .graphicsLayer(
                                scaleX = zoomScale,
                                scaleY = zoomScale,
                                translationX = panOffset.x,
                                translationY = panOffset.y,
                            ),
                    ) {
                        LazyColumn(
                            state = listState,
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(vertical = 4.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            itemsIndexed(m.pageFiles, key = { idx, _ -> "${m.comicId}_$idx" }) { idx, file ->
                                HqPageImageView(
                                    issue = issue,
                                    pageIndex = idx,
                                    pageFile = file,
                                    isPdf = m.format == HqComicFormat.PDF,
                                    fitMode = settings.fitMode,
                                    cacheManager = cacheManager,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                } else {
                    // Página única ou Página dupla com toque nas bordas + pinça + duplo toque
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            .pointerInput(settings.direction, settings.readingMode, currentPage, totalPages) {
                                detectTapGestures(
                                    onTap = { pos ->
                                        val relX = pos.x / size.width.coerceAtLeast(1)
                                        val isRtl = settings.direction == HqReadingDirection.RTL
                                        when {
                                            relX < 0.25f -> if (isRtl) stepForward() else stepBackward()
                                            relX > 0.75f -> if (isRtl) stepBackward() else stepForward()
                                            else -> {
                                                showChrome = !showChrome
                                                showDimmer = false
                                            }
                                        }
                                    },
                                    onDoubleTap = {
                                        zoomScale = if (zoomScale > 1.1f) 1f else 2f
                                        panOffset = Offset.Zero
                                    },
                                )
                            }
                            .pointerInput(Unit) {
                                detectTransformGestures { _, pan, zoom, _ ->
                                    val nextScale = (zoomScale * zoom).coerceIn(1f, 3.5f)
                                    zoomScale = nextScale
                                    panOffset = if (nextScale > 1.02f) {
                                        panOffset + pan
                                    } else {
                                        Offset.Zero
                                    }
                                }
                            },
                        contentAlignment = Alignment.Center,
                    ) {
                        val contentScale = when (settings.fitMode) {
                            HqFitMode.HEIGHT -> ContentScale.Fit
                            HqFitMode.WIDTH -> ContentScale.FillWidth
                            HqFitMode.ORIGINAL -> ContentScale.None
                        }

                        if (settings.readingMode == HqReadingMode.DOUBLE) {
                            val pair = spreads.getOrNull(currentSpreadIdx) ?: listOf(currentPage)
                            val ordered = if (settings.direction == HqReadingDirection.RTL && pair.size == 2) {
                                listOf(pair[1], pair[0])
                            } else {
                                pair
                            }

                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer(
                                        scaleX = zoomScale,
                                        scaleY = zoomScale,
                                        translationX = panOffset.x,
                                        translationY = panOffset.y,
                                    ),
                                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                for (idx in ordered) {
                                    HqPageImageView(
                                        issue = issue,
                                        pageIndex = idx,
                                        pageFile = m.pageFiles[idx],
                                        isPdf = m.format == HqComicFormat.PDF,
                                        fitMode = settings.fitMode,
                                        contentScaleOverride = contentScale,
                                        cacheManager = cacheManager,
                                        modifier = Modifier
                                            .weight(1f)
                                            .fillMaxHeight(),
                                    )
                                }
                            }
                        } else {
                            HqPageImageView(
                                issue = issue,
                                pageIndex = currentPage,
                                pageFile = m.pageFiles[currentPage.coerceIn(0, m.pageFiles.lastIndex)],
                                isPdf = m.format == HqComicFormat.PDF,
                                fitMode = settings.fitMode,
                                contentScaleOverride = contentScale,
                                cacheManager = cacheManager,
                                modifier = Modifier
                                    .fillMaxSize()
                                    .graphicsLayer(
                                        scaleX = zoomScale,
                                        scaleY = zoomScale,
                                        translationX = panOffset.x,
                                        translationY = panOffset.y,
                                    ),
                            )
                        }
                    }
                }
            }
        }

        // Camada de Dimmer Noturno (não intercepta toques)
        if (settings.dimLevel > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(AmoledBlack.copy(alpha = settings.dimLevel.coerceIn(0f, 0.75f))),
            )
        }

        // Contador discreto quando HUD está oculto
        if (!showChrome && totalPages > 0) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .navigationBarsPadding()
                    .padding(12.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(HqSurfaceDark.copy(alpha = 0.78f))
                    .border(1.dp, HqSurfaceBorder, RoundedCornerShape(999.dp))
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    text = "${currentPage + 1} / $totalPages",
                    color = HqTextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        // Barra superior (auto-ocultável)
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(HqSurfaceDark.copy(alpha = 0.94f))
                    .statusBarsPadding()
                    .border(1.dp, HqSurfaceBorder)
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Voltar",
                            tint = HqTextPrimary,
                        )
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = issue.seriesTitle,
                            color = HqGreenBright,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = issue.displayTitle,
                            color = HqTextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    IconButton(
                        onClick = {
                            onUpdateSettings(settings.copy(lockPortrait = !settings.lockPortrait))
                        },
                    ) {
                        Icon(
                            imageVector = if (settings.lockPortrait) Icons.Default.ScreenLockPortrait else Icons.Default.ScreenRotation,
                            contentDescription = "Travar retrato",
                            tint = if (settings.lockPortrait) HqGreenBright else HqTextMuted,
                        )
                    }
                    IconButton(onClick = { showDimmer = !showDimmer }) {
                        Icon(
                            imageVector = Icons.Default.Brightness4,
                            contentDescription = "Dimmer noturno",
                            tint = if (showDimmer || settings.dimLevel > 0f) HqGreenBright else HqTextPrimary,
                        )
                    }
                }

                // Controles rápidos de Modo, Enquadramento e Direção
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HqReadingMode.entries.forEach { mode ->
                        MiniReaderChip(
                            label = mode.label,
                            active = settings.readingMode == mode,
                            onClick = {
                                onUpdateSettings(settings.copy(readingMode = mode))
                            },
                        )
                    }
                    Spacer(Modifier.weight(1f))
                    MiniReaderChip(
                        label = settings.fitMode.label,
                        active = false,
                        onClick = {
                            val nextFit = when (settings.fitMode) {
                                HqFitMode.WIDTH -> HqFitMode.HEIGHT
                                HqFitMode.HEIGHT -> HqFitMode.ORIGINAL
                                HqFitMode.ORIGINAL -> HqFitMode.WIDTH
                            }
                            zoomScale = 1f
                            panOffset = Offset.Zero
                            onUpdateSettings(settings.copy(fitMode = nextFit))
                        },
                    )
                    MiniReaderChip(
                        label = settings.direction.shortLabel,
                        active = false,
                        onClick = {
                            val nextDir = if (settings.direction == HqReadingDirection.LTR) {
                                HqReadingDirection.RTL
                            } else {
                                HqReadingDirection.LTR
                            }
                            onUpdateSettings(settings.copy(direction = nextDir))
                        },
                    )
                }

                if (showDimmer) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text("Dimmer", color = HqTextMuted, fontSize = 12.sp)
                        Slider(
                            value = settings.dimLevel,
                            onValueChange = { onUpdateSettings(settings.copy(dimLevel = it)) },
                            valueRange = 0f..0.75f,
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = HqGreenBright,
                                activeTrackColor = HqGreenAccent,
                            ),
                        )
                        Text(
                            text = "${(settings.dimLevel * 100).toInt()}%",
                            color = HqGreenBright,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                }
            }
        }

        // Barra flutuante minimalista (‹ | ☰ | ›) + Scrubber de páginas
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .navigationBarsPadding()
                .padding(bottom = 14.dp, start = 16.dp, end = 16.dp),
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (totalPages > 1) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(999.dp))
                            .background(HqSurfaceCard.copy(alpha = 0.94f))
                            .border(1.dp, HqBorderStrong, RoundedCornerShape(999.dp))
                            .padding(horizontal = 14.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "${currentPage + 1}/$totalPages",
                            color = HqTextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Slider(
                            value = currentPage.toFloat(),
                            onValueChange = { jumpToPage(it.toInt()) },
                            valueRange = 0f..(totalPages - 1).coerceAtLeast(1).toFloat(),
                            modifier = Modifier.weight(1f),
                            colors = SliderDefaults.colors(
                                thumbColor = HqGreenBright,
                                activeTrackColor = HqGreenAccent,
                            ),
                        )
                    }
                }

                // Pílula minimalista ‹ | ☰ | ›
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(HqSurfaceCard.copy(alpha = 0.95f))
                        .border(1.dp, HqBorderStrong, RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(
                        onClick = { prevIssue?.let(onSelectIssue) },
                        enabled = prevIssue != null,
                        modifier = Modifier.size(38.dp).clip(CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronLeft,
                            contentDescription = "Edição anterior",
                            tint = if (prevIssue != null) HqTextPrimary else HqTextMuted.copy(alpha = 0.4f),
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(HqBorderStrong),
                    )
                    IconButton(
                        onClick = { showDrawer = true },
                        modifier = Modifier.size(38.dp).clip(CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Menu,
                            contentDescription = "Lista de edições",
                            tint = HqTextPrimary,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .width(1.dp)
                            .height(18.dp)
                            .background(HqBorderStrong),
                    )
                    IconButton(
                        onClick = { nextIssue?.let(onSelectIssue) },
                        enabled = nextIssue != null,
                        modifier = Modifier.size(38.dp).clip(CircleShape),
                    ) {
                        Icon(
                            imageVector = Icons.Default.ChevronRight,
                            contentDescription = "Próxima edição",
                            tint = if (nextIssue != null) HqTextPrimary else HqTextMuted.copy(alpha = 0.4f),
                        )
                    }
                }
            }
        }

        // Gaveta de edições
        if (showDrawer) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.72f))
                    .clickable { showDrawer = false },
                contentAlignment = Alignment.CenterEnd,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxHeight()
                        .fillMaxWidth(0.82f)
                        .background(HqSurfaceDark)
                        .border(1.dp, HqBorderStrong)
                        .statusBarsPadding()
                        .navigationBarsPadding()
                        .clickable(enabled = false) {},
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Edições (${allIssues.size})",
                            color = HqTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp,
                        )
                        IconButton(onClick = { showDrawer = false }) {
                            Icon(Icons.Default.Close, contentDescription = "Fechar", tint = HqTextPrimary)
                        }
                    }

                    LazyColumn(
                        contentPadding = PaddingValues(10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        itemsIndexed(allIssues, key = { _, item -> item.id }) { _, item ->
                            val isActive = item.id == issue.id
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (isActive) HqGreenPrimary else HqSurfaceCard)
                                    .border(
                                        1.dp,
                                        if (isActive) HqGreenBright else HqSurfaceBorder,
                                        RoundedCornerShape(8.dp),
                                    )
                                    .clickable {
                                        showDrawer = false
                                        if (!isActive) onSelectIssue(item)
                                    }
                                    .padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = item.displayTitle,
                                    color = HqTextPrimary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (item.completed) {
                                    Text(
                                        text = "Lida",
                                        color = HqGreenBright,
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.padding(start = 8.dp),
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun MiniReaderChip(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(7.dp))
            .background(if (active) HqGreenPrimary else HqSurfaceCard)
            .border(1.dp, if (active) HqGreenBright else HqSurfaceBorder, RoundedCornerShape(7.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 9.dp, vertical = 5.dp),
    ) {
        Text(
            text = label,
            color = if (active) HqTextPrimary else HqTextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun HqPageImageView(
    issue: HqComicIssue,
    pageIndex: Int,
    pageFile: File,
    isPdf: Boolean,
    fitMode: HqFitMode,
    cacheManager: HqArchiveCacheManager,
    modifier: Modifier = Modifier,
    contentScaleOverride: ContentScale? = null,
) {
    var resolvedFile by remember(issue.id, pageIndex, pageFile) {
        mutableStateOf<File?>(if (!isPdf || pageFile.exists()) pageFile else null)
    }

    LaunchedEffect(issue.id, pageIndex, isPdf) {
        if (isPdf && (resolvedFile == null || !resolvedFile!!.exists())) {
            resolvedFile = cacheManager.ensurePdfPageRendered(issue, pageIndex)
        }
    }

    if (resolvedFile == null) {
        Box(
            modifier = modifier.height(320.dp),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = HqGreenBright,
                modifier = Modifier.size(26.dp),
                strokeWidth = 2.dp,
            )
        }
    } else {
        val scale = contentScaleOverride ?: when (fitMode) {
            HqFitMode.WIDTH -> ContentScale.FillWidth
            HqFitMode.HEIGHT -> ContentScale.Fit
            HqFitMode.ORIGINAL -> ContentScale.None
        }
        AsyncImage(
            model = resolvedFile,
            contentDescription = "Página ${pageIndex + 1}",
            contentScale = scale,
            modifier = modifier,
        )
    }
}
