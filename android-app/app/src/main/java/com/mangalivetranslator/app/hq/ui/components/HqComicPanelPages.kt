package com.mangalivetranslator.app.hq.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqMetadataMatchStatus
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqGreenBright
import com.mangalivetranslator.app.ui.theme.HqGreenPrimary
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import com.mangalivetranslator.app.ui.theme.HqTextPrimary
import java.io.File
import java.util.Locale

private val InkWhite = Color(0xFFF4F7F5)
private val DcBlue = Color(0xFF60A5FA)
private val MarvelRed = Color(0xFFF87171)
private val ImageYellow = Color(0xFFFACC15)

fun publisherAccentColor(publisher: String?): Color {
    val pub = (publisher ?: "").lowercase(Locale.ROOT)
    return when {
        pub.contains("marvel") -> MarvelRed
        pub.contains("dc") -> DcBlue
        pub.contains("image") -> ImageYellow
        else -> HqGreenBright
    }
}

fun formatCornerBox(series: HqSeriesSummary): Pair<String, String?> {
    val pub = series.metadata?.publisher
        ?.replace(Regex("""\s+Comics$""", RegexOption.IGNORE_CASE), "")
        ?.uppercase(Locale.ROOT)
        ?: "LOCAL"

    val parts = mutableListOf<String>()
    series.metadata?.volume?.let { parts.add("VOL.$it") }
    val year = series.metadata?.yearBegan ?: series.detectedYear
    if (year != null) parts.add(year.toString())

    return pub to parts.takeIf { it.isNotEmpty() }?.joinToString(" · ")
}

@Composable
fun HqSeriesPoster(
    series: HqSeriesSummary,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    modifier: Modifier = Modifier,
) {
    val coverPath = series.metadata?.coverCachePath
    var posterFailed by remember(series.id, coverPath) { mutableStateOf(false) }
    val coverFile = remember(coverPath) {
        coverPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }

    if (coverFile != null && !posterFailed) {
        AsyncImage(
            model = coverFile,
            contentDescription = series.metadata?.canonicalTitle ?: series.title,
            contentScale = ContentScale.Crop,
            onError = { posterFailed = true },
            modifier = modifier,
        )
    } else {
        HqCoverImage(
            comicId = series.coverComicId,
            format = series.coverFormat,
            contentDescription = series.metadata?.canonicalTitle ?: series.title,
            repository = repository,
            cacheManager = cacheManager,
            modifier = modifier,
        )
    }
}

@Composable
fun HqSeriesTitleOrLogo(
    series: HqSeriesSummary,
    isHero: Boolean,
    modifier: Modifier = Modifier,
) {
    val logoPath = series.metadata?.logoCachePath
    var logoFailed by remember(series.id, logoPath) { mutableStateOf(false) }
    val logoFile = remember(logoPath) {
        logoPath?.let { File(it) }?.takeIf { it.exists() && it.length() > 0L }
    }
    val displayTitle = series.metadata?.canonicalTitle ?: series.title

    if (logoFile != null && !logoFailed) {
        AsyncImage(
            model = logoFile,
            contentDescription = displayTitle,
            contentScale = ContentScale.Fit,
            alignment = Alignment.BottomStart,
            onError = { logoFailed = true },
            modifier = modifier
                .widthIn(max = if (isHero) 240.dp else 185.dp)
                .heightIn(max = if (isHero) 72.dp else 46.dp),
        )
    } else {
        Text(
            text = displayTitle.uppercase(Locale.ROOT),
            style = TextStyle(
                color = Color.White,
                fontSize = if (isHero) 22.sp else 15.sp,
                fontWeight = FontWeight.Black,
                lineHeight = if (isHero) 24.sp else 17.sp,
                shadow = Shadow(
                    color = Color.Black,
                    offset = Offset(3f, 3f),
                    blurRadius = 6f,
                ),
            ),
            maxLines = if (isHero) 3 else 2,
            overflow = TextOverflow.Ellipsis,
            modifier = modifier,
        )
    }
}

@Composable
fun HalftoneOverlay(
    dotColor: Color = HqGreenBright.copy(alpha = 0.14f),
    stepDp: Dp = 10.dp,
    radiusDp: Dp = 1.1.dp,
    modifier: Modifier = Modifier,
) {
    Canvas(modifier = modifier) {
        val step = stepDp.toPx().coerceAtLeast(6f)
        val radius = radiusDp.toPx()
        var y = step / 2f
        while (y < size.height) {
            var x = step / 2f
            while (x < size.width) {
                drawCircle(color = dotColor, radius = radius, center = Offset(x, y))
                x += step
            }
            y += step
        }
    }
}

@Composable
fun ComicSectionTag(title: String, modifier: Modifier = Modifier) {
    Box(modifier = modifier) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 3.dp, y = 3.dp)
                .background(Color.Black),
        )
        Box(
            modifier = Modifier
                .background(HqGreenPrimary)
                .border(2.dp, InkWhite, RectangleShape)
                .padding(horizontal = 12.dp, vertical = 4.dp),
        ) {
            Text(
                text = title.uppercase(Locale.ROOT),
                color = InkWhite,
                fontSize = 12.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = 1.sp,
            )
        }
    }
}

@Composable
fun ComicCornerBox(
    series: HqSeriesSummary,
    modifier: Modifier = Modifier,
) {
    val (publisher, runTag) = remember(series) { formatCornerBox(series) }
    val accent = remember(series.metadata?.publisher) {
        publisherAccentColor(series.metadata?.publisher)
    }

    Column(
        modifier = modifier
            .background(Color.Black.copy(alpha = 0.92f))
            .border(1.5.dp, InkWhite, RectangleShape)
            .padding(horizontal = 6.dp, vertical = 3.dp),
    ) {
        Text(
            text = publisher,
            color = accent,
            fontSize = 9.sp,
            fontWeight = FontWeight.Black,
            letterSpacing = 0.8.sp,
            maxLines = 1,
        )
        if (runTag != null) {
            Text(
                text = runTag,
                color = InkWhite,
                fontSize = 9.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

data class HqComicSheetChunk(
    val pageNumber: Int,
    val items: List<HqSeriesSummary>,
)

fun buildMobileComicSheets(list: List<HqSeriesSummary>): List<HqComicSheetChunk> {
    val chunks = mutableListOf<HqComicSheetChunk>()
    var cursor = 0
    var page = 1
    while (cursor < list.size) {
        val remaining = list.size - cursor
        val take = when {
            remaining <= 4 -> remaining
            remaining == 6 -> 6
            else -> 5
        }
        chunks.add(HqComicSheetChunk(pageNumber = page, items = list.subList(cursor, cursor + take)))
        cursor += take
        page += 1
    }
    return chunks
}

/**
 * Uma folha/página de revista em quadrinhos contendo 1..6 quadros assimétricos.
 */
@Composable
fun HqComicPageSheet(
    chunk: HqComicSheetChunk,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onSelectSeries: (HqSeriesSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    val items = chunk.items
    val gap = 10.dp

    Box(modifier = modifier.fillMaxWidth()) {
        // Sombra dura deslocada estilo quadrinho
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 5.dp, y = 5.dp)
                .background(HqGreenPrimary),
        )

        Box(
            modifier = Modifier
                .fillMaxWidth()
                .background(Color(0xFF070B08))
                .border(2.5.dp, InkWhite, RectangleShape),
        ) {
            HalftoneOverlay(
                dotColor = HqGreenBright.copy(alpha = 0.12f),
                stepDp = 12.dp,
                modifier = Modifier.matchParentSize(),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalArrangement = Arrangement.spacedBy(gap),
            ) {
                // Cabeçalho da página (PÁG. 01 · X QUADROS)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .background(AmoledBlack)
                            .border(1.5.dp, HqGreenBright, RectangleShape)
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            text = "PÁG. %02d".format(Locale.US, chunk.pageNumber),
                            color = HqGreenBright,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(1.5.dp)
                            .background(InkWhite.copy(alpha = 0.22f)),
                    )
                    Text(
                        text = "${items.size} ${if (items.size == 1) "QUADRO" else "QUADROS"}",
                        color = HqTextMuted,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 0.8.sp,
                    )
                }

                // Layouts assimétricos por quantidade de quadros na página
                when (items.size) {
                    1 -> {
                        HqComicPanelCard(
                            series = items[0],
                            repository = repository,
                            cacheManager = cacheManager,
                            onClick = { onSelectSeries(items[0]) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(360.dp),
                        )
                    }

                    2 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            HqComicPanelCard(
                                series = items[0],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[0]) },
                                modifier = Modifier
                                    .weight(1.22f)
                                    .height(310.dp),
                            )
                            HqComicPanelCard(
                                series = items[1],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[1]) },
                                modifier = Modifier
                                    .weight(0.88f)
                                    .height(310.dp),
                            )
                        }
                    }

                    3 -> {
                        // Splash hero à esquerda + 2 quadros empilhados à direita
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(390.dp),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            HqComicPanelCard(
                                series = items[0],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[0]) },
                                modifier = Modifier
                                    .weight(1.18f)
                                    .fillMaxHeight(),
                            )
                            Column(
                                modifier = Modifier
                                    .weight(0.92f)
                                    .fillMaxHeight(),
                                verticalArrangement = Arrangement.spacedBy(gap),
                            ) {
                                HqComicPanelCard(
                                    series = items[1],
                                    repository = repository,
                                    cacheManager = cacheManager,
                                    onClick = { onSelectSeries(items[1]) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                )
                                HqComicPanelCard(
                                    series = items[2],
                                    repository = repository,
                                    cacheManager = cacheManager,
                                    onClick = { onSelectSeries(items[2]) },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .weight(1f),
                                )
                            }
                        }
                    }

                    4 -> {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            HqComicPanelCard(
                                series = items[0],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[0]) },
                                modifier = Modifier
                                    .weight(1.3f)
                                    .height(250.dp),
                            )
                            HqComicPanelCard(
                                series = items[1],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[1]) },
                                modifier = Modifier
                                    .weight(0.8f)
                                    .height(250.dp),
                            )
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            HqComicPanelCard(
                                series = items[2],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[2]) },
                                modifier = Modifier
                                    .weight(0.85f)
                                    .height(250.dp),
                            )
                            HqComicPanelCard(
                                series = items[3],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[3]) },
                                modifier = Modifier
                                    .weight(1.25f)
                                    .height(250.dp),
                            )
                        }
                    }

                    5 -> {
                        val alt = chunk.pageNumber % 2 == 0
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            HqComicPanelCard(
                                series = items[0],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[0]) },
                                modifier = Modifier
                                    .weight(if (alt) 0.9f else 1.25f)
                                    .height(245.dp),
                            )
                            HqComicPanelCard(
                                series = items[1],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[1]) },
                                modifier = Modifier
                                    .weight(if (alt) 1.2f else 0.85f)
                                    .height(245.dp),
                            )
                        }
                        HqComicPanelCard(
                            series = items[2],
                            repository = repository,
                            cacheManager = cacheManager,
                            onClick = { onSelectSeries(items[2]) },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(205.dp),
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(gap),
                        ) {
                            HqComicPanelCard(
                                series = items[3],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[3]) },
                                modifier = Modifier
                                    .weight(if (alt) 1.2f else 0.85f)
                                    .height(235.dp),
                            )
                            HqComicPanelCard(
                                series = items[4],
                                repository = repository,
                                cacheManager = cacheManager,
                                onClick = { onSelectSeries(items[4]) },
                                modifier = Modifier
                                    .weight(if (alt) 0.9f else 1.25f)
                                    .height(235.dp),
                            )
                        }
                    }

                    else -> {
                        // 6 quadros alternando proporção linha a linha
                        val pairs = listOf(
                            (0 to 1) to (1.25f to 0.85f),
                            (2 to 3) to (0.85f to 1.25f),
                            (4 to 5) to (1.15f to 0.95f),
                        )
                        for ((idxPair, weights) in pairs) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(gap),
                            ) {
                                HqComicPanelCard(
                                    series = items[idxPair.first],
                                    repository = repository,
                                    cacheManager = cacheManager,
                                    onClick = { onSelectSeries(items[idxPair.first]) },
                                    modifier = Modifier
                                        .weight(weights.first)
                                        .height(230.dp),
                                )
                                HqComicPanelCard(
                                    series = items[idxPair.second],
                                    repository = repository,
                                    cacheManager = cacheManager,
                                    onClick = { onSelectSeries(items[idxPair.second]) },
                                    modifier = Modifier
                                        .weight(weights.second)
                                        .height(230.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HqComicPanelCard(
    series: HqSeriesSummary,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progressPct = if (series.issueCount > 0) {
        ((series.completedCount * 100f) / series.issueCount.toFloat()).toInt().coerceIn(0, 100)
    } else {
        0
    }
    val progressFraction = if (series.issueCount > 0) {
        (series.completedCount.toFloat() / series.issueCount.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val showAlias = series.metadata?.matchStatus == HqMetadataMatchStatus.MATCHED &&
        !series.metadata.canonicalTitle.equals(series.title, ignoreCase = true)

    Box(
        modifier = modifier
            .background(Color(0xFF050806))
            .border(2.5.dp, InkWhite, RectangleShape)
            .clip(RectangleShape)
            .clickable(onClick = onClick),
    ) {
        // Arte / Capa oficial
        HqSeriesPoster(
            series = series,
            repository = repository,
            cacheManager = cacheManager,
            modifier = Modifier.fillMaxSize(),
        )

        // Scrim + legibilidade para rodapé e selos
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        0.0f to Color.Black.copy(alpha = 0.42f),
                        0.32f to Color.Transparent,
                        0.60f to Color.Black.copy(alpha = 0.58f),
                        1.0f to Color.Black.copy(alpha = 0.94f),
                    ),
                ),
        )

        // Corner Box no canto superior esquerdo
        ComicCornerBox(
            series = series,
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(7.dp),
        )

        // Selo de quantidade de edições no topo direito
        Row(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(7.dp)
                .background(Color.Black.copy(alpha = 0.88f))
                .border(1.5.dp, HqGreenBright, RectangleShape)
                .padding(horizontal = 6.dp, vertical = 3.dp),
            verticalAlignment = Alignment.Bottom,
            horizontalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = series.issueCount.toString(),
                color = InkWhite,
                fontSize = 11.sp,
                fontWeight = FontWeight.Black,
            )
            Text(
                text = if (series.issueCount == 1) "ED" else "EDS",
                color = HqGreenBright,
                fontSize = 8.sp,
                fontWeight = FontWeight.Black,
            )
        }

        // Base do quadro: Logo transparente ou Título + progresso
        Column(
            modifier = Modifier
                .align(Alignment.BottomStart)
                .fillMaxWidth()
                .padding(horizontal = 9.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            HqSeriesTitleOrLogo(series = series, isHero = false)

            if (showAlias) {
                Text(
                    text = series.title,
                    color = Color(0xFFB7C9BE),
                    fontSize = 10.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = "${series.completedCount}/${series.issueCount} lidas",
                    color = Color(0xFFD5E3DA),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "$progressPct%",
                    color = HqGreenBright,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                )
            }

            ComicProgressBar(fraction = progressFraction)
        }
    }
}

@Composable
fun ComicProgressBar(fraction: Float, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(5.dp)
            .background(Color.Black.copy(alpha = 0.82f))
            .border(1.dp, InkWhite.copy(alpha = 0.4f), RectangleShape),
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(
                        Brush.horizontalGradient(listOf(HqGreenAccent, Color(0xFF4ADE80))),
                    ),
            )
        }
    }
}
