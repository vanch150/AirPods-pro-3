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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import kotlinx.coroutines.delay
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.core.bluetooth.aacp.types.ControlCommandIdentifier
import me.kavishdevar.librepods.core.bluetooth.att.ATTHandle
import me.kavishdevar.librepods.core.devices.AirPodsSpecs
import me.kavishdevar.librepods.core.devices.BaseCapability
import me.kavishdevar.librepods.presentation.components.primitives.StyledButton
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledListItem
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.StyledSlider
import me.kavishdevar.librepods.presentation.components.primitives.StyledToggle
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.icons.LocalIcons
import me.kavishdevar.librepods.presentation.viewmodel.AppleViewModel
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.milliseconds

@Composable
fun AccessibilitySettingsScreen(
    viewModel: AppleViewModel,
    navigateBack: (() -> Unit)?,
    navigateToTransparencyCustomization: () -> Unit
) {
    val uiState by viewModel.uiState.collectAsState()

    val state = uiState.state
    val metadata = uiState.metadata

    val hearingAidEnabled =
        state.controlStates[ControlCommandIdentifier.HEARING_AID]?.getOrNull(
            1
        )
            ?.toInt() == 1 && state.controlStates[ControlCommandIdentifier.HEARING_AID]?.getOrNull(
            0
        )?.toInt() == 1

    StyledScaffold(
        title = stringResource(R.string.accessibility),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            val pressSpeedOptions = mapOf(
                0.toByte() to stringResource(R.string.default_option),
                1.toByte() to stringResource(R.string.slower),
                2.toByte() to stringResource(R.string.slowest)
            )

            val selectedPressSpeedValue =
                state.controlStates[ControlCommandIdentifier.DOUBLE_CLICK_INTERVAL]?.getOrNull(
                    0
                )
            var selectedPressSpeed by remember(selectedPressSpeedValue) {
                mutableStateOf(
                    pressSpeedOptions[selectedPressSpeedValue] ?: pressSpeedOptions[0]
                )
            }

            val pressAndHoldDurationOptions = mapOf(
                0.toByte() to stringResource(R.string.default_option),
                1.toByte() to stringResource(R.string.shorter),
                2.toByte() to stringResource(R.string.shortest)
            )

            val selectedPressAndHoldDurationValue =
                state.controlStates[ControlCommandIdentifier.CLICK_HOLD_INTERVAL]?.getOrNull(
                    0
                )
            var selectedPressAndHoldDuration by remember(selectedPressAndHoldDurationValue) {
                mutableStateOf(
                    pressAndHoldDurationOptions[selectedPressAndHoldDurationValue]
                        ?: pressAndHoldDurationOptions[0]
                )
            }

            val volumeSwipeSpeedOptions = mapOf(
                1.toByte() to stringResource(R.string.default_option),
                2.toByte() to stringResource(R.string.longer),
                3.toByte() to stringResource(R.string.longest)
            )
            val selectedVolumeSwipeSpeedValue =
                state.controlStates[ControlCommandIdentifier.VOLUME_SWIPE_INTERVAL]?.getOrNull(
                    0
                )
            var selectedVolumeSwipeSpeed by remember(selectedVolumeSwipeSpeedValue) {
                mutableStateOf(
                    volumeSwipeSpeedOptions[selectedVolumeSwipeSpeedValue]
                        ?: volumeSwipeSpeedOptions[1]
                )
            }

            StyledList(
                title = stringResource(R.string.press_speed),
                description = stringResource(R.string.press_speed_description)
            ) {
                pressSpeedOptions.forEach { (value, label) ->
                    styledListItem(
                        contentText = label,
                        selected = selectedPressSpeed == label,
                        onClick = {
                            selectedPressSpeed = label

                            viewModel.setControlCommand(
                                identifier = ControlCommandIdentifier.DOUBLE_CLICK_INTERVAL,
                                value = value
                            )
                        }
                    )
                }
            }

            StyledList(
                title = stringResource(R.string.press_and_hold_duration),
                description = stringResource(R.string.press_and_hold_duration_description)
            ) {
                pressAndHoldDurationOptions.forEach { (value, label) ->
                    styledListItem(
                        contentText = label,
                        selected = selectedPressAndHoldDuration == label,
                        onClick = {
                            selectedPressAndHoldDuration = label

                            viewModel.setControlCommand(
                                identifier = ControlCommandIdentifier.CLICK_HOLD_INTERVAL,
                                value = value
                            )
                        }
                    )
                }
            }

            StyledToggle(
                title = stringResource(R.string.listening_mode),
                label = stringResource(R.string.noise_cancellation_single_airpod),
                description = stringResource(R.string.noise_cancellation_single_airpod_description),
                checked = state.controlStates[ControlCommandIdentifier.ONE_BUD_ANC_MODE]?.getOrNull(
                    0
                ) == 0x01.toByte(),
                onCheckedChange = {
                    viewModel.setControlCommand(
                        ControlCommandIdentifier.ONE_BUD_ANC_MODE, it
                    )
                }
            )

            if (AirPodsSpecs.getSpec(metadata.model).baseCapabilities.contains(BaseCapability.LOUD_SOUND_REDUCTION) && uiState.vendorIdHook) {
                StyledToggle(
                    label = stringResource(R.string.loud_sound_reduction),
                    description = stringResource(R.string.loud_sound_reduction_description),
                    checked = state.loudSoundReductionEnabled,
                    onCheckedChange = {
                        viewModel.writeATTCharacteristic(
                            ATTHandle.LOUD_SOUND_REDUCTION,
                            if (it) byteArrayOf(0x01) else byteArrayOf(0x00)
                        )
                    }
                )
            }

            if (!hearingAidEnabled && uiState.vendorIdHook) {
                StyledListItem(
                    contentText = stringResource(R.string.customize_transparency_mode),
                    onClick = navigateToTransparencyCustomization
                )
            }

            val rawToneVolume = state.controlStates[ControlCommandIdentifier.CHIME_VOLUME]
                ?.getOrNull(0)
                ?.toInt()
                ?.and(0xFF)
                ?.coerceIn(15, 100)
                ?.toFloat() ?: 75f
            var toneVolumeValue by remember(rawToneVolume) { mutableFloatStateOf(rawToneVolume) }
            var toneUserAdjusted by remember { mutableStateOf(false) }

            LaunchedEffect(toneVolumeValue, toneUserAdjusted) {
                if (!toneUserAdjusted) return@LaunchedEffect
                delay(100.milliseconds)
                viewModel.setControlCommand(
                    ControlCommandIdentifier.CHIME_VOLUME,
                    byteArrayOf(toneVolumeValue.roundToInt().coerceIn(15, 100).toByte(), 0x50)
                )
                toneUserAdjusted = false
            }

            StyledSlider(
                label = stringResource(R.string.tone_volume),
                description = if (toneVolumeValue > 80f) stringResource(R.string.tone_volume_above_recommended_description) else stringResource(R.string.tone_volume_description),
                value = toneVolumeValue,
                onValueChange = {
                    toneVolumeValue = it
                    toneUserAdjusted = true
                },
                valueRange = 15f..100f,
                snapPoints = listOf(80f),
                startImageVector = LocalIcons.current.SpeakerMin,
                endImageVector = LocalIcons.current.SpeakerMax,
                independent = true
            )

            if (AirPodsSpecs.getSpec(metadata.model).baseCapabilities.contains(BaseCapability.SWIPE_FOR_VOLUME)) {
                val volumeSwipeEnabled =
                    state.controlStates[ControlCommandIdentifier.VOLUME_SWIPE_MODE]?.getOrNull(
                        0
                    )?.toInt() == 0x01
                StyledToggle(
                    label = stringResource(R.string.volume_control),
                    description = stringResource(R.string.volume_control_description),
                    checked = volumeSwipeEnabled,
                    onCheckedChange = {
                        viewModel.setControlCommand(
                            ControlCommandIdentifier.VOLUME_SWIPE_MODE, it
                        )
                    }
                )

                StyledList(
                    title = stringResource(R.string.volume_swipe_speed),
                    description = stringResource(R.string.volume_swipe_speed_description)
                ) {
                    volumeSwipeSpeedOptions.forEach { (value, label) ->
                        styledListItem(
                            contentText = label,
                            selected = selectedVolumeSwipeSpeed == label,
                            onClick = {
                                selectedVolumeSwipeSpeed = label

                                viewModel.setControlCommand(
                                    identifier = ControlCommandIdentifier.VOLUME_SWIPE_INTERVAL,
                                    value = value
                                )
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }
}
