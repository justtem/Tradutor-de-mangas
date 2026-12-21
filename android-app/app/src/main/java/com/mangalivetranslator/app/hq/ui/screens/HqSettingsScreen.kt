package com.mangalivetranslator.app.hq.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.hq.model.HqCacheStats
import com.mangalivetranslator.app.hq.model.HqFitMode
import com.mangalivetranslator.app.hq.model.HqReaderSettings
import com.mangalivetranslator.app.hq.model.HqReadingDirection
import com.mangalivetranslator.app.hq.model.HqReadingMode
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.ErrorRed
import com.mangalivetranslator.app.ui.theme.HqGreenAccent
import com.mangalivetranslator.app.ui.theme.HqGreenBright
import com.mangalivetranslator.app.ui.theme.HqGreenPrimary
import com.mangalivetranslator.app.ui.theme.HqSurfaceBorder
import com.mangalivetranslator.app.ui.theme.HqSurfaceCard
import com.mangalivetranslator.app.ui.theme.HqSurfaceDark
import com.mangalivetranslator.app.ui.theme.HqTextMuted
import com.mangalivetranslator.app.ui.theme.HqTextPrimary
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun HqSettingsScreen(
    settings: HqReaderSettings,
    initialStats: HqCacheStats,
    onUpdateSettings: (HqReaderSettings) -> Unit,
    onPickCentralFolder: () -> Unit,
    onRescan: () -> Unit,
    onClearPagesCache: () -> HqCacheStats,
    onClearAllCache: () -> HqCacheStats,
    onBack: () -> Unit,
) {
    var stats by remember(initialStats) { mutableStateOf(initialStats) }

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
                title = { Text("Configurações HQ", fontWeight = FontWeight.Bold, fontSize = 18.sp) },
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
            // Pasta Central
            item {
                HqPanel(title = "Pasta Central de HQs") {
                    Text(
                        text = "Qualquer arquivo .cbr, .cbz ou .pdf salvo nesta pasta entra automaticamente na sua estante. Com a auto-organização ativa, HQs soltas na raiz são agrupadas em pastas por série (com limpeza de .cbr.cbr e detecção de abreviações; se a pasta for somente leitura, o agrupamento funciona de modo virtual).",
                        color = HqTextMuted,
                        fontSize = 12.sp,
                        lineHeight = 17.sp,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = if (settings.centralFolderLabel.isNotBlank()) {
                            "Pasta atual: ${settings.centralFolderLabel}"
                        } else {
                            "Nenhuma Pasta Central configurada ainda."
                        },
                        color = HqGreenBright,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                    Spacer(Modifier.height(6.dp))
                    HqToggleRow(
                        label = "Auto-organizar Pasta Central",
                        checked = settings.autoOrganizeCentral,
                        onCheckedChange = {
                            onUpdateSettings(settings.copy(autoOrganizeCentral = it))
                        },
                    )
                    Spacer(Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = onPickCentralFolder,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = HqGreenPrimary,
                                contentColor = HqTextPrimary,
                            ),
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text(
                                if (settings.centralFolderUri.isBlank()) "Escolher pasta" else "Trocar pasta",
                                fontSize = 12.sp,
                            )
                        }
                        if (settings.centralFolderUri.isNotBlank()) {
                            OutlinedButton(
                                onClick = onRescan,
                                shape = RoundedCornerShape(10.dp),
                            ) {
                                Text("Re-escanear agora", color = HqTextPrimary, fontSize = 12.sp)
                            }
                        }
                    }
                }
            }

            // Preferências de leitura
            item {
                HqPanel(title = "Preferências do Leitor") {
                    Text("Modo de visualização", color = HqTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HqReadingMode.entries.forEach { mode ->
                            HqFilterChip(
                                label = mode.label,
                                selected = settings.readingMode == mode,
                                onClick = { onUpdateSettings(settings.copy(readingMode = mode)) },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("Enquadramento", color = HqTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HqFitMode.entries.forEach { fit ->
                            HqFilterChip(
                                label = fit.label,
                                selected = settings.fitMode == fit,
                                onClick = { onUpdateSettings(settings.copy(fitMode = fit)) },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text("Direção de leitura", color = HqTextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        HqReadingDirection.entries.forEach { dir ->
                            HqFilterChip(
                                label = if (dir == HqReadingDirection.LTR) "Esquerda → Direita" else "Direita → Esquerda",
                                selected = settings.direction == dir,
                                onClick = { onUpdateSettings(settings.copy(direction = dir)) },
                            )
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    HqToggleRow(
                        label = "Capa isolada (pág. 1) no modo Página Dupla",
                        checked = settings.doublePageCoverAlone,
                        onCheckedChange = { onUpdateSettings(settings.copy(doublePageCoverAlone = it)) },
                    )
                    HqToggleRow(
                        label = "Travar em retrato ao ler (ideal para ler deitado)",
                        checked = settings.lockPortrait,
                        onCheckedChange = { onUpdateSettings(settings.copy(lockPortrait = it)) },
                    )

                    Spacer(Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Dimmer noturno padrão", color = HqTextPrimary, fontSize = 13.sp)
                        Text("${(settings.dimLevel * 100).toInt()}%", color = HqGreenBright, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = settings.dimLevel,
                        onValueChange = { onUpdateSettings(settings.copy(dimLevel = it)) },
                        valueRange = 0f..0.75f,
                        colors = SliderDefaults.colors(
                            thumbColor = HqGreenBright,
                            activeTrackColor = HqGreenAccent,
                        ),
                    )

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Text("Limite do cache LRU de páginas", color = HqTextPrimary, fontSize = 13.sp)
                        Text("${settings.cacheLimitMb} MB", color = HqGreenBright, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                    Slider(
                        value = settings.cacheLimitMb.toFloat(),
                        onValueChange = { onUpdateSettings(settings.copy(cacheLimitMb = it.toInt())) },
                        valueRange = 128f..2048f,
                        steps = 14,
                        colors = SliderDefaults.colors(
                            thumbColor = HqGreenBright,
                            activeTrackColor = HqGreenAccent,
                        ),
                    )
                }
            }

            // Cache local
            item {
                HqPanel(title = "Cache Local (HQ Reader)") {
                    Text(
                        text = "Páginas extraídas: ${formatBytes(stats.pagesCacheBytes)} (${stats.pagesCacheFiles} arq.)\n" +
                            "Capas cacheadas: ${formatBytes(stats.coversCacheBytes)} (${stats.coversCacheFiles} arq.)\n" +
                            "Banco SQLite HQ: ${formatBytes(stats.dbBytes)} · Total: ${formatBytes(stats.totalBytes)}",
                        color = HqTextMuted,
                        fontSize = 12.sp,
                        lineHeight = 18.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(
                            onClick = { stats = onClearPagesCache() },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Limpar páginas", color = HqTextPrimary, fontSize = 12.sp)
                        }
                        OutlinedButton(
                            onClick = { stats = onClearAllCache() },
                            shape = RoundedCornerShape(10.dp),
                        ) {
                            Text("Limpar páginas + capas", color = ErrorRed, fontSize = 12.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun HqPanel(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(HqSurfaceCard)
            .border(1.dp, HqSurfaceBorder, RoundedCornerShape(14.dp))
            .padding(14.dp),
    ) {
        Text(
            text = title,
            color = HqTextPrimary,
            fontSize = 15.sp,
            fontWeight = FontWeight.Bold,
        )
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun HqFilterChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    FilterChip(
        selected = selected,
        onClick = onClick,
        label = { Text(label, fontSize = 12.sp) },
        colors = FilterChipDefaults.filterChipColors(
            selectedContainerColor = HqGreenPrimary,
            selectedLabelColor = HqTextPrimary,
            containerColor = HqSurfaceDark,
            labelColor = HqTextMuted,
        ),
    )
}

@Composable
private fun HqToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = label,
            color = HqTextPrimary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f).padding(end = 8.dp),
        )
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = HqTextPrimary,
                checkedTrackColor = HqGreenAccent,
            ),
        )
    }
}

private fun formatBytes(bytes: Long): String = when {
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> "%.1f KB".format(Locale.US, bytes / 1024.0)
    else -> "%.1f MB".format(Locale.US, bytes / (1024.0 * 1024.0))
}
