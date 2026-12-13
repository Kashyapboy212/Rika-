package app.shilex.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.shilex.android.R
import app.shilex.android.assistant.AssistantViewModel
import app.shilex.android.audio.RikaVoice
import app.shilex.android.audio.VoiceConfig
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Settings → Voice selection: pick among RIKA AI's 6 natural voice styles with instant previews,
 * tune speed/pitch/volume, test the active configuration, and optionally attach an encrypted
 * Google Cloud Text-to-Speech API key.
 */
@Composable
fun VoiceSection(assistant: AssistantViewModel) {
    val config by assistant.voiceConfig.collectAsStateWithLifecycle()
    val previewingId by assistant.previewingVoiceId.collectAsStateWithLifecycle()
    val hasCloudKey by assistant.hasCloudTtsKey.collectAsStateWithLifecycle()
    val cloudStatus by assistant.cloudTtsStatus.collectAsStateWithLifecycle()

    DisposableEffect(Unit) {
        onDispose { assistant.stopVoicePreview() }
    }

    Section(stringResource(R.string.voice_section_title)) {
        Text(
            text = stringResource(R.string.voice_section_subtitle),
            style = MaterialTheme.typography.bodySmall,
            color = Muted,
            modifier = Modifier.padding(top = 8.dp, bottom = 10.dp),
        )

        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            RikaVoice.entries.forEach { voice ->
                val selected = config.profile == voice
                val playing = previewingId == voice.id
                VoiceOptionRow(
                    voice = voice,
                    selected = selected,
                    playing = playing,
                    onSelect = { assistant.selectVoice(voice) },
                    onPreview = { assistant.previewVoice(voice) },
                )
            }
        }

        Spacer(Modifier.height(14.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(8.dp))

        VoiceSliderRow(
            label = stringResource(R.string.voice_speed_label),
            valueLabel = String.format(Locale.US, "%.2f×", config.clampedRate),
            value = config.clampedRate,
            range = VoiceConfig.MIN_RATE..VoiceConfig.MAX_RATE,
            tag = "voice_speed_slider",
            onValueChange = assistant::setSpeechRate,
        )
        VoiceSliderRow(
            label = stringResource(R.string.voice_pitch_label),
            valueLabel = String.format(Locale.US, "%.2f×", config.clampedPitch),
            value = config.clampedPitch,
            range = VoiceConfig.MIN_PITCH..VoiceConfig.MAX_PITCH,
            tag = "voice_pitch_slider",
            onValueChange = assistant::setVoicePitch,
        )
        VoiceSliderRow(
            label = stringResource(R.string.voice_volume_label),
            valueLabel = "${(config.clampedVolume * 100f).roundToInt()}%",
            value = config.clampedVolume,
            range = VoiceConfig.MIN_VOLUME..VoiceConfig.MAX_VOLUME,
            tag = "voice_volume_slider",
            onValueChange = assistant::setVoiceVolume,
        )

        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 6.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            val testingCurrent = previewingId == config.profile.id
            Button(
                onClick = assistant::testCurrentVoice,
                modifier = Modifier.weight(1f).heightIn(min = 48.dp).testTag("test_voice_button"),
            ) {
                Icon(
                    imageVector = if (testingCurrent) Icons.Filled.Close else Icons.Filled.PlayArrow,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    stringResource(
                        if (testingCurrent) R.string.voice_stop_preview_button else R.string.voice_test_button,
                    ),
                )
            }
            TextButton(
                onClick = assistant::resetVoiceDefaults,
                modifier = Modifier.heightIn(min = 48.dp).testTag("reset_voice_button"),
            ) {
                Text(stringResource(R.string.voice_reset_button))
            }
        }

        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        CloudTtsRow(
            enabled = config.useCloudTts && hasCloudKey,
            hasKey = hasCloudKey,
            statusMessage = cloudStatus,
            onToggle = assistant::setUseCloudTts,
            onSaveKey = assistant::saveCloudTtsKey,
            onRemoveKey = assistant::clearCloudTtsKey,
        )
    }
}

@Composable
private fun VoiceOptionRow(
    voice: RikaVoice,
    selected: Boolean,
    playing: Boolean,
    onSelect: () -> Unit,
    onPreview: () -> Unit,
) {
    val shape = MaterialTheme.shapes.small
    val container = if (selected) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f)
    } else {
        MaterialTheme.colorScheme.background.copy(alpha = 0.45f)
    }
    val borderColor = if (selected) Accent else MaterialTheme.colorScheme.outlineVariant
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .clip(shape)
            .background(container, shape)
            .border(if (selected) 1.5.dp else 1.dp, borderColor, shape)
            .clickable(role = Role.RadioButton, onClick = onSelect)
            .padding(start = 6.dp, end = 10.dp, top = 8.dp, bottom = 8.dp)
            .testTag("voice_option_${voice.id}"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(
            selected = selected,
            onClick = onSelect,
        )
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(
                text = voice.title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Text(
                text = voice.description,
                style = MaterialTheme.typography.bodySmall,
                color = Muted,
            )
        }
        val previewDesc = if (playing) {
            "${stringResource(R.string.voice_stop_action)} ${voice.title}"
        } else {
            "${stringResource(R.string.voice_preview_action)} ${voice.title}"
        }
        FilledTonalIconButton(
            onClick = onPreview,
            modifier = Modifier.size(48.dp).testTag("voice_preview_${voice.id}"),
            colors = if (playing) {
                IconButtonDefaults.filledTonalIconButtonColors(
                    containerColor = Accent,
                    contentColor = MaterialTheme.colorScheme.onPrimary,
                )
            } else {
                IconButtonDefaults.filledTonalIconButtonColors()
            },
        ) {
            Icon(
                imageVector = if (playing) Icons.Filled.Close else Icons.Filled.PlayArrow,
                contentDescription = previewDesc,
            )
        }
    }
}

@Composable
private fun VoiceSliderRow(
    label: String,
    valueLabel: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    tag: String,
    onValueChange: (Float) -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(vertical = 2.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
            Text(valueLabel, style = MaterialTheme.typography.labelLarge, color = Accent)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            modifier = Modifier.fillMaxWidth().testTag(tag),
        )
    }
}

@Composable
private fun CloudTtsRow(
    enabled: Boolean,
    hasKey: Boolean,
    statusMessage: String?,
    onToggle: (Boolean) -> Unit,
    onSaveKey: (String) -> Unit,
    onRemoveKey: () -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var draftKey by remember { mutableStateOf("") }

    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        SwitchRow(
            title = stringResource(R.string.voice_cloud_title),
            detail = stringResource(R.string.voice_cloud_detail),
            checked = enabled,
            enabled = hasKey,
            onChange = onToggle,
        )
        if (editing) {
            OutlinedTextField(
                value = draftKey,
                onValueChange = { draftKey = it },
                label = { Text(stringResource(R.string.voice_cloud_key_label)) },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                modifier = Modifier.fillMaxWidth().testTag("cloud_tts_key_input"),
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                horizontalArrangement = Arrangement.End,
            ) {
                TextButton(
                    onClick = { editing = false; draftKey = "" },
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.voice_cloud_cancel))
                }
                Spacer(Modifier.width(8.dp))
                Button(
                    enabled = draftKey.isNotBlank(),
                    onClick = {
                        onSaveKey(draftKey)
                        draftKey = ""
                        editing = false
                    },
                    modifier = Modifier.heightIn(min = 48.dp).testTag("cloud_tts_save_button"),
                ) {
                    Text(stringResource(R.string.voice_cloud_save))
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = statusMessage ?: if (hasKey) stringResource(R.string.voice_cloud_key_saved) else "",
                    style = MaterialTheme.typography.bodySmall,
                    color = Muted,
                    modifier = Modifier.weight(1f),
                )
                if (hasKey) {
                    TextButton(
                        onClick = onRemoveKey,
                        modifier = Modifier.heightIn(min = 48.dp).testTag("cloud_tts_remove_button"),
                    ) {
                        Text(stringResource(R.string.voice_cloud_remove))
                    }
                    TextButton(
                        onClick = { editing = true },
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(stringResource(R.string.voice_cloud_replace))
                    }
                } else {
                    TextButton(
                        onClick = { editing = true },
                        modifier = Modifier.heightIn(min = 48.dp).testTag("cloud_tts_add_button"),
                    ) {
                        Text(stringResource(R.string.voice_cloud_add))
                    }
                }
            }
        }
    }
}
