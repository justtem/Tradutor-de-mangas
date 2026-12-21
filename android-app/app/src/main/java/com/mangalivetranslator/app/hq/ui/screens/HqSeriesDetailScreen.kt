package com.mangalivetranslator.app.hq.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqMetadataMatchStatus
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.hq.ui.components.ComicCornerBox
import com.mangalivetranslator.app.hq.ui.components.ComicProgressBar
import com.mangalivetranslator.app.hq.ui.components.ComicSectionTag
import com.mangalivetranslator.app.hq.ui.components.HalftoneOverlay
import com.mangalivetranslator.app.hq.ui.components.HqCoverImage
import com.mangalivetranslator.app.hq.ui.components.HqSeriesPoster
import com.mangalivetranslator.app.hq.ui.components.HqSeriesTitleOrLogo
import com.mangalivetranslator.app.hq.ui.components.formatCornerBox
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.HqBorderStrong
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqGreenBright
import com.mangalivetranslator.app.ui.theme.HqGreenPrimary
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import com.mangalivetranslator.app.ui.theme.HqTextPrimary
import java.util.Locale

private val InkWhite = Color(0xFFF4F7F5)

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HqSeriesDetailScreen(
    series: HqSeriesSummary,
    issues: List<HqComicIssue>,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenIssue: (HqComicIssue, List<HqComicIssue>) -> Unit,
    onToggleCompleted: (HqComicIssue) -> Unit,
) {
    var ascending by remember { mutableStateOf(true) }
    val displayed = remember(issues, ascending) {
        if (ascending) issues else issues.reversed()
    }
    val issueRows = remember(displayed) { displayed.chunked(2) }

    val primaryAction = remember(issues) {
        val inProgress = issues
            .filter { !it.completed && it.progressUpdatedAtMs != null }
            .maxByOrNull { it.progressUpdatedAtMs ?: 0L }
        when {
            inProgress != null -> inProgress to "Continuar leitura"
            issues.any { !it.completed } -> {
                val firstUnread = issues.first { !it.completed }
                firstUnread to if (series.completedCount > 0) "Próxima edição" else "Começar a ler"
            }
            issues.isNotEmpty() -> issues.first() to "Reler do início"
            else -> null
        }
    }

    val canonicalTitle = series.metadata?.canonicalTitle ?: series.title
    val (_, runTag) = remember(series) { formatCornerBox(series) }
    val showFolderAlias = series.metadata?.matchStatus == HqMetadataMatchStatus.MATCHED &&
        !series.metadata.canonicalTitle.equals(series.title, ignoreCase = true)

    Scaffold(
        containerColor = AmoledBlack,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HqSurfaceDark,
                    titleContentColor = HqTextPrimary,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Voltar",
                            tint = HqTextPrimary,
                        )
                    }
                },
                title = {
                    Column {
                        Text(
                            text = canonicalTitle,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${series.completedCount} de ${series.issueCount} lidas" +
                                (if (runTag != null) " · $runTag" else ""),
                            fontSize = 11.sp,
                            color = HqTextMuted,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                },
                actions = {
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configurações HQ",
                            tint = HqTextPrimary,
                        )
                    }
                },
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            HalftoneOverlay(
                dotColor = HqGreenBright.copy(alpha = 0.08f),
                stepDp = 16.dp,
                modifier = Modifier.fillMaxSize(),
            )

            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(14.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                // Hero Splash Spread estilo página de HQ
                item {
                    Box(modifier = Modifier.padding(end = 5.dp, bottom = 5.dp)) {
                        Box(
                            modifier = Modifier
                                .matchParentSize()
                                .offset(x = 5.dp, y = 5.dp)
                                .background(HqGreenPrimary),
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(Color(0xFF0A140E))
                                .border(2.5.dp, InkWhite, RectangleShape),
                        ) {
                            HalftoneOverlay(
                                dotColor = HqGreenBright.copy(alpha = 0.14f),
                                stepDp = 10.dp,
                                modifier = Modifier.matchParentSize(),
                            )

                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                                    verticalAlignment = Alignment.Top,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .width(112.dp)
                                            .aspectRatio(2f / 3f)
                                            .border(2.5.dp, InkWhite, RectangleShape),
                                    ) {
                                        HqSeriesPoster(
                                            series = series,
                                            repository = repository,
                                            cacheManager = cacheManager,
                                            modifier = Modifier.fillMaxSize(),
                                        )
                                        ComicCornerBox(
                                            series = series,
                                            modifier = Modifier
                                                .align(Alignment.TopStart)
                                                .padding(4.dp),
                                        )
                                    }

                                    Column(
                                        modifier = Modifier.weight(1f),
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        HqSeriesTitleOrLogo(series = series, isHero = true)

                                        if (showFolderAlias) {
                                            Text(
                                                text = "Pasta: ${series.title}",
                                                color = HqTextMuted,
                                                fontSize = 11.sp,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        }

                                        FlowRow(
                                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                                            verticalArrangement = Arrangement.spacedBy(6.dp),
                                        ) {
                                            series.metadata?.publisher?.let {
                                                HeroStatChip(it, highlight = true)
                                            }
                                            series.metadata?.volume?.let {
                                                HeroStatChip("Vol. $it")
                                            }
                                            (series.metadata?.yearBegan ?: series.detectedYear)?.let {
                                                HeroStatChip(it.toString())
                                            }
                                            HeroStatChip("${series.completedCount}/${series.issueCount} lidas")
                                        }

                                        if (primaryAction != null) {
                                            val (targetIssue, label) = primaryAction
                                            Button(
                                                onClick = { onOpenIssue(targetIssue, issues) },
                                                colors = ButtonDefaults.buttonColors(
                                                    containerColor = HqGreenPrimary,
                                                    contentColor = InkWhite,
                                                ),
                                                shape = RectangleShape,
                                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                                            ) {
                                                Icon(
                                                    Icons.Default.PlayArrow,
                                                    contentDescription = null,
                                                    modifier = Modifier.size(18.dp),
                                                )
                                                Spacer(Modifier.width(4.dp))
                                                Text(label, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                                            }
                                        }
                                    }
                                }

                                series.metadata?.description?.let { desc ->
                                    Text(
                                        text = desc,
                                        color = Color(0xFFCFDDD4),
                                        fontSize = 12.sp,
                                        lineHeight = 17.sp,
                                        maxLines = 4,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                // Cabeçalho de Edições
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ComicSectionTag("EDIÇÕES (${issues.size})")
                        OutlinedButton(
                            onClick = { ascending = !ascending },
                            shape = RectangleShape,
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.SwapVert,
                                contentDescription = null,
                                tint = HqTextPrimary,
                                modifier = Modifier.size(15.dp),
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (ascending) "#001 primeiro ↑" else "Mais recentes ↓",
                                color = HqTextPrimary,
                                fontSize = 12.sp,
                            )
                        }
                    }
                }

                // Grade de Capas das Edições em estilo quadrinho (sem botão de lista compacta)
                items(issueRows) { rowPair ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        for (issue in rowPair) {
                            HqIssuePanelCard(
                                issue = issue,
                                repository = repository,
                                cacheManager = cacheManager,
                                onOpen = { onOpenIssue(issue, issues) },
                                onToggleCompleted = { onToggleCompleted(issue) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (rowPair.size == 1) {
                            Spacer(modifier = Modifier.weight(1f))
                        }
                    }
                }

                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun HeroStatChip(label: String, highlight: Boolean = false) {
    Box(
        modifier = Modifier
            .background(if (highlight) HqGreenPrimary.copy(alpha = 0.45f) else Color(0xFF0E1712))
            .border(1.dp, if (highlight) HqGreenAccent else HqBorderStrong, RectangleShape)
            .padding(horizontal = 7.dp, vertical = 2.dp),
    ) {
        Text(
            text = label,
            color = if (highlight) InkWhite else HqTextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
private fun HqIssuePanelCard(
    issue: HqComicIssue,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onOpen: () -> Unit,
    onToggleCompleted: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val numBadge = issue.issueNumber?.let { n ->
        if (n == n.toInt().toDouble()) "#%03d".format(Locale.US, n.toInt()) else "#$n"
    } ?: "HQ"

    val sizeLabel = if (issue.fileSize < 1024L * 1024L) {
        "${(issue.fileSize / 1024L).coerceAtLeast(1L)} KB"
    } else {
        "%.1f MB".format(Locale.US, issue.fileSize.toDouble() / (1024.0 * 1024.0))
    }

    val progressFraction = when {
        issue.completed -> 1f
        issue.pageCount > 0 -> ((issue.lastPageIndex + 1).toFloat() / issue.pageCount.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }

    val statusLabel = when {
        issue.completed -> "Lida"
        issue.lastPageIndex > 0 && issue.pageCount > 0 -> "Pág. ${issue.lastPageIndex + 1}/${issue.pageCount}"
        issue.lastPageIndex > 0 -> "Pág. ${issue.lastPageIndex + 1}"
        issue.pageCount > 0 -> "${issue.pageCount} págs"
        else -> sizeLabel
    }

    Box(modifier = modifier.padding(end = 3.dp, bottom = 3.dp)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 3.dp, y = 3.dp)
                .background(if (issue.completed) HqGreenPrimary else Color.Black),
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF090E0B))
                .border(
                    2.dp,
                    if (issue.completed) HqGreenAccent else InkWhite,
                    RectangleShape,
                )
                .clickable(onClick = onOpen),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(2f / 3f),
            ) {
                HqCoverImage(
                    comicId = issue.id,
                    format = issue.format,
                    contentDescription = issue.displayTitle,
                    repository = repository,
                    cacheManager = cacheManager,
                    modifier = Modifier.fillMaxSize(),
                )

                // Etiqueta #001
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(if (issue.completed) HqGreenPrimary else Color.Black)
                        .border(1.5.dp, InkWhite, RectangleShape)
                        .padding(horizontal = 6.dp, vertical = 2.dp),
                ) {
                    Text(
                        text = numBadge,
                        color = if (issue.completed) InkWhite else HqGreenBright,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Black,
                    )
                }

                // Check de lida
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(6.dp)
                        .size(28.dp)
                        .background(Color.Black.copy(alpha = 0.82f))
                        .border(1.dp, InkWhite.copy(alpha = 0.55f), RectangleShape)
                        .clickable(onClick = onToggleCompleted),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (issue.completed) {
                            Icons.Default.CheckCircle
                        } else {
                            Icons.Default.RadioButtonUnchecked
                        },
                        contentDescription = if (issue.completed) "Desmarcar como lida" else "Marcar como lida",
                        tint = if (issue.completed) HqGreenBright else InkWhite,
                        modifier = Modifier.size(16.dp),
                    )
                }

                // Formato CBR/CBZ/PDF
                Box(
                    modifier = Modifier
                        .align(Alignment.BottomStart)
                        .padding(6.dp)
                        .background(Color.Black.copy(alpha = 0.85f))
                        .border(1.dp, HqBorderStrong, RectangleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                ) {
                    Text(
                        text = issue.format.badgeLabel,
                        color = HqTextMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    text = issue.displayTitle,
                    color = HqTextPrimary,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 14.sp,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(text = statusLabel, color = HqTextMuted, fontSize = 10.sp)
                    Text(text = sizeLabel, color = HqTextMuted, fontSize = 10.sp)
                }
                ComicProgressBar(fraction = progressFraction)
            }
        }
    }
}
