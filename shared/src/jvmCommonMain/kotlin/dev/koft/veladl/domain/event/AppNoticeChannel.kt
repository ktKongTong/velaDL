package dev.koft.veladl.domain.event

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow

sealed interface AppNotice {
    data class Toast(val message: String, val autoDismissMs: Long = 3_000L) : AppNotice
}

/**
 * Typed one-shot event channel allowing non-UI layers (download guards, services, engines)
 * to surface transient notices without depending on Compose UI controllers.
 */
class AppNoticeChannel {
    private val _events = MutableSharedFlow<AppNotice>(extraBufferCapacity = 16)
    val events: SharedFlow<AppNotice> = _events.asSharedFlow()

    fun emitToast(message: String, autoDismissMs: Long = 3_000L) {
        _events.tryEmit(AppNotice.Toast(message = message, autoDismissMs = autoDismissMs))
    }
}
