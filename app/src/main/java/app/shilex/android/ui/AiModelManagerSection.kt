package app.shilex.android.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.ai.AiModelCatalog
import app.shilex.android.ai.AiModelInfo
import app.shilex.android.ai.AiProvider
import app.shilex.android.assistant.AiConnectionStatus
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.data.Settings as AppSettings

/**
 * Settings sections for Multi-Provider AI Model Manager, Model Selection & Capability Detection,
 * Secure API Key Configuration, Screen Control Settings, and Background Service Controls.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AiModelManagerSettings(assistant: AssistantViewModel) {
    val context = LocalContext.current
    val activeProvider by assistant.activeProvider.collectAsStateWithLifecycle()
    val providerStates by assistant.providerStates.collectAsStateWithLifecycle()
    val liveChoice by assistant.liveModelChoice.collectAsStateWithLifecycle()
    val effectiveLive by assistant.effectiveLiveModel.collectAsStateWithLifecycle()
    val screenAssist by assistant.screenAssistant.collectAsStateWithLifecycle()
    val intervalMs by assistant.continuousIntervalMs.collectAsStateWithLifecycle()
    val serviceRunning by assistant.backgroundServiceRunning.collectAsStateWithLifecycle()

    // Provider currently being viewed/edited in Settings (defaults to the active provider).
    var inspectedProviderId by rememberSaveable { mutableStateOf(activeProvider.id) }
    val inspectedProvider = AiProvider.fromId(inspectedProviderId)
    val ui = providerStates[inspectedProvider]

    var keyDraft by rememberSaveable(inspectedProviderId) { mutableStateOf("") }
    var showKey by rememberSaveable(inspectedProviderId) { mutableStateOf(false) }
    var customUrlDraft by rememberSaveable(inspectedProviderId) {
        mutableStateOf(ui?.customUrl ?: AiProvider.CUSTOM.defaultBaseUrl)
    }
    var customModelDraft by rememberSaveable(inspectedProviderId) { mutableStateOf("") }
    var validationProblem by rememberSaveable(inspectedProviderId) { mutableStateOf<String?>(null) }
    var showModelDialog by remember { mutableStateOf(false) }
    var showLiveModelDialog by remember { mutableStateOf(false) }

    // 1. AI MODEL MANAGER
    Section("AI Model Manager") {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Text(
                "Active provider powers Screen Understanding, Task Planner, and non-local AI turns.",
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                AiProvider.entries.forEach { provider ->
                    val isSelectedTab = provider == inspectedProvider
                    val isDefault = provider == activeProvider
                    val hasKey = providerStates[provider]?.hasKey == true
                    val chipModifier = Modifier
                        .heightIn(min = 48.dp)
                        .testTag("settings_provider_chip_${provider.id}")
                    if (isSelectedTab) {
                        Button(onClick = { inspectedProviderId = provider.id }, modifier = chipModifier) {
                            Text(if (isDefault) "${provider.shortName} ★" else provider.shortName)
                        }
                    } else {
                        OutlinedButton(onClick = { inspectedProviderId = provider.id }, modifier = chipModifier) {
                            val badge = when {
                                isDefault -> "${provider.shortName} ★"
                                hasKey -> "${provider.shortName} ✓"
                                else -> provider.shortName
                            }
                            Text(badge)
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(inspectedProvider.displayName, style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (activeProvider == inspectedProvider) {
                            "Currently active default provider across RIKA"
                        } else {
                            "Tap Set Default to switch RIKA's active brain to ${inspectedProvider.shortName}"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (activeProvider == inspectedProvider) StatusGranted else Muted,
                    )
                }
                if (activeProvider != inspectedProvider) {
                    FilledTonalButton(
                        onClick = { assistant.setActiveProvider(inspectedProvider) },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_set_default_provider_button"),
                    ) {
                        Text("Set Default")
                    }
                } else {
                    Pill("Active", StatusGranted)
                }
            }

            if (inspectedProvider == AiProvider.CUSTOM) {
                OutlinedTextField(
                    value = customUrlDraft,
                    onValueChange = {
                        customUrlDraft = it
                        validationProblem = null
                    },
                    label = { Text("OpenAI-compatible Base URL") },
                    placeholder = { Text("https://openrouter.ai/api/v1") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth().testTag("settings_custom_url_input"),
                )
            }
        }
    }

    // 2. MODEL SELECTION & CAPABILITY DETECTION
    Section("Model Selection") {
        if (ui != null) {
            InfoRow(
                "Default ${inspectedProvider.shortName} model",
                ui.selectedModel,
            ) {
                TextButton(
                    onClick = { showModelDialog = true },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("settings_select_provider_model_button"),
                ) {
                    Text("Choose")
                }
            }

            val caps = ui.selectedCapabilities
            Column(Modifier.fillMaxWidth().padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("Detected Capabilities", style = MaterialTheme.typography.labelLarge, color = Muted)
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    caps.summaryBadges().forEach { (label, supported) ->
                        Pill(
                            text = if (supported) "$label ✓" else "$label — No",
                            color = if (supported) StatusGranted else Muted,
                            dot = supported,
                        )
                    }
                }
                Text(caps.voiceNote, style = MaterialTheme.typography.bodySmall, color = Muted)
            }

            if (inspectedProvider == AiProvider.GEMINI) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
                InfoRow(
                    "Gemini Live Voice model",
                    if (liveChoice.isBlank()) "Auto ($effectiveLive)" else liveChoice,
                ) {
                    TextButton(
                        onClick = { showLiveModelDialog = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_live_model_button"),
                    ) { Text("Select") }
                }
            }
        }

        if (showModelDialog && ui != null) {
            CapabilityModelPickerDialog(
                provider = inspectedProvider,
                models = ui.models,
                selectedModel = ui.selectedModel,
                customModelDraft = customModelDraft,
                onCustomModelDraftChange = { customModelDraft = it },
                onSelect = { modelId ->
                    assistant.selectProviderModel(inspectedProvider, modelId)
                    showModelDialog = false
                },
                onDismiss = { showModelDialog = false },
            )
        }

        if (showLiveModelDialog) {
            val liveOptions = assistant.availableLiveModels()
            AlertDialog(
                onDismissRequest = { showLiveModelDialog = false },
                title = { Text("Select Live Voice model") },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState())) {
                        Row(
                            Modifier.fillMaxWidth().clickable {
                                assistant.setLiveModel("")
                                showLiveModelDialog = false
                            }.padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = liveChoice.isBlank(), onClick = {
                                assistant.setLiveModel("")
                                showLiveModelDialog = false
                            })
                            Spacer(Modifier.width(8.dp))
                            Text("Auto (newest Live Voice model)", style = MaterialTheme.typography.bodyMedium)
                        }
                        liveOptions.forEach { m ->
                            Row(
                                Modifier.fillMaxWidth().clickable {
                                    assistant.setLiveModel(m)
                                    showLiveModelDialog = false
                                }.padding(vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                RadioButton(selected = liveChoice == m, onClick = {
                                    assistant.setLiveModel(m)
                                    showLiveModelDialog = false
                                })
                                Spacer(Modifier.width(8.dp))
                                Text(m, style = MaterialTheme.typography.bodyMedium)
                            }
                        }
                    }
                },
                confirmButton = { TextButton(onClick = { showLiveModelDialog = false }) { Text("Close") } },
            )
        }
    }

    // 3. API KEY CONFIGURATION
    Section("API Key Configuration") {
        if (ui != null) {
            Column(
                Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text("${inspectedProvider.shortName} key status", style = MaterialTheme.typography.titleMedium)
                        Text(
                            if (ui.hasKey) "Encrypted on device: ${ui.maskedKey}" else if (inspectedProvider.requiresKey) "Not configured" else "Optional for local Custom servers",
                            style = MaterialTheme.typography.bodySmall,
                            color = Muted,
                        )
                    }
                    if (inspectedProvider.helpUrl.isNotBlank()) {
                        TextButton(onClick = {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(inspectedProvider.helpUrl)))
                        }) {
                            Text("Get Key")
                        }
                    }
                }

                OutlinedTextField(
                    value = keyDraft,
                    onValueChange = {
                        keyDraft = it
                        validationProblem = null
                    },
                    label = { Text(inspectedProvider.keyLabel) },
                    placeholder = { Text(inspectedProvider.keyHint) },
                    singleLine = true,
                    visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    trailingIcon = {
                        TextButton(
                            onClick = { showKey = !showKey },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("settings_api_key_toggle_visibility"),
                        ) {
                            Text(if (showKey) "Hide" else "Show")
                        }
                    },
                    modifier = Modifier.fillMaxWidth().testTag("settings_provider_key_input"),
                )

                validationProblem?.let { err ->
                    Text(err, style = MaterialTheme.typography.bodySmall, color = StatusMissing)
                }

                val (dotColor, statusMsg) = when (val st = ui.status) {
                    AiConnectionStatus.Untested -> StatusOptional to if (ui.hasKey) "Saved in Android Keystore. Tap Test Connection to verify." else "Enter a key above or test custom endpoint."
                    AiConnectionStatus.Testing -> Accent to "Testing connection & discovering models…"
                    is AiConnectionStatus.Connected -> StatusGranted to st.summary
                    is AiConnectionStatus.Error -> StatusMissing to st.message
                }
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Box(Modifier.size(10.dp).background(dotColor, CircleShape))
                    Text(statusMsg, style = MaterialTheme.typography.bodySmall, color = Muted)
                }

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Button(
                        enabled = (keyDraft.isNotBlank() || !inspectedProvider.requiresKey) && ui.status != AiConnectionStatus.Testing,
                        onClick = {
                            val err = assistant.saveProviderKey(inspectedProvider, keyDraft, customUrlDraft)
                            validationProblem = err
                            if (err == null) keyDraft = ""
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_save_provider_key_button"),
                    ) {
                        Text("Save Key")
                    }
                    OutlinedButton(
                        enabled = (ui.hasKey || keyDraft.isNotBlank() || !inspectedProvider.requiresKey) && ui.status != AiConnectionStatus.Testing,
                        onClick = {
                            if (inspectedProvider == AiProvider.CUSTOM) {
                                val urlErr = assistant.setCustomApiBaseUrl(customUrlDraft)
                                if (urlErr != null) {
                                    validationProblem = urlErr
                                    return@OutlinedButton
                                }
                            }
                            assistant.testProviderConnection(inspectedProvider, keyDraft, customUrlDraft)
                        },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("settings_provider_test_button"),
                    ) {
                        Text(if (ui.status == AiConnectionStatus.Testing) "Testing…" else "Test Connection")
                    }
                    if (ui.hasKey) {
                        TextButton(
                            onClick = {
                                assistant.removeProviderKey(inspectedProvider)
                                keyDraft = ""
                                validationProblem = null
                            },
                            modifier = Modifier.heightIn(min = 48.dp).testTag("settings_remove_provider_key_button"),
                        ) {
                            Text("Remove Key", color = StatusMissing)
                        }
                    }
                }
            }
        }
    }

    // 4. SCREEN CONTROL SETTINGS
    Section("Screen Control Settings") {
        val prefs = remember { AppSettings(context) }
        var watchOn by remember { mutableStateOf(prefs.liveScreenWatchChanges) }
        SwitchRow(
            "Continuous screen analysis",
            "Automatically check screen changes while Screen Understanding is running (diff-filtered to minimize battery & API usage).",
            watchOn || screenAssist.watchChanges,
        ) { enabled ->
            watchOn = enabled
            assistant.setScreenWatchChanges(enabled)
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Analysis check interval (battery optimization)", style = MaterialTheme.typography.titleMedium)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                listOf(3_000L to "3s", 4_000L to "4s", 8_000L to "8s", 12_000L to "12s").forEach { (ms, label) ->
                    val chosen = intervalMs == ms
                    if (chosen) {
                        Button(onClick = { assistant.setContinuousScreenIntervalMs(ms) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(label)
                        }
                    } else {
                        OutlinedButton(onClick = { assistant.setContinuousScreenIntervalMs(ms) }, modifier = Modifier.heightIn(min = 48.dp)) {
                            Text(label)
                        }
                    }
                }
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f))
        InfoRow("Default assistant", "Long-press Home or swipe from a corner to talk.") {
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_MANAGE_DEFAULT_APPS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }) { Text("Open") }
        }
    }

    // 5. BACKGROUND SERVICE SETTINGS
    Section("Background Service Settings") {
        Column(Modifier.fillMaxWidth().padding(vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).background(if (serviceRunning) StatusGranted else Muted, CircleShape))
                Column(Modifier.weight(1f)) {
                    Text("Foreground Voice & Agent Service", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (serviceRunning) "Running with persistent Android foreground notification" else "Idle — starts automatically on wake word, speech, or screen capture",
                        style = MaterialTheme.typography.bodySmall,
                        color = Muted,
                    )
                }
            }
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilledTonalButton(
                    enabled = !serviceRunning,
                    onClick = assistant::startBackgroundService,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("settings_service_start_button"),
                ) {
                    Text("Start Service")
                }
                OutlinedButton(
                    enabled = serviceRunning,
                    onClick = assistant::stopBackgroundService,
                    modifier = Modifier.heightIn(min = 48.dp).testTag("settings_service_stop_button"),
                ) {
                    Text("Stop Service", color = if (serviceRunning) StatusMissing else Muted)
                }
            }
        }
    }
}

@Composable
private fun CapabilityModelPickerDialog(
    provider: AiProvider,
    models: List<AiModelInfo>,
    selectedModel: String,
    customModelDraft: String,
    onCustomModelDraftChange: (String) -> Unit,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Select ${provider.shortName} Model") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                models.forEach { info ->
                    val selected = info.id == selectedModel
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .border(
                                1.dp,
                                if (selected) Accent else MaterialTheme.colorScheme.outlineVariant,
                                MaterialTheme.shapes.small,
                            )
                            .clickable { onSelect(info.id) }
                            .padding(10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(selected = selected, onClick = { onSelect(info.id) })
                        Spacer(Modifier.width(6.dp))
                        Column(Modifier.weight(1f)) {
                            Text(info.displayName, style = MaterialTheme.typography.bodyMedium)
                            val capSummary = buildString {
                                if (info.capabilities.textUnderstanding) append("Text ")
                                if (info.capabilities.imageUnderstanding) append("· Vision ")
                                if (info.capabilities.screenAnalysis) append("· Screen ")
                                if (info.capabilities.voiceInteraction) append("· Live Voice ")
                                if (info.capabilities.toolCalling) append("· Tools")
                            }.trim()
                            Text(capSummary, style = MaterialTheme.typography.bodySmall, color = Muted)
                        }
                        if (selected) Icon(Icons.Filled.Check, contentDescription = null, tint = Accent, modifier = Modifier.size(18.dp))
                    }
                }
                OutlinedTextField(
                    value = customModelDraft,
                    onValueChange = onCustomModelDraftChange,
                    label = { Text("Or enter exact model ID") },
                    placeholder = { Text(AiModelCatalog.defaultModelFor(provider)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                if (customModelDraft.isNotBlank()) {
                    FilledTonalButton(
                        onClick = { onSelect(customModelDraft.trim()) },
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    ) {
                        Text("Use \"${customModelDraft.trim()}\"")
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
