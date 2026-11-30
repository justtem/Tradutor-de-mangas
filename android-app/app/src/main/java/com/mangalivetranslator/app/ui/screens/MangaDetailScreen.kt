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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mangalivetranslator.app.data.LocalDatabase
import com.mangalivetranslator.app.data.MangaDexClient
import com.mangalivetranslator.app.model.MangaChapter
import com.mangalivetranslator.app.model.MangaSummary
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.CoralAccent
import com.mangalivetranslator.app.ui.theme.SuccessGreen
import com.mangalivetranslator.app.ui.theme.SurfaceBorder
import com.mangalivetranslator.app.ui.theme.SurfaceCard
import com.mangalivetranslator.app.ui.theme.SurfaceDark
import com.mangalivetranslator.app.ui.theme.TextMuted
import com.mangalivetranslator.app.ui.theme.TextPrimary
import com.mangalivetranslator.app.ui.theme.WarningAmber

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MangaDetailScreen(
    manga: MangaSummary,
    mangaDexClient: MangaDexClient,
    localDb: LocalDatabase,
    onBack: () -> Unit,
    onOpenChapter: (MangaChapter, List<MangaChapter>) -> Unit,
) {
    var langFilter by remember { mutableStateOf("both") }
    var newestFirst by remember { mutableStateOf(true) }
    var chapters by remember { mutableStateOf<List<MangaChapter>>(emptyList()) }
    var cachedChapterIds by remember { mutableStateOf<Set<String>>(emptySet()) }
    var loading by remember { mutableStateOf(true) }
    var fallbackNotice by remember { mutableStateOf<String?>(null) }
    var errorText by remember { mutableStateOf<String?>(null) }

    val displayedChapters = remember(chapters, newestFirst) {
        if (newestFirst) chapters else chapters.asReversed()
    }

    LaunchedEffect(manga.id, langFilter) {
        loading = true
        errorText = null
        fallbackNotice = null
        try {
            val langs = when (langFilter) {
                "en" -> listOf("en")
                "ja" -> listOf("ja")
                "all" -> emptyList()
                else -> listOf("en", "ja")
            }
            var fetched = mangaDexClient.getChapters(manga.id, langs)
            if (fetched.isEmpty() && langFilter == "both") {
                val allLangs = mangaDexClient.getChapters(manga.id, emptyList())
                if (allLangs.isNotEmpty()) {
                    fetched = allLangs
                    fallbackNotice = "Capítulos em EN/JA foram removidos ou são externos no MangaDex. Mostrando outros idiomas disponíveis:"
                }
            }
            chapters = fetched
            cachedChapterIds = localDb.getTranslatedChapterIds(fetched.map { it.id })
        } catch (err: Exception) {
            errorText = err.message ?: "Erro ao carregar capítulos."
        } finally {
            loading = false
        }
    }

    Scaffold(
        containerColor = AmoledBlack,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = SurfaceDark,
                    titleContentColor = TextPrimary,
                ),
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = "Voltar",
                            tint = TextPrimary,
                        )
                    }
                },
                title = {
                    Text(
                        text = manga.title,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 17.sp,
                    )
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Top,
                ) {
                    AsyncImage(
                        model = manga.coverUrl,
                        contentDescription = manga.title,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier
                            .width(96.dp)
                            .height(138.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceCard),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = manga.title,
                            color = TextPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 16.sp,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Spacer(Modifier.height(6.dp))
                        if (manga.description.isNotBlank()) {
                            Text(
                                text = manga.description,
                                color = TextMuted,
                                fontSize = 12.sp,
                                maxLines = 5,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }

            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = langFilter == "both",
                        onClick = { langFilter = "both" },
                        label = { Text("EN + JA") },
                    )
                    FilterChip(
                        selected = langFilter == "en",
                        onClick = { langFilter = "en" },
                        label = { Text("EN") },
                    )
                    FilterChip(
                        selected = langFilter == "ja",
                        onClick = { langFilter = "ja" },
                        label = { Text("JA") },
                    )
                    FilterChip(
                        selected = langFilter == "all",
                        onClick = { langFilter = "all" },
                        label = { Text("Todos") },
                    )
                }
            }

            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (loading) "Carregando capítulos..." else "${chapters.size} capítulos",
                        color = TextMuted,
                        fontSize = 12.sp,
                    )
                    FilterChip(
                        selected = !newestFirst,
                        onClick = { newestFirst = !newestFirst },
                        label = {
                            Text(
                                text = if (newestFirst) "Mais novos ↓" else "Cap. 1 primeiro ↑",
                                fontSize = 11.sp,
                            )
                        },
                    )
                }
            }

            if (fallbackNotice != null) {
                item {
                    Text(
                        text = fallbackNotice ?: "",
                        color = WarningAmber,
                        fontSize = 12.sp,
                    )
                }
            }

            if (loading) {
                item {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(vertical = 32.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        CircularProgressIndicator(color = CoralAccent)
                    }
                }
            } else if (errorText != null) {
                item {
                    Text(errorText ?: "", color = WarningAmber, fontSize = 13.sp)
                }
            } else if (chapters.isEmpty()) {
                item {
                    Text(
                        text = "Nenhum capítulo disponível neste idioma no MangaDex.",
                        color = TextMuted,
                        fontSize = 13.sp,
                    )
                }
            } else {
                items(displayedChapters, key = { it.id }) { chapter ->
                    val isCached = chapter.id in cachedChapterIds
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceCard)
                            .border(1.dp, SurfaceBorder, RoundedCornerShape(10.dp))
                            // Passa sempre `chapters` (ordem decrescente canônica) para o "Próximo capítulo" avançar corretamente.
                            .clickable { onOpenChapter(chapter, chapters) }
                            .padding(horizontal = 12.dp, vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = chapter.displayLabel,
                                color = TextPrimary,
                                fontWeight = FontWeight.Medium,
                                fontSize = 14.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Spacer(Modifier.height(3.dp))
                            val group = chapter.scanlationGroup?.let { " • $it" }.orEmpty()
                            Text(
                                text = "${chapter.language.uppercase()} • ${chapter.pages} págs$group",
                                color = TextMuted,
                                fontSize = 11.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (isCached) {
                            Spacer(Modifier.width(8.dp))
                            Icon(
                                imageVector = Icons.Default.CheckCircle,
                                contentDescription = "Traduzido em cache",
                                tint = SuccessGreen,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}
