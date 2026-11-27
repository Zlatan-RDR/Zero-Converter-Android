package com.zerofoundry.zeroconverter.bridge

import org.json.JSONArray
import org.json.JSONObject

interface NativeJobEventListener {
    fun onJobEvent(eventJson: String)
}

data class FormatDescriptor(
    val id: String,
    val canonicalExtension: String,
    val aliases: List<String>,
    val canRead: Boolean,
    val canWrite: Boolean,
)

data class ConversionRoute(
    val input: String,
    val outputs: List<String>,
)

data class FamilyCapabilities(
    val family: String,
    val descriptors: List<FormatDescriptor>,
    val routes: List<ConversionRoute>,
)

data class AppCapabilities(
    val families: List<FamilyCapabilities>,
) {
    fun outputsFor(family: String, inputExt: String): List<String> {
        val fam = families.firstOrNull { it.family == family } ?: return emptyList()
        val canonical = fam.descriptors.firstOrNull {
            it.id.equals(inputExt, true) ||
                it.canonicalExtension.equals(inputExt, true) ||
                it.aliases.any { a -> a.equals(inputExt, true) }
        }?.id ?: inputExt.lowercase()
        return fam.routes.firstOrNull { it.input.equals(canonical, true) }?.outputs ?: emptyList()
    }

    fun sharedOutputs(items: List<Pair<String, String>>): List<String> {
        if (items.isEmpty()) return emptyList()
        var common: Set<String>? = null
        for ((family, ext) in items) {
            val outs = outputsFor(family, ext).toSet()
            common = if (common == null) outs else common.intersect(outs)
        }
        return common?.toList()?.sorted() ?: emptyList()
    }
}

data class FileProbe(
    val path: String,
    val name: String,
    val extension: String,
    val sizeBytes: Long,
    val kind: String,
    val probeStatus: String,
    val isLarge: Boolean,
    val width: Int?,
    val height: Int?,
    val megapixels: Double?,
    val isOversizedPreview: Boolean,
    val durationSeconds: Double?,
    val sampleRate: Int?,
    val channels: Int?,
)

data class PreflightResult(
    val isValid: Boolean,
    val code: String?,
    val message: String?,
    val currentWidth: Int?,
    val currentHeight: Int?,
    val maxWidth: Int?,
    val maxHeight: Int?,
    val suggestedAction: String?,
)

data class JobProgressInfo(
    val stage: String,
    val message: String,
    val percent: Float?,
)

data class JobFailureInfo(
    val stage: String,
    val kind: String,
    val message: String,
)

data class JobStatusInfo(
    val id: String,
    val status: String,
    val inputPath: String,
    val outputPath: String,
    val outputFormat: String,
    val progress: JobProgressInfo,
    val failure: JobFailureInfo?,
    val success: Boolean?,
    val resultOutputPath: String?,
    val resultMessage: String?,
    val inputBytes: Long?,
    val outputBytes: Long?,
)

data class QueueSummaryInfo(
    val status: String,
    val total: Int,
    val queued: Int,
    val running: Int,
    val completed: Int,
    val failed: Int,
    val cancelled: Int,
)

data class ThumbnailResult(
    val ok: Boolean,
    val cachedPath: String?,
    val width: Int?,
    val height: Int?,
    val error: String?,
)

data class ParsedModifiers(
    val cleanName: String,
    val targetFormat: String?,
    val askOptions: Boolean,
    val keepOriginal: Boolean,
    val maxSize: Int?,
)

data class FolderCollectResult(
    val files: List<String>,
    val truncated: Boolean,
    val limit: Int,
)

object NativeEngine {
    init {
        System.loadLibrary("zeroconverter_android")
    }

    private external fun nativeInit()
    private external fun nativeSetEventListener(listener: NativeJobEventListener?)
    private external fun nativeGetCapabilitiesJson(): String
    private external fun nativeProbeFilesJson(pathsJson: String): String
    private external fun nativePreflightJson(submitJson: String): String
    private external fun nativeSubmitBatchJson(batchJson: String): String
    private external fun nativeListJobsJson(): String
    private external fun nativeGetQueueSummaryJson(): String
    private external fun nativeCancelJob(jobId: String): Boolean
    private external fun nativeCancelAllJobs()
    private external fun nativePurgeTerminalJobs()
    private external fun nativeGenerateThumbnailJson(
        cacheRoot: String,
        sourcePath: String,
        size: Int,
    ): String

    private external fun nativeParseRenameModifiersJson(fileName: String): String
    private external fun nativeCollectFolderFilesJson(folderPath: String, recursive: Boolean): String

    fun init() {
        nativeInit()
    }

    fun setEventListener(listener: NativeJobEventListener?) {
        nativeSetEventListener(listener)
    }

    fun getCapabilities(): AppCapabilities {
        val root = JSONObject(nativeGetCapabilitiesJson())
        val familiesArr = root.optJSONArray("families") ?: JSONArray()
        val families = buildList {
            for (i in 0 until familiesArr.length()) {
                val fObj = familiesArr.getJSONObject(i)
                val descArr = fObj.optJSONArray("descriptors") ?: JSONArray()
                val descriptors = buildList {
                    for (j in 0 until descArr.length()) {
                        val d = descArr.getJSONObject(j)
                        val aliasArr = d.optJSONArray("aliases") ?: JSONArray()
                        val aliases = List(aliasArr.length()) { k -> aliasArr.getString(k) }
                        add(
                            FormatDescriptor(
                                id = d.getString("id"),
                                canonicalExtension = d.getString("canonical_extension"),
                                aliases = aliases,
                                canRead = d.getBoolean("can_read"),
                                canWrite = d.getBoolean("can_write"),
                            ),
                        )
                    }
                }
                val routeArr = fObj.optJSONArray("routes") ?: JSONArray()
                val routes = buildList {
                    for (j in 0 until routeArr.length()) {
                        val r = routeArr.getJSONObject(j)
                        val outsArr = r.optJSONArray("outputs") ?: JSONArray()
                        add(
                            ConversionRoute(
                                input = r.getString("input"),
                                outputs = List(outsArr.length()) { k -> outsArr.getString(k) },
                            ),
                        )
                    }
                }
                add(
                    FamilyCapabilities(
                        family = fObj.getString("family"),
                        descriptors = descriptors,
                        routes = routes,
                    ),
                )
            }
        }
        return AppCapabilities(families)
    }

    fun probeFiles(paths: List<String>): List<FileProbe> {
        val arr = JSONArray(paths)
        val out = JSONArray(nativeProbeFilesJson(arr.toString()))
        return buildList {
            for (i in 0 until out.length()) {
                val o = out.getJSONObject(i)
                add(
                    FileProbe(
                        path = o.getString("path"),
                        name = o.getString("name"),
                        extension = o.getString("extension"),
                        sizeBytes = o.getLong("size_bytes"),
                        kind = o.getString("kind"),
                        probeStatus = o.getString("probe_status"),
                        isLarge = o.optBoolean("is_large", false),
                        width = if (o.isNull("width")) null else o.optInt("width"),
                        height = if (o.isNull("height")) null else o.optInt("height"),
                        megapixels = if (o.isNull("megapixels")) null else o.optDouble("megapixels"),
                        isOversizedPreview = o.optBoolean("is_oversized_preview", false),
                        durationSeconds = if (o.isNull("duration_seconds")) null else o.optDouble("duration_seconds"),
                        sampleRate = if (o.isNull("sample_rate")) null else o.optInt("sample_rate"),
                        channels = if (o.isNull("channels")) null else o.optInt("channels"),
                    ),
                )
            }
        }
    }

    fun preflight(
        inputPath: String,
        outputFolder: String?,
        outputFormat: String,
        options: Map<String, Any?>,
    ): PreflightResult {
        val obj = buildSubmitJson(inputPath, outputFolder, outputFormat, options)
        val res = JSONObject(nativePreflightJson(obj.toString()))
        return PreflightResult(
            isValid = res.optBoolean("is_valid", false),
            code = res.optString("code").takeIf { !res.isNull("code") && it.isNotEmpty() },
            message = res.optString("message").takeIf { !res.isNull("message") && it.isNotEmpty() },
            currentWidth = if (res.isNull("current_width")) null else res.optInt("current_width"),
            currentHeight = if (res.isNull("current_height")) null else res.optInt("current_height"),
            maxWidth = if (res.isNull("max_width")) null else res.optInt("max_width"),
            maxHeight = if (res.isNull("max_height")) null else res.optInt("max_height"),
            suggestedAction = res.optString("suggested_action").takeIf {
                !res.isNull("suggested_action") && it.isNotEmpty()
            },
        )
    }

    fun submitBatch(items: List<ConversionSubmitItem>): List<String> {
        val conversions = JSONArray()
        for (item in items) {
            conversions.put(
                buildSubmitJson(
                    item.inputPath,
                    item.outputFolder,
                    item.outputFormat,
                    item.options,
                ),
            )
        }
        val payload = JSONObject().put("conversions", conversions)
        val res = JSONObject(nativeSubmitBatchJson(payload.toString()))
        if (res.has("error")) {
            throw IllegalStateException(res.getString("error"))
        }
        val ids = res.optJSONArray("job_ids") ?: JSONArray()
        return List(ids.length()) { idx -> ids.getString(idx) }
    }

    fun listJobs(): List<JobStatusInfo> {
        val arr = JSONArray(nativeListJobsJson())
        return List(arr.length()) { idx -> parseJobStatus(arr.getJSONObject(idx)) }
    }

    fun getQueueSummary(): QueueSummaryInfo {
        val obj = JSONObject(nativeGetQueueSummaryJson())
        return QueueSummaryInfo(
            status = obj.optString("status", "Idle"),
            total = obj.optInt("total", 0),
            queued = obj.optInt("queued", 0),
            running = obj.optInt("running", 0),
            completed = obj.optInt("completed", 0),
            failed = obj.optInt("failed", 0),
            cancelled = obj.optInt("cancelled", 0),
        )
    }

    fun cancelJob(jobId: String): Boolean = nativeCancelJob(jobId)

    fun cancelAllJobs() = nativeCancelAllJobs()

    fun purgeTerminalJobs() = nativePurgeTerminalJobs()

    fun generateThumbnail(cacheRoot: String, sourcePath: String, size: Int = 256): ThumbnailResult {
        val obj = JSONObject(nativeGenerateThumbnailJson(cacheRoot, sourcePath, size))
        return ThumbnailResult(
            ok = obj.optBoolean("ok", false),
            cachedPath = obj.optString("cached_path").takeIf { !obj.isNull("cached_path") },
            width = if (obj.isNull("width")) null else obj.optInt("width"),
            height = if (obj.isNull("height")) null else obj.optInt("height"),
            error = obj.optString("error").takeIf { !obj.isNull("error") },
        )
    }

    fun parseRenameModifiers(fileName: String): ParsedModifiers {
        val obj = JSONObject(nativeParseRenameModifiersJson(fileName))
        return ParsedModifiers(
            cleanName = obj.optString("clean_name", fileName),
            targetFormat = obj.optString("target_format").takeIf {
                !obj.isNull("target_format") && it.isNotEmpty()
            },
            askOptions = obj.optBoolean("ask_options", false),
            keepOriginal = obj.optBoolean("keep_original", false),
            maxSize = if (obj.isNull("max_size")) null else obj.optInt("max_size"),
        )
    }

    fun collectFolderFiles(folderPath: String, recursive: Boolean = true): FolderCollectResult {
        val obj = JSONObject(nativeCollectFolderFilesJson(folderPath, recursive))
        val arr = obj.optJSONArray("files") ?: JSONArray()
        return FolderCollectResult(
            files = List(arr.length()) { idx -> arr.getString(idx) },
            truncated = obj.optBoolean("truncated", false),
            limit = obj.optInt("limit", 2000),
        )
    }

    private fun buildSubmitJson(
        inputPath: String,
        outputFolder: String?,
        outputFormat: String,
        options: Map<String, Any?>,
    ): JSONObject {
        val obj = JSONObject()
        obj.put("input_path", inputPath)
        if (outputFolder != null) obj.put("output_folder", outputFolder)
        obj.put("output_format", outputFormat)
        for ((k, v) in options) {
            if (v != null) obj.put(k, v)
        }
        return obj
    }

    private fun parseJobStatus(o: JSONObject): JobStatusInfo {
        val req = o.getJSONObject("request")
        val prog = o.getJSONObject("progress")
        val fail = o.optJSONObject("failure")
        val res = o.optJSONObject("result")
        return JobStatusInfo(
            id = o.getString("id"),
            status = o.getString("status"),
            inputPath = req.getString("input_path"),
            outputPath = req.optString("output_path", ""),
            outputFormat = req.getString("output_format"),
            progress = JobProgressInfo(
                stage = prog.optString("stage", ""),
                message = prog.optString("message", ""),
                percent = if (prog.isNull("percent")) null else prog.optDouble("percent").toFloat(),
            ),
            failure = fail?.let {
                JobFailureInfo(
                    stage = it.optString("stage", ""),
                    kind = it.optString("kind", ""),
                    message = it.optString("message", ""),
                )
            },
            success = res?.optBoolean("success"),
            resultOutputPath = res?.optString("output_path")?.takeIf { !res.isNull("output_path") },
            resultMessage = res?.optString("message"),
            inputBytes = res?.optJSONObject("input_integrity")?.optLong("byte_size"),
            outputBytes = res?.optJSONObject("output_integrity")?.optLong("byte_size"),
        )
    }
}

data class ConversionSubmitItem(
    val inputPath: String,
    val outputFolder: String?,
    val outputFormat: String,
    val options: Map<String, Any?> = emptyMap(),
)
