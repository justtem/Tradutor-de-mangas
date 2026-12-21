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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.R
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqMetadataMatchStatus
import com.mangalivetranslator.app.hq.model.HqReaderSettings
import com.mangalivetranslator.app.hq.model.HqReadingHistoryItem
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.hq.ui.components.ComicProgressBar
import com.mangalivetranslator.app.hq.ui.components.ComicSectionTag
import com.mangalivetranslator.app.hq.ui.components.HalftoneOverlay
import com.mangalivetranslator.app.hq.ui.components.HqComicPageSheet
import com.mangalivetranslator.app.hq.ui.components.HqCoverImage
import com.mangalivetranslator.app.hq.ui.components.buildMobileComicSheets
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
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HqLibraryScreen(
    settings: HqReaderSettings,
    series: List<HqSeriesSummary>,
    history: List<HqReadingHistoryItem>,
    scanning: Boolean,
    autoSyncingMetron: Boolean,
    statusMessage: String?,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onSwitchSpace: (AppSpace) -> Unit,
    onPickCentralFolder: () -> Unit,
    onSelectSeries: (HqSeriesSummary) -> Unit,
    onResumeHistory: (HqReadingHistoryItem) -> Unit,
    onOpenSettings: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    var selectedPublisher by remember { mutableStateOf("ALL") }

    val publishers = remember(series) {
        series.mapNotNull { s ->
            if (s.metadata?.matchStatus == HqMetadataMatchStatus.MATCHED) {
                s.metadata.publisher
            } else {
                null
            }
        }.distinct().sorted()
    }

    val filteredSeries = remember(series, query, selectedPublisher) {
        val q = query.trim().lowercase(Locale.ROOT)
        series.filter { s ->
            if (selectedPublisher != "ALL" && s.metadata?.publisher != selectedPublisher) {
                return@filter false
            }
            if (q.isEmpty()) return@filter true
            val haystack = listOfNotNull(
                s.title,
                s.metadata?.canonicalTitle,
                s.metadata?.publisher,
                (s.metadata?.yearBegan ?: s.detectedYear)?.toString(),
            ).joinToString(" ").lowercase(Locale.ROOT)
            haystack.contains(q)
        }
    }

    val sheets = remember(filteredSeries) { buildMobileComicSheets(filteredSeries) }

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
                                text = "Estante em Quadrinhos",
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
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                if (!statusMessage.isNullOrBlank()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(HqGreenPrimary.copy(alpha = 0.35f))
                                .border(1.5.dp, HqGreenAccent, RectangleShape)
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
                            description = "Selecione uma pasta no celular (ex.: Downloads/HQs). Sempre que você jogar arquivos .cbr, .cbz ou .pdf lá, o HQ Reader agrupa as sagas, busca capas e logos no Metron e monta suas Páginas de Quadrinhos sozinho.",
                            buttonLabel = "Escolher Pasta Central",
                            onClick = onPickCentralFolder,
                        )
                    }
                } else {
                    // Busca local por título, editora ou ano
                    item {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(999.dp),
                            placeholder = {
                                Text(
                                    "Buscar por nome, editora ou ano...",
                                    color = HqTextMuted,
                                    fontSize = 14.sp,
                                )
                            },
                            leadingIcon = {
                                Icon(Icons.Default.Search, contentDescription = null, tint = HqTextMuted)
                            },
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(
                                            Icons.Default.Close,
                                            contentDescription = "Limpar",
                                            tint = HqTextMuted,
                                        )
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

                    // Tira Continuar Lendo estilo Comic Strip
                    if (history.isNotEmpty() && query.isBlank()) {
                        item {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    ComicSectionTag("CONTINUAR LENDO")
                                    Text(
                                        text = "${history.size} recente(s)",
                                        color = HqTextMuted,
                                        fontSize = 12.sp,
                                    )
                                }

                                LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                                    items(history, key = { it.comicId }) { item ->
                                        HqComicStripHistoryCard(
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

                    // Cabeçalho Sua Coleção + indicador discreto de sync automático + chips de editora
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ComicSectionTag("SUA COLEÇÃO")

                                Row(
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (scanning || autoSyncingMetron) {
                                        Row(
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                                            modifier = Modifier
                                                .background(HqGreenPrimary.copy(alpha = 0.45f))
                                                .border(1.dp, HqGreenBright, RectangleShape)
                                                .padding(horizontal = 8.dp, vertical = 3.dp),
                                        ) {
                                            CircularProgressIndicator(
                                                modifier = Modifier.size(11.dp),
                                                color = HqGreenBright,
                                                strokeWidth = 1.8.dp,
                                            )
                                            Text(
                                                text = if (scanning) "Atualizando..." else "Capas/Logos...",
                                                color = HqTextPrimary,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold,
                                            )
                                        }
                                    }
                                    Text(
                                        text = "${filteredSeries.size} ${if (filteredSeries.size == 1) "série" else "séries"}",
                                        color = HqTextMuted,
                                        fontSize = 12.sp,
                                    )
                                }
                            }

                            if (publishers.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    item {
                                        PublisherFilterPill(
                                            label = "Todas",
                                            active = selectedPublisher == "ALL",
                                            onClick = { selectedPublisher = "ALL" },
                                        )
                                    }
                                    items(publishers) { pub ->
                                        PublisherFilterPill(
                                            label = pub,
                                            active = selectedPublisher == pub,
                                            onClick = { selectedPublisher = pub },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    if (filteredSeries.isEmpty()) {
                        item {
                            EmptyCentralFolderCard(
                                title = if (query.isNotBlank() || selectedPublisher != "ALL") {
                                    "Nenhum quadro encontrado"
                                } else {
                                    "Pasta Central vazia"
                                },
                                description = if (query.isNotBlank() || selectedPublisher != "ALL") {
                                    "Limpe a busca ou troque o filtro de editora para ver toda a coleção."
                                } else {
                                    "Coloque seus arquivos .cbr, .cbz ou .pdf na pasta \"${settings.centralFolderLabel.ifBlank { "Pasta Central" }}\" — ao voltar para o app tudo se organiza sozinho."
                                },
                                buttonLabel = if (query.isNotBlank() || selectedPublisher != "ALL") {
                                    "Limpar filtros"
                                } else {
                                    "Trocar Pasta Central"
                                },
                                onClick = {
                                    if (query.isNotBlank() || selectedPublisher != "ALL") {
                                        query = ""
                                        selectedPublisher = "ALL"
                                    } else {
                                        onPickCentralFolder()
                                    }
                                },
                            )
                        }
                    } else {
                        items(sheets, key = { "sheet-${it.pageNumber}" }) { chunk ->
                            HqComicPageSheet(
                                chunk = chunk,
                                repository = repository,
                                cacheManager = cacheManager,
                                onSelectSeries = onSelectSeries,
                                modifier = Modifier.padding(end = 5.dp, bottom = 5.dp),
                            )
                        }
                    }

                    item { Spacer(Modifier.height(12.dp)) }
                }
            }
        }
    }
}

@Composable
private fun PublisherFilterPill(
    label: String,
    active: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .background(if (active) HqGreenPrimary else Color(0xFF090E0B))
            .border(
                1.5.dp,
                if (active) Color(0xFFF4F7F5) else HqBorderStrong,
                RectangleShape,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            color = if (active) Color.White else HqTextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
        )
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
            .background(HqSurfaceCard)
            .border(2.dp, HqBorderStrong, RectangleShape)
            .padding(24.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(54.dp)
                .background(HqGreenPrimary.copy(alpha = 0.35f))
                .border(1.5.dp, HqGreenAccent, RectangleShape),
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
            shape = RectangleShape,
        ) {
            Text(buttonLabel, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun HqComicStripHistoryCard(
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

    Box(modifier = Modifier.padding(end = 4.dp, bottom = 4.dp)) {
        Box(
            modifier = Modifier
                .matchParentSize()
                .offset(x = 4.dp, y = 4.dp)
                .background(HqGreenPrimary),
        )
        Row(
            modifier = Modifier
                .width(260.dp)
                .background(Color(0xFF0A100C))
                .border(2.dp, Color(0xFFF4F7F5), RectangleShape)
                .clickable(onClick = onClick)
                .padding(9.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            HqCoverImage(
                comicId = item.comicId,
                format = item.format,
                contentDescription = item.issueTitle,
                repository = repository,
                cacheManager = cacheManager,
                modifier = Modifier
                    .width(58.dp)
                    .height(86.dp)
                    .border(1.5.dp, Color.Black, RectangleShape),
            )
            Column(
                modifier = Modifier
                    .weight(1f)
                    .height(86.dp),
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Column {
                    val kicker = listOfNotNull(item.publisher, item.yearBegan?.toString())
                        .joinToString(" · ")
                    if (kicker.isNotEmpty()) {
                        Text(
                            text = kicker.uppercase(Locale.ROOT),
                            color = HqGreenBright,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Text(
                        text = item.seriesTitle,
                        color = HqTextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = item.issueTitle,
                        color = HqTextMuted,
                        fontSize = 11.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        lineHeight = 14.sp,
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = if (item.completed) {
                            "Concluída"
                        } else if (item.totalPages > 0) {
                            "Pág. ${item.lastPageIndex + 1}/${item.totalPages}"
                        } else {
                            "Pág. ${item.lastPageIndex + 1}"
                        },
                        color = HqTextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                    )
                    ComicProgressBar(fraction = fraction)
                }
            }
        }
    }
}
