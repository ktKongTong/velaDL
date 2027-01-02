package dev.koft.veladl.player

import java.util.concurrent.atomic.AtomicReference

/**
 * Tracks active in-app playback so [dev.koft.veladl.ui.screens.TasksViewModel.onAppForegroundResumed]
 * never prematurely releases BT playback priority while [PlayerActivity] is open or in PiP.
 */
object ActivePlaybackState {
    data class Key(
        val taskId: String,
        val fileIndex: Int,
    )

    private val activeKey = AtomicReference<Key?>(null)

    fun markActive(taskId: String, fileIndex: Int) {
        if (taskId.isBlank()) return
        activeKey.set(Key(taskId.lowercase(), fileIndex))
    }

    fun clear(taskId: String? = null, fileIndex: Int? = null) {
        if (taskId == null) {
            activeKey.set(null)
            return
        }
        val current = activeKey.get() ?: return
        if (current.taskId == taskId.lowercase() && (fileIndex == null || current.fileIndex == fileIndex)) {
            activeKey.compareAndSet(current, null)
        }
    }

    fun isInAppPlaybackActive(): Boolean = activeKey.get() != null

    fun current(): Key? = activeKey.get()
}
