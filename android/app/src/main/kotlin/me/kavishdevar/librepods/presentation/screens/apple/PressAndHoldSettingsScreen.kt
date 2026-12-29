/*
    LibrePods - AirPods liberated from Apple’s ecosystem
    Copyright (C) 2025 LibrePods contributors

    This program is free software: you can redistribute it and/or modify
    it under the terms of the GNU General Public License as published by
    the Free Software Foundation, either version 3 of the License, or
    any later version.

    This program is distributed in the hope that it will be useful,
    but WITHOUT ANY WARRANTY; without even the implied warranty of
    MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
    GNU General Public License for more details.

    You should have received a copy of the GNU General Public License
    along with this program.  If not, see <https://www.gnu.org/licenses/>.
*/

package me.kavishdevar.librepods.presentation.screens.apple

import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import kotlin.experimental.and
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.data.StemAction
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.AppleDevice
import me.kavishdevar.librepods.core.devices.BaseCapability
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.pixel.VoiceAssistants
import me.kavishdevar.librepods.services.bluetooth.HeadTrackerLink
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItemOrientation
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.viewmodel.AppleViewModel

@Composable
fun LongPress(
    viewModel: AppleViewModel,
    name: String,
    navigateBack: (() -> Unit)?
) {
    val uiState by viewModel.uiState.collectAsState()

    val state = uiState.state
    val settings = uiState.settings

    val rawModesByte = state.controlStates[ControlCommandIdentifier.LISTENING_MODE_CONFIGS]?.getOrNull(0)?.toInt() ?: 0
    val supportsAdaptive = AirPodsSpecs.getSpec(uiState.metadata.model).baseCapabilities
        .contains(BaseCapability.ADAPTIVE_AUDIO)
    val effectiveModesByte = AppleDevice.resolveListeningModeConfigs(rawModesByte, supportsAdaptive)


    val longPressAction = if (name == stringResource(R.string.left)) settings.leftLongPressAction else settings.rightLongPressAction

    val scrollState = rememberScrollState()

    // ik enum would take like 1 minute to implement, idc
    val side = if (name == stringResource(R.string.left)) "left" else "right"

    StyledScaffold(
        title = name,
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column (
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(top = 8.dp)
                .padding(horizontal = 16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            StyledList {
                styledListItem(
                    contentText = stringResource(R.string.listening_mode),
                    selected = longPressAction == StemAction.CYCLE_listening_mode_MODES,
                    onClick = {
                        viewModel.setLongPressAction(
                            side,
                            StemAction.CYCLE_listening_mode_MODES
                        )
                    }
                )

                styledListItem(
                    contentText = stringResource(R.string.digital_assistant),
                    selected = longPressAction == StemAction.DIGITAL_ASSISTANT,
                    onClick = {
                        viewModel.setLongPressAction(
                            side,
                            StemAction.DIGITAL_ASSISTANT
                        )
                    }
                )
            }

            if (longPressAction == StemAction.CYCLE_listening_mode_MODES) {
                Spacer(modifier = Modifier.height(32.dp))

                val currentByte = effectiveModesByte

                StyledList(
                    title = stringResource(R.string.listening_mode),
                    description = stringResource(R.string.press_and_hold_listening_mode_description)
                ) {
                    if (state.controlStates[ControlCommandIdentifier.ALLOW_OFF_OPTION]?.getOrNull(0) == 1.toByte()) {
                        styledListItem(
                            contentText = stringResource(R.string.off),
                            supportingText = stringResource(R.string.listening_mode_off_description),
                            selected = (currentByte and 0x01) != 0,
                            onClick = {
                                viewModel.toggleListeningMode(0x01)
                            },
                            orientation = StyledListItemOrientation.Vertical,
                            leadingContent = {
                                Box(
                                    modifier = Modifier.size(42.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_qs_off),
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(28.dp)
                                    )
                                }
                            }
                        )
                    }

                    styledListItem(
                        contentText = stringResource(R.string.transparency),
                        supportingText = stringResource(R.string.listening_mode_transparency_description),
                        selected = (currentByte and 0x04) != 0,
                        onClick = {
                            viewModel.toggleListeningMode(0x04)
                        },
                        orientation = StyledListItemOrientation.Vertical,
                        leadingContent = {
                            Icon(
                                painter = painterResource(R.drawable.ic_transparency),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .height(42.dp)
                                    .wrapContentWidth()
                            )
                        }
                    )

                    styledListItem(
                        contentText = stringResource(R.string.adaptive),
                        supportingText = stringResource(R.string.listening_mode_adaptive_description),
                        selected = (currentByte and 0x08) != 0,
                        onClick = {
                            viewModel.toggleListeningMode(0x08)
                        },
                        orientation = StyledListItemOrientation.Vertical,
                        leadingContent = {
                            Icon(
                                painter = painterResource(R.drawable.ic_adaptive),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .height(42.dp)
                                    .wrapContentWidth()
                            )
                        }
                    )

                    styledListItem(
                        contentText = stringResource(R.string.noise_cancellation),
                        supportingText = stringResource(R.string.listening_mode_noise_cancellation_description),
                        selected = (currentByte and 0x02) != 0,
                        onClick = {
                            viewModel.toggleListeningMode(0x02)
                        },
                        orientation = StyledListItemOrientation.Vertical,
                        leadingContent = {
                            Icon(
                                painter = painterResource(R.drawable.ic_noise_cancellation),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier
                                    .height(42.dp)
                                    .wrapContentWidth()
                            )
                        }
                    )
                }
            }
            if (longPressAction == StemAction.DIGITAL_ASSISTANT) {
                Spacer(modifier = Modifier.height(32.dp))
                AssistantChoice()
            }
            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }
}

/** One choice for both buds. */
@Composable
private fun AssistantChoice() {
    val context = LocalContext.current
    val prefs = remember { PixelPrefsRepository.getInstance(context) }
    val config by prefs.config.collectAsState()
    val installed = remember { VoiceAssistants.installed(context) }
    val helper by HeadTrackerLink.isReady.collectAsState(initial = false)
    val chosen = remember(config.assistant) { VoiceAssistants.chosen(context, config.assistant) }

    StyledList(
        title = stringResource(R.string.digital_assistant),
        description = stringResource(R.string.assistant_desc)
    ) {
        installed.forEach { assistant ->
            styledListItem(
                contentText = assistant.name,
                supportingText = if (VoiceAssistants.isGemini(assistant)) {
                    stringResource(if (helper) R.string.assistant_gemini_window else R.string.assistant_gemini_app)
                } else null,
                selected = assistant.packageName == chosen?.packageName,
                onClick = { prefs.update { it.copy(assistant = assistant.packageName) } },
                leadingContent = {
                    Image(
                        bitmap = remember(assistant.packageName) { assistant.icon.toBitmap(96, 96).asImageBitmap() },
                        contentDescription = null,
                        modifier = Modifier.size(32.dp)
                    )
                }
            )
        }
    }
    Spacer(modifier = Modifier.height(16.dp))
    StyledList {
        chosen?.let { assistant ->
            styledListItem(
                contentText = stringResource(R.string.assistant_try),
                onClick = { VoiceAssistants.open(context, assistant.packageName) }
            )
        }
        styledListItem(
            contentText = stringResource(R.string.assistant_settings),
            onClick = {
                try {
                    context.startActivity(Intent(Settings.ACTION_VOICE_INPUT_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    context.startActivity(Intent(Settings.ACTION_SETTINGS))
                }
            }
        )
    }
}
