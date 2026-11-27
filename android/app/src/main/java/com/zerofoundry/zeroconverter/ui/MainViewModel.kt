package com.zerofoundry.zeroconverter.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.zerofoundry.zeroconverter.R
import com.zerofoundry.zeroconverter.bridge.AppCapabilities
import com.zerofoundry.zeroconverter.bridge.FileProbe
import com.zerofoundry.zeroconverter.bridge.NativeEngine
import com.zerofoundry.zeroconverter.bridge.PreflightResult
import com.zerofoundry.zeroconverter.data.AppPreferences
import com.zerofoundry.zeroconverter.data.AppSettingsRepository
import com.zerofoundry.zeroconverter.data.ConversionPreset
import com.zerofoundry.zeroconverter.data.ConversionRepository
import com.zerofoundry.zeroconverter.data.PendingJobInput
import com.zerofoundry.zeroconverter.data.PresetStore
import com.zerofoundry.zeroconverter.data.SafFileHelper
import com.zerofoundry.zeroconverter.data.SafeTrashManager
import com.zerofoundry.zeroconverter.data.StagedInput
import com.zerofoundry.zeroconverter.data.TrashEntry
import com.zerofoundry.zeroconverter.data.UnifiedJobUi
import com.zerofoundry.zeroconverter.service.ConversionForegroundService
import com.zerofoundry.zeroconverter.service.FolderWatchService
import com.zerofoundry.zeroconverter.update.ReleaseInfo
import com.zerofoundry.zeroconverter.update.UpdateCheckState
import com.zerofoundry.zeroconverter.update.UpdateChecker
import com.zerofoundry.zeroconverter.update.UpdateRepository
import com.zerofoundry.zeroconverter.video.readVideoDurationMs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

data class QueuedFileUi(
    val staged: StagedInput,
    val probe: FileProbe,
    val thumbnailPath: String? = null,
)

data class QuickOptionsPrompt(
    val path: String,
    val targetFormat: String,
    val maxSize: Int?,
)

data class PermissionUiState(
    val notificationsGranted: Boolean = true,
    val allFilesGranted: Boolean = false,
    val batteryExemptGranted: Boolean = false,
)

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val context = app.applicationContext
    val settingsRepo = AppSettingsRepository(context)
    private val trashManager: SafeTrashManager
        get() = SafeTrashManager.forContext(context)
    val preferences: StateFlow<AppPreferences> = settingsRepo.state
    val updateState: StateFlow<UpdateCheckState> = UpdateRepository.state

    // Live service state & diagnostics for Rename-to-Convert
    val watchServiceRunning: StateFlow<Boolean> = FolderWatchService.isRunning
    val watchLastEvent: StateFlow<String?> = FolderWatchService.lastEvent
    val watchLastError: StateFlow<String?> = FolderWatchService.lastError
    val watchDirCount: StateFlow<Int> = FolderWatchService.observedDirCount

    // Single source of truth shared directly with ConversionForegroundService
    val jobs: StateFlow<List<UnifiedJobUi>> = ConversionRepository.jobs

    private val _capabilities = MutableStateFlow<AppCapabilities?>(null)
    val capabilities: StateFlow<AppCapabilities?> = _capabilities.asStateFlow()

    private val _files = MutableStateFlow<List<QueuedFileUi>>(emptyList())
    val files: StateFlow<List<QueuedFileUi>> = _files.asStateFlow()

    private val _availableTargets = MutableStateFlow<List<String>>(emptyList())
    val availableTargets: StateFlow<List<String>> = _availableTargets.asStateFlow()

    private val _selectedTarget = MutableStateFlow<String?>(null)
    val selectedTarget: StateFlow<String?> = _selectedTarget.asStateFlow()

    private val _quality = MutableStateFlow(90)
    val quality: StateFlow<Int> = _quality.asStateFlow()

    private val _longestEdge = MutableStateFlow("")
    val longestEdge: StateFlow<String> = _longestEdge.asStateFlow()

    private val _ddsFormat = MutableStateFlow("bc7")
    val ddsFormat: StateFlow<String> = _ddsFormat.asStateFlow()

    private val _ddsMipmaps = MutableStateFlow(false)
    val ddsMipmaps: StateFlow<Boolean> = _ddsMipmaps.asStateFlow()

    private val _audioBitrateKbps = MutableStateFlow<Int?>(null)
    val audioBitrateKbps: StateFlow<Int?> = _audioBitrateKbps.asStateFlow()

    private val _audioMono = MutableStateFlow(false)
    val audioMono: StateFlow<Boolean> = _audioMono.asStateFlow()

    private val _videoDurationMs = MutableStateFlow(0L)
    val videoDurationMs: StateFlow<Long> = _videoDurationMs.asStateFlow()

    private val _trimStartMs = MutableStateFlow(0L)
    val trimStartMs: StateFlow<Long> = _trimStartMs.asStateFlow()

    private val _trimEndMs = MutableStateFlow(0L)
    val trimEndMs: StateFlow<Long> = _trimEndMs.asStateFlow()

    private val _targetSizeMb = MutableStateFlow<Double?>(null)
    val targetSizeMb: StateFlow<Double?> = _targetSizeMb.asStateFlow()

    private val _customTargetMbText = MutableStateFlow("")
    val customTargetMbText: StateFlow<String> = _customTargetMbText.asStateFlow()

    private val _preflight = MutableStateFlow<PreflightResult?>(null)
    val preflight: StateFlow<PreflightResult?> = _preflight.asStateFlow()

    private val _largeFilesConfirm = MutableStateFlow<List<QueuedFileUi>>(emptyList())
    val largeFilesConfirm: StateFlow<List<QueuedFileUi>> = _largeFilesConfirm.asStateFlow()

    private val _bannerMessage = MutableStateFlow<String?>(null)
    val bannerMessage: StateFlow<String?> = _bannerMessage.asStateFlow()

    private val _quickPrompt = MutableStateFlow<QuickOptionsPrompt?>(null)
    val quickPrompt: StateFlow<QuickOptionsPrompt?> = _quickPrompt.asStateFlow()

    private val _trashEntries = MutableStateFlow<List<TrashEntry>>(emptyList())
    val trashEntries: StateFlow<List<TrashEntry>> = _trashEntries.asStateFlow()

    private val _permissionState = MutableStateFlow(currentPermissionState())
    val permissionState: StateFlow<PermissionUiState> = _permissionState.asStateFlow()

    private val _showOnboarding = MutableStateFlow(!settingsRepo.state.value.onboardingCompleted)
    val showOnboarding: StateFlow<Boolean> = _showOnboarding.asStateFlow()

    init {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                NativeEngine.init()
                _capabilities.value = NativeEngine.getCapabilities()
            }
            runCatching {
                _trashEntries.value = trashManager.listTrash()
            }.onFailure {
                _trashEntries.value = emptyList()
            }
        }
        viewModelScope.launch(Dispatchers.IO) {
            SafeTrashManager.revision.collect {
                _trashEntries.value = runCatching { trashManager.listTrash() }
                    .getOrDefault(emptyList())
            }
        }
    }

    fun addUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch(Dispatchers.IO) {
            val staged = uris.mapNotNull { SafFileHelper.stageUri(context, it) }
            ingestStaged(staged)
        }
    }

    fun addFolderTree(treeUri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val res = SafFileHelper.stageFolderTree(context, treeUri)
            if (res.truncated) {
                _bannerMessage.value = context.getString(
                    R.string.folder_truncated_notice,
                    SafFileHelper.MAX_FOLDER_FILES,
                )
            }
            ingestStaged(res.inputs)
        }
    }

    private fun ingestStaged(staged: List<StagedInput>) {
        if (staged.isEmpty()) return
        if (_capabilities.value == null) {
            runCatching {
                NativeEngine.init()
                _capabilities.value = NativeEngine.getCapabilities()
            }
        }
        val probed = NativeEngine.probeFiles(staged.map { it.localPath }).associateBy { it.path }
        val thumbRoot = SafFileHelper.cacheThumbDir(context).absolutePath
        val newItems = staged.mapNotNull { item ->
            val p = probed[item.localPath] ?: return@mapNotNull null
            // Safety guard: never generate thumbnail for >100 MP images (prevents OOM)
            val thumb = if (p.kind == "image" && !p.isOversizedPreview) {
                NativeEngine.generateThumbnail(thumbRoot, item.localPath, 192).cachedPath
            } else {
                null
            }
            QueuedFileUi(item, p, thumb)
        }
        val merged = (_files.value + newItems).distinctBy { it.staged.localPath }
        _files.value = merged
        val firstVideo = merged.firstOrNull { it.probe.kind == "video" }
        val dur = firstVideo?.let { readVideoDurationMs(it.staged.localPath) } ?: 0L
        _videoDurationMs.value = dur
        _trimStartMs.value = 0L
        _trimEndMs.value = dur
        recomputeTargets(merged)
    }

    fun removeFile(path: String) {
        val next = _files.value.filterNot { it.staged.localPath == path }
        _files.value = next
        if (next.none { it.probe.kind == "video" }) {
            _videoDurationMs.value = 0L
            _trimStartMs.value = 0L
            _trimEndMs.value = 0L
        }
        recomputeTargets(next)
    }

    fun clearFiles() {
        _files.value = emptyList()
        _availableTargets.value = emptyList()
        _selectedTarget.value = null
        _preflight.value = null
        _videoDurationMs.value = 0L
        _trimStartMs.value = 0L
        _trimEndMs.value = 0L
        _targetSizeMb.value = null
        _customTargetMbText.value = ""
    }

    fun selectTarget(format: String) {
        _selectedTarget.value = format
        runPreflight()
    }

    fun setQuality(q: Int) {
        _quality.value = q.coerceIn(1, 100)
    }

    fun setLongestEdge(value: String) {
        _longestEdge.value = value.filter { it.isDigit() }.take(5)
        runPreflight()
    }

    fun applyIcoFit256() {
        _longestEdge.value = "256"
        runPreflight()
    }

    fun setDdsFormat(fmt: String) {
        _ddsFormat.value = fmt
    }

    fun setDdsMipmaps(enabled: Boolean) {
        _ddsMipmaps.value = enabled
    }

    fun setAudioBitrate(kbps: Int?) {
        _audioBitrateKbps.value = kbps
    }

    fun setAudioMono(mono: Boolean) {
        _audioMono.value = mono
    }

    fun setTrimRange(startMs: Long, endMs: Long) {
        _trimStartMs.value = startMs.coerceAtLeast(0L)
        _trimEndMs.value = endMs.coerceAtLeast(_trimStartMs.value)
    }

    fun setTargetSizeMb(mb: Double?) {
        _targetSizeMb.value = mb?.takeIf { it > 0.0 }
    }

    fun setCustomTargetMbText(text: String) {
        _customTargetMbText.value = text
    }

    fun applyPreset(preset: ConversionPreset) {
        _quality.value = preset.quality.coerceIn(1, 100)
        _longestEdge.value = preset.maxEdge?.toString().orEmpty()
        if (preset.targetFormat in _availableTargets.value || _availableTargets.value.isEmpty()) {
            _selectedTarget.value = preset.targetFormat
        }
        runPreflight()
    }

    fun saveCurrentAsPreset(name: String) {
        val cleanName = name.trim()
        val target = _selectedTarget.value ?: return
        if (cleanName.isEmpty()) return
        val preset = ConversionPreset(
            id = "custom_${System.currentTimeMillis()}",
            name = cleanName,
            targetFormat = target,
            maxEdge = _longestEdge.value.toIntOrNull()?.takeIf { it > 0 },
            quality = _quality.value,
            isBuiltIn = false,
        )
        settingsRepo.addCustomPreset(preset)
    }

    fun deleteCustomPreset(presetId: String) {
        settingsRepo.removeCustomPreset(presetId)
    }

    fun builtInPresets(): List<ConversionPreset> = PresetStore.builtInPresets(context)

    private fun currentPermissionState(): PermissionUiState = runCatching {
        PermissionUiState(
            notificationsGranted = AppSettingsRepository.hasNotificationPermission(context),
            allFilesGranted = AppSettingsRepository.hasAllFilesAccess(),
            batteryExemptGranted = AppSettingsRepository.isIgnoringBatteryOptimizations(context),
        )
    }.getOrDefault(PermissionUiState())

    fun refreshPermissions() {
        _permissionState.value = currentPermissionState()
    }

    fun openOnboarding() {
        _showOnboarding.value = true
    }

    fun completeOnboarding() {
        settingsRepo.setOnboardingCompleted(true)
        _showOnboarding.value = false
    }

    private fun recomputeTargets(items: List<QueuedFileUi>) {
        val caps = _capabilities.value ?: return
        val pairs = items.filter { it.probe.kind != "unknown" }
            .map { it.probe.kind to it.probe.extension }
        val shared = caps.sharedOutputs(pairs)
        _availableTargets.value = shared
        if (_selectedTarget.value !in shared) {
            _selectedTarget.value = shared.firstOrNull()
        }
        runPreflight()
    }

    private fun buildOptionsJson(confirmLarge: Boolean): JSONObject {
        val obj = JSONObject()
        obj.put("quality", _quality.value)
        obj.put("overwrite", preferences.value.overwriteExisting)
        obj.put("confirm_large", confirmLarge)
        _longestEdge.value.toIntOrNull()?.takeIf { it > 0 }?.let {
            obj.put("longest_edge", it)
        }
        if (_selectedTarget.value == "dds") {
            obj.put("dds_format", _ddsFormat.value)
            obj.put("dds_mipmaps", _ddsMipmaps.value)
        }
        _audioBitrateKbps.value?.let { obj.put("bitrate_kbps", it) }
        if (_audioMono.value) {
            obj.put("channels", 1)
        }
        val dur = _videoDurationMs.value
        val s = _trimStartMs.value
        val e = _trimEndMs.value
        if (dur > 0L && (s > 0L || e in 1L until dur)) {
            obj.put("trim_start_ms", s)
            if (e > s) obj.put("trim_end_ms", e)
        }
        _targetSizeMb.value?.takeIf { it > 0.0 }?.let {
            obj.put("target_size_mb", it)
        }
        return obj
    }

    private fun runPreflight() {
        val target = _selectedTarget.value ?: run {
            _preflight.value = null
            return
        }
        val first = _files.value.firstOrNull { it.probe.kind != "unknown" } ?: run {
            _preflight.value = null
            return
        }
        viewModelScope.launch(Dispatchers.IO) {
            if (first.probe.kind == "video") {
                _preflight.value = PreflightResult(true, null, null, null, null, null, null, null)
                return@launch
            }
            val optsMap = mutableMapOf<String, Any?>(
                "quality" to _quality.value,
                "overwrite" to preferences.value.overwriteExisting,
                "confirm_large" to true,
            )
            _longestEdge.value.toIntOrNull()?.takeIf { it > 0 }?.let {
                optsMap["longest_edge"] = it
            }
            _preflight.value = NativeEngine.preflight(
                inputPath = first.staged.localPath,
                outputFolder = SafFileHelper.defaultOutputDir(context).absolutePath,
                outputFormat = target,
                options = optsMap,
            )
        }
    }

    fun startConversion(largeConfirmed: Boolean = false) {
        val target = _selectedTarget.value ?: return
        val items = _files.value.filter { it.probe.kind != "unknown" }
        if (items.isEmpty()) return

        val largeItems = items.filter { it.probe.isLarge }
        if (largeItems.isNotEmpty() && !largeConfirmed) {
            _largeFilesConfirm.value = largeItems
            return
        }
        _largeFilesConfirm.value = emptyList()

        val opts = buildOptionsJson(confirmLarge = true)
        val optsStr = opts.toString()
        val pending = items.map { item ->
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
            queuedMessage = context.getString(R.string.zc_status_queued),
        )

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
        val batchJson = JSONObject().put("items", jsonItems).toString()
        ConversionForegroundService.startBatch(context, batchJson)

        // Auto-clear selected input files so the next batch starts clean
        clearFiles()
    }

    fun dismissLargeFilesDialog() {
        _largeFilesConfirm.value = emptyList()
    }

    fun cancelJob(jobId: String) {
        ConversionForegroundService.cancelJob(context, jobId)
    }

    fun cancelAll() {
        ConversionForegroundService.cancelAll(context)
    }

    fun clearTerminalJobs() {
        ConversionRepository.clearTerminal()
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { NativeEngine.purgeTerminalJobs() }
        }
    }

    fun toggleAutoUpdate(enabled: Boolean) {
        settingsRepo.setAutoUpdateCheck(enabled)
        UpdateChecker.schedulePeriodic(context, enabled)
    }

    fun checkUpdatesNow() {
        viewModelScope.launch {
            UpdateChecker.checkNow(context, notifyIfAvailable = false)
        }
    }

    fun installUpdate(release: ReleaseInfo) {
        viewModelScope.launch {
            UpdateChecker.downloadAndInstall(context, release)
        }
    }

    fun toggleRenameToConvert(enabled: Boolean) {
        settingsRepo.setFolderWatch(enabled)
        if (enabled) {
            FolderWatchService.start(context)
        } else {
            FolderWatchService.stop(context)
        }
    }

    fun addExtraWatchFolder(folderPath: String) {
        settingsRepo.addExtraWatchFolder(folderPath)
        if (preferences.value.folderWatchEnabled) {
            FolderWatchService.start(context)
        }
    }

    fun removeExtraWatchFolder(folderPath: String) {
        settingsRepo.removeExtraWatchFolder(folderPath)
        if (preferences.value.folderWatchEnabled) {
            FolderWatchService.start(context)
        }
    }

    fun toggleDefaultFolderExcluded(folderPath: String, excluded: Boolean) {
        settingsRepo.toggleDefaultFolderExcluded(folderPath, excluded)
        if (preferences.value.folderWatchEnabled) {
            FolderWatchService.start(context)
        }
    }

    fun refreshTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            _trashEntries.value = runCatching { trashManager.listTrash() }
                .getOrDefault(emptyList())
        }
    }

    fun restoreTrashEntry(entry: TrashEntry) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { trashManager.restore(entry) }
            _trashEntries.value = runCatching { trashManager.listTrash() }
                .getOrDefault(emptyList())
        }
    }

    fun emptyTrash() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching { trashManager.emptyTrash() }
            _trashEntries.value = emptyList()
        }
    }

    fun showQuickPrompt(path: String, target: String, maxSize: Int?) {
        _quickPrompt.value = QuickOptionsPrompt(path, target, maxSize)
    }

    fun submitQuickPrompt(quality: Int, longestEdge: Int?) {
        val req = _quickPrompt.value ?: return
        _quickPrompt.value = null
        viewModelScope.launch(Dispatchers.IO) {
            val probe = NativeEngine.probeFiles(listOf(req.path)).firstOrNull() ?: return@launch
            val opts = JSONObject().apply {
                put("quality", quality)
                put("confirm_large", true)
                if (longestEdge != null && longestEdge > 0) {
                    put("longest_edge", longestEdge)
                }
            }
            val origPath = if (!preferences.value.keepOriginal) req.path else null
            val parentDir = File(req.path).parentFile?.absolutePath
            val dispatchItems = ConversionRepository.createClientBatch(
                items = listOf(
                    PendingJobInput(
                        inputPath = req.path,
                        displayName = File(req.path).name,
                        outputFormat = req.targetFormat,
                        family = probe.kind,
                        originalRealPath = origPath,
                        optionsJson = opts.toString(),
                        outputDirectoryOverride = parentDir,
                    ),
                ),
                queuedMessage = context.getString(R.string.zc_status_queued),
            )
            val d = dispatchItems.first()
            val item = JSONObject().apply {
                put("client_job_id", d.clientJobId)
                put("input_path", d.inputPath)
                put("output_format", d.outputFormat)
                put("family", d.family)
                if (parentDir != null) put("output_dir_override", parentDir)
                if (origPath != null) put("original_real_path", origPath)
                put("options", opts)
            }
            val batch = JSONObject().put("items", JSONArray().put(item))
            ConversionForegroundService.startBatch(context, batch.toString())
        }
    }

    fun dismissQuickPrompt() {
        _quickPrompt.value = null
    }

    fun dismissBanner() {
        _bannerMessage.value = null
    }
}
