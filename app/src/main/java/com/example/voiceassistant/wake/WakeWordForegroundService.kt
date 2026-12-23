package com.example.voiceassistant.wake

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.example.voiceassistant.MainActivity
import com.example.voiceassistant.R
import com.example.voiceassistant.engine.EarconPlayer
import com.example.voiceassistant.engine.EngineRegistry
import com.example.voiceassistant.engine.EngineSettings
import com.example.voiceassistant.engine.JarvisRuntime
import com.example.voiceassistant.engine.KwsAssetInstaller
import com.example.voiceassistant.engine.ListenerStateStore
import com.example.voiceassistant.engine.SpeechInputEngine
import com.example.voiceassistant.engine.WakeWordEngine
import com.example.voiceassistant.execution.SpeechMicrophoneGate
import com.example.voiceassistant.stt.AudioCaptureSource
import com.example.voiceassistant.stt.CapturePauseReason
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class WakeWordForegroundService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val lifecycleMutex = Mutex()
    private lateinit var settings: EngineSettings
    private lateinit var registry: EngineRegistry
    private lateinit var audioCapture: AudioCaptureSource
    private lateinit var assets: KwsAssetInstaller
    private lateinit var triggerConfigs: com.example.voiceassistant.engine.TriggerConfigRepository
    private lateinit var dispatcher: WakeWordDispatcher
    private var activeModelDirectory: File? = null
    private val earcon = EarconPlayer()
    private var wakeEngine: WakeWordEngine? = null
    private var speechEngine: SpeechInputEngine? = null
    private var frameJob: Job? = null
    private var levelJob: Job? = null
    private var errorJob: Job? = null
    private var commandJob: Job? = null
    @Volatile private var listening = false
    @Volatile private var commandActive = false

    override fun onCreate() {
        super.onCreate()
        settings = EngineSettings(this)
        registry = EngineRegistry(this)
        audioCapture = AudioCaptureSource(this)
        JarvisRuntime.get(this).setSpeechMicrophoneGate(object : SpeechMicrophoneGate {
            override suspend fun pauseForSpeech() = audioCapture.pauseCapture(CapturePauseReason.TTS_PLAYBACK)
            override suspend fun resumeAfterSpeech() = audioCapture.resumeCapture(CapturePauseReason.TTS_PLAYBACK)
        })
        assets = KwsAssetInstaller(this)
        triggerConfigs = com.example.voiceassistant.engine.TriggerConfigRepository(this)
        dispatcher = WakeWordDispatcher(
            deviceAssistantHandoff = { handoffToDeviceAssistant() },
            singleCommand = { startSingleCommand() },
            confirmOrInterrupt = { handleUnderstand() },
        )
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action ?: ACTION_START) {
            ACTION_START -> {
                if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
                    PackageManager.PERMISSION_GRANTED
                ) {
                    val failure = SecurityException(
                        "RECORD_AUDIO permission must be granted before starting the microphone foreground service"
                    )
                    reportStartFailure(failure)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
                try {
                    showForeground("Starting offline listener…")
                    startListening()
                } catch (t: Throwable) {
                    reportStartFailure(t)
                    stopSelf(startId)
                    return START_NOT_STICKY
                }
            }
            ACTION_STOP -> stopListening(stopService = true)
            ACTION_UPDATE_THRESHOLD -> {
                val threshold = intent?.getFloatExtra(EXTRA_THRESHOLD, settings.read().threshold)
                    ?: settings.read().threshold
                scope.launch { lifecycleMutex.withLock {
                    settings.update { it.copy(threshold = threshold) }
                    refreshKeywordsLocked()
                } }
            }
            ACTION_RELOAD_KEYWORDS -> scope.launch { lifecycleMutex.withLock { refreshKeywordsLocked() } }
            ACTION_RECONFIGURE -> scope.launch {
                lifecycleMutex.withLock { if (listening) restartWakeEngineLocked() }
            }
            ACTION_RESUME_AFTER_EXTERNAL_APP -> {
                if (listening) {
                    scope.launch {
                        runCatching { audioCapture.resumeCapture(CapturePauseReason.EXTERNAL_APP) }
                            .onSuccess {
                                ListenerStateStore.update {
                                    it.copy(status = "Far-field listening · KWS only", error = null)
                                }
                                updateNotification("Listening offline · STT and LLM unloaded")
                            }
                            .onFailure { ListenerStateStore.setError(it.message ?: "Could not resume microphone capture") }
                    }
                } else {
                    stopSelf(startId)
                }
            }
            ACTION_UNDERSTAND -> handleUnderstand()
            ACTION_CANCEL_PENDING -> {
                JarvisRuntime.get(this).executionCoordinator.onConfirmationDenied()
                ListenerStateStore.update { it.copy(pendingAction = null, lastResponse = "Pending action cancelled.") }
            }
        }
        return START_NOT_STICKY
    }

    private fun startListening() {
        if (listening) return
        listening = true
        ListenerStateStore.update {
            it.copy(isRunning = true, isStarting = true, status = "Loading 3.3M KWS model…", error = null)
        }
        scope.launch {
            lifecycleMutex.withLock {
                try {
                    val bundled = assets.installBundled()
                    val selection = settings.read()
                    val modelDirectory = selection.activeKwsDirectory?.let(::File) ?: bundled
                    activeModelDirectory = modelDirectory
                    val keywords = triggerConfigs.writeKeywords(modelDirectory, selection.threshold)
                    wakeEngine = registry.createWakeWordEngine().also {
                        it.start(modelDirectory.absolutePath, keywords.absolutePath, selection.threshold)
                    }
                    observeAudio()
                    audioCapture.start()
                    ListenerStateStore.update {
                        it.copy(isStarting = false, status = "Far-field listening · KWS only", error = null)
                    }
                    updateNotification("Listening offline · STT and LLM unloaded")
                } catch (error: Throwable) {
                    listening = false
                    wakeEngine?.release()
                    wakeEngine = null
                    runCatching { audioCapture.stop() }
                    reportStartFailure(error)
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                }
            }
        }
    }

    private fun reportStartFailure(t: Throwable) {
        Log.e("WakeWordService", "Failed to start listener", t)
        val message = "Listener could not start: ${t.javaClass.simpleName}: ${t.message}"
        ListenerStateStore.update {
            it.copy(isRunning = false, isStarting = false, status = message, error = message)
        }
    }

    private fun observeAudio() {
        frameJob?.cancel()
        levelJob?.cancel()
        errorJob?.cancel()
        // This is deliberately the only idle PCM consumer.
        frameJob = scope.launch {
            audioCapture.frames.collect { samples ->
                if (!commandActive) {
                    runCatching { wakeEngine?.processPcm(samples) }
                        .onFailure { ListenerStateStore.setError(it.message ?: "KWS inference failed") }
                        .getOrNull()?.let(::handleWakeEvent)
                }
            }
        }
        levelJob = scope.launch {
            audioCapture.levelDb.collect { level ->
                ListenerStateStore.update { it.copy(audioLevelDb = level) }
            }
        }
        errorJob = scope.launch {
            audioCapture.errors.collect { error ->
                ListenerStateStore.setError(error.message ?: "Microphone capture failed")
            }
        }
    }

    private fun handleWakeEvent(event: com.example.voiceassistant.engine.WakeEvent) {
        ListenerStateStore.update {
            it.copy(lastTrigger = event.trigger, lastTriggerId = event.triggerId, lastTriggerAtMs = event.detectedAtMs, error = null)
        }
        scope.launch {
            val config = triggerConfigs.all().firstOrNull { it.label == event.triggerId }
            val assignedAction = config?.action
            if (assignedAction == null) {
                dispatcher.dispatch(event)
            } else {
                com.example.voiceassistant.engine.TriggerActionDispatcher(
                    openAssistant = { handoffToDeviceAssistant() },
                    offlineAction = { runOfflineAction(it) },
                    launchApp = ::launchInstalledApp,
                    captureCommand = ::startSingleCommand,
                    confirmOrStop = ::handleUnderstand,
                ).dispatch(assignedAction)
            }
        }
    }

    private suspend fun refreshKeywordsLocked() {
        val directory = activeModelDirectory ?: return
        val file = triggerConfigs.writeKeywords(directory, settings.read().threshold)
        wakeEngine?.reloadKeywords()
        ListenerStateStore.update { it.copy(status = if (it.isRunning) "Trigger words reloaded · live" else it.status) }
    }

    private suspend fun runOfflineAction(action: com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction?) {
        try {
            when (action) {
                com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.FLASHLIGHT_TOGGLE -> {
                    val enabled = !settings.read().torchEnabled
                    val message = com.example.voiceassistant.engine.FlashlightExecutor(this).setEnabled(enabled)
                    settings.update { it.copy(torchEnabled = enabled) }
                    ListenerStateStore.update { it.copy(lastResponse = message) }
                }
                com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.FLASHLIGHT_ON,
                com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.FLASHLIGHT_OFF -> {
                    val enabled = action == com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.FLASHLIGHT_ON
                    val message = com.example.voiceassistant.engine.FlashlightExecutor(this).setEnabled(enabled)
                    settings.update { it.copy(torchEnabled = enabled) }
                    ListenerStateStore.update { it.copy(lastResponse = message) }
                }
                com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.OPEN_CAMERA ->
                    launchExternalActivity(Intent(android.provider.MediaStore.INTENT_ACTION_STILL_IMAGE_CAMERA))
                com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.OPEN_SETTINGS ->
                    launchExternalActivity(Intent(android.provider.Settings.ACTION_SETTINGS))
                com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction.MEDIA_PLAY_PAUSE -> {
                    val audio = getSystemService(Context.AUDIO_SERVICE) as android.media.AudioManager
                    val down = android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    val up = android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                    audio.dispatchMediaKeyEvent(down); audio.dispatchMediaKeyEvent(up)
                }
                null -> Unit
            }
        } catch (error: Exception) {
            ListenerStateStore.setError(error.message ?: "Offline action failed")
        }
    }

    private suspend fun launchInstalledApp(packageName: String?) {
        val launch = packageName?.let(packageManager::getLaunchIntentForPackage)
        if (launch == null) {
            ListenerStateStore.setError("Selected app is no longer installed")
            return
        }
        try {
            launchExternalActivity(launch)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            ListenerStateStore.setError(error.message ?: "Could not launch selected app")
        }
    }

    private suspend fun launchExternalActivity(intent: Intent) {
        val pauseCapture = listening
        try {
            if (pauseCapture) {
                audioCapture.pauseCapture(CapturePauseReason.EXTERNAL_APP)
                ListenerStateStore.update {
                    it.copy(status = "External app active · microphone released", audioLevelDb = -60f)
                }
                updateNotification("Microphone released to the other app · return to resume listening")
            }
            startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (error: Exception) {
            if (pauseCapture) runCatching { audioCapture.resumeCapture(CapturePauseReason.EXTERNAL_APP) }
            throw error
        }
    }

    private suspend fun handoffToDeviceAssistant() {
        if (!listening) return
        ListenerStateStore.update { it.copy(status = "Device assistant handoff · mic paused 4.0 s") }
        try {
            // Release our AudioRecord before the assistant attempts to open its own microphone.
            audioCapture.pauseCaptureForAssistantHandoff(4_000L)
            startActivity(Intent("android.intent.action.VOICE_ASSIST").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            updateNotification("Device assistant active · listener resumes in 4 seconds")
            scope.launch {
                delay(4_100L)
                if (listening && !commandActive) {
                    wakeEngine?.reloadKeywords()
                    ListenerStateStore.update { it.copy(status = "Far-field listening · KWS only") }
                    updateNotification("Listening offline · STT and LLM unloaded")
                }
            }
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Intent.ACTION_ASSIST).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (error: ActivityNotFoundException) {
                ListenerStateStore.setError("No Device AI Assistant is installed: ${error.message}")
            }
        } catch (error: Exception) {
            ListenerStateStore.setError(error.message ?: "Assistant handoff failed")
        }
    }

    private fun startSingleCommand() {
        if (!listening || commandActive) return
        commandActive = true
        commandJob = scope.launch {
            val livePcmAvailable = settings.read().speechInputEngineId != "android-system"
            ListenerStateStore.update {
                it.copy(
                    isCommandActive = true,
                    isCapturingSpeech = true,
                    liveTranscript = "",
                    status = "JARVIS · capture one 5 s command",
                    error = null,
                )
            }
            if (!livePcmAvailable) runCatching { audioCapture.stop() }
            earcon.playWakeAcknowledgement()
            delay(180L)
            var transcript: String? = null
            val onPartialTranscript: (String) -> Unit = { partial ->
                partial.trim().takeIf(String::isNotBlank)?.let { visibleText ->
                    ListenerStateStore.update { it.copy(liveTranscript = visibleText) }
                }
            }
            try {
                val input = registry.createSpeechInputEngine()
                speechEngine = input
                try {
                    transcript = if (livePcmAvailable) {
                        val marker = audioCapture.currentFrameSequence()
                        val preRoll = audioCapture.preRollSnapshot()
                        input.captureSingleCommand(
                            5_000L,
                            preRoll,
                            audioCapture.liveFramesAfter(marker),
                            onPartialTranscript,
                        )
                    } else {
                        input.captureSingleCommand(5_000L, onPartialTranscript)
                    }
                } finally {
                    // No recognizer remains resident while a response/model is running or when idle.
                    input.release()
                    speechEngine = null
                }
                ListenerStateStore.update {
                    it.copy(
                        isCapturingSpeech = false,
                        lastTranscript = transcript ?: "No speech detected",
                        liveTranscript = transcript ?: it.liveTranscript,
                    )
                }
                if (transcript.isNullOrBlank()) {
                    ListenerStateStore.update { it.copy(lastResponse = "No command heard. Try again.") }
                } else {
                    ListenerStateStore.update { it.copy(status = "Routing command locally…") }
                    val result = registry.responseEngine().respond(transcript!!, this@WakeWordForegroundService)
                    val coordinator = JarvisRuntime.get(this@WakeWordForegroundService).executionCoordinator
                    ListenerStateStore.update {
                        it.copy(
                            lastResponse = result.text,
                            pendingAction = if (result.requiresConfirmation) coordinator.pendingDescription else null,
                            error = if (result.error) result.text else null,
                        )
                    }
                    if (result.shouldSpeak) coordinator.speakResponse(result.text)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                ListenerStateStore.update {
                    it.copy(lastResponse = error.message ?: "Command failed", error = error.message)
                }
            } finally {
                withContext(NonCancellable) {
                    speechEngine?.release()
                    speechEngine = null
                    earcon.stop()
                    commandActive = false
                    if (listening) {
                        if (!livePcmAvailable) runCatching { audioCapture.start() }
                        ListenerStateStore.update {
                            it.copy(
                                isCommandActive = false,
                                isCapturingSpeech = false,
                                lastTranscript = if (transcript == null && it.liveTranscript.isNotBlank()) {
                                    it.liveTranscript
                                } else {
                                    it.lastTranscript
                                },
                                status = "Far-field listening · KWS only",
                            )
                        }
                    } else {
                        ListenerStateStore.update {
                            it.copy(
                                isCommandActive = false,
                                isCapturingSpeech = false,
                                lastTranscript = if (transcript == null && it.liveTranscript.isNotBlank()) {
                                    it.liveTranscript
                                } else {
                                    it.lastTranscript
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    private fun handleUnderstand() {
        val coordinator = JarvisRuntime.get(this).executionCoordinator
        if (coordinator.hasPendingIntent) {
            coordinator.onConfirmationReceived()
            ListenerStateStore.update {
                it.copy(pendingAction = null, status = "UNDERSTAND · action confirmed", lastResponse = "Confirmed. Executing…")
            }
        } else {
            speechEngine?.release()
            speechEngine = null
            commandJob?.cancel()
            earcon.stop()
            coordinator.stopActivePlayback()
            ListenerStateStore.update {
                it.copy(
                    isCommandActive = false,
                    status = if (listening) "Far-field listening · KWS only" else "Listener stopped",
                    lastResponse = "Playback and command listening stopped.",
                )
            }
        }
    }

    private suspend fun restartWakeEngineLocked() {
        try {
            val bundled = assets.installBundled()
            val selection = settings.read()
            val directory = selection.activeKwsDirectory?.let(::File) ?: bundled
            activeModelDirectory = directory
            val keywords = triggerConfigs.writeKeywords(directory, selection.threshold)
            wakeEngine?.release()
            wakeEngine = registry.createWakeWordEngine().also {
                it.start(directory.absolutePath, keywords.absolutePath, selection.threshold)
            }
            ListenerStateStore.update { it.copy(status = "Engine reconfigured · KWS only", error = null) }
        } catch (error: Exception) {
            ListenerStateStore.setError(error.message ?: "Could not activate KWS model")
        }
    }

    private fun stopListening(stopService: Boolean) {
        listening = false
        scope.launch {
            lifecycleMutex.withLock {
                frameJob?.cancel()
                levelJob?.cancel()
                errorJob?.cancel()
                commandJob?.cancel()
                speechEngine?.release()
                speechEngine = null
                commandActive = false
                wakeEngine?.release()
                wakeEngine = null
                runCatching { audioCapture.stop() }
                JarvisRuntime.get(this@WakeWordForegroundService).executionCoordinator.stopActivePlayback()
                earcon.stop()
                ListenerStateStore.update {
                    it.copy(
                        isRunning = false,
                        isStarting = false,
                        isCommandActive = false,
                        isCapturingSpeech = false,
                        status = "Listener stopped",
                        audioLevelDb = -60f,
                    )
                }
            }
            if (stopService) {
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Offline wake-word listener",
                NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Microphone status while on-device keyword spotting is active" }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 1, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getService(
            this, 2, Intent(this, WakeWordForegroundService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("JARVIS · offline KWS")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setSilent(true)
            .addAction(0, "Stop", stop)
            .build()
    }

    private fun showForeground(text: String) {
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification(text),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
        )
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))
    }

    override fun onDestroy() {
        listening = false
        JarvisRuntime.get(this).executionCoordinator.stopActivePlayback()
        JarvisRuntime.get(this).setSpeechMicrophoneGate(null)
        wakeEngine?.release()
        speechEngine?.release()
        earcon.stop()
        audioCapture.close()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.example.voiceassistant.wake.START"
        const val ACTION_STOP = "com.example.voiceassistant.wake.STOP"
        const val ACTION_UPDATE_THRESHOLD = "com.example.voiceassistant.wake.THRESHOLD"
        const val ACTION_RELOAD_KEYWORDS = "com.example.voiceassistant.wake.RELOAD_KEYWORDS"
        const val ACTION_RECONFIGURE = "com.example.voiceassistant.wake.RECONFIGURE"
        const val ACTION_RESUME_AFTER_EXTERNAL_APP = "com.example.voiceassistant.wake.RESUME_AFTER_EXTERNAL_APP"
        const val ACTION_UNDERSTAND = "com.example.voiceassistant.wake.UNDERSTAND"
        const val ACTION_CANCEL_PENDING = "com.example.voiceassistant.wake.CANCEL_PENDING"
        const val EXTRA_THRESHOLD = "keywordsThreshold"
        private const val CHANNEL_ID = "offline_kws_listener"
        private const val NOTIFICATION_ID = 1945
    }
}
