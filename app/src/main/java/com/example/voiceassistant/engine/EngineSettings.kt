package com.example.voiceassistant.engine

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EngineSelection(
    val wakeWordEngineId: String = "sherpa-kws",
    val speechInputEngineId: String = "sherpa-command",
    val responseEngineId: String = "rules",
    val threshold: Float = 0.25f,
    val linkedTreeUri: String? = null,
    val activeKwsDirectory: String? = null,
    val activeSttDirectory: String? = null,
    val activeKeywordsFile: String? = null,
    val activeLocalModel: String? = null,
    val torchEnabled: Boolean = false,
    val bridgeEndpoint: String = "http://192.168.1.10:8765/v1/command",
    val bridgeToken: String = "",
)

/** Single source of truth shared by Compose and the foreground service. */
class EngineSettings(context: Context) {
    private val preferences: SharedPreferences = context.applicationContext
        .getSharedPreferences("jarvis_kws_settings", Context.MODE_PRIVATE)
    private val _selection = MutableStateFlow(read())
    val selection: StateFlow<EngineSelection> = _selection.asStateFlow()

    @Synchronized
    fun read(): EngineSelection = preferences.run {
        EngineSelection(
            wakeWordEngineId = getString(KEY_WAKE, "sherpa-kws") ?: "sherpa-kws",
            speechInputEngineId = getString(KEY_SPEECH, "sherpa-command") ?: "sherpa-command",
            responseEngineId = getString(KEY_RESPONSE, "rules") ?: "rules",
            threshold = getFloat(KEY_THRESHOLD, 0.25f).coerceIn(0.10f, 0.60f),
            linkedTreeUri = getString(KEY_TREE, null),
            activeKwsDirectory = getString(KEY_KWS_DIR, null),
            activeSttDirectory = getString(KEY_STT_DIR, null),
            activeKeywordsFile = getString(KEY_KEYWORDS, null),
            activeLocalModel = getString(KEY_LOCAL_MODEL, null),
            torchEnabled = getBoolean(KEY_TORCH, false),
            bridgeEndpoint = getString(KEY_BRIDGE_ENDPOINT, "http://192.168.1.10:8765/v1/command")!!,
            bridgeToken = getString(KEY_BRIDGE_TOKEN, "") ?: "",
        )
    }

    /** Pulls preference changes made by repositories that own a separate settings instance. */
    @Synchronized
    fun refresh() {
        _selection.value = read()
    }

    @Synchronized
    fun update(transform: (EngineSelection) -> EngineSelection) {
        val candidate = transform(read())
        val updated = candidate.copy(threshold = candidate.threshold.coerceIn(0.10f, 0.60f))
        preferences.edit().apply {
            putString(KEY_WAKE, updated.wakeWordEngineId)
            putString(KEY_SPEECH, updated.speechInputEngineId)
            putString(KEY_RESPONSE, updated.responseEngineId)
            putFloat(KEY_THRESHOLD, updated.threshold)
            putNullable(KEY_TREE, updated.linkedTreeUri)
            putNullable(KEY_KWS_DIR, updated.activeKwsDirectory)
            putNullable(KEY_STT_DIR, updated.activeSttDirectory)
            putNullable(KEY_KEYWORDS, updated.activeKeywordsFile)
            putNullable(KEY_LOCAL_MODEL, updated.activeLocalModel)
            putBoolean(KEY_TORCH, updated.torchEnabled)
            putString(KEY_BRIDGE_ENDPOINT, updated.bridgeEndpoint)
            putString(KEY_BRIDGE_TOKEN, updated.bridgeToken)
        }.apply()
        _selection.value = updated
    }

    private fun SharedPreferences.Editor.putNullable(key: String, value: String?) =
        if (value == null) remove(key) else putString(key, value)

    companion object {
        private const val KEY_WAKE = "wake_engine"
        private const val KEY_SPEECH = "speech_engine"
        private const val KEY_RESPONSE = "response_engine"
        private const val KEY_THRESHOLD = "keywords_threshold"
        private const val KEY_TREE = "linked_tree_uri"
        private const val KEY_KWS_DIR = "active_kws_directory"
        private const val KEY_STT_DIR = "active_stt_directory"
        private const val KEY_KEYWORDS = "active_keywords_file"
        private const val KEY_LOCAL_MODEL = "active_local_model"
        private const val KEY_TORCH = "torch_enabled"
        private const val KEY_BRIDGE_ENDPOINT = "bridge_endpoint"
        private const val KEY_BRIDGE_TOKEN = "bridge_token"
    }
}
