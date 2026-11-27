package com.zerofoundry.zeroconverter.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Security
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RangeSlider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.data.ConversionPreset
import com.zerofoundry.zeroconverter.video.FfmpegCommandPlanner
import kotlinx.coroutines.launch

@Composable
fun PermissionStatusControl(
    granted: Boolean,
    icon: ImageVector,
    actionLabel: String,
    grantedLabel: String,
    onClick: () -> Unit,
) {
    if (granted) {
        val greenAccent = Color(0xFF2E7D32)
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            color = greenAccent.copy(alpha = 0.14f),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.CheckCircle,
                    contentDescription = null,
                    tint = greenAccent,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = grantedLabel,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = greenAccent,
                )
            }
        }
    } else {
        OutlinedButton(
            onClick = onClick,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(12.dp),
            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
        ) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
            Text(
                text = actionLabel,
                style = MaterialTheme.typography.labelLarge,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun PresetsBar(
    builtInPresets: List<ConversionPreset>,
    customPresets: List<ConversionPreset>,
    selectedTarget: String?,
    quality: Int,
    longestEdge: String,
    availableTargets: List<String>,
    onApplyPreset: (ConversionPreset) -> Unit,
    onSaveCustomPreset: ((String) -> Unit)? = null,
    onDeleteCustomPreset: ((String) -> Unit)? = null,
) {
    var showSaveDialog by remember { mutableStateOf(false) }
    var presetName by remember { mutableStateOf("") }

    if (showSaveDialog && onSaveCustomPreset != null) {
        AlertDialog(
            onDismissRequest = { showSaveDialog = false },
            title = { Text(stringResource(R.string.preset_save_dialog_title)) },
            text = {
                OutlinedTextField(
                    value = presetName,
                    onValueChange = { presetName = it },
                    label = { Text(stringResource(R.string.preset_name_hint)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                Button(
                    enabled = presetName.isNotBlank() && selectedTarget != null,
                    onClick = {
                        onSaveCustomPreset(presetName)
                        presetName = ""
                        showSaveDialog = false
                    },
                ) {
                    Text(stringResource(R.string.preset_save_custom))
                }
            },
            dismissButton = {
                TextButton(onClick = { showSaveDialog = false }) {
                    Text(stringResource(R.string.zc_common_cancel))
                }
            },
        )
    }

    val allPresets = builtInPresets + customPresets
    val compatiblePresets = if (availableTargets.isEmpty()) {
        allPresets
    } else {
        allPresets.filter { it.targetFormat in availableTargets }
    }
    if (compatiblePresets.isEmpty() && onSaveCustomPreset == null) return

    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            text = stringResource(R.string.presets_title),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontWeight = FontWeight.SemiBold,
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            compatiblePresets.forEach { preset ->
                val isSelected = selectedTarget == preset.targetFormat &&
                    quality == preset.quality &&
                    (preset.maxEdge?.toString().orEmpty() == longestEdge)
                val metaSuffix = buildString {
                    append(preset.targetFormat.uppercase())
                    preset.maxEdge?.let { append(" · ${it}px") }
                }
                FilterChip(
                    selected = isSelected,
                    onClick = { onApplyPreset(preset) },
                    label = { Text("${preset.name} ($metaSuffix)") },
                    trailingIcon = if (!preset.isBuiltIn && onDeleteCustomPreset != null) {
                        {
                            Icon(
                                imageVector = Icons.Default.Close,
                                contentDescription = stringResource(R.string.preset_delete_desc),
                                modifier = Modifier
                                    .size(16.dp)
                                    .clickable { onDeleteCustomPreset(preset.id) },
                            )
                        }
                    } else {
                        null
                    },
                )
            }
            if (onSaveCustomPreset != null && selectedTarget != null) {
                AssistChip(
                    onClick = { showSaveDialog = true },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Default.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                    },
                    label = { Text(stringResource(R.string.preset_save_custom)) },
                )
            }
        }
    }
}

@Composable
fun OnboardingDialog(
    permissionState: PermissionUiState,
    onRequestNotifications: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onFinish: () -> Unit,
) {
    val pagerState = rememberPagerState(pageCount = { 3 })
    val scope = rememberCoroutineScope()

    Dialog(
        onDismissRequest = onFinish,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            shape = RoundedCornerShape(24.dp),
            tonalElevation = 6.dp,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    TextButton(onClick = onFinish) {
                        Text(stringResource(R.string.onboarding_skip))
                    }
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(330.dp),
                ) { page ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        when (page) {
                            0 -> {
                                OnboardingHeroHeader(
                                    icon = Icons.Default.AutoAwesome,
                                    title = stringResource(R.string.onboarding_p1_title),
                                )
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    ),
                                ) {
                                    Text(
                                        text = stringResource(R.string.onboarding_p1_body),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            }

                            1 -> {
                                OnboardingHeroHeader(
                                    icon = Icons.Default.DriveFileRenameOutline,
                                    title = stringResource(R.string.onboarding_p2_title),
                                )
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                    ),
                                ) {
                                    Text(
                                        text = stringResource(R.string.onboarding_p2_body),
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.padding(16.dp),
                                    )
                                }
                            }

                            else -> {
                                OnboardingHeroHeader(
                                    icon = Icons.Default.Security,
                                    title = stringResource(R.string.onboarding_p3_title),
                                )
                                Text(
                                    text = stringResource(R.string.onboarding_p3_body),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                PermissionStatusControl(
                                    granted = permissionState.notificationsGranted,
                                    icon = Icons.Default.NotificationsActive,
                                    actionLabel = stringResource(R.string.perm_grant_notifications),
                                    grantedLabel = stringResource(R.string.perm_notifications_granted),
                                    onClick = onRequestNotifications,
                                )
                                PermissionStatusControl(
                                    granted = permissionState.allFilesGranted,
                                    icon = Icons.Default.Security,
                                    actionLabel = stringResource(R.string.rename_grant_all_files),
                                    grantedLabel = stringResource(R.string.perm_all_files_granted),
                                    onClick = onRequestAllFilesAccess,
                                )
                                PermissionStatusControl(
                                    granted = permissionState.batteryExemptGranted,
                                    icon = Icons.Default.BatteryChargingFull,
                                    actionLabel = stringResource(R.string.rename_battery_exempt),
                                    grantedLabel = stringResource(R.string.perm_battery_exempt_granted),
                                    onClick = onRequestBatteryExemption,
                                )
                            }
                        }
                    }
                }

                // Dots indicator
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center,
                ) {
                    repeat(3) { idx ->
                        val active = pagerState.currentPage == idx
                        Box(
                            modifier = Modifier
                                .padding(horizontal = 4.dp)
                                .size(if (active) 10.dp else 8.dp)
                                .clip(CircleShape)
                                .background(
                                    if (active) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.outlineVariant
                                    },
                                ),
                        )
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (pagerState.currentPage > 0) {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage - 1)
                                }
                            },
                        ) {
                            Text(stringResource(R.string.onboarding_back))
                        }
                    } else {
                        Spacer(Modifier.width(1.dp))
                    }

                    Button(
                        onClick = {
                            if (pagerState.currentPage < 2) {
                                scope.launch {
                                    pagerState.animateScrollToPage(pagerState.currentPage + 1)
                                }
                            } else {
                                onFinish()
                            }
                        },
                    ) {
                        Text(
                            text = if (pagerState.currentPage < 2) {
                                stringResource(R.string.onboarding_next)
                            } else {
                                stringResource(R.string.onboarding_start)
                            },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun OnboardingHeroHeader(icon: ImageVector, title: String) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(28.dp),
        )
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
    }
}

@Composable
fun VideoTrimAndSizeCard(
    durationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    targetSizeMb: Double?,
    customSizeText: String,
    targetFormat: String?,
    onTrimChanged: (Long, Long) -> Unit,
    onSelectTargetMb: (Double?) -> Unit,
    onCustomSizeChanged: (String) -> Unit,
) {
    var showCustomField by remember(targetSizeMb, customSizeText) {
        mutableStateOf(
            targetSizeMb != null && targetSizeMb !in listOf(8.0, 10.0, 25.0) || customSizeText.isNotEmpty(),
        )
    }
    val effectiveDurationMs = durationMs.coerceAtLeast(1_000L)
    val clampedStart = trimStartMs.coerceIn(0L, effectiveDurationMs - 500L)
    val clampedEnd = trimEndMs.coerceIn(clampedStart + 500L, effectiveDurationMs)
    val isContainerTarget = targetFormat?.lowercase() in setOf("mp4", "mkv", "mov", "webm")

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)),
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.ContentCut,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(R.string.video_trim_size_title),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }

            if (durationMs > 500L) {
                Text(
                    text = stringResource(
                        R.string.video_trim_range,
                        UiFormatters.formatDurationMmSs(clampedStart),
                        UiFormatters.formatDurationMmSs(clampedEnd),
                    ),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium,
                )
                RangeSlider(
                    value = clampedStart.toFloat()..clampedEnd.toFloat(),
                    onValueChange = { range ->
                        val s = range.start.toLong().coerceIn(0L, effectiveDurationMs - 500L)
                        val e = range.endInclusive.toLong().coerceIn(s + 500L, effectiveDurationMs)
                        onTrimChanged(s, e)
                    },
                    valueRange = 0f..effectiveDurationMs.toFloat(),
                )
            }

            if (isContainerTarget) {
                Text(
                    text = stringResource(R.string.video_target_size_title),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    FilterChip(
                        selected = targetSizeMb == null && !showCustomField,
                        onClick = {
                            showCustomField = false
                            onCustomSizeChanged("")
                            onSelectTargetMb(null)
                        },
                        label = { Text(stringResource(R.string.video_size_original)) },
                    )
                    listOf(8.0 to "8 MB", 10.0 to "10 MB", 25.0 to "25 MB").forEach { (mb, label) ->
                        FilterChip(
                            selected = !showCustomField && targetSizeMb == mb,
                            onClick = {
                                showCustomField = false
                                onCustomSizeChanged("")
                                onSelectTargetMb(mb)
                            },
                            label = { Text(label) },
                        )
                    }
                    FilterChip(
                        selected = showCustomField,
                        onClick = { showCustomField = true },
                        label = { Text(stringResource(R.string.video_size_custom)) },
                    )
                }

                if (showCustomField) {
                    OutlinedTextField(
                        value = customSizeText,
                        onValueChange = { raw ->
                            val filtered = raw.filter { it.isDigit() || it == '.' }.take(6)
                            onCustomSizeChanged(filtered)
                            onSelectTargetMb(filtered.toDoubleOrNull()?.takeIf { it > 0.0 })
                        },
                        label = { Text(stringResource(R.string.video_size_custom_hint)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                val selectedMb = targetSizeMb?.takeIf { it > 0.0 }
                if (selectedMb != null && durationMs > 0L) {
                    val clipSec = ((clampedEnd - clampedStart).coerceAtLeast(500L)) / 1000.0
                    val estBitrate = FfmpegCommandPlanner.computeTargetVideoBitrateKbps(selectedMb, clipSec)
                    Text(
                        text = stringResource(R.string.video_estimated_bitrate, estBitrate),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    val downscale = FfmpegCommandPlanner.recommendedDownscaleHeight(estBitrate, 1080)
                    if (downscale != null) {
                        Text(
                            text = stringResource(R.string.video_auto_downscale, downscale),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
}
