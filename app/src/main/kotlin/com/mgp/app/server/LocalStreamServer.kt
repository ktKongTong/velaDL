package com.mgp.app.server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class StreamServerStatus(
    val running: Boolean = false,
    val port: Int = 0,
    val activeStreamUrl: String? = null,
)

class LocalStreamServer {
    private val _status = MutableStateFlow(StreamServerStatus())
    val status: StateFlow<StreamServerStatus> = _status.asStateFlow()

    fun start(port: Int = 18080): StreamServerStatus {
        val next = StreamServerStatus(
            running = true,
            port = port,
            activeStreamUrl = null,
        )
        _status.value = next
        return next
    }

    fun stop() {
        _status.value = StreamServerStatus()
    }
}
