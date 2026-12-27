package dev.koft.veladl.download

import dev.koft.veladl.domain.event.AppNoticeChannel
import dev.koft.veladl.domain.repository.SettingsRepository
import dev.koft.veladl.domain.repository.TaskRepository
import dev.koft.veladl.network.NetworkMonitor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlin.concurrent.atomics.AtomicBoolean
import kotlin.concurrent.atomics.ExperimentalAtomicApi

@OptIn(ExperimentalAtomicApi::class)
class CellularDownloadGuard(
    private val networkMonitor: NetworkMonitor,
    private val settingsRepository: SettingsRepository,
    private val taskRepository: TaskRepository,
    private val downloadTaskManager: DownloadTaskManager,
    private val noticeChannel: AppNoticeChannel? = null,
) {
    private val started = AtomicBoolean(false)
    private val pendingUnknownSizeIds = ConcurrentHashMap.newKeySet<String>()
    private val enforcementMutex = Mutex()

    fun start(scope: CoroutineScope) {
        if (!started.compareAndSet(false, true)) return

        scope.launch {
            var seenInitial = false
            networkMonitor.state
                .map { it.isCellular }
                .distinctUntilChanged()
                .collectLatest { isCellular ->
                    if (!seenInitial) {
                        seenInitial = true
                        return@collectLatest
                    }
                    if (isCellular) {
                        enforceCurrentLimit(fromNetworkSwitch = true)
                    } else {
                        pendingUnknownSizeIds.clear()
                    }
                }
        }

        scope.launch {
            taskRepository.observeTasks().collect { tasks ->
                if (pendingUnknownSizeIds.isEmpty()) return@collect
                if (!networkMonitor.currentSnapshot().isCellular) {
                    pendingUnknownSizeIds.clear()
                    return@collect
                }
                val taskById = tasks.associateBy { it.infoHash.lowercase() }
                val readyIds = ArrayList<String>()
                val iterator = pendingUnknownSizeIds.iterator()
                while (iterator.hasNext()) {
                    val id = iterator.next()
                    val task = taskById[id]
                    if (task == null || task.status !in ACTIVE_DOWNLOAD_STATUSES) {
                        iterator.remove()
                    } else if (task.totalBytes > 0L) {
                        iterator.remove()
                        readyIds += id
                    }
                }
                if (readyIds.isNotEmpty()) {
                    enforceDeferredTasks(readyIds)
                }
            }
        }
    }

    suspend fun onLimitChanged(newLimitMb: Int) {
        if (newLimitMb <= 0) {
            pendingUnknownSizeIds.clear()
            return
        }
        if (networkMonitor.currentSnapshot().isCellular) {
            enforceCurrentLimit(fromNetworkSwitch = false, limitMbOverride = newLimitMb)
        }
    }

    private suspend fun enforceCurrentLimit(
        fromNetworkSwitch: Boolean,
        limitMbOverride: Int? = null,
    ) = enforcementMutex.withLock {
        if (!networkMonitor.currentSnapshot().isCellular) {
            pendingUnknownSizeIds.clear()
            return@withLock
        }
        val limitMb = limitMbOverride ?: settingsRepository.settings.first().cellularDownloadLimitMb
        if (limitMb <= 0) {
            pendingUnknownSizeIds.clear()
            return@withLock
        }
        val limitBytes = limitMb.toLong() * 1024L * 1024L
        val result = downloadTaskManager.pauseActiveTasksExceedingLimit(
            limitBytes = limitBytes,
            shouldProceed = { networkMonitor.currentSnapshot().isCellular },
        )
        pendingUnknownSizeIds.clear()
        if (networkMonitor.currentSnapshot().isCellular) {
            pendingUnknownSizeIds.addAll(result.unknownSizeTaskIds)
        }
        if (result.pausedTasks.isNotEmpty()) {
            val prefix = if (fromNetworkSwitch) "已切换移动网络，" else "移动网络下"
            noticeChannel?.emitToast(
                message = "${prefix}已暂停 ${result.pausedTasks.size} 个超 ${formatLimitToastLabel(limitMb)} 任务",
                autoDismissMs = 3_500L,
            )
        }
    }

    private suspend fun enforceDeferredTasks(taskIds: List<String>) = enforcementMutex.withLock {
        if (!networkMonitor.currentSnapshot().isCellular) return@withLock
        val limitMb = settingsRepository.settings.first().cellularDownloadLimitMb
        if (limitMb <= 0) return@withLock
        val paused = downloadTaskManager.pauseTasksIfExceedingLimit(
            taskIds = taskIds,
            limitBytes = limitMb.toLong() * 1024L * 1024L,
            shouldProceed = { networkMonitor.currentSnapshot().isCellular },
        )
        if (paused.isNotEmpty()) {
            noticeChannel?.emitToast(
                message = "移动网络下已暂停 ${paused.size} 个超 ${formatLimitToastLabel(limitMb)} 任务",
                autoDismissMs = 3_500L,
            )
        }
    }

    private fun formatLimitToastLabel(limitMb: Int): String = when {
        limitMb >= 1024 && limitMb % 1024 == 0 -> "${limitMb / 1024} GB"
        else -> "$limitMb MB"
    }
}
