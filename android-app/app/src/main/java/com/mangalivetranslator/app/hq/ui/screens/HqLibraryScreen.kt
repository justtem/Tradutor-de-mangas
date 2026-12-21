package com.mangalivetranslator.app.hq.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.R
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqReaderSettings
import com.mangalivetranslator.app.hq.model.HqReadingHistoryItem
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.hq.ui.components.HqCoverImage
import com.mangalivetranslator.app.ui.components.AppSpaceSwitcherPill
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.AppSpace
import com.mangalivetranslator.app.ui.theme.HqBorderStrong
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqGreenBright
import com.mangalivetranslator.app.ui.theme.HqGreenPrimary
import com.mangalivetranslator.app.ui.theme.HqSurfaceBorder
import com.mangalivetranslator.app.ui.theme.HqSurfaceCard
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import com.mangalivetranslator.app.ui.theme.HqTextPrimary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HqLibraryScreen(
    settings: HqReaderSettings,
    series: List<HqSeriesSummary>,
    history: List<HqReadingHistoryItem>,
    scanning: Boolean,
    statusMessage: String?,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onSwitchSpace: (AppSpace) -> Unit,
    onPickCentralFolder: () -> Unit,
    onRescan: () -> Unit,
    onSelectSeries: (HqSeriesSummary) -> Unit,
    onResumeHistory: (HqReadingHistoryItem) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var query by remember { mutableStateOf("") }

    val filteredSeries = remember(series, query) {
        val q = query.trim().lowercase()
        if (q.isEmpty()) series else series.filter { it.title.lowercase().contains(q) }
    }

    Scaffold(
        containerColor = AmoledBlack,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = HqSurfaceDark,
                    titleContentColor = HqTextPrimary,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_hq_reader_mark),
                            contentDescription = "HQ Reader",
                            modifier = Modifier.size(30.dp),
                        )
                        Column {
                            Text(
                                text = "HQ Reader",
                                fontWeight = FontWeight.Bold,
                                fontSize = 18.sp,
                                color = HqTextPrimary,
                                maxLines = 1,
                            )
                            Text(
                                text = "Offline · CBR · CBZ · PDF",
                                fontSize = 10.sp,
                                color = HqTextMuted,
                                maxLines = 1,
                            )
                        }
                    }
                },
                actions = {
                    AppSpaceSwitcherPill(
                        currentSpace = AppSpace.HQ,
                        onSwitchSpace = onSwitchSpace,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    if (settings.centralFolderUri.isNotBlank()) {
                        IconButton(onClick = onRescan, enabled = !scanning) {
                            if (scanning) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    color = HqGreenBright,
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Re-escanear Pasta Central",
                                    tint = HqTextPrimary,
                                )
                            }
                        }
                    }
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!statusMessage.isNullOrBlank()) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(HqGreenPrimary.copy(alpha = 0.35f))
                            .border(1.dp, HqGreenAccent, RoundedCornerShape(10.dp))
                            .padding(horizontal = 12.dp, vertical = 9.dp),
                    ) {
                        Text(text = statusMessage, color = HqTextPrimary, fontSize = 12.sp)
                    }
                }
            }

            if (settings.centralFolderUri.isBlank()) {
                item {
                    EmptyCentralFolderCard(
                        title = "Escolha sua Pasta Central de HQs",
                        description = "Selecione uma pasta no celular (ex.: Downloads/HQs). Sempre que você baixar ou copiar arquivos .cbr (RAR4/RAR5), .cbz ou .pdf para ela, suas HQs aparecem aqui automaticamente — 100% offline.",
                        buttonLabel = "Escolher Pasta Central",
                        onClick = onPickCentralFolder,
                    )
                }
            } else {
                // Busca local
                item {
                    OutlinedTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(999.dp),
                        placeholder = {
                            Text("Buscar série na estante...", color = HqTextMuted, fontSize = 14.sp)
                        },
                        leadingIcon = {
                            Icon(Icons.Default.Search, contentDescription = null, tint = HqTextMuted)
                        },
                        trailingIcon = {
                            if (query.isNotEmpty()) {
                                IconButton(onClick = { query = "" }) {
                                    Icon(Icons.Default.Close, contentDescription = "Limpar", tint = HqTextMuted)
                                }
                            }
                        },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = HqGreenAccent,
                            unfocusedBorderColor = HqSurfaceBorder,
                            focusedContainerColor = HqSurfaceCard,
                            unfocusedContainerColor = HqSurfaceCard,
                            focusedTextColor = HqTextPrimary,
                            unfocusedTextColor = HqTextPrimary,
                        ),
                    )
                }

                // Continuar lendo
                if (history.isNotEmpty() && query.isBlank()) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "Continuar lendo",
                                    color = HqTextPrimary,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.sp,
                                )
                                Text(
                                    text = "${history.size} recentes",
                                    color = HqTextMuted,
                                    fontSize = 12.sp,
                                )
                            }

                            LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                items(history, key = { it.comicId }) { item ->
                                    HqHistoryCard(
                                        item = item,
                                        repository = repository,
                                        cacheManager = cacheManager,
                                        onClick = { onResumeHistory(item) },
                                    )
                                }
                            }
                        }
                    }
                }

                // Biblioteca de séries
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Biblioteca",
                            color = HqTextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                        )
                        val folderTag = settings.centralFolderLabel.ifBlank { "Pasta Central" }
                        Text(
                            text = "$folderTag · ${filteredSeries.size} ${if (filteredSeries.size == 1) "série" else "séries"}",
                            color = HqTextMuted,
                            fontSize = 12.sp,
                        )
                    }
                }

                if (filteredSeries.isEmpty()) {
                    item {
                        EmptyCentralFolderCard(
                            title = if (query.isNotBlank()) "Nenhuma série encontrada" else "Pasta Central vazia",
                            description = if (query.isNotBlank()) {
                                "Nenhum título corresponde à sua busca."
                            } else {
                                "Coloque seus arquivos .cbr, .cbz ou .pdf na pasta \"${settings.centralFolderLabel.ifBlank { "Pasta Central" }}\" (avulsos ou em subpastas por série) e toque em atualizar."
                            },
                            buttonLabel = if (query.isNotBlank()) "Limpar busca" else "Re-escanear pasta",
                            onClick = {
                                if (query.isNotBlank()) query = "" else onRescan()
                            },
                        )
                    }
                } else {
                    val rows = filteredSeries.chunked(2)
                    items(rows) { rowPair ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            for (seriesItem in rowPair) {
                                HqSeriesGridCard(
                                    series = seriesItem,
                                    repository = repository,
                                    cacheManager = cacheManager,
                                    onClick = { onSelectSeries(seriesItem) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (rowPair.size == 1) {
                                Spacer(modifier = Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyCentralFolderCard(
    title: String,
    description: String,
    buttonLabel: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(HqSurfaceCard)
            .border(1.dp, HqBorderStrong, RoundedCornerShape(16.dp))
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .clip(RoundedCornerShape(14.dp))
                .background(HqGreenPrimary.copy(alpha = 0.35f))
                .border(1.dp, HqGreenAccent, RoundedCornerShape(14.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Default.FolderOpen,
                contentDescription = null,
                tint = HqGreenBright,
                modifier = Modifier.size(28.dp),
            )
        }
        Text(
            text = title,
            color = HqTextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            textAlign = TextAlign.Center,
        )
        Text(
            text = description,
            color = HqTextMuted,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            textAlign = TextAlign.Center,
        )
        Button(
            onClick = onClick,
            colors = ButtonDefaults.buttonColors(
                containerColor = HqGreenPrimary,
                contentColor = HqTextPrimary,
            ),
            shape = RoundedCornerShape(10.dp),
        ) {
            Text(buttonLabel, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun HqHistoryCard(
    item: HqReadingHistoryItem,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onClick: () -> Unit,
) {
    val fraction = when {
        item.completed -> 1f
        item.totalPages > 0 -> ((item.lastPageIndex + 1).toFloat() / item.totalPages.toFloat()).coerceIn(0f, 1f)
        else -> 0f
    }

    Row(
        modifier = Modifier
            .width(248.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(HqSurfaceCard)
            .border(1.dp, HqSurfaceBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        HqCoverImage(
            comicId = item.comicId,
            format = item.format,
            contentDescription = item.issueTitle,
            repository = repository,
            cacheManager = cacheManager,
            modifier = Modifier
                .width(56.dp)
                .height(82.dp)
                .clip(RoundedCornerShape(8.dp))
                .border(1.dp, HqSurfaceBorder, RoundedCornerShape(8.dp)),
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .height(82.dp),
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Column {
                Text(
                    text = item.seriesTitle,
                    color = HqGreenBright,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = item.issueTitle,
                    color = HqTextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    lineHeight = 16.sp,
                )
            }
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = if (item.completed) {
                        "Lida"
                    } else if (item.totalPages > 0) {
                        "Pág. ${item.lastPageIndex + 1}/${item.totalPages}"
                    } else {
                        "Pág. ${item.lastPageIndex + 1}"
                    },
                    color = HqTextMuted,
                    fontSize = 11.sp,
                )
                HqProgressBar(fraction = fraction)
            }
        }
    }
}

@Composable
private fun HqSeriesGridCard(
    series: HqSeriesSummary,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val fraction = if (series.issueCount > 0) {
        (series.completedCount.toFloat() / series.issueCount.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Column(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(HqSurfaceCard)
            .border(1.dp, HqSurfaceBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(2f / 3f),
        ) {
            HqCoverImage(
                comicId = series.coverComicId,
                format = series.coverFormat,
                contentDescription = series.title,
                repository = repository,
                cacheManager = cacheManager,
                modifier = Modifier.fillMaxSize(),
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(AmoledBlack.copy(alpha = 0.82f))
                    .border(1.dp, HqBorderStrong, RoundedCornerShape(999.dp))
                    .padding(horizontal = 7.dp, vertical = 2.dp),
            ) {
                Text(
                    text = "${series.completedCount}/${series.issueCount}",
                    color = HqTextPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                )
            }
        }

        Column(
            modifier = Modifier.padding(10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(
                text = series.title,
                color = HqTextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                lineHeight = 17.sp,
            )
            Text(
                text = "${series.issueCount} ${if (series.issueCount == 1) "edição" else "edições"}",
                color = HqTextMuted,
                fontSize = 11.sp,
            )
            HqProgressBar(fraction = fraction)
        }
    }
}

@Composable
private fun HqProgressBar(fraction: Float) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(5.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(HqSurfaceDark)
            .border(1.dp, HqSurfaceBorder, RoundedCornerShape(999.dp)),
    ) {
        if (fraction > 0f) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(fraction.coerceIn(0f, 1f))
                    .fillMaxHeight()
                    .background(HqGreenBright),
            )
        }
    }
}
