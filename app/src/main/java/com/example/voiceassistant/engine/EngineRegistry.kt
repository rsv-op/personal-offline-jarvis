package com.example.voiceassistant.engine

import android.content.Context
import com.example.voiceassistant.BuildConfig

/** Runtime factory: changing a dropdown never requires rebuilding or restarting the activity. */
class EngineRegistry(context: Context) {
    private val appContext = context.applicationContext
    private val settings = EngineSettings(appContext)
    private val deterministic by lazy { JarvisRuntime.get(appContext).deterministicEngine }
    private val local by lazy { LocalModelAdapterEngine(appContext, deterministic) }

    fun createWakeWordEngine(): WakeWordEngine = SherpaOnnxKwsEngine()

    fun createSpeechInputEngine(): SpeechInputEngine = when (settings.read().speechInputEngineId) {
        "android-system" -> AndroidSystemSttEngine(appContext)
        "whisper-cpp" -> WhisperCppSttEngine(appContext) { settings.read().activeSttDirectory }
        else -> SherpaOnnxCommandEngine(appContext) {
            settings.read().activeSttDirectory
                ?: com.example.voiceassistant.stt.SherpaOnnxModelStore(appContext).installedModelPath()
        }
    }

    fun responseEngine(): ResponseEngine = when (settings.read().responseEngineId) {
        "local-model" -> local
        "lan-bridge" if BuildConfig.BRIDGE_ENABLED -> bridgeEngine()
        else -> deterministic
    }

    @Suppress("UNCHECKED_CAST")
    private fun bridgeEngine(): ResponseEngine = try {
        val type = Class.forName("com.example.voiceassistant.engine.LanBridgeResponseEngine")
        type.getConstructor(Context::class.java).newInstance(appContext) as ResponseEngine
    } catch (error: Exception) {
        UnavailableResponseEngine("LAN bridge is unavailable: ${error.message}")
    }
}

private class UnavailableResponseEngine(private val reason: String) : ResponseEngine {
    override val id = "unavailable"
    override val displayName = "Unavailable engine"
    override suspend fun respond(commandText: String, context: Context) =
        EngineResult(reason, handled = false, engineId = id, error = true)
}
