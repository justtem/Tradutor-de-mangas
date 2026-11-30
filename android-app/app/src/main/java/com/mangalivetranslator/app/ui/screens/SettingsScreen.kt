package com.mangalivetranslator.app.ui.screens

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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mangalivetranslator.app.model.AppSettings
import com.mangalivetranslator.app.model.CacheStorageStats
import com.mangalivetranslator.app.model.OcrLanguageMode
import com.mangalivetranslator.app.model.ProviderSlotConfig
import com.mangalivetranslator.app.model.ProviderType
import com.mangalivetranslator.app.translation.BatchTranslator
import com.mangalivetranslator.app.ui.theme.AmoledBlack
import com.mangalivetranslator.app.ui.theme.CoralAccent
import com.mangalivetranslator.app.ui.theme.ErrorRed
import com.mangalivetranslator.app.ui.theme.SuccessGreen
import com.mangalivetranslator.app.ui.theme.SurfaceBorder
import com.mangalivetranslator.app.ui.theme.SurfaceCard
import com.mangalivetranslator.app.ui.theme.SurfaceDark
import com.mangalivetranslator.app.ui.theme.TextMuted
import com.mangalivetranslator.app.ui.theme.TextPrimary
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    initialSettings: AppSettings,
    initialStorageStats: CacheStorageStats,
    batchTranslator: BatchTranslator,
    onSave: (AppSettings) -> Unit,
    onClearImagesOnly: () -> CacheStorageStats,
    onClearAllCache: () -> CacheStorageStats,
    onBack: () -> Unit,
) {
    var draft by remember(initialSettings) { mutableStateOf(initialSettings) }
    var statusMessage by remember { mutableStateOf<String?>(null) }
    var storageStats by remember(initialStorageStats) { mutableStateOf(initialStorageStats) }

    val activeChainLabel = draft.configuredActiveSlotsInOrder()
        .joinToString(" → ") { it.type.shortName }
        .ifEmpty { "Nenhuma API Key preenchida ainda" }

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
                title = { Text("Configurações", fontWeight = FontWeight.SemiBold, fontSize = 18.sp) },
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
            item {
                SettingsPanel(title = "Ordem automática das IAs") {
                    Text(
                        text = "Escolha qual IA tentar primeiro. Todas as outras que tiverem chave preenchida abaixo entram automaticamente como fallback se a principal der erro ou 429.",
                        color = TextMuted,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        ProviderType.entries.forEach { type ->
                            FilterChip(
                                selected = draft.primaryProviderType == type,
                                onClick = { draft = draft.copy(primaryProviderType = type) },
                                label = { Text(type.shortName, fontSize = 12.sp) },
                            )
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = "Fila ativa: $activeChainLabel",
                        color = if (draft.hasAnyConfiguredApiKey()) CoralAccent else TextMuted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }

            // Cada provedor tem sua PRÓPRIA API Key independente e botão de testar conexão!
            ProviderType.entries.forEach { type ->
                item(key = "provider_${type.id}") {
                    val slot = draft.slotFor(type)
                    IndividualProviderCard(
                        slot = slot,
                        isPrimary = draft.primaryProviderType == type,
                        batchTranslator = batchTranslator,
                        onChange = { updated ->
                            draft = draft.withUpdatedSlot(updated)
                        },
                    )
                }
            }

            item {
                SettingsPanel(title = "OCR Local (Google MLKit) e Economia de Cota") {
                    Text("Idioma do OCR", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Spacer(Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        OcrLanguageMode.entries.forEach { mode ->
                            FilterChip(
                                selected = draft.ocrLanguageMode == mode,
                                onClick = { draft = draft.copy(ocrLanguageMode = mode) },
                                label = {
                                    Text(
                                        when (mode) {
                                            OcrLanguageMode.AUTO -> "Auto (EN+JA)"
                                            OcrLanguageMode.LATIN -> "Inglês"
                                            OcrLanguageMode.JAPANESE -> "Japonês"
                                        },
                                        fontSize = 12.sp,
                                    )
                                },
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Text(
                        "Páginas por requisição (lote)",
                        color = TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                    )
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(5, 10, 20).forEach { size ->
                            FilterChip(
                                selected = draft.batchSizePages == size,
                                onClick = { draft = draft.copy(batchSizePages = size) },
                                label = { Text("$size págs / req") },
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    ToggleRow(
                        label = "Mini-glossário automático",
                        hint = "Mantém nomes de personagens e termos consistentes entre páginas e capítulos.",
                        checked = draft.useGlossary,
                        onCheckedChange = { draft = draft.copy(useGlossary = it) },
                    )
                    Spacer(Modifier.height(10.dp))
                    ToggleRow(
                        label = "Pré-traduzir próximo capítulo",
                        hint = "Ao passar de 50% do capítulo atual, prepara o próximo em segundo plano para abrir na hora.",
                        checked = draft.prefetchNextChapter,
                        onCheckedChange = { draft = draft.copy(prefetchNextChapter = it) },
                    )
                    Spacer(Modifier.height(10.dp))
                    ToggleRow(
                        label = "MangaDex Data Saver",
                        hint = "Baixa páginas mais leves e rápidas no celular.",
                        checked = draft.dataSaver,
                        onCheckedChange = { draft = draft.copy(dataSaver = it) },
                    )
                }
            }

            item {
                SettingsPanel(title = "Cache Local e Privacidade") {
                    StorageMetricRow(
                        label = "Imagens em cache (WebP otimizado)",
                        value = "${CacheStorageStats.formatBytes(storageStats.imageCacheBytes)} (${storageStats.imageCachedPages} págs)",
                    )
                    Spacer(Modifier.height(4.dp))
                    StorageMetricRow(
                        label = "Traduções e glossário (SQLite)",
                        value = "${CacheStorageStats.formatBytes(storageStats.translationDbBytes)} (${storageStats.translatedPages} págs / ${storageStats.translatedChapters} caps)",
                    )
                    Spacer(Modifier.height(4.dp))
                    StorageMetricRow(
                        label = "Total ocupado pelo cache",
                        value = CacheStorageStats.formatBytes(storageStats.totalBytes),
                        highlight = true,
                    )

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Limpar apenas as imagens libera quase todo o espaço mantendo suas traduções salvas (ao reler, baixa a página sem gastar API de IA).",
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 15.sp,
                    )

                    Spacer(Modifier.height(10.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        OutlinedButton(
                            onClick = {
                                storageStats = onClearImagesOnly()
                                statusMessage = "Imagens em cache apagadas (traduções mantidas)."
                            },
                        ) {
                            Text("Limpar apenas imagens")
                        }
                        OutlinedButton(
                            onClick = {
                                storageStats = onClearAllCache()
                                statusMessage = "Cache completo (imagens + traduções) limpo."
                            },
                        ) {
                            Text("Limpar tudo", color = ErrorRed)
                        }
                    }

                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = "Privacidade: cada API Key é criptografada separadamente via Android Keystore (AES-256-GCM) e enviada somente ao respectivo provedor. Zero anúncios e zero telemetria.",
                        color = TextMuted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )
                }
            }

            item {
                Button(
                    onClick = {
                        onSave(draft)
                        statusMessage = "Configurações salvas! Fila ativa: $activeChainLabel"
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Salvar configurações", fontWeight = FontWeight.SemiBold)
                }

                if (statusMessage != null) {
                    Spacer(Modifier.height(8.dp))
                    Text(statusMessage ?: "", color = SuccessGreen, fontSize = 13.sp)
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun IndividualProviderCard(
    slot: ProviderSlotConfig,
    isPrimary: Boolean,
    batchTranslator: BatchTranslator,
    onChange: (ProviderSlotConfig) -> Unit,
) {
    val scope = rememberCoroutineScope()
    var showKey by remember(slot.type) { mutableStateOf(false) }
    var testing by remember(slot.type) { mutableStateOf(false) }
    var testResultOk by remember(slot.type) { mutableStateOf<Boolean?>(null) }
    var testMessage by remember(slot.type) { mutableStateOf<String?>(null) }

    val badge = when {
        isPrimary -> " • Principal"
        slot.enabled && slot.apiKey.isNotBlank() -> " • Fallback pronto"
        else -> ""
    }

    SettingsPanel(title = "${slot.type.displayName}$badge") {
        ToggleRow(
            label = "Usar ${slot.type.shortName}",
            hint = if (slot.apiKey.isNotBlank()) "Chave configurada neste provedor." else "Deixe a chave vazia se não for usar.",
            checked = slot.enabled,
            onCheckedChange = { onChange(slot.copy(enabled = it)) },
        )

        if (slot.enabled) {
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = slot.apiKey,
                onValueChange = {
                    testMessage = null
                    onChange(slot.copy(apiKey = it))
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("API Key do ${slot.type.shortName}") },
                visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    IconButton(onClick = { showKey = !showKey }) {
                        Icon(
                            imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                            contentDescription = "Mostrar ou ocultar chave",
                        )
                    }
                },
            )

            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = slot.model,
                onValueChange = {
                    testMessage = null
                    onChange(slot.copy(model = it))
                },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                label = { Text("Modelo (${slot.type.shortName})") },
                placeholder = { Text(slot.type.defaultModel, color = TextMuted) },
            )

            if (slot.type.suggestedModels.isNotEmpty()) {
                Spacer(Modifier.height(6.dp))
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    slot.type.suggestedModels.forEach { modelId ->
                        FilterChip(
                            selected = slot.effectiveModel() == modelId,
                            onClick = {
                                testMessage = null
                                onChange(slot.copy(model = modelId))
                            },
                            label = { Text(modelId, fontSize = 11.sp) },
                        )
                    }
                }
            }

            if (slot.type == ProviderType.CUSTOM_OPENAI) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = slot.customBaseUrl,
                    onValueChange = { onChange(slot.copy(customBaseUrl = it)) },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true,
                    label = { Text("Endpoint HTTPS (/chat/completions)") },
                    placeholder = { Text("https://api.exemplo.com/v1/chat/completions", color = TextMuted) },
                )
            }

            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    enabled = !testing && slot.apiKey.isNotBlank(),
                    onClick = {
                        scope.launch {
                            testing = true
                            testMessage = null
                            val res = batchTranslator.testSingleProvider(slot)
                            testing = false
                            res.onSuccess { msg ->
                                testResultOk = true
                                testMessage = msg
                            }.onFailure { err ->
                                testResultOk = false
                                testMessage = err.message ?: "Falha ao conectar."
                            }
                        }
                    },
                ) {
                    if (testing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(14.dp),
                            strokeWidth = 2.dp,
                            color = CoralAccent,
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Testando...")
                    } else {
                        Text("Testar ${slot.type.shortName}")
                    }
                }
            }

            if (testMessage != null) {
                Spacer(Modifier.height(6.dp))
                Text(
                    text = testMessage ?: "",
                    color = if (testResultOk == true) SuccessGreen else ErrorRed,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                )
            }
        }
    }
}

@Composable
private fun StorageMetricRow(
    label: String,
    value: String,
    highlight: Boolean = false,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = if (highlight) TextPrimary else TextMuted,
            fontSize = 12.sp,
            fontWeight = if (highlight) FontWeight.SemiBold else FontWeight.Normal,
            modifier = Modifier.weight(1f),
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = value,
            color = if (highlight) CoralAccent else TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun SettingsPanel(
    title: String,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(SurfaceCard)
            .border(1.dp, SurfaceBorder, RoundedCornerShape(12.dp))
            .padding(14.dp),
    ) {
        Text(title, color = TextPrimary, fontWeight = FontWeight.SemiBold, fontSize = 15.sp)
        Spacer(Modifier.height(8.dp))
        content()
    }
}

@Composable
private fun ToggleRow(
    label: String,
    hint: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(label, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            Text(hint, color = TextMuted, fontSize = 11.sp, lineHeight = 15.sp)
        }
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}
