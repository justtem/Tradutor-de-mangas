package com.mangalivetranslator.app.hq.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.mangalivetranslator.app.hq.metadata.HqMetadataService
import com.mangalivetranslator.app.hq.model.HqMetronCandidate
import com.mangalivetranslator.app.hq.model.HqSeriesSummary
import com.mangalivetranslator.app.ui.theme.ErrorRed
import com.mangalivetranslator.app.ui.theme.HqBorderStrong
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqGreenBright
import com.mangalivetranslator.app.ui.theme.HqGreenPrimary
import com.mangalivetranslator.app.ui.theme.HqSurfaceCard
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import com.mangalivetranslator.app.ui.theme.HqTextPrimary
import kotlinx.coroutines.launch

@Composable
fun HqMetronMatchDialog(
    series: HqSeriesSummary,
    metadataService: HqMetadataService,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    var tab by remember { mutableStateOf("metron") }
    var searchName by remember(series.id) {
        mutableStateOf(series.metadata?.canonicalTitle ?: series.title)
    }
    var searchYear by remember(series.id) {
        mutableStateOf((series.metadata?.yearBegan ?: series.detectedYear)?.toString() ?: "")
    }
    var candidates by remember { mutableStateOf<List<HqMetronCandidate>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var applyingId by remember { mutableStateOf<Int?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    // Aba manual
    var manualTitle by remember(series.id) {
        mutableStateOf(series.metadata?.canonicalTitle ?: series.title)
    }
    var manualPub by remember(series.id) { mutableStateOf(series.metadata?.publisher ?: "") }
    var manualVol by remember(series.id) { mutableStateOf(series.metadata?.volume?.toString() ?: "") }
    var manualYear by remember(series.id) {
        mutableStateOf((series.metadata?.yearBegan ?: series.detectedYear)?.toString() ?: "")
    }
    var manualDesc by remember(series.id) { mutableStateOf(series.metadata?.description ?: "") }
    var savingManual by remember { mutableStateOf(false) }

    fun runSearch() {
        scope.launch {
            searching = true
            errorMsg = null
            val yearInt = searchYear.trim().toIntOrNull()
            metadataService.searchCandidates(series.id, searchName, yearInt)
                .onSuccess { candidates = it }
                .onFailure { errorMsg = it.message ?: "Erro ao consultar o Metron." }
            searching = false
        }
    }

    LaunchedEffect(series.id) {
        if (metadataService.hasApiKey()) {
            runSearch()
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = HqSurfaceCard,
        titleContentColor = HqTextPrimary,
        textContentColor = HqTextMuted,
        title = {
            Column {
                Text("Ajustar HQ no Metron", fontWeight = FontWeight.Bold, fontSize = 17.sp)
                Text(
                    text = "Pasta: ${series.title}",
                    color = HqTextMuted,
                    fontSize = 11.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = tab == "metron",
                        onClick = { tab = "metron" },
                        label = { Text("Metron", fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = HqGreenPrimary,
                            selectedLabelColor = HqTextPrimary,
                            containerColor = HqSurfaceDark,
                            labelColor = HqTextMuted,
                        ),
                    )
                    FilterChip(
                        selected = tab == "manual",
                        onClick = { tab = "manual" },
                        label = { Text("Manual", fontSize = 12.sp) },
                        colors = FilterChipDefaults.filterChipColors(
                            selectedContainerColor = HqGreenPrimary,
                            selectedLabelColor = HqTextPrimary,
                            containerColor = HqSurfaceDark,
                            labelColor = HqTextMuted,
                        ),
                    )
                }

                if (!errorMsg.isNullOrBlank()) {
                    Text(text = errorMsg!!, color = ErrorRed, fontSize = 12.sp)
                }

                if (tab == "metron") {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedTextField(
                            value = searchName,
                            onValueChange = { searchName = it },
                            singleLine = true,
                            label = { Text("Nome", fontSize = 11.sp) },
                            modifier = Modifier.weight(1f),
                            colors = dialogTextFieldColors(),
                        )
                        OutlinedTextField(
                            value = searchYear,
                            onValueChange = { searchYear = it.filter(Char::isDigit).take(4) },
                            singleLine = true,
                            label = { Text("Ano", fontSize = 11.sp) },
                            modifier = Modifier.width(84.dp),
                            colors = dialogTextFieldColors(),
                        )
                    }

                    Button(
                        onClick = { runSearch() },
                        enabled = !searching && searchName.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HqGreenPrimary,
                            contentColor = HqTextPrimary,
                        ),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        if (searching) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = HqTextPrimary,
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("Buscando no Metron...", fontSize = 12.sp)
                        } else {
                            Text("Buscar fases/volumes", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    if (!searching && candidates.isEmpty()) {
                        Text(
                            text = if (metadataService.hasApiKey()) {
                                "Nenhum resultado encontrado. Tente limpar o ano ou buscar o nome em inglês."
                            } else {
                                "Salve sua chave API do Metron nas Configurações primeiro."
                            },
                            color = HqTextMuted,
                            fontSize = 12.sp,
                        )
                    }

                    candidates.forEach { cand ->
                        val isBusy = applyingId == cand.externalSeriesId
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(HqSurfaceDark)
                                .border(
                                    1.dp,
                                    if (series.metadata?.externalSeriesId == cand.externalSeriesId) {
                                        HqGreenBright
                                    } else {
                                        HqBorderStrong
                                    },
                                    RectangleShape,
                                )
                                .padding(8.dp),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .width(48.dp)
                                    .height(72.dp)
                                    .background(Color.Black)
                                    .border(1.dp, Color(0xFFF4F7F5), RectangleShape),
                            ) {
                                if (cand.previewCoverUrl != null) {
                                    AsyncImage(
                                        model = cand.previewCoverUrl,
                                        contentDescription = cand.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.matchParentSize(),
                                    )
                                }
                            }

                            Column(
                                modifier = Modifier.weight(1f),
                                verticalArrangement = Arrangement.spacedBy(3.dp),
                            ) {
                                Text(
                                    text = cand.name,
                                    color = HqTextPrimary,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                val metaLine = listOfNotNull(
                                    cand.publisher,
                                    cand.volume?.let { "Vol.$it" },
                                    cand.yearBegan?.toString(),
                                    "${cand.confidenceScore}%",
                                ).joinToString(" · ")
                                Text(
                                    text = metaLine,
                                    color = HqGreenBright,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                )
                                Button(
                                    onClick = {
                                        scope.launch {
                                            applyingId = cand.externalSeriesId
                                            errorMsg = null
                                            metadataService.selectMetronSeries(
                                                series.id,
                                                cand.externalSeriesId,
                                                locked = true,
                                            ).onSuccess {
                                                onUpdated()
                                            }.onFailure {
                                                errorMsg = it.message ?: "Erro ao aplicar série."
                                            }
                                            applyingId = null
                                        }
                                    },
                                    enabled = applyingId == null,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = HqGreenPrimary,
                                        contentColor = HqTextPrimary,
                                    ),
                                    shape = RectangleShape,
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(
                                        if (isBusy) "Baixando..." else "Escolher",
                                        fontSize = 11.sp,
                                        fontWeight = FontWeight.Bold,
                                    )
                                }
                            }
                        }
                    }
                } else {
                    OutlinedTextField(
                        value = manualTitle,
                        onValueChange = { manualTitle = it },
                        singleLine = true,
                        label = { Text("Nome oficial") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = dialogTextFieldColors(),
                    )
                    OutlinedTextField(
                        value = manualPub,
                        onValueChange = { manualPub = it },
                        singleLine = true,
                        label = { Text("Editora (ex: DC Comics, Marvel)") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = dialogTextFieldColors(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = manualVol,
                            onValueChange = { manualVol = it.filter(Char::isDigit).take(3) },
                            singleLine = true,
                            label = { Text("Vol.") },
                            modifier = Modifier.weight(1f),
                            colors = dialogTextFieldColors(),
                        )
                        OutlinedTextField(
                            value = manualYear,
                            onValueChange = { manualYear = it.filter(Char::isDigit).take(4) },
                            singleLine = true,
                            label = { Text("Ano") },
                            modifier = Modifier.weight(1f),
                            colors = dialogTextFieldColors(),
                        )
                    }
                    OutlinedTextField(
                        value = manualDesc,
                        onValueChange = { manualDesc = it },
                        minLines = 2,
                        maxLines = 4,
                        label = { Text("Sinopse") },
                        modifier = Modifier.fillMaxWidth(),
                        colors = dialogTextFieldColors(),
                    )
                    Button(
                        onClick = {
                            scope.launch {
                                savingManual = true
                                metadataService.saveCustomMetadata(
                                    seriesId = series.id,
                                    canonicalTitle = manualTitle,
                                    publisher = manualPub,
                                    volume = manualVol.toIntOrNull(),
                                    yearBegan = manualYear.toIntOrNull(),
                                    description = manualDesc,
                                ).onSuccess {
                                    onUpdated()
                                }.onFailure {
                                    errorMsg = it.message ?: "Erro ao salvar."
                                }
                                savingManual = false
                            }
                        },
                        enabled = !savingManual && manualTitle.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = HqGreenPrimary,
                            contentColor = HqTextPrimary,
                        ),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(if (savingManual) "Salvando..." else "Salvar metadados")
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Fechar", color = HqTextMuted)
            }
        },
    )
}

@Composable
private fun dialogTextFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = HqGreenAccent,
    unfocusedBorderColor = HqBorderStrong,
    focusedTextColor = HqTextPrimary,
    unfocusedTextColor = HqTextPrimary,
    focusedLabelColor = HqGreenBright,
    unfocusedLabelColor = HqTextMuted,
)
