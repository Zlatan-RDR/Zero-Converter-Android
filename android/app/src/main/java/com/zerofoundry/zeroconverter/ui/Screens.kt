package com.zerofoundry.zeroconverter.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.text.format.Formatter
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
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
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.CreateNewFolder
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.DriveFileRenameOutline
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.FolderOpen
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RestoreFromTrash
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material.icons.filled.WarningAmber
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CenterAlignedTopAppBar
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.zerofoundry.zeroconverter.BuildConfig
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.data.SUPPORTED_LOCALES
import com.zerofoundry.zeroconverter.data.SafFileHelper
import com.zerofoundry.zeroconverter.data.UnifiedJobUi
import com.zerofoundry.zeroconverter.data.defaultPhoneWatchFolders
import com.zerofoundry.zeroconverter.update.UpdateCheckState
import com.zerofoundry.zeroconverter.video.VideoConversionCoordinator
import java.io.File
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ZeroConverterRootScreen(
    viewModel: MainViewModel,
    initialTab: Int,
    onPickFiles: () -> Unit,
    onPickFolder: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onPickWatchFolder: () -> Unit,
    onRequestNotifications: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
) {
    var selectedTab by remember(initialTab) { mutableIntStateOf(initialTab) }
    var showLicenses by remember { mutableStateOf(false) }

    val files by viewModel.files.collectAsState()
    val jobs by viewModel.jobs.collectAsState()
    val largeConfirm by viewModel.largeFilesConfirm.collectAsState()
    val quickPrompt by viewModel.quickPrompt.collectAsState()
    val banner by viewModel.bannerMessage.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val showOnboarding by viewModel.showOnboarding.collectAsState()
    val permissionState by viewModel.permissionState.collectAsState()
    val context = LocalContext.current

    if (showOnboarding) {
        OnboardingDialog(
            permissionState = permissionState,
            onRequestNotifications = onRequestNotifications,
            onRequestAllFilesAccess = onRequestAllFilesAccess,
            onRequestBatteryExemption = onRequestBatteryExemption,
            onFinish = { viewModel.completeOnboarding() },
        )
    }

    if (showLicenses) {
        LicensesDialog(onDismiss = { showLicenses = false })
    }

    if (largeConfirm.isNotEmpty()) {
        val totalBytes = largeConfirm.sumOf { it.probe.sizeBytes }
        val sizeStr = Formatter.formatShortFileSize(context, totalBytes)
        AlertDialog(
            onDismissRequest = { viewModel.dismissLargeFilesDialog() },
            icon = { Icon(Icons.Default.WarningAmber, contentDescription = null) },
            title = { Text(stringResource(R.string.zc_dialog_largetitle)) },
            text = {
                Text(
                    context.resources.getQuantityString(
                        R.plurals.zc_dialog_largemany,
                        largeConfirm.size,
                        largeConfirm.size.toString(),
                        sizeStr,
                    ),
                )
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.startConversion(largeConfirmed = true)
                    selectedTab = 1
                }) {
                    Text(stringResource(R.string.zc_rail_convert))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissLargeFilesDialog() }) {
                    Text(stringResource(R.string.zc_common_cancel))
                }
            },
        )
    }

    quickPrompt?.let { prompt ->
        var qVal by remember(prompt) { mutableIntStateOf(90) }
        var edgeText by remember(prompt) { mutableStateOf(prompt.maxSize?.toString() ?: "") }
        AlertDialog(
            onDismissRequest = { viewModel.dismissQuickPrompt() },
            title = { Text(stringResource(R.string.quick_options_prompt, File(prompt.path).name)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("${stringResource(R.string.zc_quick_quality)}: $qVal")
                    Slider(
                        value = qVal.toFloat(),
                        onValueChange = { qVal = it.roundToInt() },
                        valueRange = 1f..100f,
                    )
                    OutlinedTextField(
                        value = edgeText,
                        onValueChange = { edgeText = it.filter(Char::isDigit).take(5) },
                        label = { Text(stringResource(R.string.longest_edge_label)) },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                        singleLine = true,
                    )
                }
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.submitQuickPrompt(qVal, edgeText.toIntOrNull())
                    selectedTab = 1
                }) {
                    Text(stringResource(R.string.zc_quick_convert))
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissQuickPrompt() }) {
                    Text(stringResource(R.string.zc_quick_cancel))
                }
            },
        )
    }

    Scaffold(
        topBar = {
            CenterAlignedTopAppBar(
                title = {
                    Text(
                        text = stringResource(R.string.app_name),
                        fontWeight = FontWeight.Bold,
                    )
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.SwapHoriz, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_convert)) },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.PlayArrow, contentDescription = null) },
                    label = {
                        val running = jobs.count { it.status == "Running" || it.status == "Queued" }
                        val label = stringResource(R.string.nav_queue)
                        Text(if (running > 0) "$label ($running)" else label)
                    },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text(stringResource(R.string.nav_settings)) },
                )
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            // In-app Update Available Banner (never downloads without user consent)
            if (updateState is UpdateCheckState.Available) {
                val rel = (updateState as UpdateCheckState.Available).release
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 6.dp),
                    colors = CardDefaults.cardColors(
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                    ),
                ) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.SystemUpdate, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = stringResource(R.string.update_banner_title, rel.tagName),
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.SemiBold,
                            )
                            if (rel.changelog.isNotBlank()) {
                                Text(
                                    text = rel.changelog.lines().firstOrNull().orEmpty(),
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        TextButton(onClick = { viewModel.installUpdate(rel) }) {
                            Text(stringResource(R.string.zc_settings_updateinstall))
                        }
                    }
                }
            }

            if (banner != null) {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 4.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(banner!!, modifier = Modifier.weight(1f))
                        IconButton(onClick = { viewModel.dismissBanner() }) {
                            Icon(Icons.Default.Close, contentDescription = null)
                        }
                    }
                }
            }

            when (selectedTab) {
                0 -> ConvertTab(
                    viewModel = viewModel,
                    files = files,
                    onPickFiles = onPickFiles,
                    onPickFolder = onPickFolder,
                    onPickOutputFolder = onPickOutputFolder,
                    onRequestAllFilesAccess = onRequestAllFilesAccess,
                    onRequestBatteryExemption = onRequestBatteryExemption,
                    onStarted = { selectedTab = 1 },
                )

                1 -> QueueTab(
                    viewModel = viewModel,
                    jobs = jobs,
                )

                else -> SettingsTab(
                    viewModel = viewModel,
                    onPickWatchFolder = onPickWatchFolder,
                    onRequestAllFilesAccess = onRequestAllFilesAccess,
                    onRequestBatteryExemption = onRequestBatteryExemption,
                    onOpenLicenses = { showLicenses = true },
                )
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConvertTab(
    viewModel: MainViewModel,
    files: List<QueuedFileUi>,
    onPickFiles: () -> Unit,
    onPickFolder: () -> Unit,
    onPickOutputFolder: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onStarted: () -> Unit,
) {
    val context = LocalContext.current
    val targets by viewModel.availableTargets.collectAsState()
    val selectedTarget by viewModel.selectedTarget.collectAsState()
    val quality by viewModel.quality.collectAsState()
    val longestEdge by viewModel.longestEdge.collectAsState()
    val ddsFormat by viewModel.ddsFormat.collectAsState()
    val ddsMipmaps by viewModel.ddsMipmaps.collectAsState()
    val audioBitrate by viewModel.audioBitrateKbps.collectAsState()
    val audioMono by viewModel.audioMono.collectAsState()
    val videoDurationMs by viewModel.videoDurationMs.collectAsState()
    val trimStartMs by viewModel.trimStartMs.collectAsState()
    val trimEndMs by viewModel.trimEndMs.collectAsState()
    val targetSizeMb by viewModel.targetSizeMb.collectAsState()
    val customTargetMbText by viewModel.customTargetMbText.collectAsState()
    val preflight by viewModel.preflight.collectAsState()
    val prefs by viewModel.preferences.collectAsState()
    val watchRunning by viewModel.watchServiceRunning.collectAsState()
    val watchLastEvent by viewModel.watchLastEvent.collectAsState()
    val watchLastError by viewModel.watchLastError.collectAsState()
    val watchDirCount by viewModel.watchDirCount.collectAsState()
    val permissionState by viewModel.permissionState.collectAsState()

    var formatQuery by remember { mutableStateOf("") }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            RenameToConvertHeroCard(
                enabled = prefs.folderWatchEnabled,
                serviceRunning = watchRunning,
                watchedCount = if (watchDirCount > 0) watchDirCount else prefs.effectiveWatchFolders().size,
                lastEvent = watchLastEvent,
                lastError = watchLastError,
                hasAllFiles = permissionState.allFilesGranted,
                batteryExempt = permissionState.batteryExemptGranted,
                onToggle = { checked ->
                    if (checked && !AppSettingsRepository.hasAllFilesAccess()) {
                        onRequestAllFilesAccess()
                    }
                    viewModel.toggleRenameToConvert(checked)
                },
                onRequestAllFilesAccess = onRequestAllFilesAccess,
                onRequestBatteryExemption = onRequestBatteryExemption,
            )
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Button(
                    onClick = onPickFiles,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.FolderOpen, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.pick_files))
                }
                FilledTonalButton(
                    onClick = onPickFolder,
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Default.CreateNewFolder, contentDescription = null)
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.pick_folder), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.output_folder_label),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Text(
                            text = prefs.outputTreeUri?.let {
                                UiFormatters.cleanSafFolderDisplay(
                                    it,
                                    context.getString(R.string.output_internal_storage),
                                )
                            } ?: stringResource(R.string.output_default_app),
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    TextButton(onClick = onPickOutputFolder) {
                        Text(stringResource(R.string.zc_inspector_change))
                    }
                    if (prefs.outputTreeUri != null) {
                        TextButton(onClick = { viewModel.settingsRepo.setOutputTreeUri(null) }) {
                            Text(stringResource(R.string.zc_inspector_reset))
                        }
                    }
                }
            }
        }

        if (files.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { onPickFiles() },
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(24.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.UploadFile,
                            contentDescription = null,
                            modifier = Modifier.size(36.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = stringResource(R.string.zc_empty_drop),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.Center,
                        )
                        Text(
                            text = "PNG · JPG · WebP · AVIF · JXL · DDS · KTX2 · EXR · HDR · SVG · PDF · WAV · MP3 · FLAC · Opus · MP4 · MKV · MOV · WebM",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                        )
                    }
                }
            }
        } else {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = context.resources.getQuantityString(
                            R.plurals.zc_common_filecount,
                            files.size,
                            files.size.toString(),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = { viewModel.clearFiles() }) {
                        Text(stringResource(R.string.zc_queue_clearall))
                    }
                }
            }

            items(files, key = { it.staged.localPath }) { item ->
                FilePreviewRow(item = item, onRemove = { viewModel.removeFile(item.staged.localPath) })
            }

            item {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = stringResource(R.string.zc_rail_convertto),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        PresetsBar(
                            builtInPresets = remember(prefs.languageCode) { viewModel.builtInPresets() },
                            customPresets = prefs.customPresets,
                            selectedTarget = selectedTarget,
                            quality = quality,
                            longestEdge = longestEdge,
                            availableTargets = targets,
                            onApplyPreset = { viewModel.applyPreset(it) },
                            onSaveCustomPreset = { viewModel.saveCurrentAsPreset(it) },
                            onDeleteCustomPreset = { viewModel.deleteCustomPreset(it) },
                        )
                        if (targets.isEmpty()) {
                            Text(
                                text = stringResource(R.string.zc_picker_noroute),
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            OutlinedTextField(
                                value = formatQuery,
                                onValueChange = { formatQuery = it },
                                placeholder = { Text(stringResource(R.string.zc_picker_searchplaceholder)) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                            val filtered = targets.filter {
                                formatQuery.isBlank() || it.contains(formatQuery, ignoreCase = true)
                            }
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                filtered.forEach { fmt ->
                                    FilterChip(
                                        selected = selectedTarget == fmt,
                                        onClick = { viewModel.selectTarget(fmt) },
                                        label = { Text(fmt.uppercase()) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (selectedTarget != null) {
                item {
                    val hasImage = files.any { it.probe.kind == "image" }
                    val hasAudio = files.any { it.probe.kind == "audio" }
                    val hasVideo = files.any { it.probe.kind == "video" }
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.zc_rail_options),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                            )

                            Column {
                                Text("${stringResource(R.string.zc_rail_quality)}: $quality%")
                                Slider(
                                    value = quality.toFloat(),
                                    onValueChange = { viewModel.setQuality(it.roundToInt()) },
                                    valueRange = 1f..100f,
                                )
                            }

                            if (hasImage) {
                                OutlinedTextField(
                                    value = longestEdge,
                                    onValueChange = { viewModel.setLongestEdge(it) },
                                    label = { Text(stringResource(R.string.longest_edge_label)) },
                                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }

                            if (selectedTarget == "dds") {
                                Text(stringResource(R.string.zc_rail_compression))
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    listOf("bc7", "bc5", "bc4", "bc3", "bc2", "bc1").forEach { bc ->
                                        FilterChip(
                                            selected = ddsFormat == bc,
                                            onClick = { viewModel.setDdsFormat(bc) },
                                            label = { Text(bc.uppercase()) },
                                        )
                                    }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(R.string.zc_rail_mipmaps), Modifier.weight(1f))
                                    Switch(
                                        checked = ddsMipmaps,
                                        onCheckedChange = { viewModel.setDdsMipmaps(it) },
                                    )
                                }
                            }

                            if (hasAudio && selectedTarget in setOf("mp3", "opus")) {
                                Text(stringResource(R.string.zc_rail_bitrate))
                                Row(
                                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    listOf(null to "Auto", 128 to "128k", 192 to "192k", 256 to "256k", 320 to "320k")
                                        .forEach { (rate, label) ->
                                            FilterChip(
                                                selected = audioBitrate == rate,
                                                onClick = { viewModel.setAudioBitrate(rate) },
                                                label = { Text(label) },
                                            )
                                        }
                                }
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(stringResource(R.string.zc_rail_mono), Modifier.weight(1f))
                                    Switch(
                                        checked = audioMono,
                                        onCheckedChange = { viewModel.setAudioMono(it) },
                                    )
                                }
                            }

                            if (hasVideo) {
                                VideoTrimAndSizeCard(
                                    durationMs = videoDurationMs,
                                    trimStartMs = trimStartMs,
                                    trimEndMs = trimEndMs,
                                    targetSizeMb = targetSizeMb,
                                    customSizeText = customTargetMbText,
                                    targetFormat = selectedTarget,
                                    onTrimChanged = { s, e -> viewModel.setTrimRange(s, e) },
                                    onSelectTargetMb = { viewModel.setTargetSizeMb(it) },
                                    onCustomSizeChanged = { viewModel.setCustomTargetMbText(it) },
                                )
                            }

                            val pf = preflight
                            if (pf != null && !pf.isValid) {
                                Card(
                                    colors = CardDefaults.cardColors(
                                        containerColor = MaterialTheme.colorScheme.errorContainer,
                                    ),
                                ) {
                                    Column(Modifier.padding(12.dp)) {
                                        Text(
                                            text = pf.message ?: stringResource(R.string.zc_error_title),
                                            color = MaterialTheme.colorScheme.onErrorContainer,
                                            style = MaterialTheme.typography.bodySmall,
                                        )
                                        if (pf.suggestedAction == "FIT_BOX_256") {
                                            TextButton(onClick = { viewModel.applyIcoFit256() }) {
                                                Text(stringResource(R.string.zc_rail_fitto256))
                                            }
                                        }
                                    }
                                }
                            }

                            Button(
                                onClick = {
                                    viewModel.startConversion()
                                    if (files.none { it.probe.isLarge }) {
                                        onStarted()
                                    }
                                },
                                enabled = preflight?.isValid != false,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(50.dp),
                            ) {
                                Text(
                                    text = context.resources.getQuantityString(
                                        R.plurals.zc_rail_convertcount,
                                        files.size,
                                        files.size.toString(),
                                    ),
                                    fontWeight = FontWeight.SemiBold,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FilePreviewRow(item: QueuedFileUi, onRemove: () -> Unit) {
    val context = LocalContext.current
    val probe = item.probe
    val bitmap = remember(item.thumbnailPath) {
        item.thumbnailPath?.let { BitmapFactory.decodeFile(it)?.asImageBitmap() }
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant),
                contentAlignment = Alignment.Center,
            ) {
                if (bitmap != null) {
                    Image(
                        bitmap = bitmap,
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                } else {
                    val icon = when (probe.kind) {
                        "audio" -> Icons.Default.AudioFile
                        "video" -> Icons.Default.VideoFile
                        else -> Icons.Default.Image
                    }
                    Icon(icon, contentDescription = null)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = item.staged.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val sizeStr = Formatter.formatShortFileSize(context, probe.sizeBytes)
                val dimStr = if (probe.width != null && probe.height != null) {
                    " · ${probe.width}×${probe.height}"
                } else {
                    ""
                }
                Text(
                    text = "${probe.extension.uppercase()} · $sizeStr$dimStr",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (probe.isOversizedPreview) {
                    Text(
                        text = stringResource(R.string.oversized_preview_notice),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
            IconButton(onClick = onRemove) {
                Icon(Icons.Default.Close, contentDescription = null)
            }
        }
    }
}

@Composable
private fun QueueTab(
    viewModel: MainViewModel,
    jobs: List<UnifiedJobUi>,
) {
    val context = LocalContext.current
    var query by remember { mutableStateOf("") }
    val filtered = jobs.filter {
        query.isBlank() || it.fileName.contains(query, ignoreCase = true) ||
            it.outputFormat.contains(query, ignoreCase = true)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text(stringResource(R.string.zc_topbar_searchplaceholder)) },
                singleLine = true,
                modifier = Modifier.weight(1f),
            )
            if (jobs.any { it.status == "Running" || it.status == "Queued" }) {
                OutlinedButton(onClick = { viewModel.cancelAll() }) {
                    Text(stringResource(R.string.zc_common_cancel))
                }
            }
            IconButton(onClick = { viewModel.clearTerminalJobs() }) {
                Icon(Icons.Default.DeleteSweep, contentDescription = stringResource(R.string.zc_queue_clearall))
            }
        }

        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    text = stringResource(R.string.zc_queue_title),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(filtered, key = { it.id }) { job ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = "${job.fileName} → ${job.outputFormat.uppercase()}",
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = "${UiFormatters.localizeJobStatus(context, job.status)} · ${UiFormatters.localizeJobMessage(context, job.message)}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                when (job.status) {
                                    "Completed" -> {
                                        Icon(
                                            Icons.Default.CheckCircle,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }

                                    "Failed", "Cancelled" -> Icon(
                                        Icons.Default.ErrorOutline,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.error,
                                    )

                                    else -> IconButton(onClick = { viewModel.cancelJob(job.id) }) {
                                        Icon(Icons.Default.Close, contentDescription = stringResource(R.string.zc_queue_stop))
                                    }
                                }
                            }
                            if (job.status == "Completed" && job.outputPathOrUri != null) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    job.outputBytes?.let { bytes ->
                                        Text(
                                            text = Formatter.formatShortFileSize(context, bytes),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                    } ?: Spacer(Modifier.weight(1f))
                                    FilledTonalButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(
                                                    SafFileHelper.openFileIntent(
                                                        context,
                                                        job.outputPathOrUri,
                                                        job.outputFormat,
                                                    ),
                                                )
                                            }
                                        },
                                    ) {
                                        Icon(
                                            Icons.AutoMirrored.Filled.OpenInNew,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.zc_inspector_open))
                                    }
                                    OutlinedButton(
                                        onClick = {
                                            runCatching {
                                                context.startActivity(
                                                    SafFileHelper.shareFileIntent(
                                                        context,
                                                        job.outputPathOrUri,
                                                        job.outputFormat,
                                                    ),
                                                )
                                            }
                                        },
                                    ) {
                                        Icon(
                                            Icons.Default.Share,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Spacer(Modifier.width(6.dp))
                                        Text(stringResource(R.string.share_output))
                                    }
                                }
                            }
                            if (job.status == "Running" || job.status == "Queued" || job.status == "Pending") {
                                val p = job.percent
                                if (p != null && p >= 0f) {
                                    LinearProgressIndicator(
                                        progress = { (p / 100f).coerceIn(0f, 1f) },
                                        modifier = Modifier.fillMaxWidth(),
                                    )
                                } else {
                                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun RenameToConvertHeroCard(
    enabled: Boolean,
    serviceRunning: Boolean,
    watchedCount: Int,
    lastEvent: String?,
    lastError: String?,
    hasAllFiles: Boolean,
    batteryExempt: Boolean,
    onToggle: (Boolean) -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
) {
    val active = enabled && serviceRunning
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = if (active) {
                MaterialTheme.colorScheme.primaryContainer
            } else {
                MaterialTheme.colorScheme.surfaceVariant
            },
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.DriveFileRenameOutline,
                    contentDescription = null,
                    tint = if (active) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.rename_hero_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = when {
                            active -> stringResource(R.string.rename_status_active, watchedCount)
                            enabled && !serviceRunning -> stringResource(R.string.rename_status_waiting_service)
                            else -> stringResource(R.string.rename_status_paused)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (enabled && !serviceRunning) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = enabled, onCheckedChange = onToggle)
            }
            Text(
                text = stringResource(R.string.rename_marks_guide),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (!lastError.isNullOrBlank()) {
                Text(
                    text = lastError,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                )
            } else if (!lastEvent.isNullOrBlank()) {
                Text(
                    text = stringResource(R.string.rename_last_event, lastEvent),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PermissionStatusControl(
                    granted = hasAllFiles,
                    icon = Icons.Default.Security,
                    actionLabel = stringResource(R.string.rename_grant_all_files),
                    grantedLabel = stringResource(R.string.perm_all_files_granted),
                    onClick = onRequestAllFilesAccess,
                )
                PermissionStatusControl(
                    granted = batteryExempt,
                    icon = Icons.Default.BatteryChargingFull,
                    actionLabel = stringResource(R.string.rename_battery_exempt),
                    grantedLabel = stringResource(R.string.perm_battery_exempt_granted),
                    onClick = onRequestBatteryExemption,
                )
            }
        }
    }
}

@Composable
private fun SettingsTab(
    viewModel: MainViewModel,
    onPickWatchFolder: () -> Unit,
    onRequestAllFilesAccess: () -> Unit,
    onRequestBatteryExemption: () -> Unit,
    onOpenLicenses: () -> Unit,
) {
    val context = LocalContext.current
    val prefs by viewModel.preferences.collectAsState()
    val updateState by viewModel.updateState.collectAsState()
    val trashEntries by viewModel.trashEntries.collectAsState()
    val watchRunning by viewModel.watchServiceRunning.collectAsState()
    val watchLastEvent by viewModel.watchLastEvent.collectAsState()
    val watchLastError by viewModel.watchLastError.collectAsState()
    val watchDirCount by viewModel.watchDirCount.collectAsState()
    val permissionState by viewModel.permissionState.collectAsState()
    var showLanguageDialog by remember { mutableStateOf(false) }

    if (showLanguageDialog) {
        AlertDialog(
            onDismissRequest = { showLanguageDialog = false },
            title = { Text(stringResource(R.string.zc_settings_languagetitle)) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    SUPPORTED_LOCALES.forEach { loc ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    viewModel.settingsRepo.setLanguage(loc.code)
                                    showLanguageDialog = false
                                }
                                .padding(vertical = 10.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = loc.nativeName,
                                fontWeight = if (prefs.languageCode == loc.code) FontWeight.Bold else FontWeight.Normal,
                                color = if (prefs.languageCode == loc.code) {
                                    MaterialTheme.colorScheme.primary
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(stringResource(R.string.zc_window_close))
                }
            },
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text(
                text = stringResource(R.string.zc_settings_general),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { showLanguageDialog = true },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.Default.Language, contentDescription = null)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.zc_settings_languagetitle), fontWeight = FontWeight.Medium)
                            val label = SUPPORTED_LOCALES.firstOrNull { it.code == prefs.languageCode }?.nativeName
                                ?: prefs.languageCode
                            Text(label, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }

                    HorizontalDivider()

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.zc_settings_keeporiginaltitle), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.zc_settings_keeporiginaldesc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = prefs.keepOriginal,
                            onCheckedChange = { viewModel.settingsRepo.setKeepOriginal(it) },
                        )
                    }

                    HorizontalDivider()

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.zc_rail_overwrite), fontWeight = FontWeight.Medium)
                            Text(
                                if (prefs.overwriteExisting) {
                                    stringResource(R.string.zc_rail_overwriteon)
                                } else {
                                    stringResource(R.string.zc_rail_overwriteoff)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = prefs.overwriteExisting,
                            onCheckedChange = { viewModel.settingsRepo.setOverwriteExisting(it) },
                        )
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.zc_settings_videosection),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.video_engine_label), fontWeight = FontWeight.Medium)
                            Text(
                                if (prefs.preferMedia3Video) {
                                    stringResource(R.string.video_engine_media3)
                                } else {
                                    stringResource(R.string.video_engine_ffmpegkit)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = prefs.preferMedia3Video,
                            onCheckedChange = { viewModel.settingsRepo.setPreferMedia3Video(it) },
                        )
                    }
                    Text(
                        text = "FFmpegKit Full 8.1.9: ${if (VideoConversionCoordinator.isFfmpegKitAvailable()) "Ready (LGPL · 16 KB)" else "Media3 Active"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.zc_settings_folderstitle),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.rename_hero_title), fontWeight = FontWeight.Medium)
                            val folderCount = watchDirCount.takeIf { it > 0 } ?: prefs.effectiveWatchFolders().size
                            Text(
                                text = when {
                                    prefs.folderWatchEnabled && watchRunning ->
                                        stringResource(R.string.rename_status_active, folderCount)
                                    prefs.folderWatchEnabled && !watchRunning ->
                                        stringResource(R.string.rename_status_waiting_service)
                                    else -> stringResource(R.string.watch_desc)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (prefs.folderWatchEnabled && !watchRunning) {
                                    MaterialTheme.colorScheme.error
                                } else {
                                    MaterialTheme.colorScheme.onSurfaceVariant
                                },
                            )
                            if (!watchLastError.isNullOrBlank()) {
                                Text(
                                    text = watchLastError ?: "",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.error,
                                )
                            } else if (!watchLastEvent.isNullOrBlank()) {
                                Text(
                                    text = stringResource(R.string.rename_last_event, watchLastEvent ?: ""),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Switch(
                            checked = prefs.folderWatchEnabled,
                            onCheckedChange = { checked ->
                                if (checked && !AppSettingsRepository.hasAllFilesAccess()) {
                                    onRequestAllFilesAccess()
                                }
                                viewModel.toggleRenameToConvert(checked)
                            },
                        )
                    }

                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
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

                    HorizontalDivider()
                    Text(
                        text = stringResource(R.string.rename_default_folders),
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                    )
                    defaultPhoneWatchFolders().forEach { folderPath ->
                        val included = folderPath !in prefs.excludedWatchFolders
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = File(folderPath).name,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.weight(1f),
                            )
                            Switch(
                                checked = included,
                                onCheckedChange = { isOn ->
                                    viewModel.toggleDefaultFolderExcluded(folderPath, !isOn)
                                },
                            )
                        }
                    }

                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = stringResource(R.string.rename_custom_folders),
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(onClick = onPickWatchFolder) {
                            Text(stringResource(R.string.zc_settings_addfolder))
                        }
                    }
                    prefs.extraWatchFolders.sorted().forEach { customPath ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = customPath,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.weight(1f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            IconButton(onClick = { viewModel.removeExtraWatchFolder(customPath) }) {
                                Icon(Icons.Default.Close, contentDescription = null)
                            }
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.safe_trash_title),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (trashEntries.isEmpty()) {
                        Text(
                            text = stringResource(R.string.safe_trash_empty),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    } else {
                        trashEntries.forEach { entry ->
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(
                                        text = entry.originalName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = Formatter.formatShortFileSize(context, entry.sizeBytes),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                TextButton(onClick = { viewModel.restoreTrashEntry(entry) }) {
                                    Icon(Icons.Default.RestoreFromTrash, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(4.dp))
                                    Text(stringResource(R.string.safe_trash_restore))
                                }
                            }
                        }
                        HorizontalDivider()
                        OutlinedButton(onClick = { viewModel.emptyTrash() }) {
                            Icon(Icons.Default.DeleteOutline, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.safe_trash_clear))
                        }
                    }
                }
            }
        }

        item {
            Text(
                text = stringResource(R.string.zc_settings_about),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(6.dp))
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        text = stringResource(R.string.zc_settings_version, BuildConfig.VERSION_NAME),
                        fontWeight = FontWeight.SemiBold,
                    )
                    Text(
                        text = stringResource(R.string.update_repo_label, BuildConfig.UPDATE_REPO),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.update_auto_check), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.update_auto_desc, BuildConfig.UPDATE_REPO),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(
                            checked = prefs.autoUpdateCheck,
                            onCheckedChange = { viewModel.toggleAutoUpdate(it) },
                        )
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilledTonalButton(onClick = { viewModel.checkUpdatesNow() }) {
                            Icon(Icons.Default.Refresh, contentDescription = null)
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.zc_settings_updatecheck))
                        }
                        if (updateState is UpdateCheckState.Available) {
                            val rel = (updateState as UpdateCheckState.Available).release
                            Button(onClick = { viewModel.installUpdate(rel) }) {
                                Text(stringResource(R.string.update_action_download))
                            }
                        }
                    }

                    val statusText = when (val st = updateState) {
                        UpdateCheckState.Idle -> ""
                        UpdateCheckState.Checking -> stringResource(R.string.zc_settings_updatechecking)
                        UpdateCheckState.UpToDate -> stringResource(R.string.zc_settings_updatelatest)
                        UpdateCheckState.NoReleasesYet -> stringResource(R.string.update_none_published)
                        is UpdateCheckState.Available -> stringResource(R.string.zc_settings_updateavailable, st.release.tagName)
                        is UpdateCheckState.Downloading -> "${stringResource(R.string.zc_settings_updatedownloading)} ${st.progressPercent}%"
                        is UpdateCheckState.Error -> "${stringResource(R.string.zc_settings_updatefailed)}: ${st.message}"
                    }
                    if (statusText.isNotEmpty()) {
                        Text(statusText, style = MaterialTheme.typography.bodySmall)
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = { viewModel.openOnboarding() })
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.onboarding_reopen_title), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.onboarding_reopen_desc),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    }

                    HorizontalDivider()

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable(onClick = onOpenLicenses)
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.third_party_licenses), fontWeight = FontWeight.Medium)
                            Text(
                                stringResource(R.string.third_party_subtitle),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null)
                    }
                }
            }
        }
    }
}

@Composable
private fun LicensesDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    val licenseFiles = remember {
        runCatching { context.assets.list("licenses")?.sorted().orEmpty() }.getOrDefault(emptyList())
    }
    var selectedFile by remember { mutableStateOf(licenseFiles.firstOrNull() ?: "THIRD_PARTY_NOTICES.md") }
    val content = remember(selectedFile) {
        runCatching {
            context.assets.open("licenses/$selectedFile").bufferedReader().use { it.readText() }
        }.getOrDefault("License notice unavailable")
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.third_party_licenses)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    licenseFiles.forEach { file ->
                        AssistChip(
                            onClick = { selectedFile = file },
                            label = { Text(file) },
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(300.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(content, style = MaterialTheme.typography.bodySmall)
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.zc_window_close))
            }
        },
    )
}
