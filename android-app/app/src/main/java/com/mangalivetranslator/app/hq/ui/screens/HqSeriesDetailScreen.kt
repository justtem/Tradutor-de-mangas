package com.mangalivetranslator.app.hq.ui.screens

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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.RadioButtonUnchecked
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.hq.archive.HqArchiveCacheManager
import com.mangalivetranslator.app.hq.data.HqLibraryRepository
import com.mangalivetranslator.app.hq.model.HqComicIssue
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.hq.ui.components.HqCoverImage
import com.mangalivetranslator.app.ui.theme.AmoledBlack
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
fun HqSeriesDetailScreen(
    series: HqSeriesSummary,
    issues: List<HqComicIssue>,
    allSeries: List<HqSeriesSummary>,
    repository: HqLibraryRepository,
    cacheManager: HqArchiveCacheManager,
    onBack: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenIssue: (HqComicIssue, List<HqComicIssue>) -> Unit,
    onToggleCompleted: (HqComicIssue) -> Unit,
    onRenameSeries: (String) -> Unit,
    onMergeSeries: (String) -> Unit,
) {
    var ascending by remember { mutableStateOf(true) }
    var showRenameDialog by remember { mutableStateOf(false) }
    var renameInput by remember(series.id, series.title) { mutableStateOf(series.title) }
    var showMergeDialog by remember { mutableStateOf(false) }
    val otherSeries = remember(allSeries, series.id) {
        allSeries.filter { it.id != series.id }
    }
    var selectedMergeTargetId by remember(otherSeries) {
        mutableStateOf(otherSeries.firstOrNull()?.id ?: "")
    }
    val displayed = remember(issues, ascending) {
        if (ascending) issues else issues.reversed()
    }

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
                            text = series.title,
                            fontWeight = FontWeight.Bold,
                            fontSize = 17.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${series.completedCount} de ${series.issueCount} lidas",
                            fontSize = 11.sp,
                            color = HqTextMuted,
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
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(HqSurfaceCard)
                        .border(1.dp, HqSurfaceBorder, RoundedCornerShape(16.dp))
                        .padding(14.dp),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    HqCoverImage(
                        comicId = series.coverComicId,
                        format = series.coverFormat,
                        contentDescription = series.title,
                        repository = repository,
                        cacheManager = cacheManager,
                        modifier = Modifier
                            .width(96.dp)
                            .aspectRatio(2f / 3f)
                            .clip(RoundedCornerShape(10.dp))
                            .border(1.dp, HqBorderStrong, RoundedCornerShape(10.dp)),
                    )

                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Text(
                            text = series.title,
                            color = HqTextPrimary,
                            fontSize = 19.sp,
                            fontWeight = FontWeight.ExtraBold,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${series.completedCount}/${series.issueCount} edições lidas",
                            color = HqGreenBright,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        if (primaryAction != null) {
                            val (targetIssue, label) = primaryAction
                            Button(
                                onClick = { onOpenIssue(targetIssue, issues) },
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = HqGreenPrimary,
                                    contentColor = HqTextPrimary,
                                ),
                                shape = RoundedCornerShape(10.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Icon(Icons.Default.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(Modifier.width(4.dp))
                                Text(label, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                onClick = {
                                    renameInput = series.title
                                    showRenameDialog = true
                                },
                                shape = RoundedCornerShape(8.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Edit,
                                    contentDescription = null,
                                    tint = HqTextPrimary,
                                    modifier = Modifier.size(14.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Renomear", color = HqTextPrimary, fontSize = 11.sp)
                            }
                            if (otherSeries.isNotEmpty()) {
                                OutlinedButton(
                                    onClick = {
                                        selectedMergeTargetId = otherSeries.firstOrNull()?.id ?: ""
                                        showMergeDialog = true
                                    },
                                    shape = RoundedCornerShape(8.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.SwapHoriz,
                                        contentDescription = null,
                                        tint = HqTextPrimary,
                                        modifier = Modifier.size(14.dp),
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text("Juntar", color = HqTextPrimary, fontSize = 11.sp)
                                }
                            }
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
                        text = "Edições (${issues.size})",
                        color = HqTextPrimary,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                    )
                    OutlinedButton(
                        onClick = { ascending = !ascending },
                        shape = RoundedCornerShape(8.dp),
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

            items(displayed, key = { it.id }) { issue ->
                HqIssueRow(
                    issue = issue,
                    onOpen = { onOpenIssue(issue, issues) },
                    onToggleCompleted = { onToggleCompleted(issue) },
                )
            }
        }
    }

    if (showRenameDialog) {
        AlertDialog(
            onDismissRequest = { showRenameDialog = false },
            containerColor = HqSurfaceCard,
            titleContentColor = HqTextPrimary,
            textContentColor = HqTextMuted,
            title = { Text("Renomear série", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Renomeia a pasta (quando gravável) e salva um apelido permanente para que downloads futuros caiam aqui automaticamente.",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    OutlinedTextField(
                        value = renameInput,
                        onValueChange = { renameInput = it },
                        singleLine = true,
                        label = { Text("Novo nome da série") },
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = HqGreenBright,
                            unfocusedBorderColor = HqBorderStrong,
                            focusedTextColor = HqTextPrimary,
                            unfocusedTextColor = HqTextPrimary,
                            focusedLabelColor = HqGreenBright,
                            unfocusedLabelColor = HqTextMuted,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        val trimmed = renameInput.trim()
                        if (trimmed.isNotEmpty()) {
                            showRenameDialog = false
                            onRenameSeries(trimmed)
                        }
                    },
                    enabled = renameInput.trim().isNotEmpty(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HqGreenPrimary,
                        contentColor = HqTextPrimary,
                    ),
                ) {
                    Text("Salvar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showRenameDialog = false }) {
                    Text("Cancelar", color = HqTextMuted)
                }
            },
        )
    }

    if (showMergeDialog && otherSeries.isNotEmpty()) {
        AlertDialog(
            onDismissRequest = { showMergeDialog = false },
            containerColor = HqSurfaceCard,
            titleContentColor = HqTextPrimary,
            textContentColor = HqTextMuted,
            title = { Text("Juntar série", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = "Move todas as edições de \"${series.title}\" para a série escolhida abaixo e memoriza o apelido para downloads futuros:",
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 260.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        otherSeries.forEach { target ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(8.dp))
                                    .clickable { selectedMergeTargetId = target.id }
                                    .padding(vertical = 4.dp, horizontal = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(
                                    selected = selectedMergeTargetId == target.id,
                                    onClick = { selectedMergeTargetId = target.id },
                                    colors = RadioButtonDefaults.colors(
                                        selectedColor = HqGreenBright,
                                        unselectedColor = HqTextMuted,
                                    ),
                                )
                                Text(
                                    text = "${target.title} (${target.issueCount})",
                                    color = HqTextPrimary,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (selectedMergeTargetId.isNotBlank()) {
                            showMergeDialog = false
                            onMergeSeries(selectedMergeTargetId)
                        }
                    },
                    enabled = selectedMergeTargetId.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = HqGreenPrimary,
                        contentColor = HqTextPrimary,
                    ),
                ) {
                    Text("Juntar")
                }
            },
            dismissButton = {
                TextButton(onClick = { showMergeDialog = false }) {
                    Text("Cancelar", color = HqTextMuted)
                }
            },
        )
    }
}

@Composable
private fun HqIssueRow(
    issue: HqComicIssue,
    onOpen: () -> Unit,
    onToggleCompleted: () -> Unit,
) {
    val numBadge = issue.issueNumber?.let { n ->
        if (n == n.toInt().toDouble()) "#%03d".format(Locale.US, n.toInt()) else "#$n"
    } ?: "HQ"

    val sizeLabel = if (issue.fileSize < 1024L * 1024L) {
        "${(issue.fileSize / 1024L).coerceAtLeast(1L)} KB"
    } else {
        "%.1f MB".format(Locale.US, issue.fileSize.toDouble() / (1024.0 * 1024.0))
    }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(if (issue.completed) 0.72f else 1f)
            .clip(RoundedCornerShape(12.dp))
            .background(HqSurfaceCard)
            .border(1.dp, HqSurfaceBorder, RoundedCornerShape(12.dp))
            .clickable(onClick = onOpen)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .background(HqSurfaceDark)
                .border(1.dp, HqSurfaceBorder, RoundedCornerShape(8.dp))
                .padding(horizontal = 9.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = numBadge,
                color = HqGreenBright,
                fontSize = 12.sp,
                fontWeight = FontWeight.Bold,
            )
        }

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = issue.displayTitle,
                color = HqTextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(3.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = issue.format.badgeLabel,
                    color = HqTextPrimary,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(HqSurfaceDark)
                        .border(1.dp, HqBorderStrong, RoundedCornerShape(999.dp))
                        .padding(horizontal = 6.dp, vertical = 1.dp),
                )
                Text(text = sizeLabel, color = HqTextMuted, fontSize = 11.sp)
                if (issue.pageCount > 0) {
                    Text(text = "${issue.pageCount} págs.", color = HqTextMuted, fontSize = 11.sp)
                }
                if (issue.completed) {
                    Text(
                        text = "Lida",
                        color = HqGreenBright,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                } else if (issue.lastPageIndex > 0) {
                    Text(
                        text = "Pág. ${issue.lastPageIndex + 1}" + if (issue.pageCount > 0) "/${issue.pageCount}" else "",
                        color = HqGreenBright,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }

        IconButton(onClick = onToggleCompleted) {
            Icon(
                imageVector = if (issue.completed) Icons.Default.CheckCircle else Icons.Default.RadioButtonUnchecked,
                contentDescription = if (issue.completed) "Marcar como não lida" else "Marcar como lida",
                tint = if (issue.completed) HqGreenBright else HqTextMuted,
            )
        }
    }
}
