package com.zerofoundry.zeroconverter.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

data class UnifiedJobUi(
    val id: String,
    val fileName: String,
    val outputFormat: String,
    val status: String,
    val stage: String,
    val message: String,
    val percent: Float?,
    val outputPathOrUri: String?,
    val isVideo: Boolean,
    val inputBytes: Long? = null,
    val outputBytes: Long? = null,
    val clientJobId: String = id,
)

data class BatchDispatchItem(
    val clientJobId: String,
    val inputPath: String,
    val fileName: String,
    val outputFormat: String,
    val family: String,
    val originalRealPath: String?,
    val optionsJson: String,
    val outputDirectoryOverride: String? = null,
)

/**
 * Single source of truth for active and completed conversion jobs across
 * [com.zerofoundry.zeroconverter.ui.MainViewModel] and
 * [com.zerofoundry.zeroconverter.service.ConversionForegroundService].
 */
object ConversionRepository {
    private val _jobs = MutableStateFlow<List<UnifiedJobUi>>(emptyList())
    val jobs: StateFlow<List<UnifiedJobUi>> = _jobs.asStateFlow()

    fun createClientBatch(
        items: List<PendingJobInput>,
        queuedMessage: String,
    ): List<BatchDispatchItem> {
        val dispatchItems = items.map { item ->
            BatchDispatchItem(
                clientJobId = "pending_${UUID.randomUUID()}",
                inputPath = item.inputPath,
                fileName = item.displayName,
                outputFormat = item.outputFormat,
                family = item.family,
                originalRealPath = item.originalRealPath,
                optionsJson = item.optionsJson,
                outputDirectoryOverride = item.outputDirectoryOverride,
            )
        }
        val uiEntries = dispatchItems.map { d ->
            UnifiedJobUi(
                id = d.clientJobId,
                fileName = d.fileName,
                outputFormat = d.outputFormat,
                status = "Queued",
                stage = "Queued",
                message = queuedMessage,
                percent = null,
                outputPathOrUri = null,
                isVideo = d.family == "video",
            )
        }
        _jobs.update { current -> uiEntries + current }
        return dispatchItems
    }

    fun bindJobIds(clientToReal: Map<String, String>) {
        if (clientToReal.isEmpty()) return
        _jobs.update { list ->
            list.map { job ->
                val realId = clientToReal[job.id]
                if (realId != null) job.copy(id = realId) else job
            }
        }
    }

    fun updateStatus(id: String, status: String, stage: String? = null, message: String? = null) {
        _jobs.update { list ->
            list.map { job ->
                if (job.id == id) {
                    job.copy(
                        status = status,
                        stage = stage ?: job.stage,
                        message = message ?: job.message,
                    )
                } else {
                    job
                }
            }
        }
    }

    fun updateProgress(id: String, stage: String, message: String, percent: Float?) {
        _jobs.update { list ->
            list.map { job ->
                if (job.id == id && !isTerminalStatus(job.status)) {
                    job.copy(
                        status = "Running",
                        stage = stage,
                        message = message,
                        percent = percent,
                    )
                } else {
                    job
                }
            }
        }
    }

    fun markCompleted(
        id: String,
        outputPathOrUri: String?,
        message: String,
        inputBytes: Long? = null,
        outputBytes: Long? = null,
    ) {
        _jobs.update { list ->
            list.map { job ->
                if (job.id == id) {
                    job.copy(
                        status = "Completed",
                        stage = "Completed",
                        message = message,
                        percent = 100f,
                        outputPathOrUri = outputPathOrUri ?: job.outputPathOrUri,
                        inputBytes = inputBytes ?: job.inputBytes,
                        outputBytes = outputBytes ?: job.outputBytes,
                    )
                } else {
                    job
                }
            }
        }
    }

    fun markFailed(id: String, stage: String, message: String) {
        _jobs.update { list ->
            list.map { job ->
                if (job.id == id) {
                    job.copy(
                        status = "Failed",
                        stage = stage,
                        message = message,
                        percent = null,
                    )
                } else {
                    job
                }
            }
        }
    }

    fun markAllActiveCancelled(cancelledMessage: String) {
        _jobs.update { list ->
            list.map { job ->
                if (!isTerminalStatus(job.status)) {
                    job.copy(
                        status = "Cancelled",
                        stage = "Cancelled",
                        message = cancelledMessage,
                        percent = null,
                    )
                } else {
                    job
                }
            }
        }
    }

    fun clearTerminal() {
        _jobs.update { list -> list.filterNot { isTerminalStatus(it.status) } }
    }

    fun findJob(id: String): UnifiedJobUi? = _jobs.value.firstOrNull { it.id == id }

    fun activeCount(): Int = _jobs.value.count { !isTerminalStatus(it.status) }

    fun hasActiveJobs(): Boolean = activeCount() > 0

    fun isTerminalStatus(status: String): Boolean =
        status == "Completed" || status == "Failed" || status == "Cancelled"
}

data class PendingJobInput(
    val inputPath: String,
    val displayName: String,
    val outputFormat: String,
    val family: String,
    val originalRealPath: String? = null,
    val optionsJson: String,
    val outputDirectoryOverride: String? = null,
)
