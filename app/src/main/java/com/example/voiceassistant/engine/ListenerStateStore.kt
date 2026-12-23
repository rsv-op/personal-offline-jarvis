package com.example.voiceassistant.engine

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class ListenerUiState(
    val isRunning: Boolean = false,
    val isStarting: Boolean = false,
    val isCommandActive: Boolean = false,
    val isCapturingSpeech: Boolean = false,
    val status: String = "Listener stopped",
    val liveTranscript: String = "",
    val lastTranscript: String = "No command captured yet",
    val lastResponse: String = "Offline and ready",
    val lastTrigger: WakeTrigger? = null,
    val lastTriggerId: String? = null,
    val lastTriggerAtMs: Long = 0L,
    val pendingAction: String? = null,
    val audioLevelDb: Float = -60f,
    val error: String? = null,
)

/** Same-process state channel between the foreground service and Compose. */
object ListenerStateStore {
    private val _state = MutableStateFlow(ListenerUiState())
    val state: StateFlow<ListenerUiState> = _state.asStateFlow()

    fun update(transform: (ListenerUiState) -> ListenerUiState) {
        _state.value = transform(_state.value)
    }

    fun setError(message: String) = update {
        it.copy(
            isStarting = false,
            isCommandActive = false,
            isCapturingSpeech = false,
            status = "Needs attention",
            error = message,
        )
    }
}
