package com.example.voiceassistant

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.voiceassistant.engine.ActivationResult
import com.example.voiceassistant.engine.EngineSelection
import com.example.voiceassistant.engine.EngineSettings
import com.example.voiceassistant.engine.FlashlightExecutor
import com.example.voiceassistant.engine.JarvisRuntime
import com.example.voiceassistant.engine.ListenerStateStore
import com.example.voiceassistant.engine.ListenerUiState
import com.example.voiceassistant.engine.ModelFileItem
import com.example.voiceassistant.engine.ModelFolderRepository
import com.example.voiceassistant.engine.WakeTrigger
import com.example.voiceassistant.engine.KwsAssetInstaller
import com.example.voiceassistant.engine.BpeKeywordEncoder
import com.example.voiceassistant.engine.TriggerConfigRepository
import com.example.voiceassistant.engine.TriggerConfigRepository.Trigger
import com.example.voiceassistant.engine.TriggerConfigRepository.AssignedAction
import com.example.voiceassistant.engine.TriggerConfigRepository.ActionType
import com.example.voiceassistant.engine.TriggerConfigRepository.DeviceAction
import com.example.voiceassistant.engine.TriggerConfigRepository.Sensitivity
import com.example.voiceassistant.ui.VoiceWaveform
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.IconButton
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.text.input.KeyboardType
import android.content.pm.ApplicationInfo
import com.example.voiceassistant.wake.WakeWordForegroundService
import java.text.DateFormat
import java.util.Date
import java.util.Locale
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private lateinit var settings: EngineSettings
    private lateinit var repository: ModelFolderRepository
    private lateinit var triggerRepository: TriggerConfigRepository
    private val triggerConfigs = mutableStateOf<List<Trigger>>(emptyList())
    private val modelFiles = mutableStateOf<List<ModelFileItem>>(emptyList())
    private val busy = mutableStateOf(false)
    private val notice = mutableStateOf<String?>(null)

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        if (grants[Manifest.permission.RECORD_AUDIO] == true || hasPermission(Manifest.permission.RECORD_AUDIO)) {
            startListenerService()
        } else {
            notice.value = "Microphone permission is required for fully offline wake-word spotting."
        }
    }

    private val folderLauncher = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) runModelOperation("Linking folder…") {
            val files = repository.linkFolder(uri)
            modelFiles.value = files
            "${files.size} compatible file${if (files.size == 1) "" else "s"} found."
        }
    }

    private val pullLauncher = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) runModelOperation("Pulling file into linked folder…") {
            modelFiles.value = repository.pullIntoFolder(uri)
            "File copied into the linked folder. Activate it when ready."
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        settings = EngineSettings(this)
        repository = ModelFolderRepository(this)
        triggerRepository = TriggerConfigRepository(this)
        triggerConfigs.value = triggerRepository.all()
        runCatching { KwsAssetInstaller(this).installBundled() }
        setContent {
            JarvisKwsTheme {
                val listener by ListenerStateStore.state.collectAsState()
                val selection by settings.selection.collectAsState()
                val files by modelFiles
                val triggers by triggerConfigs
                val isBusy by busy
                val snackbar = remember { SnackbarHostState() }
                LaunchedEffect(notice.value) {
                    notice.value?.let {
                        snackbar.showSnackbar(it)
                        notice.value = null
                    }
                }
                JarvisApp(
                    listener = listener,
                    selection = selection,
                    files = files,
                    triggers = triggers,
                    tokensFile = java.io.File(selection.activeKwsDirectory ?: java.io.File(filesDir, "models/kws-bundled").path, "tokens.txt"),
                    isBusy = isBusy,
                    snackbar = snackbar,
                    onToggleListener = ::toggleListener,
                    onThreshold = ::updateThreshold,
                    onSaveTrigger = ::saveTrigger,
                    onDeleteTrigger = ::deleteTrigger,
                    onTestFlashlight = ::testFlashlight,
                    onTestTts = ::testTts,
                    onUnderstand = { sendServiceAction(WakeWordForegroundService.ACTION_UNDERSTAND) },
                    onCancelPending = { sendServiceAction(WakeWordForegroundService.ACTION_CANCEL_PENDING) },
                    onEngineSelection = ::changeEngine,
                    onSelectFolder = { folderLauncher.launch(null) },
                    onPullFile = { pullLauncher.launch(arrayOf("*/*")) },
                    onActivate = ::activateModel,
                    onUseBundled = {
                        repository.useBundledKws()
                        settings.refresh()
                        lifecycleScope.launch { modelFiles.value = repository.listFiles() }
                        if (listener.isRunning) sendServiceAction(WakeWordForegroundService.ACTION_RECONFIGURE)
                        notice.value = "Bundled KWS model selected."
                    },
                    onBridgeChange = { endpoint, token ->
                        settings.update { it.copy(bridgeEndpoint = endpoint, bridgeToken = token) }
                    },
                )
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (ListenerStateStore.state.value.isRunning) {
            sendServiceAction(WakeWordForegroundService.ACTION_RESUME_AFTER_EXTERNAL_APP)
        }
        if (::repository.isInitialized && settings.read().linkedTreeUri != null) {
            lifecycleScope.launch {
                runCatching { repository.listFiles() }
                    .onSuccess { modelFiles.value = it }
                    .onFailure { notice.value = it.message }
            }
        }
    }

    private fun toggleListener() {
        if (ListenerStateStore.state.value.isRunning) {
            sendServiceAction(WakeWordForegroundService.ACTION_STOP)
            return
        }

        // RECORD_AUDIO must be granted before the microphone foreground service is started.
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            val permissions = buildList {
                add(Manifest.permission.RECORD_AUDIO)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
                ) {
                    add(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            permissionLauncher.launch(permissions.toTypedArray())
            return
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
        ) {
            permissionLauncher.launch(arrayOf(Manifest.permission.POST_NOTIFICATIONS))
            return
        }
        startListenerService()
    }

    private fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED

    private fun startListenerService() {
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notice.value = "Microphone permission is required for fully offline wake-word spotting."
            return
        }
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, WakeWordForegroundService::class.java).setAction(WakeWordForegroundService.ACTION_START),
            )
        } catch (t: Throwable) {
            Log.e("WakeWordService", "Failed to start listener", t)
            val message = "Listener could not start: ${t.javaClass.simpleName}: ${t.message}"
            ListenerStateStore.update {
                it.copy(isRunning = false, isStarting = false, status = message, error = message)
            }
            notice.value = message
        }
    }

    private fun sendServiceAction(action: String, configure: Intent.() -> Unit = {}) {
        val intent = Intent(this, WakeWordForegroundService::class.java).setAction(action).apply(configure)
        if (action == WakeWordForegroundService.ACTION_START) ContextCompat.startForegroundService(this, intent)
        else startService(intent)
    }

    private fun activeKwsDirectory(): java.io.File = settings.read().activeKwsDirectory?.let { java.io.File(it) }
        ?: KwsAssetInstaller(this).installBundled()

    private fun saveTrigger(trigger: Trigger) {
        try {
            triggerRepository.save(trigger, activeKwsDirectory())
            triggerConfigs.value = triggerRepository.all()
            if (ListenerStateStore.state.value.isRunning) sendServiceAction(WakeWordForegroundService.ACTION_RELOAD_KEYWORDS)
            notice.value = "Trigger saved and live keywords reloaded."
        } catch (error: Exception) {
            notice.value = error.message ?: "Could not save trigger"
        }
    }

    private fun deleteTrigger(trigger: Trigger) {
        try {
            triggerRepository.delete(trigger.id, activeKwsDirectory())
            triggerConfigs.value = triggerRepository.all()
            if (ListenerStateStore.state.value.isRunning) sendServiceAction(WakeWordForegroundService.ACTION_RELOAD_KEYWORDS)
            notice.value = "Trigger deleted and live keywords reloaded."
        } catch (error: Exception) {
            notice.value = error.message ?: "Could not delete trigger"
        }
    }

    private fun updateThreshold(value: Float) {
        settings.update { it.copy(threshold = value) }
        if (ListenerStateStore.state.value.isRunning) {
            sendServiceAction(WakeWordForegroundService.ACTION_UPDATE_THRESHOLD) {
                putExtra(WakeWordForegroundService.EXTRA_THRESHOLD, value)
            }
        }
    }

    private fun changeEngine(wake: String?, speech: String?, response: String?) {
        settings.update {
            it.copy(
                wakeWordEngineId = wake ?: it.wakeWordEngineId,
                speechInputEngineId = speech ?: it.speechInputEngineId,
                responseEngineId = response ?: it.responseEngineId,
            )
        }
        if (wake != null && ListenerStateStore.state.value.isRunning) {
            sendServiceAction(WakeWordForegroundService.ACTION_RECONFIGURE)
        }
        notice.value = "Engine selection saved. It applies without an APK rebuild."
    }

    private fun testFlashlight() {
        val target = !settings.read().torchEnabled
        lifecycleScope.launch {
            runCatching { FlashlightExecutor(this@MainActivity).setEnabled(target) }
                .onSuccess { message ->
                    settings.update { it.copy(torchEnabled = target) }
                    ListenerStateStore.update { it.copy(lastResponse = message, error = null) }
                }
                .onFailure { error -> notice.value = error.message ?: "Flashlight is unavailable" }
        }
    }

    private fun testTts() {
        val message = "JARVIS text-to-speech is ready."
        ListenerStateStore.update {
            it.copy(status = "Testing Android text-to-speech…", lastResponse = message, error = null)
        }
        JarvisRuntime.get(this).executionCoordinator.speakResponse(message)
    }

    private fun activateModel(item: ModelFileItem) {
        runModelOperation("Activating ${item.name}…") {
            val result: ActivationResult = repository.activate(item)
            modelFiles.value = repository.listFiles()
            if (result.reconfigureListener && ListenerStateStore.state.value.isRunning) {
                sendServiceAction(WakeWordForegroundService.ACTION_RECONFIGURE)
            }
            result.message
        }
    }

    private fun runModelOperation(startMessage: String, operation: suspend () -> String) {
        if (busy.value) return
        busy.value = true
        notice.value = startMessage
        lifecycleScope.launch {
            try {
                notice.value = operation()
                settings.refresh()
            } catch (error: Exception) {
                notice.value = error.message ?: "Model operation failed"
            } finally {
                busy.value = false
            }
        }
    }
}

private val JarvisColors = darkColorScheme(
    primary = Color(0xFF76E4F7),
    onPrimary = Color(0xFF06252B),
    secondary = Color(0xFFA7F3D0),
    background = Color(0xFF071014),
    surface = Color(0xFF0D191E),
    surfaceVariant = Color(0xFF14262D),
    onBackground = Color(0xFFE9F5F6),
    onSurface = Color(0xFFE9F5F6),
    onSurfaceVariant = Color(0xFF9CB3B9),
    error = Color(0xFFFFB4AB),
)

@Composable
private fun JarvisKwsTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = JarvisColors, content = content)
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun JarvisApp(
    listener: ListenerUiState,
    selection: EngineSelection,
    files: List<ModelFileItem>,
    triggers: List<Trigger>,
    tokensFile: java.io.File,
    isBusy: Boolean,
    snackbar: SnackbarHostState,
    onToggleListener: () -> Unit,
    onThreshold: (Float) -> Unit,
    onSaveTrigger: (Trigger) -> Unit,
    onDeleteTrigger: (Trigger) -> Unit,
    onTestFlashlight: () -> Unit,
    onTestTts: () -> Unit,
    onUnderstand: () -> Unit,
    onCancelPending: () -> Unit,
    onEngineSelection: (String?, String?, String?) -> Unit,
    onSelectFolder: () -> Unit,
    onPullFile: () -> Unit,
    onActivate: (ModelFileItem) -> Unit,
    onUseBundled: () -> Unit,
    onBridgeChange: (String, String) -> Unit,
) {
    val pager = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    Scaffold(
        modifier = Modifier.fillMaxSize().systemBarsPadding(),
        snackbarHost = { SnackbarHost(snackbar) },
        containerColor = MaterialTheme.colorScheme.background,
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) {
                Text(
                    "JARVIS / OFFLINE KWS",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    fontFamily = FontFamily.Monospace,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    if (BuildConfig.BRIDGE_ENABLED) "Bridge flavor · explicit LAN opt-in" else "Offline flavor · no INTERNET permission",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            TabRow(
                selectedTabIndex = pager.currentPage,
                containerColor = MaterialTheme.colorScheme.background,
            ) {
                listOf("Voice", "Models & Folder").forEachIndexed { index, title ->
                    Tab(
                        selected = pager.currentPage == index,
                        onClick = { scope.launch { pager.animateScrollToPage(index) } },
                        text = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    )
                }
            }
            HorizontalPager(state = pager, modifier = Modifier.fillMaxSize()) { page ->
                if (page == 0) VoicePage(
                    listener, selection, triggers, tokensFile, onToggleListener, onThreshold,
                    onSaveTrigger, onDeleteTrigger, onTestFlashlight, onUnderstand, onCancelPending, onTestTts,
                ) else ModelsPage(
                    selection, files, isBusy, onEngineSelection, onSelectFolder,
                    onPullFile, onActivate, onUseBundled, onBridgeChange,
                )
            }
        }
    }
}

@Composable
internal fun VoicePage(
    listener: ListenerUiState,
    selection: EngineSelection,
    triggers: List<Trigger>,
    tokensFile: java.io.File,
    onToggleListener: () -> Unit,
    onThreshold: (Float) -> Unit,
    onSaveTrigger: (Trigger) -> Unit,
    onDeleteTrigger: (Trigger) -> Unit,
    onTestFlashlight: () -> Unit,
    onUnderstand: () -> Unit,
    onCancelPending: () -> Unit,
    onTestTts: () -> Unit = {},
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize().testTag("VoicePageList"),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            VoiceWaveform(
                levelDb = listener.audioLevelDb,
                isListening = listener.isRunning,
                onClick = onToggleListener,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(12.dp))
            StatusCard(listener)
        }
        item {
            ReadoutCard(
                title = if (listener.isCapturingSpeech) "Live transcript" else "Last transcript",
                text = if (listener.isCapturingSpeech) {
                    listener.liveTranscript.ifBlank { "Listening for words…" }
                } else {
                    listener.lastTranscript
                },
            )
        }
        item {
            Text(
                "Live partial words need Android on-device STT or a streaming Sherpa Zipformer; Whisper.cpp .bin and non-streaming Sherpa models show the final text after capture.",
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        item {
            Button(onClick = onToggleListener, modifier = Modifier.fillMaxWidth(), enabled = !listener.isStarting) {
                Text(if (listener.isRunning) "Stop Far-Field Listener" else "Start Far-Field Listener")
            }
            OutlinedButton(
                onClick = onTestTts,
                modifier = Modifier.fillMaxWidth(),
                enabled = !listener.isCommandActive,
            ) {
                Text("Test Text-to-Speech")
            }
        }
        item {
            var slider by remember { mutableFloatStateOf(selection.threshold) }
            LaunchedEffect(selection.threshold) { slider = selection.threshold }
            Panel {
                SectionTitle("Far-field sensitivity")
                Text(
                    "${String.format(Locale.US, "%.2f", slider)} · ${sensitivityLabel(slider)}",
                    color = MaterialTheme.colorScheme.primary,
                    fontFamily = FontFamily.Monospace,
                )
                Slider(
                    value = slider,
                    onValueChange = { slider = it },
                    onValueChangeFinished = { onThreshold(slider) },
                    valueRange = 0.10f..0.60f,
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    "Lower values fire more easily; higher values reject more false triggers. The runtime keyword file is updated on release.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        item {
            var editing by remember { mutableStateOf<Trigger?>(null) }
            var showEditor by remember { mutableStateOf(false) }
            Panel {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle("Active triggers")
                    Spacer(Modifier.weight(1f))
                    Button(onClick = {
                        val id = TriggerConfigRepository.newId()
                        editing = Trigger(id, "", "CUSTOM_${id.take(8).uppercase()}", 1.5f, 0f,
                            AssignedAction(ActionType.OPEN_ASSISTANT))
                        showEditor = true
                    }) { Text("+ Add Trigger") }
                }
                triggers.forEachIndexed { index, trigger ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(trigger.phrase, fontWeight = FontWeight.SemiBold)
                            Text("${trigger.action.type.name.replace('_', ' ')} · ${trigger.sensitivity.name}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        TextButton(onClick = { editing = trigger; showEditor = true }) { Text("✎") }
                        TextButton(onClick = { onDeleteTrigger(trigger) }) { Text("🗑") }
                    }
                    if (listener.lastTriggerId == trigger.label) {
                        Text("Triggered · ${DateFormat.getTimeInstance(DateFormat.MEDIUM).format(Date(listener.lastTriggerAtMs))}",
                            color = MaterialTheme.colorScheme.secondary)
                    }
                    if (index != triggers.lastIndex) Divider(Modifier.padding(vertical = 6.dp))
                }
            }
            if (showEditor && editing != null) TriggerEditorDialog(
                original = editing!!, tokensFile = tokensFile,
                onDismiss = { showEditor = false }, onSave = { onSaveTrigger(it); showEditor = false },
            )
        }
        if (listener.pendingAction != null) {
            item {
                Panel(accent = MaterialTheme.colorScheme.secondary) {
                    SectionTitle("Confirmation required")
                    Text(listener.pendingAction.orEmpty(), maxLines = 3, overflow = TextOverflow.Ellipsis)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(onClick = onUnderstand, modifier = Modifier.weight(1f)) { Text("UNDERSTAND") }
                        OutlinedButton(onClick = onCancelPending, modifier = Modifier.weight(1f)) { Text("Cancel") }
                    }
                }
            }
        }
        item {
            Panel {
                SectionTitle("Quick device test")
                Text(
                    "Explicit tap confirmation · no CAMERA runtime permission · no TTS initialization",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedButton(onClick = onTestFlashlight, modifier = Modifier.fillMaxWidth()) {
                    Text(if (selection.torchEnabled) "Test Flashlight Off" else "Test Flashlight On")
                }
            }
        }
        item { ReadoutCard("Last response", listener.lastResponse) }
        if (listener.error != null) item { ReadoutCard("Needs attention", listener.error, error = true) }
        item {
            Text(
                "Idle RAM path: AudioCaptureSource → WakeWordEngine only. Sherpa STT, local models and TTS are created on demand and released after use.",
                modifier = Modifier.padding(bottom = 20.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun StatusCard(listener: ListenerUiState) {
    val accent by animateColorAsState(
        if (listener.error != null) MaterialTheme.colorScheme.error
        else if (listener.isRunning) MaterialTheme.colorScheme.secondary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        label = "listener-status",
    )
    Panel(accent = accent) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.background(accent, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 5.dp)) {
                Text(
                    if (listener.isRunning) "LIVE" else "IDLE",
                    color = MaterialTheme.colorScheme.background,
                    style = MaterialTheme.typography.labelSmall,
                    fontWeight = FontWeight.Bold,
                )
            }
            Text(listener.status, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        val normalized = ((listener.audioLevelDb + 60f) / 60f).coerceIn(0f, 1f)
        Canvas(Modifier.fillMaxWidth().height(6.dp)) {
            drawRoundRect(color = Color(0xFF21363D), cornerRadius = CornerRadius(8f, 8f))
            drawRoundRect(color = accent, size = size.copy(width = size.width * normalized), cornerRadius = CornerRadius(8f, 8f))
        }
        Text(
            "16 kHz mono · 100 ms frames · VOICE_RECOGNITION",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TriggerEditorDialog(
    original: Trigger,
    tokensFile: java.io.File,
    onDismiss: () -> Unit,
    onSave: (Trigger) -> Unit,
) {
    val context = androidx.compose.ui.platform.LocalContext.current
    var phrase by remember(original.id) { mutableStateOf(original.phrase) }
    var actionType by remember(original.id) { mutableStateOf(original.action.type) }
    var deviceAction by remember(original.id) { mutableStateOf(original.action.deviceAction ?: DeviceAction.FLASHLIGHT_TOGGLE) }
    var packageName by remember(original.id) { mutableStateOf(original.action.packageName.orEmpty()) }
    var sensitivity by remember(original.id) { mutableStateOf(original.sensitivity) }
    var menu by remember { mutableStateOf("") }
    val result = remember(phrase, tokensFile) { BpeKeywordEncoder(tokensFile).encode(phrase) }
    val launchableApps = remember {
        val query = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        context.packageManager.queryIntentActivities(query, 0).mapNotNull { info ->
            val app = info.activityInfo.applicationInfo
            val launch = context.packageManager.getLaunchIntentForPackage(app.packageName)
            if (launch == null) null else app.loadLabel(context.packageManager).toString() to app.packageName
        }.distinctBy { it.second }.sortedBy { it.first.lowercase() }
    }
    @Composable fun optionMenu(id: String, label: String, value: String, choices: List<Pair<String, String>>, selected: (String) -> Unit) {
        ExposedDropdownMenuBox(expanded = menu == id, onExpandedChange = { menu = if (menu == id) "" else id }) {
            OutlinedTextField(value = value, onValueChange = {}, readOnly = true, label = { Text(label) },
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(menu == id) }, modifier = Modifier.menuAnchor().fillMaxWidth())
            ExposedDropdownMenu(expanded = menu == id, onDismissRequest = { menu = "" }) {
                choices.forEach { (choice, title) -> DropdownMenuItem(text = { Text(title) }, onClick = { selected(choice); menu = "" }) }
            }
        }
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (original.phrase.isBlank()) "Add trigger" else "Edit trigger") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(value = phrase, onValueChange = { phrase = it }, label = { Text("Wake phrase") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text(if (result.isValid) "BPE: ${result.tokens.joinToString(" · ")}" else result.error.orEmpty(),
                    color = if (result.isValid) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall)
                optionMenu("action", "Assigned action", actionLabel(actionType), ActionType.entries.map { it.name to actionLabel(it) }) {
                    actionType = ActionType.valueOf(it)
                }
                if (actionType == ActionType.OFFLINE_DEVICE_ACTION) {
                    optionMenu("device", "Device action", deviceAction.name.replace('_', ' '), DeviceAction.entries.map { it.name to it.name.replace('_', ' ') }) {
                        deviceAction = DeviceAction.valueOf(it)
                    }
                }
                if (actionType == ActionType.LAUNCH_APP) {
                    optionMenu("app", "Installed app", launchableApps.firstOrNull { it.second == packageName }?.first ?: "Choose app",
                        launchableApps.map { it.second to it.first }) { packageName = it }
                }
                optionMenu("sensitivity", "Per-trigger sensitivity", sensitivity.name.replace('_', ' '), Sensitivity.entries.map { it.name to when(it) { Sensitivity.HIGH -> "High / Far-Field"; Sensitivity.STRICT -> "Strict"; else -> "Normal" } }) {
                    sensitivity = Sensitivity.valueOf(it)
                }
            }
        },
        confirmButton = {
            TextButton(enabled = result.isValid && (actionType != ActionType.LAUNCH_APP || packageName.isNotBlank()), onClick = {
                val preset = sensitivity
                val label = if (original.phrase.isNotBlank()) original.label else original.label
                onSave(original.copy(phrase = phrase.trim(), label = label,
                    boost = if (original.phrase.isNotBlank() && sensitivity == original.sensitivity) original.boost else preset.boost,
                    thresholdOffset = if (original.phrase.isNotBlank() && sensitivity == original.sensitivity) original.thresholdOffset else preset.thresholdOffset,
                    action = AssignedAction(actionType, if (actionType == ActionType.OFFLINE_DEVICE_ACTION) deviceAction else null,
                        if (actionType == ActionType.LAUNCH_APP) packageName else null), sensitivity = sensitivity))
            }) { Text("Save") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

private fun actionLabel(action: ActionType): String = when (action) {
    ActionType.OPEN_ASSISTANT -> "Open Google Assistant / Gemini"
    ActionType.OFFLINE_DEVICE_ACTION -> "Offline device action…"
    ActionType.LAUNCH_APP -> "Launch installed app…"
    ActionType.CAPTURE_OFFLINE_COMMAND -> "Capture offline voice command"
    ActionType.CONFIRM_OR_STOP -> "Confirm / Stop"
}

@Composable
private fun TriggerRow(trigger: WakeTrigger, active: Boolean, timestamp: Long) {
    val description = when (trigger) {
        WakeTrigger.BRUV, WakeTrigger.ARE_YOU_THERE -> "Yield mic 4 s · open Device AI Assistant"
        WakeTrigger.JARVIS -> "Earcon · one 5 s command · release STT"
        WakeTrigger.UNDERSTAND -> "Confirm pending action or stop active work"
    }
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(trigger.label, fontWeight = if (active) FontWeight.Bold else FontWeight.Normal)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            if (active && timestamp > 0) {
                Text(
                    "Last heard ${DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(timestamp))}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
        }
        Text("ACTIVE", color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelSmall)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ModelsPage(
    selection: EngineSelection,
    files: List<ModelFileItem>,
    isBusy: Boolean,
    onEngineSelection: (String?, String?, String?) -> Unit,
    onSelectFolder: () -> Unit,
    onPullFile: () -> Unit,
    onActivate: (ModelFileItem) -> Unit,
    onUseBundled: () -> Unit,
    onBridgeChange: (String, String) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Panel {
                SectionTitle("Interchangeable engines")
                EngineDropdown(
                    "Wake-Word Engine",
                    selection.wakeWordEngineId,
                    listOf("sherpa-kws" to "Sherpa-ONNX Zipformer KWS"),
                    enabled = !isBusy,
                ) { onEngineSelection(it, null, null) }
                EngineDropdown(
                    "Speech Input Engine",
                    selection.speechInputEngineId,
                    listOf(
                        "sherpa-command" to "Sherpa-ONNX offline STT",
                        "android-system" to "Android on-device STT",
                        "whisper-cpp" to "Whisper.cpp (.bin)",
                    ),
                    enabled = !isBusy,
                ) { onEngineSelection(null, it, null) }
                val responses = buildList {
                    add("rules" to "Deterministic offline rules")
                    add("local-model" to "Activated local model")
                    if (BuildConfig.BRIDGE_ENABLED) add("lan-bridge" to "Windows 11 LAN bridge")
                }
                EngineDropdown("Response Engine", selection.responseEngineId, responses, !isBusy) {
                    onEngineSelection(null, null, it)
                }
                Text(
                    "For open-ended answers, pull a local .gguf model into the linked folder and Activate it; JARVIS will select the local response engine. Answers are shown in Last response and spoken with Android Text-to-Speech. Install an offline voice in Android Settings → Text-to-speech for fully offline speech.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        if (BuildConfig.BRIDGE_ENABLED) {
            item {
                Panel {
                    SectionTitle("LAN bridge endpoint")
                    OutlinedTextField(
                        value = selection.bridgeEndpoint,
                        onValueChange = { onBridgeChange(it, selection.bridgeToken) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Private-network URL") },
                    )
                    OutlinedTextField(
                        value = selection.bridgeToken,
                        onValueChange = { onBridgeChange(selection.bridgeEndpoint, it) },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        label = { Text("Optional bearer token") },
                    )
                }
            }
        }
        item {
            Panel {
                SectionTitle("Device folder")
                Text(
                    selection.linkedTreeUri?.let(Uri::parse)?.lastPathSegment ?: "No folder linked",
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Button(onClick = onSelectFolder, modifier = Modifier.fillMaxWidth(), enabled = !isBusy) {
                    Text("Select Device Folder")
                }
                OutlinedButton(
                    onClick = onPullFile,
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !isBusy && selection.linkedTreeUri != null,
                ) { Text("Pull File to Folder") }
                TextButton(onClick = onUseBundled, modifier = Modifier.fillMaxWidth(), enabled = !isBusy) {
                    Text("Use Bundled KWS Model")
                }
            }
        }
        if (isBusy) item { Text("Working with local documents…", color = MaterialTheme.colorScheme.primary) }
        if (files.isEmpty() && !isBusy) {
            item {
                Panel {
                    SectionTitle("No compatible files listed")
                    Text(
                        "Link an extracted Sherpa model folder (extract the official .tar.bz2 first) or pull a Sherpa-ONNX .zip / Whisper.cpp .bin. The scanner finds .onnx, .zip, .bin, .gguf, .litertlm, .tflite and keywords.txt up to three folders deep.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        items(files, key = { it.uri }) { file ->
            ModelFileCard(file, isBusy, onActivate)
        }
        item {
            Text(
                "Activate copies native models into app-private storage. Source documents remain untouched; imported files are never uploaded.",
                modifier = Modifier.padding(bottom = 20.dp),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun EngineDropdown(
    label: String,
    selectedId: String,
    options: List<Pair<String, String>>,
    enabled: Boolean,
    onSelected: (String) -> Unit,
) {
    var expanded by remember { mutableStateOf(false) }
    ExposedDropdownMenuBox(expanded = expanded, onExpandedChange = { if (enabled) expanded = it }) {
        OutlinedTextField(
            value = options.firstOrNull { it.first == selectedId }?.second ?: selectedId,
            onValueChange = {},
            readOnly = true,
            enabled = enabled,
            singleLine = true,
            label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
            trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded) },
            modifier = Modifier.menuAnchor().fillMaxWidth(),
        )
        ExposedDropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
            options.forEach { (id, title) ->
                DropdownMenuItem(
                    text = { Text(title, maxLines = 2, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        expanded = false
                        onSelected(id)
                    },
                )
            }
        }
    }
}

@Composable
private fun ModelFileCard(file: ModelFileItem, busy: Boolean, onActivate: (ModelFileItem) -> Unit) {
    Panel(accent = if (file.active) MaterialTheme.colorScheme.secondary else null) {
        Text(file.name, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            "${file.kind.label} · ${formatBytes(file.sizeBytes)}",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (file.relativePath != file.name) {
            Text(file.relativePath, style = MaterialTheme.typography.labelSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Button(onClick = { onActivate(file) }, modifier = Modifier.fillMaxWidth(), enabled = !busy && !file.active) {
            Text(if (file.active) "Activated" else "Activate")
        }
    }
}

@Composable
private fun ReadoutCard(title: String, text: String, error: Boolean = false) {
    Panel(accent = if (error) MaterialTheme.colorScheme.error else null) {
        SectionTitle(title)
        Text(text, maxLines = 6, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun Panel(accent: Color? = null, content: @Composable ColumnScope.() -> Unit) {
    val shape = RoundedCornerShape(18.dp)
    Card(
        modifier = Modifier.fillMaxWidth().then(
            if (accent == null) Modifier else Modifier.border(1.dp, accent.copy(alpha = 0.65f), shape)
        ),
        shape = shape,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content,
        )
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        fontWeight = FontWeight.Bold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

private fun sensitivityLabel(value: Float): String = when {
    value <= 0.18f -> "maximum reach"
    value <= 0.32f -> "balanced"
    value <= 0.46f -> "reject noise"
    else -> "strict"
}

private fun formatBytes(bytes: Long): String = when {
    bytes <= 0 -> "size unavailable"
    bytes >= 1_000_000_000 -> String.format(Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    bytes >= 1_000_000 -> String.format(Locale.US, "%.1f MB", bytes / 1_000_000.0)
    else -> String.format(Locale.US, "%.1f KB", bytes / 1_000.0)
}
