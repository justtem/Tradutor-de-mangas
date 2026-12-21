package com.mangalivetranslator.app.ui.screens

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
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Image
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mangalivetranslator.app.R
import com.mangalivetranslator.app.data.MangaDexClient
import com.mangalivetranslator.app.model.AppSettings
import com.mangalivetranslator.app.model.MangaSummary
import com.mangalivetranslator.app.model.ReadingHistoryItem
import com.mangalivetranslator.app.ui.components.AppSpaceSwitcherPill
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.AppSpace
import com.mangalivetranslator.app.ui.theme.CoralAccent
import com.mangalivetranslator.app.ui.theme.SurfaceBorder
import com.mangalivetranslator.app.ui.theme.SurfaceCard
import com.mangalivetranslator.app.ui.theme.SurfaceDark
import com.mangalivetranslator.app.ui.theme.TextMuted
import com.mangalivetranslator.app.ui.theme.TextPrimary
import com.mangalivetranslator.app.ui.theme.WarningAmber
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibrarySearchScreen(
    mangaDexClient: MangaDexClient,
    settings: AppSettings,
    history: List<ReadingHistoryItem>,
    onSelectManga: (MangaSummary) -> Unit,
    onResumeHistory: (ReadingHistoryItem) -> Unit,
    onOpenSettings: () -> Unit,
    onSwitchSpace: (AppSpace) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    var selectedLangFilter by remember { mutableStateOf("both") }
    var sortByLatest by remember { mutableStateOf(true) }
    var results by remember { mutableStateOf<List<MangaSummary>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val activeLanguages = when (selectedLangFilter) {
        "en" -> listOf("en")
        "ja" -> listOf("ja")
        else -> listOf("en", "ja")
    }

    fun runSearch(searchQuery: String = query) {
        scope.launch {
            loading = true
            errorText = null
            try {
                results = mangaDexClient.searchManga(
                    query = searchQuery,
                    languages = activeLanguages,
                    sortByLatest = sortByLatest,
                )
            } catch (err: Exception) {
                errorText = err.message ?: "Erro ao consultar MangaDex."
            } finally {
                loading = false
            }
        }
    }

    LaunchedEffect(selectedLangFilter, sortByLatest) {
        runSearch(query)
    }

    val hasApiKey = settings.hasAnyConfiguredApiKey()

    Scaffold(
        containerColor = AmoledBlack,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SurfaceDark,
                    titleContentColor = TextPrimary,
                ),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_manga_live_mark),
                            contentDescription = "Manga Live",
                            modifier = Modifier.size(30.dp),
                        )
                        Column {
                            Text("Manga Live", fontWeight = FontWeight.Bold, fontSize = 18.sp)
                            Text(
                                "MLKit OCR local + Tradução em lote",
                                fontSize = 10.sp,
                                color = TextMuted,
                            )
                        }
                    }
                },
                actions = {
                    AppSpaceSwitcherPill(
                        currentSpace = AppSpace.MANGA,
                        onSwitchSpace = onSwitchSpace,
                        modifier = Modifier.padding(end = 4.dp),
                    )
                    IconButton(onClick = onOpenSettings) {
                        Icon(
                            imageVector = Icons.Default.Settings,
                            contentDescription = "Configurações",
                            tint = TextPrimary,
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
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!hasApiKey) {
                item {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(SurfaceCard)
                            .border(1.dp, WarningAmber.copy(alpha = 0.5f), RoundedCornerShape(12.dp))
                            .clickable { onOpenSettings() }
                            .padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.Default.Warning,
                            contentDescription = null,
                            tint = WarningAmber,
                            modifier = Modifier.size(20.dp),
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            text = "Toque aqui para configurar sua API Key (Gemini, Groq ou OpenRouter) antes de traduzir.",
                            color = TextPrimary,
                            fontSize = 13.sp,
                        )
                    }
                }
            }

            item {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    placeholder = { Text("Buscar mangá no MangaDex...", color = TextMuted) },
                    leadingIcon = {
                        Icon(Icons.Default.Search, contentDescription = null, tint = TextMuted)
                    },
                    trailingIcon = {
                        if (query.isNotEmpty()) {
                            IconButton(onClick = {
                                query = ""
                                runSearch("")
                            }) {
                                Icon(Icons.Default.Close, contentDescription = "Limpar", tint = TextMuted)
                            }
                        }
                    },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { runSearch(query) }),
                    shape = RoundedCornerShape(12.dp),
                )
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = selectedLangFilter == "both",
                        onClick = { selectedLangFilter = "both" },
                        label = { Text("EN + JA") },
                    )
                    FilterChip(
                        selected = selectedLangFilter == "en",
                        onClick = { selectedLangFilter = "en" },
                        label = { Text("Inglês") },
                    )
                    FilterChip(
                        selected = selectedLangFilter == "ja",
                        onClick = { selectedLangFilter = "ja" },
                        label = { Text("Japonês") },
                    )
                }
            }

            if (history.isNotEmpty() && query.isBlank()) {
                item {
                    Text(
                        text = "Continuar lendo",
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        items(history, key = { it.mangaId }) { item ->
                            HistoryCard(item = item, onClick = { onResumeHistory(item) })
                        }
                    }
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = when {
                            query.isNotBlank() -> "Resultados da busca"
                            sortByLatest -> "Ativos agora no MangaDex"
                            else -> "Mais seguidos no MangaDex"
                        },
                        color = TextPrimary,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 15.sp,
                    )
                    if (query.isBlank()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            FilterChip(
                                selected = sortByLatest,
                                onClick = { sortByLatest = true },
                                label = { Text("Ativos", fontSize = 11.sp) },
                            )
                            FilterChip(
                                selected = !sortByLatest,
                                onClick = { sortByLatest = false },
                                label = { Text("Populares", fontSize = 11.sp) },
                            )
                        }
                    }
                }
            }

            if (loading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 28.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = CoralAccent)
                    }
                }
            } else if (errorText != null) {
                item {
                    Text(
                        text = errorText ?: "",
                        color = WarningAmber,
                        fontSize = 13.sp,
                    )
                }
            } else {
                items(results, key = { it.id }) { manga ->
                    MangaListRow(manga = manga, onClick = { onSelectManga(manga) })
                }
            }
        }
    }
}

@Composable
private fun HistoryCard(
    item: ReadingHistoryItem,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(112.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(SurfaceCard)
            .border(1.dp, SurfaceBorder, RoundedCornerShape(10.dp))
            .clickable(onClick = onClick)
            .padding(6.dp),
    ) {
        AsyncImage(
            model = item.coverUrl,
            contentDescription = item.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(0.70f)
                .clip(RoundedCornerShape(6.dp))
                .background(SurfaceDark),
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = item.title,
            color = TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = "${item.lastChapterLabel} • p.${item.lastPageIndex + 1}",
            color = CoralAccent,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun MangaListRow(
    manga: MangaSummary,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceCard)
            .border(1.dp, SurfaceBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        AsyncImage(
            model = manga.coverUrl,
            contentDescription = manga.title,
            contentScale = ContentScale.Crop,
            modifier = Modifier
                .width(64.dp)
                .height(92.dp)
                .clip(RoundedCornerShape(8.dp))
                .background(SurfaceDark),
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = manga.title,
                color = TextPrimary,
                fontWeight = FontWeight.SemiBold,
                fontSize = 15.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(4.dp))
            if (manga.description.isNotBlank()) {
                Text(
                    text = manga.description,
                    color = TextMuted,
                    fontSize = 12.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(6.dp))
            }
            val langsBadge = manga.availableLanguages
                .filter { it == "en" || it == "ja" }
                .distinct()
                .joinToString(" / ") { it.uppercase() }
                .ifEmpty { manga.originalLanguage.uppercase() }
            Text(
                text = langsBadge,
                color = CoralAccent,
                fontSize = 11.sp,
                fontWeight = FontWeight.Bold,
            )
        }
    }
}
