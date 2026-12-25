package me.kavishdevar.librepods.presentation.screens.pixel

import android.content.Intent
import android.content.pm.PackageManager
import android.provider.Settings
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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.ToggleButton
import androidx.compose.material3.ToggleButtonDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.kavishdevar.librepods.R
import me.kavishdevar.librepods.pixel.AirPodsRuntimeHub
import me.kavishdevar.librepods.pixel.AppListeningRule
import me.kavishdevar.librepods.pixel.ListeningPreset
import me.kavishdevar.librepods.pixel.PixelPrefsRepository
import me.kavishdevar.librepods.presentation.components.primitives.StyledList
import me.kavishdevar.librepods.presentation.components.primitives.StyledScaffold
import me.kavishdevar.librepods.presentation.components.primitives.styledListItem
import me.kavishdevar.librepods.presentation.components.primitives.styledToggle
import me.kavishdevar.librepods.presentation.icons.LocalIcons
import me.kavishdevar.librepods.services.LibrePodsAccessibilityService

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AutomationsScreen(
    navigateBack: (() -> Unit)?
) {
    val context = LocalContext.current
    val pixelPrefs = remember { PixelPrefsRepository.getInstance(context) }
    val config by pixelPrefs.config.collectAsState()
    val accessibilityService by LibrePodsAccessibilityService.instance.collectAsState()
    val scrollState = rememberScrollState()

    var showAddAppSheet by remember { mutableStateOf(false) }

    StyledScaffold(
        title = stringResource(R.string.automations_title),
        navigateBack = navigateBack
    ) { topPadding, bottomPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(scrollState)
                .padding(horizontal = 16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Spacer(modifier = Modifier.height(topPadding))

            // 1. Smart Presets section
            StyledList(
                title = stringResource(R.string.presets_title),
                description = stringResource(R.string.presets_description)
            ) {
                ListeningPreset.entries.forEach { preset ->
                    styledListItem(
                        contentText = stringResource(preset.titleRes),
                        supportingText = stringResource(preset.subtitleRes),
                        selected = config.activePresetId == preset.id,
                        onClick = {
                            AirPodsRuntimeHub.applyPreset(context, preset)
                        }
                    )
                }
            }

            // 2. Auto listening mode when putting AirPods in ears
            StyledList(
                title = stringResource(R.string.auto_ear_insert_title),
                description = stringResource(R.string.auto_ear_insert_desc)
            ) {
                val options: List<Pair<Int?, Int>> = listOf(
                    null to R.string.auto_ear_insert_none,
                    2 to R.string.noise_cancellation,
                    3 to R.string.transparency,
                    4 to R.string.adaptive
                )
                options.forEach { (modeValue, labelRes) ->
                    styledListItem(
                        contentText = stringResource(labelRes),
                        selected = config.autoModeOnEarInsert == modeValue,
                        onClick = {
                            pixelPrefs.update { it.copy(autoModeOnEarInsert = modeValue) }
                        }
                    )
                }
            }

            // 3. Foreground App Automations
            if (accessibilityService == null) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.secondaryContainer
                    ),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        Text(
                            text = stringResource(R.string.automations_a11y_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Text(
                            text = stringResource(R.string.automations_a11y_desc),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                        Button(
                            onClick = {
                                context.startActivity(
                                    Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                )
                            },
                            shapes = ButtonDefaults.shapes()
                        ) {
                            Text(stringResource(R.string.open_accessibility_settings))
                        }
                    }
                }
            }

            StyledList(
                title = stringResource(R.string.app_rules_title),
                description = stringResource(R.string.app_rules_description)
            ) {
                styledToggle(
                    label = stringResource(R.string.app_rules_enable),
                    checked = config.appAutomationsEnabled,
                    onCheckedChange = { enabled ->
                        pixelPrefs.update { it.copy(appAutomationsEnabled = enabled) }
                    }
                )
                styledToggle(
                    label = stringResource(R.string.app_rules_restore_on_exit),
                    description = stringResource(R.string.app_rules_restore_on_exit_desc),
                    checked = config.restoreModeOnAppExit,
                    onCheckedChange = { restore ->
                        pixelPrefs.update { it.copy(restoreModeOnAppExit = restore) }
                    }
                )
            }

            // Per-app rules cards
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                config.appRules.forEach { rule ->
                    AppRuleCard(
                        rule = rule,
                        onToggle = { enabled ->
                            pixelPrefs.update { cfg ->
                                cfg.copy(
                                    appRules = cfg.appRules.map {
                                        if (it.packageName == rule.packageName) it.copy(enabled = enabled) else it
                                    }
                                )
                            }
                        },
                        onCycleMode = { nextMode ->
                            pixelPrefs.update { cfg ->
                                cfg.copy(
                                    appRules = cfg.appRules.map {
                                        if (it.packageName == rule.packageName) it.copy(listeningMode = nextMode) else it
                                    }
                                )
                            }
                        },
                        onDelete = {
                            pixelPrefs.update { cfg ->
                                cfg.copy(appRules = cfg.appRules.filterNot { it.packageName == rule.packageName })
                            }
                        }
                    )
                }

                FilledTonalButton(
                    onClick = { showAddAppSheet = true },
                    shapes = ButtonDefaults.shapes(),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(stringResource(R.string.app_rules_add_app))
                }
            }

            Spacer(modifier = Modifier.height(bottomPadding))
        }
    }

    if (showAddAppSheet) {
        AddAppRuleBottomSheet(
            existingPackages = config.appRules.map { it.packageName }.toSet(),
            onDismiss = { showAddAppSheet = false },
            onSelectApp = { pkg, label ->
                pixelPrefs.update { cfg ->
                    cfg.copy(
                        appRules = cfg.appRules + AppListeningRule(
                            packageName = pkg,
                            appLabel = label,
                            listeningMode = 2,
                            enabled = true
                        )
                    )
                }
                showAddAppSheet = false
            }
        )
    }
}

@Composable
private fun AppRuleCard(
    rule: AppListeningRule,
    onToggle: (Boolean) -> Unit,
    onCycleMode: (Int) -> Unit,
    onDelete: () -> Unit
) {
    val haptics = LocalHapticFeedback.current
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = rule.appLabel,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = rule.packageName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    IconButton(
                        onClick = onDelete,
                        shapes = IconButtonDefaults.shapes()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Delete,
                            contentDescription = stringResource(R.string.delete_action),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = rule.enabled,
                        onCheckedChange = { enabled ->
                            haptics.performHapticFeedback(
                                if (enabled) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff
                            )
                            onToggle(enabled)
                        },
                        thumbContent = if (rule.enabled) {
                            {
                                Icon(
                                    imageVector = LocalIcons.current.Check,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(16.dp)
                                )
                            }
                        } else null
                    )
                }
            }

            val modes = remember {
                listOf(
                    2 to R.string.qs_mode_anc_short,
                    3 to R.string.qs_mode_transparency_short,
                    4 to R.string.qs_mode_adaptive_short
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
                verticalAlignment = Alignment.CenterVertically
            ) {
                modes.forEachIndexed { index, (modeVal, labelRes) ->
                    ToggleButton(
                        checked = rule.listeningMode == modeVal,
                        onCheckedChange = { checked ->
                            if (checked) {
                                haptics.performHapticFeedback(HapticFeedbackType.SegmentTick)
                                onCycleMode(modeVal)
                            }
                        },
                        shapes = when (index) {
                            0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                            modes.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                            else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                        },
                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                        colors = ToggleButtonDefaults.colors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLow
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = stringResource(labelRes),
                            style = MaterialTheme.typography.labelSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AddAppRuleBottomSheet(
    existingPackages: Set<String>,
    onDismiss: () -> Unit,
    onSelectApp: (packageName: String, label: String) -> Unit
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    var installedApps by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var isLoading by remember { mutableStateOf(true) }

    LaunchedEffect(existingPackages) {
        isLoading = true
        installedApps = withContext(Dispatchers.IO) {
            val pm = context.packageManager
            val launcherIntent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
            try {
                pm.queryIntentActivities(launcherIntent, PackageManager.MATCH_ALL)
                    .mapNotNull { info ->
                        val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                        if (pkg in existingPackages || pkg == context.packageName) return@mapNotNull null
                        val label = info.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
                        pkg to label
                    }
                    .distinctBy { it.first }
                    .sortedBy { it.second.lowercase() }
            } catch (_: Exception) {
                emptyList()
            }
        }
        isLoading = false
    }

    val filtered = remember(installedApps, query) {
        if (query.isBlank()) installedApps
        else installedApps.filter { (pkg, label) ->
            label.contains(query, ignoreCase = true) || pkg.contains(query, ignoreCase = true)
        }
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Text(
                text = stringResource(R.string.app_rules_pick_app),
                style = MaterialTheme.typography.titleLarge
            )

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.search_apps_hint)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    contentAlignment = Alignment.Center
                ) {
                    LoadingIndicator()
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(320.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(filtered, key = { it.first }) { (pkg, label) ->
                        Surface(
                            shape = RoundedCornerShape(14.dp),
                            color = MaterialTheme.colorScheme.surfaceContainerLow,
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { onSelectApp(pkg, label) }
                        ) {
                            Column(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.bodyLarge,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = pkg,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
