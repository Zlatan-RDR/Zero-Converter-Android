package com.zerofoundry.zeroconverter

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapHoriz
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import com.zerofoundry.zeroconverter.bridge.FileProbe
import com.zerofoundry.zeroconverter.bridge.NativeEngine
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.data.ConversionPreset
import com.zerofoundry.zeroconverter.data.ConversionRepository
import com.zerofoundry.zeroconverter.data.PendingJobInput
import com.zerofoundry.zeroconverter.data.PresetStore
import com.zerofoundry.zeroconverter.data.SafFileHelper
import com.zerofoundry.zeroconverter.data.StagedInput
import com.zerofoundry.zeroconverter.service.ConversionForegroundService
import com.zerofoundry.zeroconverter.ui.PresetsBar
import com.zerofoundry.zeroconverter.ui.VideoTrimAndSizeCard
import com.zerofoundry.zeroconverter.ui.theme.ZeroConverterTheme
import com.zerofoundry.zeroconverter.video.readVideoDurationMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight translucent Quick Share bottom sheet activity invoked via Android Share (`ACTION_SEND` / `ACTION_SEND_MULTIPLE`).
 * Lets users convert & share immediately without leaving their current app (Gallery, WhatsApp, Telegram).
 */
class QuickShareActivity : AppCompatActivity() {

    private data class QuickItem(
        val staged: StagedInput,
        val probe: FileProbe,
    )

    private lateinit var settingsRepo: AppSettingsRepository
    private var items by mutableStateOf<List<QuickItem>>(emptyList())
    private var availableTargets by mutableStateOf<List<String>>(emptyList())
    private var selectedTarget by mutableStateOf<String?>(null)
    private var quality by mutableIntStateOf(90)
    private var longestEdge by mutableStateOf("")
    private var videoDurationMs by mutableStateOf(0L)
    private var trimStartMs by mutableStateOf(0L)
    private var trimEndMs by mutableStateOf(0L)
    private var targetSizeMb by mutableStateOf<Double?>(null)
    private var customSizeText by mutableStateOf("")
    private var loading by mutableStateOf(true)
    private var convertingAndSharing by mutableStateOf(false)
    private var errorText by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        settingsRepo = AppSettingsRepository(applicationContext)
        settingsRepo.applySavedLocale()

        val incomingUris = extractSharedUris(intent)
        if (incomingUris.isEmpty()) {
            finish()
            return
        }

        lifecycleScope.launch(Dispatchers.IO) {
            runCatching {
                NativeEngine.init()
                val caps = NativeEngine.getCapabilities()
                val staged = incomingUris.mapNotNull { SafFileHelper.stageUri(applicationContext, it) }
                val probes = if (staged.isNotEmpty()) {
                    NativeEngine.probeFiles(staged.map { it.localPath })
                } else {
                    emptyList()
                }
                val joined = staged.zip(probes)
                    .map { (s, p) -> QuickItem(s, p) }
                    .filter { it.probe.kind != "unknown" }
                val pairs = joined.map { it.probe.kind to it.probe.extension }
                val targets = caps.sharedOutputs(pairs)
                val firstVideoPath = joined.firstOrNull { it.probe.kind == "video" }?.staged?.localPath
                val probedDur = firstVideoPath?.let { readVideoDurationMs(it) } ?: 0L
                withContext(Dispatchers.Main) {
                    items = joined
                    availableTargets = targets
                    selectedTarget = targets.firstOrNull()
                    videoDurationMs = probedDur
                    trimStartMs = 0L
                    trimEndMs = probedDur
                    loading = false
                }
            }.onFailure { err ->
                withContext(Dispatchers.Main) {
                    loading = false
                    errorText = err.message
                }
            }
        }

        setContent {
            ZeroConverterTheme {
                QuickShareSheetContent(
                    loading = loading,
                    convertingAndSharing = convertingAndSharing,
                    fileNames = items.map { it.staged.displayName },
                    builtInPresets = PresetStore.builtInPresets(this),
                    customPresets = settingsRepo.currentPreferences().customPresets,
                    availableTargets = availableTargets,
                    selectedTarget = selectedTarget,
                    quality = quality,
                    longestEdge = longestEdge,
                    hasVideo = items.any { it.probe.kind == "video" },
                    videoDurationMs = videoDurationMs,
                    trimStartMs = trimStartMs,
                    trimEndMs = trimEndMs,
                    targetSizeMb = targetSizeMb,
                    customSizeText = customSizeText,
                    errorText = errorText,
                    onSelectTarget = { selectedTarget = it },
                    onTrimChanged = { s, e ->
                        trimStartMs = s
                        trimEndMs = e
                    },
                    onSelectTargetMb = { targetSizeMb = it },
                    onCustomSizeChanged = { customSizeText = it },
                    onApplyPreset = { preset ->
                        quality = preset.quality
                        longestEdge = preset.maxEdge?.toString().orEmpty()
                        if (preset.targetFormat in availableTargets) {
                            selectedTarget = preset.targetFormat
                        }
                    },
                    onConvertOnly = { startQuickBatch(shareAfter = false) },
                    onConvertAndShare = { startQuickBatch(shareAfter = true) },
                    onDismiss = { finish() },
                )
            }
        }
    }

    private fun startQuickBatch(shareAfter: Boolean) {
        val target = selectedTarget ?: return
        val currentItems = items
        if (currentItems.isEmpty()) return

        val opts = JSONObject().apply {
            put("quality", quality.coerceIn(1, 100))
            put("overwrite", settingsRepo.currentPreferences().overwriteExisting)
            put("confirm_large", true)
            longestEdge.toIntOrNull()?.takeIf { it > 0 }?.let { put("longest_edge", it) }
            if (videoDurationMs > 0L && (trimStartMs > 0L || trimEndMs in 1L until videoDurationMs)) {
                put("trim_start_ms", trimStartMs)
                if (trimEndMs > trimStartMs) put("trim_end_ms", trimEndMs)
            }
            targetSizeMb?.takeIf { it > 0.0 }?.let { put("target_size_mb", it) }
        }
        val optsStr = opts.toString()

        val pending = currentItems.map { item ->
            PendingJobInput(
                inputPath = item.staged.localPath,
                displayName = item.staged.displayName,
                outputFormat = target,
                family = item.probe.kind,
                optionsJson = optsStr,
            )
        }
        val dispatchItems = ConversionRepository.createClientBatch(
            items = pending,
            queuedMessage = getString(R.string.zc_status_queued),
        )
        val trackedIds = dispatchItems.map { it.clientJobId }.toSet()

        val jsonItems = JSONArray()
        for (d in dispatchItems) {
            jsonItems.put(
                JSONObject().apply {
                    put("client_job_id", d.clientJobId)
                    put("input_path", d.inputPath)
                    put("output_format", d.outputFormat)
                    put("family", d.family)
                    put("options", opts)
                },
            )
        }
        ConversionForegroundService.startBatch(
            applicationContext,
            JSONObject().put("items", jsonItems).toString(),
        )

        if (!shareAfter) {
            finish()
            return
        }

        convertingAndSharing = true
        lifecycleScope.launch {
            val doneJobs = ConversionRepository.jobs.first { all ->
                val matching = all.filter { it.clientJobId in trackedIds }
                matching.size == trackedIds.size && matching.all { ConversionRepository.isTerminalStatus(it.status) }
            }
            val succeeded = doneJobs
                .filter { it.clientJobId in trackedIds && it.status == "Completed" && !it.outputPathOrUri.isNullOrBlank() }
                .map { it.outputPathOrUri!! to it.outputFormat }

            if (succeeded.isNotEmpty()) {
                runCatching {
                    startActivity(SafFileHelper.shareMultipleFilesIntent(this@QuickShareActivity, succeeded))
                }
                finish()
            } else {
                convertingAndSharing = false
                errorText = doneJobs.firstOrNull { it.clientJobId in trackedIds }?.message
                    ?: getString(R.string.zc_queue_conversionfailed)
            }
        }
    }

    private fun extractSharedUris(intent: Intent?): List<Uri> {
        if (intent == null) return emptyList()
        return when (intent.action) {
            Intent.ACTION_SEND -> {
                @Suppress("DEPRECATION")
                val uri = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableExtra(Intent.EXTRA_STREAM)
                }
                listOfNotNull(uri)
            }

            Intent.ACTION_SEND_MULTIPLE -> {
                @Suppress("DEPRECATION")
                val uris = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
                } else {
                    intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM)
                }
                uris.orEmpty()
            }

            else -> emptyList()
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
private fun QuickShareSheetContent(
    loading: Boolean,
    convertingAndSharing: Boolean,
    fileNames: List<String>,
    builtInPresets: List<ConversionPreset>,
    customPresets: List<ConversionPreset>,
    availableTargets: List<String>,
    selectedTarget: String?,
    quality: Int,
    longestEdge: String,
    hasVideo: Boolean,
    videoDurationMs: Long,
    trimStartMs: Long,
    trimEndMs: Long,
    targetSizeMb: Double?,
    customSizeText: String,
    errorText: String?,
    onSelectTarget: (String) -> Unit,
    onTrimChanged: (Long, Long) -> Unit,
    onSelectTargetMb: (Double?) -> Unit,
    onCustomSizeChanged: (String) -> Unit,
    onApplyPreset: (ConversionPreset) -> Unit,
    onConvertOnly: () -> Unit,
    onConvertAndShare: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = stringResource(R.string.quick_share_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                if (fileNames.isNotEmpty()) {
                    Text(
                        text = fileNames.joinToString(", "),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 12.dp),
                    )
                }
            }

            if (loading) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (convertingAndSharing) {
                Text(
                    text = stringResource(R.string.quick_share_working),
                    style = MaterialTheme.typography.bodyMedium,
                )
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            } else if (fileNames.isEmpty() || availableTargets.isEmpty()) {
                Text(
                    text = errorText ?: stringResource(R.string.quick_share_no_files),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                )
            } else {
                PresetsBar(
                    builtInPresets = builtInPresets,
                    customPresets = customPresets,
                    selectedTarget = selectedTarget,
                    quality = quality,
                    longestEdge = longestEdge,
                    availableTargets = availableTargets,
                    onApplyPreset = onApplyPreset,
                )

                Text(
                    text = stringResource(R.string.zc_rail_convertto),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontWeight = FontWeight.SemiBold,
                )

                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    availableTargets.forEach { fmt ->
                        FilterChip(
                            selected = selectedTarget == fmt,
                            onClick = { onSelectTarget(fmt) },
                            label = { Text(fmt.uppercase()) },
                        )
                    }
                }

                if (hasVideo && selectedTarget != null) {
                    VideoTrimAndSizeCard(
                        durationMs = videoDurationMs,
                        trimStartMs = trimStartMs,
                        trimEndMs = trimEndMs,
                        targetSizeMb = targetSizeMb,
                        customSizeText = customSizeText,
                        targetFormat = selectedTarget,
                        onTrimChanged = onTrimChanged,
                        onSelectTargetMb = onSelectTargetMb,
                        onCustomSizeChanged = onCustomSizeChanged,
                    )
                }

                if (!errorText.isNullOrBlank()) {
                    Text(
                        text = errorText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }

                Spacer(Modifier.height(4.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    OutlinedButton(
                        onClick = onConvertOnly,
                        enabled = selectedTarget != null,
                        modifier = Modifier.weight(1f),
                    ) {
                        Icon(Icons.Default.SwapHoriz, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(stringResource(R.string.quick_share_convert), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Button(
                        onClick = onConvertAndShare,
                        enabled = selectedTarget != null,
                        modifier = Modifier.weight(1.3f),
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            stringResource(R.string.quick_share_convert_and_share),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
