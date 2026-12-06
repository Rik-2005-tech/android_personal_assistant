package com.assistant.personal

import android.Manifest
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.speech.tts.TextToSpeech
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.launch
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : ComponentActivity(), SensorEventListener {
    private lateinit var repo: PhoneSyncRepository
    private lateinit var fileManager: UniversalFileManager
    private lateinit var memory: AssistantMemoryStore
    private lateinit var deviceActions: CalendarAndDeviceActions
    private lateinit var health: HealthCareManager
    private lateinit var geminiAgent: GeminiAgent
    private var tts: TextToSpeech? = null
    private var sensorManager: SensorManager? = null
    private var stepCountState = mutableIntStateOf(0)
    private var incomingScreenApp = mutableStateOf("")
    private var incomingScreenText = mutableStateOf("")
    private var incomingScreenImagePath = mutableStateOf("")
    private var incomingSearchTrigger = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        repo = PhoneSyncRepository(this)
        fileManager = UniversalFileManager(this)
        memory = AssistantMemoryStore(this)
        deviceActions = CalendarAndDeviceActions(this)
        health = HealthCareManager(this)
        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) tts?.language = Locale.US
        }
        geminiAgent = GeminiAgent(repo, fileManager, memory, deviceActions, health) { tts }
        sensorManager = getSystemService(SensorManager::class.java)

        val requiredPermissions = buildList {
            add(Manifest.permission.READ_CONTACTS)
            add(Manifest.permission.WRITE_CONTACTS)
            add(Manifest.permission.READ_SMS)
            add(Manifest.permission.RECEIVE_SMS)
            add(Manifest.permission.SEND_SMS)
            add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.RECORD_AUDIO)
            add(Manifest.permission.READ_CALENDAR)
            add(Manifest.permission.WRITE_CALENDAR)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                add(Manifest.permission.ACTIVITY_RECOGNITION)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                add(Manifest.permission.POST_NOTIFICATIONS)
                add(Manifest.permission.READ_MEDIA_IMAGES)
                add(Manifest.permission.READ_MEDIA_AUDIO)
                add(Manifest.permission.READ_MEDIA_VIDEO)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.S_V2) {
                add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
            if (Build.VERSION.SDK_INT <= Build.VERSION_CODES.Q) {
                add(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }.toTypedArray()

        handleIncomingIntent(intent)

        setContent {
            MaterialTheme {
                AssistantApp(
                    repo = repo,
                    fileManager = fileManager,
                    memory = memory,
                    deviceActions = deviceActions,
                    health = health,
                    geminiAgent = geminiAgent,
                    ttsProvider = { tts },
                    stepsToday = stepCountState.intValue,
                    incomingScreenApp = incomingScreenApp.value,
                    incomingScreenText = incomingScreenText.value,
                    incomingScreenImagePath = incomingScreenImagePath.value,
                    incomingSearchTrigger = incomingSearchTrigger.intValue,
                    requiredPermissions = requiredPermissions,
                    onSpeak = { text -> tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, null) }
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingIntent(intent)
    }

    private fun handleIncomingIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(FloatingAssistantService.EXTRA_OPEN_SEARCH_TAB, false)) {
            incomingScreenApp.value = intent.getStringExtra(FloatingAssistantService.EXTRA_SCREEN_APP).orEmpty()
            incomingScreenText.value = intent.getStringExtra(FloatingAssistantService.EXTRA_SCREEN_TEXT).orEmpty()
            incomingScreenImagePath.value = intent.getStringExtra(FloatingAssistantService.EXTRA_SCREEN_IMAGE_PATH).orEmpty()
            incomingSearchTrigger.intValue += 1
        }
    }

    override fun onResume() {
        super.onResume()
        val stepSensor = sensorManager?.getDefaultSensor(Sensor.TYPE_STEP_COUNTER)
        if (stepSensor != null) {
            sensorManager?.registerListener(this, stepSensor, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        sensorManager?.unregisterListener(this)
        super.onPause()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        val total = event?.values?.firstOrNull()?.toInt() ?: return
        stepCountState.intValue = total
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    override fun onDestroy() {
        tts?.shutdown()
        super.onDestroy()
    }
}

private fun startOrStopMonitor(context: Context, enable: Boolean) {
    val intent = Intent(context, AssistantMonitorService::class.java)
    if (enable) ContextCompat.startForegroundService(context, intent) else context.stopService(intent)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AssistantApp(
    repo: PhoneSyncRepository,
    fileManager: UniversalFileManager,
    memory: AssistantMemoryStore,
    deviceActions: CalendarAndDeviceActions,
    health: HealthCareManager,
    geminiAgent: GeminiAgent,
    ttsProvider: () -> TextToSpeech?,
    stepsToday: Int,
    incomingScreenApp: String,
    incomingScreenText: String,
    incomingScreenImagePath: String,
    incomingSearchTrigger: Int,
    requiredPermissions: Array<String>,
    onSpeak: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var isBusy by remember { mutableStateOf(false) }
    var showGuideTour by remember { mutableStateOf(!memory.hasSeenTour()) }
    var bubbleActive by remember { mutableStateOf(FloatingAssistantService.isRunning) }
    var capturedApp by remember { mutableStateOf("") }
    var capturedScreen by remember { mutableStateOf("") }
    var capturedImagePath by remember { mutableStateOf("") }
    var contacts by remember { mutableStateOf<List<ContactItem>>(emptyList()) }
    var messages by remember { mutableStateOf<List<ScoredSms>>(emptyList()) }
    var emails by remember { mutableStateOf<List<ScoredEmail>>(emptyList()) }
    var events by remember { mutableStateOf<List<CalendarEventItem>>(emptyList()) }
    var tasks by remember { mutableStateOf(memory.loadTasks()) }
    var notes by remember { mutableStateOf(memory.loadNotes()) }
    var alarms by remember { mutableStateOf(memory.loadAlarms()) }
    var waterGlasses by remember { mutableIntStateOf(health.getWaterGlasses()) }
    var medications by remember { mutableStateOf(health.loadMedications()) }
    var vitals by remember { mutableStateOf(health.loadVitals()) }
    var emergencyPair by remember { mutableStateOf(health.getEmergencyContact()) }
    var monitorOn by remember { mutableStateOf(memory.isMonitorEnabled()) }
    var storageGranted by remember { mutableStateOf(repo.hasAllFilesAccess()) }
    var currentDir by remember { mutableStateOf(repo.getStorageRoot()) }
    var fileCategory by remember { mutableStateOf("All") }
    var files by remember { mutableStateOf<List<StorageFileItem>>(emptyList()) }
    var statusLog by remember { mutableStateOf("Requesting phone permissions...") }
    var commandInput by remember { mutableStateOf("") }
    var geminiKey by remember { mutableStateOf(memory.getGeminiApiKey()) }
    var aiMode by remember { mutableStateOf(memory.getAiMode()) }
    var ollamaUrl by remember { mutableStateOf(memory.getOllamaUrl()) }
    var ollamaModel by remember { mutableStateOf(memory.getOllamaModel()) }
    var groqKey by remember { mutableStateOf(memory.getGroqApiKey()) }
    var openRouterKey by remember { mutableStateOf(memory.getOpenRouterApiKey()) }
    val savedGmail = remember { memory.getGmailCredentials() }
    var gmailAddress by remember { mutableStateOf(savedGmail.first) }
    var gmailAppPassword by remember { mutableStateOf(savedGmail.second) }

    var pendingConfirmText by remember { mutableStateOf<String?>(null) }
    var pendingConfirmDeferred by remember { mutableStateOf<CompletableDeferred<Boolean>?>(null) }

    fun refreshFiles(cat: String = fileCategory, query: String = "") {
        storageGranted = repo.hasAllFilesAccess()
        if (!storageGranted) return
        files = if (cat == "All" && query.isBlank()) {
            repo.listStorageFiles(currentDir)
        } else {
            fileManager.searchByCategoryAndQuery(cat, query)
        }
    }

    fun refreshLocalState() {
        tasks = memory.loadTasks()
        notes = memory.loadNotes()
        alarms = memory.loadAlarms()
        waterGlasses = health.getWaterGlasses()
        medications = health.loadMedications()
        vitals = health.loadVitals()
        emergencyPair = health.getEmergencyContact()
        events = deviceActions.getUpcomingEvents(336)
        refreshFiles()
    }

    fun syncEmails() {
        if (gmailAddress.isBlank() || gmailAppPassword.isBlank()) return
        scope.launch {
            val res = GmailClient.fetchInbox(gmailAddress, gmailAppPassword)
            res.onSuccess { list ->
                emails = list
                statusLog = "Synced ${list.size} emails (${list.count { it.score >= 40 }} important)."
            }.onFailure { err -> statusLog = "Mail sync error: ${err.message}" }
        }
    }

    fun syncAll() {
        val syncedContacts = repo.syncContacts()
        val syncedMessages = repo.syncMessages(syncedContacts)
        contacts = syncedContacts
        messages = syncedMessages
        refreshLocalState()
        syncEmails()
        statusLog = "Synced ${syncedContacts.size} contacts, ${syncedMessages.size} SMS, ${events.size} events."
    }

    fun buildBriefingSummary(): String {
        val urgentSms = messages.filter { it.score >= 40 }.size
        val urgentMail = emails.filter { it.score >= 40 }.size
        val openTasks = tasks.filter { !it.done }
        val nextEvent = events.firstOrNull()
        val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
        return buildString {
            append("You have $urgentMail important email(s) and $urgentSms important SMS")
            if (nextEvent != null) append(", next event '${nextEvent.title}' at ${timeFmt.format(Date(nextEvent.startMillis))}")
            append(", ${openTasks.size} open task(s), and ${health.buildHealthSummary(stepsToday)}")
        }
    }

    fun handleCommand(raw: String) {
        if (raw.isBlank()) return
        isBusy = true
        statusLog = "Thinking: $raw..."
        scope.launch {
            try {
            if (aiMode == "Groq" || aiMode == "OpenRouter" || aiMode == "Ollama") {
                val localRes = LocalAiEngine.generateWithConfiguredEngine(context, memory, raw)
                statusLog = localRes.getOrElse { "Local AI error: ${it.message}" }
                onSpeak(statusLog.take(260))
                return@launch
            }
            if (geminiKey.isNotBlank()) {
                val answer = geminiAgent.runTask(
                    userGoal = raw,
                    apiKey = geminiKey,
                    stepsToday = stepsToday,
                    onStep = { stepMsg -> statusLog = stepMsg },
                    confirmAction = { promptText ->
                        val deferred = CompletableDeferred<Boolean>()
                        pendingConfirmText = promptText
                        pendingConfirmDeferred = deferred
                        deferred.await()
                    },
                    onDataChanged = { refreshLocalState() }
                )
                statusLog = fileManager.formatReadableText(answer)
                onSpeak(answer.take(260))
                return@launch
            }

            when (val action = VoiceCommandEngine.parse(raw)) {
                is ParsedVoiceAction.DailyBriefing -> {
                    syncAll(); selectedTab = 1; statusLog = buildBriefingSummary(); onSpeak(statusLog)
                }
                is ParsedVoiceAction.LogWater -> {
                    waterGlasses = health.addWaterGlass(1); selectedTab = 7
                    statusLog = "Logged 1 glass of water ($waterGlasses/${health.getWaterGoal()})."; onSpeak(statusLog)
                }
                is ParsedVoiceAction.SearchFiles -> {
                    selectedTab = 6
                    files = fileManager.searchByCategoryAndQuery("all", action.query)
                    statusLog = "Found ${files.size} file(s)."; onSpeak(statusLog)
                }
                else -> {
                    val localRes = LocalAiEngine.generateWithConfiguredEngine(context, memory, raw)
                    statusLog = localRes.getOrElse {
                        "Configure Gemini API Key, Ollama, or On-Device Gemma in Compose for: '$raw'"
                    }
                    onSpeak(statusLog.take(260))
                }
            }
            } finally {
                isBusy = false
            }
        }
    }

    if (pendingConfirmText != null) {
        AlertDialog(
            onDismissRequest = {
                pendingConfirmDeferred?.complete(false); pendingConfirmText = null; pendingConfirmDeferred = null
            },
            title = { Text("Confirm Assistant Action") },
            text = { Text(pendingConfirmText.orEmpty()) },
            confirmButton = {
                Button(onClick = {
                    pendingConfirmDeferred?.complete(true); pendingConfirmText = null; pendingConfirmDeferred = null
                }) { Text("Allow") }
            },
            dismissButton = {
                TextButton(onClick = {
                    pendingConfirmDeferred?.complete(false); pendingConfirmText = null; pendingConfirmDeferred = null
                }) { Text("Cancel") }
            }
        )
    }

    val storageLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { syncAll() }
    fun requestStorageAccess() { repo.buildAllFilesAccessIntent()?.let { storageLauncher.launch(it) } }

    val permissionLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        syncAll()
        if (monitorOn) startOrStopMonitor(context, true)
        if (!repo.hasAllFilesAccess()) requestStorageAccess()
    }

    val voiceLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val spoken = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!spoken.isNullOrBlank()) {
            commandInput = spoken
            handleCommand(spoken)
        }
    }

    LaunchedEffect(Unit) { permissionLauncher.launch(requiredPermissions) }
    LaunchedEffect(incomingSearchTrigger) {
        if (incomingSearchTrigger > 0) {
            capturedApp = incomingScreenApp
            capturedScreen = incomingScreenText
            capturedImagePath = incomingScreenImagePath
            selectedTab = 0
            statusLog = "Captured screen from ${incomingScreenApp.ifBlank { "current app" }}. Ask anything below!"
        }
    }

    if (showGuideTour) {
        InteractiveFeatureTourDialog(
            onDismiss = {
                memory.setSeenTour(true)
                showGuideTour = false
            },
            onJumpToTab = { tabIdx ->
                memory.setSeenTour(true)
                showGuideTour = false
                selectedTab = tabIdx
            }
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Ultimate AI", maxLines = 1) },
                actions = {
                    val btnPad = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                    TextButton(contentPadding = btnPad, onClick = {
                        monitorOn = !monitorOn; memory.setMonitorEnabled(monitorOn)
                        startOrStopMonitor(context, monitorOn)
                    }) { Text(if (monitorOn) "24/7" else "Off", maxLines = 1) }
                    TextButton(contentPadding = btnPad, onClick = {
                        context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }) { Text(if (AssistantAccessibilityService.isEnabled()) "UI✓" else "UI", maxLines = 1) }
                    TextButton(contentPadding = btnPad, onClick = { showGuideTour = true }) { Text("Guide", maxLines = 1) }
                    TextButton(contentPadding = btnPad, onClick = { syncAll() }) { Text("Sync", maxLines = 1) }
                    TextButton(contentPadding = btnPad, onClick = {
                        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                            putExtra(RecognizerIntent.EXTRA_PROMPT, "Ask or command anything...")
                        }
                        voiceLauncher.launch(intent)
                    }) { Text("Voice", maxLines = 1) }
                }
            )
        }
    ) { padding ->
        Column(modifier = Modifier.padding(padding).fillMaxSize().padding(12.dp)) {
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = commandInput, onValueChange = { commandInput = it },
                    label = { Text("Ask Gemini Agent to do any task...") },
                    modifier = Modifier.weight(1f), singleLine = true
                )
                Button(onClick = { val cmd = commandInput; commandInput = ""; handleCommand(cmd) }) { Text("Run") }
            }

            val pulseTransition = rememberInfiniteTransition(label = "orbPulse")
            val orbScale by pulseTransition.animateFloat(
                initialValue = 0.85f,
                targetValue = if (isBusy) 1.35f else 1.0f,
                animationSpec = infiniteRepeatable(
                    animation = tween(650),
                    repeatMode = RepeatMode.Reverse
                ),
                label = "orbScale"
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Box(
                    modifier = Modifier
                        .size(10.dp)
                        .scale(orbScale)
                        .background(if (isBusy) Color(0xFF00B4D8) else Color(0xFF4CAF50), CircleShape)
                )
                Text(statusLog, style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
            }

            ScrollableTabRow(selectedTabIndex = selectedTab, edgePadding = 0.dp) {
                Tab(selected = selectedTab == 0, onClick = { selectedTab = 0 }, text = { Text("Search") })
                Tab(selected = selectedTab == 1, onClick = { selectedTab = 1 }, text = { Text("Briefing") })
                Tab(selected = selectedTab == 2, onClick = { selectedTab = 2 }, text = { Text("Mail") })
                Tab(selected = selectedTab == 3, onClick = { selectedTab = 3 }, text = { Text("Messages") })
                Tab(selected = selectedTab == 4, onClick = { selectedTab = 4 }, text = { Text("Contacts") })
                Tab(selected = selectedTab == 5, onClick = { selectedTab = 5 }, text = { Text("Compose") })
                Tab(selected = selectedTab == 6, onClick = { selectedTab = 6 }, text = { Text("Files") })
                Tab(selected = selectedTab == 7, onClick = { selectedTab = 7 }, text = { Text("Health") })
                Tab(selected = selectedTab == 8, onClick = { selectedTab = 8 }, text = { Text("API Keys") })
            }

            Spacer(Modifier.height(8.dp))

            AnimatedContent(
                targetState = selectedTab,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 8 }) togetherWith
                        (fadeOut(tween(180)) + slideOutHorizontally(tween(180)) { -it / 8 })
                },
                label = "tabTransition"
            ) { tab ->
                when (tab) {
                    0 -> SearchAndScreenTab(
                        geminiKey = geminiKey,
                        memory = memory,
                        contacts = contacts,
                        messages = messages,
                        emails = emails,
                        tasks = tasks,
                        notes = notes,
                        fileManager = fileManager,
                        capturedApp = capturedApp,
                        capturedScreen = capturedScreen,
                        capturedImagePath = capturedImagePath,
                        onClearCapturedImage = { capturedImagePath = "" },
                        bubbleActive = bubbleActive,
                        onToggleBubble = {
                            if (!Settings.canDrawOverlays(context)) {
                                val overlayIntent = Intent(
                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                    Uri.parse("package:${context.packageName}")
                                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                context.startActivity(overlayIntent)
                                statusLog = "Allow 'Display over other apps', then tap Bubble again."
                            } else {
                                val svc = Intent(context, FloatingAssistantService::class.java)
                                if (bubbleActive) {
                                    context.stopService(svc)
                                    bubbleActive = false
                                    statusLog = "Floating AI Bubble turned off."
                                } else {
                                    context.startService(svc)
                                    bubbleActive = true
                                    statusLog = "Floating AI Bubble active! Switch to any app and tap ✦ AI."
                                }
                            }
                        },
                        onCaptureScreenNow = {
                            val (pkg, txt) = AssistantAccessibilityService.instance?.captureCurrentScreen()
                                ?: ("" to "Enable UI Access in the top bar first so the assistant can read your screen.")
                            capturedApp = pkg
                            capturedScreen = txt
                        },
                        onUpdateCapturedScreen = { capturedScreen = it },
                        onBusyChange = { isBusy = it },
                        onSpeak = onSpeak
                    )
                    1 -> BriefingTab(
                        briefing = buildBriefingSummary(), events = events, tasks = tasks, notes = notes, alarms = alarms,
                        onSpeakBriefing = { onSpeak(buildBriefingSummary()) },
                        onAddTask = { tasks = memory.addTask(it) },
                        onToggleTask = { tasks = memory.toggleTask(it) },
                        onDeleteTask = { tasks = memory.deleteTask(it) },
                        onAddNote = { notes = memory.addNote(it) },
                        onDeleteNote = { notes = memory.deleteNote(it) },
                        onAddAlarm = { lbl, h, m ->
                            alarms = memory.addAlarm(lbl, h, m)
                            deviceActions.setAlarm(h, m, lbl)
                            statusLog = "Alarm set for %02d:%02d ($lbl)".format(h, m)
                        },
                        onToggleAlarm = { alarms = memory.toggleAlarm(it) },
                        onDeleteAlarm = { alarms = memory.deleteAlarm(it); statusLog = "Deleted alarm." },
                        onDeleteEvent = { evId ->
                            if (deviceActions.deleteEvent(evId)) {
                                refreshLocalState()
                                statusLog = "Deleted calendar event."
                            } else {
                                statusLog = "Could not delete calendar event."
                            }
                        }
                    )
                    2 -> MailTab(
                        gmailAddress = gmailAddress, gmailAppPassword = gmailAppPassword, emails = emails,
                        onConnectAndSync = { email, pw ->
                            gmailAddress = email; gmailAppPassword = pw
                            memory.saveGmailCredentials(email, pw); syncEmails()
                        }
                    )
                    3 -> MessagesTab(messages)
                    4 -> ContactsTab(
                        contacts = contacts, onCall = { repo.placeCall(it.phone) },
                        onSaveContact = { name, phone, email -> if (repo.savePhoneContact(name, phone, email)) syncAll() }
                    )
                    5 -> ComposeTab(
                        geminiKey = geminiKey,
                        contacts = contacts,
                        onSendSms = { phoneOrName, body ->
                            val (_, detail) = repo.sendSmsWithDetail(phoneOrName, body)
                            statusLog = detail
                        },
                        onSendEmail = { to, subj, body ->
                            if (gmailAddress.isNotBlank() && gmailAppPassword.isNotBlank()) {
                                scope.launch {
                                    val res = GmailClient.sendEmail(gmailAddress, gmailAppPassword, to, subj, body)
                                    statusLog = res.getOrElse { "SMTP error: ${it.message}" }
                                }
                            } else repo.launchEmailIntent(to, subj, body)
                        }
                    )
                    6 -> FilesTab(
                        storageGranted = storageGranted,
                        currentDir = currentDir,
                        selectedCategory = fileCategory,
                        files = files,
                        onRequestAccess = { requestStorageAccess() },
                        onSelectCategory = { cat ->
                            fileCategory = cat
                            refreshFiles(cat, "")
                        },
                        onOpenDir = { dir ->
                            currentDir = dir
                            fileCategory = "All"
                            refreshFiles("All", "")
                        },
                        onSearch = { q -> refreshFiles(fileCategory, q) },
                        onReadFile = { filePath ->
                            fileManager.readAnyFileText(filePath, geminiKey, 12000)
                        },
                        onOpenExternal = { filePath ->
                            if (!fileManager.openFileWithSystemApp(filePath)) {
                                statusLog = "No app installed to open ${File(filePath).name}"
                            }
                        },
                        onShareFile = { filePath -> fileManager.shareFile(filePath) },
                        onGenerateFile = { fileName, title, details, refPath ->
                            isBusy = true
                            scope.launch {
                                try {
                                    val refContent = if (!refPath.isNullOrBlank()) {
                                        fileManager.readAnyFileText(refPath, geminiKey, 25000)
                                    } else ""
                                    if (!refPath.isNullOrBlank() && (refContent.startsWith("ERROR_") || refContent.startsWith("Unable to read") || refContent.startsWith("Vision read error"))) {
                                        statusLog = refContent
                                        return@launch
                                    }
                                    val extHint = when {
                                        fileName.endsWith(".tex", true) ->
                                            "Output a complete, valid, compilable LaTeX document starting with \\documentclass and ending with \\end{document}. Do NOT wrap in markdown code fences."
                                        fileName.endsWith(".pdf", true) ->
                                            "Write clean, well-structured plain text using readable Unicode math symbols (≤, ≥, ≠, ⇒, ×, ∑, ⌈ ⌉, ², ⁿ, log₂) instead of raw LaTeX $...$ or \\frac commands or ** markdown asterisks."
                                        else ->
                                            "Return ONLY the raw file content without markdown code fences."
                                    }
                                    val promptText = buildString {
                                        append("Generate clean, complete file content for '$fileName' (title: '$title') based on these instructions: $details. ")
                                        append(extHint)
                                    }
                                    val fullPrompt = buildString {
                                        append(promptText)
                                        if (refContent.isNotBlank()) {
                                            append("\n\nSOURCE FILE (${File(refPath!!).name}):\n")
                                            append(refContent)
                                        }
                                    }
                                    val generatedText = if (!fileName.endsWith(".wav", true)) {
                                        LocalAiEngine.generateWithConfiguredEngine(context, memory, fullPrompt)
                                            .getOrElse { if (refContent.isNotBlank()) "$details\n\n$refContent" else details }
                                    } else {
                                        details
                                    }
                                    val res = fileManager.generateAndSaveFile(fileName, title, generatedText, ttsProvider())
                                    res.onSuccess { f ->
                                        refreshFiles()
                                        statusLog = "Generated & saved: ${f.absolutePath}"
                                    }.onFailure { err -> statusLog = "File generation failed: ${err.message}" }
                                } finally {
                                    isBusy = false
                                }
                            }
                        },
                        onDeleteFile = { filePath ->
                            if (repo.deleteStorageFile(filePath)) {
                                refreshFiles()
                                statusLog = "Deleted file."
                            }
                        }
                    )
                    7 -> HealthTab(
                        memory = memory,
                        healthSummary = health.buildHealthSummary(stepsToday),
                        waterGlasses = waterGlasses, waterGoal = health.getWaterGoal(), stepsToday = stepsToday,
                        medications = medications, vitals = vitals, emergencyContact = emergencyPair,
                        onAddWater = { waterGlasses = health.addWaterGlass(1) },
                        onAddMedication = { name, dose, time -> medications = health.addMedication(name, dose, time) },
                        onToggleMedication = { medications = health.toggleMedicationTaken(it) },
                        onDeleteMedication = { medications = health.deleteMedication(it) },
                        onAddVital = { vitals = health.addVital(it) },
                        onDeleteVital = { vitals = health.deleteVital(it); statusLog = "Deleted vital log." },
                        onSaveEmergency = { name, phone -> health.saveEmergencyContact(name, phone); emergencyPair = health.getEmergencyContact() },
                        onCallEmergency = { if (emergencyPair.second.isNotBlank()) repo.placeCall(emergencyPair.second) }
                    )
                    8 -> ApiKeysTab(
                        geminiKey = geminiKey,
                        onGeminiKeyChange = { geminiKey = it; memory.saveGeminiApiKey(it) },
                        aiMode = aiMode,
                        onAiModeChange = { aiMode = it; memory.saveAiMode(it) },
                        ollamaUrl = ollamaUrl,
                        onOllamaUrlChange = { ollamaUrl = it; memory.saveOllamaUrl(it) },
                        ollamaModel = ollamaModel,
                        onOllamaModelChange = { ollamaModel = it; memory.saveOllamaModel(it) },
                        groqKey = groqKey,
                        onGroqKeyChange = { groqKey = it; memory.saveGroqApiKey(it) },
                        openRouterKey = openRouterKey,
                        onOpenRouterKeyChange = { openRouterKey = it; memory.saveOpenRouterApiKey(it) },
                        onStatusUpdate = { statusLog = it }
                    )
                }
            }
        }
    }
}

@Composable
fun FilesTab(
    storageGranted: Boolean,
    currentDir: File,
    selectedCategory: String,
    files: List<StorageFileItem>,
    onRequestAccess: () -> Unit,
    onSelectCategory: (String) -> Unit,
    onOpenDir: (File) -> Unit,
    onSearch: (String) -> Unit,
    onReadFile: suspend (String) -> String,
    onOpenExternal: (String) -> Unit,
    onShareFile: (String) -> Unit,
    onGenerateFile: (String, String, String, String?) -> Unit,
    onDeleteFile: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var search by remember { mutableStateOf("") }
    var genFileName by remember { mutableStateOf("report.pdf") }
    var genTitle by remember { mutableStateOf("") }
    var genDetails by remember { mutableStateOf("") }
    var refFilePath by remember { mutableStateOf<String?>(null) }
    var readingTitle by remember { mutableStateOf<String?>(null) }
    var readingContent by remember { mutableStateOf("") }

    if (readingTitle != null) {
        AlertDialog(
            onDismissRequest = { readingTitle = null },
            title = { Text(readingTitle.orEmpty()) },
            text = {
                LazyColumn(modifier = Modifier.heightIn(max = 360.dp)) {
                    item { Text(readingContent, style = MaterialTheme.typography.bodySmall) }
                }
            },
            confirmButton = {
                Button(onClick = { readingTitle = null }) { Text("Close") }
            }
        )
    }

    if (!storageGranted) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Grant 'All Files Access' so the assistant can browse, read, open, share, delete, and generate any file type in internal storage.")
            Button(onClick = onRequestAccess) { Text("Grant Internal Storage Access") }
        }
        return
    }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            items(listOf("All", "Photos", "Audio", "Video", "Docs")) { cat ->
                FilterChip(
                    selected = selectedCategory == cat,
                    onClick = { onSelectCategory(cat) },
                    label = { Text(cat) }
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Button(onClick = { currentDir.parentFile?.let(onOpenDir) }) { Text("Up") }
            OutlinedTextField(
                value = search,
                onValueChange = { search = it; onSearch(it) },
                label = { Text("Search $selectedCategory...") },
                modifier = Modifier.weight(1f),
                singleLine = true
            )
        }
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(modifier = Modifier.padding(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Generate Any File (.pdf, .tex, .png, .wav, .txt, .csv, .json, .html)", style = MaterialTheme.typography.labelMedium)
                if (!refFilePath.isNullOrBlank()) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Ref: ${File(refFilePath!!).name}", style = MaterialTheme.typography.labelSmall, modifier = Modifier.weight(1f))
                        TextButton(onClick = { refFilePath = null }) { Text("Clear Ref") }
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = genFileName, onValueChange = { genFileName = it }, label = { Text("Filename") }, modifier = Modifier.weight(1f), singleLine = true)
                    OutlinedTextField(value = genTitle, onValueChange = { genTitle = it }, label = { Text("Title") }, modifier = Modifier.weight(1f), singleLine = true)
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    OutlinedTextField(value = genDetails, onValueChange = { genDetails = it }, label = { Text("Details / prompt...") }, modifier = Modifier.weight(1f), singleLine = true)
                    Button(onClick = {
                        if (genFileName.isNotBlank() && (genDetails.isNotBlank() || !refFilePath.isNullOrBlank())) {
                            onGenerateFile(genFileName.trim(), genTitle.trim(), genDetails.trim().ifBlank { "Summarize and reformat the reference file cleanly." }, refFilePath)
                            genTitle = ""; genDetails = ""
                        }
                    }) { Text("Generate") }
                }
            }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(files) { item ->
                Card(
                    modifier = Modifier.fillMaxWidth().clickable {
                        if (item.isDirectory) onOpenDir(File(item.path)) else onOpenExternal(item.path)
                    }
                ) {
                    Column(modifier = Modifier.padding(10.dp).fillMaxWidth()) {
                        Text(if (item.isDirectory) "[DIR] ${item.name}" else item.name, style = MaterialTheme.typography.titleSmall)
                        Text(item.path, style = MaterialTheme.typography.labelSmall)
                        if (!item.isDirectory) {
                            LazyRow(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                item {
                                    TextButton(onClick = {
                                        readingTitle = item.name
                                        readingContent = "Reading ${item.name}..."
                                        scope.launch { readingContent = onReadFile(item.path) }
                                    }) { Text("Read") }
                                }
                                item { TextButton(onClick = { refFilePath = item.path }) { Text("Use Ref") } }
                                item { TextButton(onClick = { onOpenExternal(item.path) }) { Text("Open") } }
                                item { TextButton(onClick = { onShareFile(item.path) }) { Text("Share") } }
                                item { TextButton(onClick = { onDeleteFile(item.path) }) { Text("Del") } }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun MailTab(
    gmailAddress: String,
    gmailAppPassword: String,
    emails: List<ScoredEmail>,
    onConnectAndSync: (String, String) -> Unit
) {
    var emailInput by remember { mutableStateOf(gmailAddress) }
    var pwInput by remember { mutableStateOf(gmailAppPassword) }

    Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = emailInput, onValueChange = { emailInput = it }, label = { Text("Gmail Address") }, modifier = Modifier.weight(1f), singleLine = true)
            OutlinedTextField(value = pwInput, onValueChange = { pwInput = it }, label = { Text("16-char App Password") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        Button(onClick = { onConnectAndSync(emailInput, pwInput) }) { Text("Sync Gmail Inbox") }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            items(emails) { item ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("[${item.priority} ${item.score}/100] ${item.email.subject}", style = MaterialTheme.typography.titleSmall)
                        Text("From: ${item.email.from}", style = MaterialTheme.typography.bodySmall)
                        if (item.email.preview.isNotBlank()) Text(item.email.preview, style = MaterialTheme.typography.bodyMedium, maxLines = 3)
                    }
                }
            }
        }
    }
}

@Composable
fun HealthTab(
    memory: AssistantMemoryStore,
    healthSummary: String,
    waterGlasses: Int,
    waterGoal: Int,
    stepsToday: Int,
    medications: List<MedicationItem>,
    vitals: List<VitalEntry>,
    emergencyContact: Pair<String, String>,
    onAddWater: () -> Unit,
    onAddMedication: (String, String, String) -> Unit,
    onToggleMedication: (String) -> Unit,
    onDeleteMedication: (String) -> Unit,
    onAddVital: (String) -> Unit,
    onDeleteVital: (String) -> Unit,
    onSaveEmergency: (String, String) -> Unit,
    onCallEmergency: () -> Unit
) {
    var medName by remember { mutableStateOf("") }
    var medTime by remember { mutableStateOf("09:00") }
    var vitalInput by remember { mutableStateOf("") }
    var emName by remember { mutableStateOf(emergencyContact.first) }
    var emPhone by remember { mutableStateOf(emergencyContact.second) }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var aiHealthTips by remember { mutableStateOf("Generating personalized wellness tips...") }

    suspend fun refreshHealthTips() {
        val prompt = "Based on the user's live health tracking data ($healthSummary), give 3 concise, practical, actionable wellness tips (hydration, movement, sleep/medication consistency). Keep it brief and friendly."
        val res = LocalAiEngine.generateWithConfiguredEngine(context, memory, prompt)
        aiHealthTips = res.getOrElse {
            "• Aim for $waterGoal glasses of water daily (currently $waterGlasses).\n• Keep logging steps ($stepsToday today) and vitals to track trends.\n• Add a Gemini, Groq, or OpenRouter key in API Keys for tailored AI tips."
        }
    }

    LaunchedEffect(waterGlasses, stepsToday, medications.size, vitals.size) {
        refreshHealthTips()
    }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("AI Health & Wellness Tips", style = MaterialTheme.typography.titleMedium)
                        TextButton(onClick = { scope.launch { refreshHealthTips() } }) { Text("Refresh") }
                    }
                    Text(aiHealthTips, style = MaterialTheme.typography.bodySmall)
                    Text("General wellness guidance only — not medical advice.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Hydration & Steps", style = MaterialTheme.typography.titleMedium)
                    Text("Water: $waterGlasses / $waterGoal glasses   •   Steps: $stepsToday", style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(progress = { (waterGlasses.toFloat() / waterGoal.coerceAtLeast(1)).coerceIn(0f, 1f) }, modifier = Modifier.fillMaxWidth())
                    Button(onClick = onAddWater) { Text("+1 Glass Water (250ml)") }
                }
            }
        }
        item {
            Text("Medications & Supplements", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = medName, onValueChange = { medName = it }, label = { Text("Medicine name") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = medTime, onValueChange = { medTime = it }, label = { Text("HH:mm") }, modifier = Modifier.width(95.dp), singleLine = true)
                Button(onClick = { if (medName.isNotBlank()) { onAddMedication(medName, "", medTime); medName = "" } }) { Text("Add") }
            }
        }
        items(medications) { med ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = med.takenToday, onCheckedChange = { onToggleMedication(med.id) })
                    Text("${med.name} (${med.timeLabel})", modifier = Modifier.weight(1f))
                    TextButton(onClick = { onDeleteMedication(med.id) }) { Text("Delete") }
                }
            }
        }
        item {
            Text("Vitals & Wellness Log", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = vitalInput, onValueChange = { vitalInput = it }, label = { Text("e.g. BP 120/80, HR 72, Sleep 7.5h") }, modifier = Modifier.weight(1f), singleLine = true)
                Button(onClick = { if (vitalInput.isNotBlank()) { onAddVital(vitalInput); vitalInput = "" } }) { Text("Log") }
            }
        }
        items(vitals.take(10)) { v ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(10.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(v.summary, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { onDeleteVital(v.id) }) { Text("Del") }
                }
            }
        }
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Emergency Contact (SOS)", style = MaterialTheme.typography.titleSmall)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = emName, onValueChange = { emName = it }, label = { Text("Name") }, modifier = Modifier.weight(1f), singleLine = true)
                        OutlinedTextField(value = emPhone, onValueChange = { emPhone = it }, label = { Text("Phone") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onSaveEmergency(emName, emPhone) }) { Text("Save SOS") }
                        Button(onClick = onCallEmergency) { Text("Call SOS Now") }
                    }
                    Text("Note: Wellness tracking only — not medical advice.", style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
fun BriefingTab(
    briefing: String,
    events: List<CalendarEventItem>,
    tasks: List<TaskItem>,
    notes: List<MemoryNote>,
    alarms: List<AlarmItem>,
    onSpeakBriefing: () -> Unit,
    onAddTask: (String) -> Unit,
    onToggleTask: (String) -> Unit,
    onDeleteTask: (String) -> Unit,
    onAddNote: (String) -> Unit,
    onDeleteNote: (String) -> Unit,
    onAddAlarm: (String, Int, Int) -> Unit,
    onToggleAlarm: (String) -> Unit,
    onDeleteAlarm: (String) -> Unit,
    onDeleteEvent: (Long) -> Unit
) {
    var taskText by remember { mutableStateOf("") }
    var noteText by remember { mutableStateOf("") }
    var alarmLabel by remember { mutableStateOf("") }
    var alarmTime by remember { mutableStateOf("07:30") }
    val fmt = remember { SimpleDateFormat("EEE, MMM d h:mm a", Locale.getDefault()) }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Daily Briefing", style = MaterialTheme.typography.titleMedium)
                    Text(briefing, style = MaterialTheme.typography.bodyMedium)
                    Button(onClick = onSpeakBriefing) { Text("Speak Briefing") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = taskText, onValueChange = { taskText = it }, label = { Text("New task or reminder") }, modifier = Modifier.weight(1f), singleLine = true)
                Button(onClick = { if (taskText.isNotBlank()) { onAddTask(taskText); taskText = "" } }) { Text("Add") }
            }
        }
        items(tasks) { task ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = task.done, onCheckedChange = { onToggleTask(task.id) })
                    Text(task.title, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium)
                    TextButton(onClick = { onDeleteTask(task.id) }) { Text("Delete") }
                }
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = noteText, onValueChange = { noteText = it }, label = { Text("Remember note...") }, modifier = Modifier.weight(1f), singleLine = true)
                Button(onClick = { if (noteText.isNotBlank()) { onAddNote(noteText); noteText = "" } }) { Text("Save") }
            }
        }
        items(notes) { note ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(note.text, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                    TextButton(onClick = { onDeleteNote(note.id) }) { Text("Del") }
                }
            }
        }
        item {
            Text("Alarms & Meeting Alarms", style = MaterialTheme.typography.titleSmall)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                OutlinedTextField(value = alarmLabel, onValueChange = { alarmLabel = it }, label = { Text("Alarm label") }, modifier = Modifier.weight(1f), singleLine = true)
                OutlinedTextField(value = alarmTime, onValueChange = { alarmTime = it }, label = { Text("HH:mm") }, modifier = Modifier.width(92.dp), singleLine = true)
                Button(onClick = {
                    val parts = alarmTime.split(":")
                    val h = parts.getOrNull(0)?.trim()?.toIntOrNull() ?: 7
                    val m = parts.getOrNull(1)?.trim()?.toIntOrNull() ?: 30
                    onAddAlarm(alarmLabel.ifBlank { "Alarm" }, h, m)
                    alarmLabel = ""
                }) { Text("Set") }
            }
        }
        items(alarms) { al ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(modifier = Modifier.padding(8.dp).fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = al.enabled, onCheckedChange = { onToggleAlarm(al.id) })
                    Column(modifier = Modifier.weight(1f)) {
                        Text("${String.format(Locale.US, "%02d:%02d", al.hour24, al.minute)} • ${al.label}", style = MaterialTheme.typography.titleSmall)
                        if (al.dateStr.isNotBlank() || al.isMeetingAlarm) {
                            Text("${if (al.isMeetingAlarm) "Meeting Alarm" else "Alarm"} ${al.dateStr}".trim(), style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    TextButton(onClick = { onDeleteAlarm(al.id) }) { Text("Del") }
                }
            }
        }
        items(events) { ev ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(
                    modifier = Modifier.padding(10.dp).fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(ev.title, style = MaterialTheme.typography.titleSmall)
                        Text("${fmt.format(Date(ev.startMillis))} ${ev.location}", style = MaterialTheme.typography.bodySmall)
                    }
                    TextButton(onClick = { onDeleteEvent(ev.id) }) { Text("Del") }
                }
            }
        }
    }
}

@Composable
fun MessagesTab(messages: List<ScoredSms>) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items(messages) { item ->
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text("[${item.priority} ${item.score}/100] ${item.sms.senderName}", style = MaterialTheme.typography.titleSmall)
                    Text(item.sms.body, style = MaterialTheme.typography.bodyMedium)
                    if (item.reasons.isNotEmpty()) Text(item.reasons.joinToString(" • "), style = MaterialTheme.typography.labelSmall)
                }
            }
        }
    }
}

@Composable
fun ContactsTab(
    contacts: List<ContactItem>,
    onCall: (ContactItem) -> Unit,
    onSaveContact: (String, String, String) -> Unit
) {
    var search by remember { mutableStateOf("") }
    var newName by remember { mutableStateOf("") }
    var newPhone by remember { mutableStateOf("") }
    var newEmail by remember { mutableStateOf("") }

    Column(modifier = Modifier.fillMaxSize()) {
        OutlinedTextField(value = search, onValueChange = { search = it }, label = { Text("Search contacts") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            OutlinedTextField(value = newName, onValueChange = { newName = it }, label = { Text("Name") }, modifier = Modifier.weight(1f), singleLine = true)
            OutlinedTextField(value = newPhone, onValueChange = { newPhone = it }, label = { Text("Phone") }, modifier = Modifier.weight(1f), singleLine = true)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 4.dp)) {
            OutlinedTextField(value = newEmail, onValueChange = { newEmail = it }, label = { Text("Email") }, modifier = Modifier.weight(1f), singleLine = true)
            Button(onClick = { if (newName.isNotBlank()) { onSaveContact(newName, newPhone, newEmail); newName = ""; newPhone = ""; newEmail = "" } }) { Text("Save") }
        }
        Spacer(Modifier.height(8.dp))
        val filtered = contacts.filter { search.isBlank() || it.name.contains(search, true) || it.phone.contains(search) }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            items(filtered) { contact ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(10.dp).fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(contact.name, style = MaterialTheme.typography.titleSmall)
                            Text("${contact.phone}  ${contact.email}", style = MaterialTheme.typography.bodySmall)
                        }
                        Button(onClick = { onCall(contact) }) { Text("Call") }
                    }
                }
            }
        }
    }
}

@Composable
fun ApiKeysTab(
    geminiKey: String,
    onGeminiKeyChange: (String) -> Unit,
    aiMode: String,
    onAiModeChange: (String) -> Unit,
    ollamaUrl: String,
    onOllamaUrlChange: (String) -> Unit,
    ollamaModel: String,
    onOllamaModelChange: (String) -> Unit,
    groqKey: String,
    onGroqKeyChange: (String) -> Unit,
    openRouterKey: String,
    onOpenRouterKeyChange: (String) -> Unit,
    onStatusUpdate: (String) -> Unit
) {
    val scope = rememberCoroutineScope()
    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AI Models & API Keys", style = MaterialTheme.typography.titleMedium)
                    Text("Keys save automatically. Auto mode falls back across Gemini, Groq, OpenRouter, and Ollama.", style = MaterialTheme.typography.bodySmall)
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("Auto", "Gemini", "Groq", "OpenRouter", "Ollama")) { m ->
                            FilterChip(selected = aiMode == m, onClick = { onAiModeChange(m) }, label = { Text(m) })
                        }
                    }
                    OutlinedTextField(value = geminiKey, onValueChange = onGeminiKeyChange, label = { Text("Gemini API Key (Primary + Vision/Search)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = groqKey, onValueChange = onGroqKeyChange, label = { Text("Groq API Key (Free Fallback)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    OutlinedTextField(value = openRouterKey, onValueChange = onOpenRouterKeyChange, label = { Text("OpenRouter API Key (Free :free Fallback)") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        OutlinedTextField(value = ollamaUrl, onValueChange = onOllamaUrlChange, label = { Text("Ollama URL (Optional)") }, modifier = Modifier.weight(1.4f), singleLine = true)
                        OutlinedTextField(value = ollamaModel, onValueChange = onOllamaModelChange, label = { Text("Model") }, modifier = Modifier.weight(1f), singleLine = true)
                    }
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        item {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val res = LocalAiEngine.callGroq(groqKey, "Say OK in 3 words.")
                                    onStatusUpdate(res.fold({ "Groq OK: $it" }, { "Groq error: ${it.message}" }))
                                }
                            }) { Text("Test Groq") }
                        }
                        item {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val res = LocalAiEngine.callOpenRouter(openRouterKey, "Say OK in 3 words.")
                                    onStatusUpdate(res.fold({ "OpenRouter OK: $it" }, { "OpenRouter error: ${it.message}" }))
                                }
                            }) { Text("Test OpenRouter") }
                        }
                        item {
                            OutlinedButton(onClick = {
                                scope.launch {
                                    val res = LocalAiEngine.callOllama(ollamaUrl, ollamaModel, "Say OK in 3 words.")
                                    onStatusUpdate(res.fold({ "Ollama OK: $it" }, { "Ollama error: ${it.message}" }))
                                }
                            }) { Text("Test Ollama") }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun ComposeTab(
    geminiKey: String,
    contacts: List<ContactItem>,
    onSendSms: (String, String) -> Unit,
    onSendEmail: (String, String, String) -> Unit
) {
    val scope = rememberCoroutineScope()
    var channel by remember { mutableStateOf("SMS") }
    var recipient by remember { mutableStateOf("") }
    var description by remember { mutableStateOf("") }
    var subject by remember { mutableStateOf("") }
    var body by remember { mutableStateOf("") }

    LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilterChip(selected = channel == "SMS", onClick = { channel = "SMS" }, label = { Text("SMS") })
            FilterChip(selected = channel == "Email", onClick = { channel = "Email" }, label = { Text("Email") })
        }
        OutlinedTextField(value = recipient, onValueChange = { recipient = it }, label = { Text("Recipient Name, Phone, or Email") }, modifier = Modifier.fillMaxWidth(), singleLine = true)
        OutlinedTextField(value = description, onValueChange = { description = it }, label = { Text("Describe what to write") }, modifier = Modifier.fillMaxWidth())
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = {
                scope.launch {
                    val draft = MessageComposer.generate(recipient, description, channel, "Friendly", geminiKey)
                    subject = draft.subject; body = draft.body
                }
            }) { Text("Generate") }
            Button(onClick = {
                val match = contacts.firstOrNull { it.name.contains(recipient, true) }
                if (channel == "SMS") onSendSms(match?.phone ?: recipient, body)
                else onSendEmail(match?.email?.ifBlank { recipient } ?: recipient, subject, body)
            }) { Text("Send") }
        }
        if (channel == "Email") OutlinedTextField(value = subject, onValueChange = { subject = it }, label = { Text("Subject") }, modifier = Modifier.fillMaxWidth())
        OutlinedTextField(value = body, onValueChange = { body = it }, label = { Text("Draft Body") }, modifier = Modifier.fillMaxWidth().height(120.dp))
            }
        }
    }
}


@Composable
fun SearchAndScreenTab(
    geminiKey: String,
    memory: AssistantMemoryStore,
    contacts: List<ContactItem>,
    messages: List<ScoredSms>,
    emails: List<ScoredEmail>,
    tasks: List<TaskItem>,
    notes: List<MemoryNote>,
    fileManager: UniversalFileManager,
    capturedApp: String,
    capturedScreen: String,
    capturedImagePath: String,
    onClearCapturedImage: () -> Unit,
    bubbleActive: Boolean,
    onToggleBubble: () -> Unit,
    onCaptureScreenNow: () -> Unit,
    onUpdateCapturedScreen: (String) -> Unit,
    onBusyChange: (Boolean) -> Unit,
    onSpeak: (String) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val uriHandler = LocalUriHandler.current
    var searchQuery by remember { mutableStateOf("") }
    var searchResult by remember { mutableStateOf<UniversalSearchResult?>(null) }
    var screenQuestion by remember { mutableStateOf("") }
    var screenAnswer by remember { mutableStateOf("") }
    var screenSources by remember { mutableStateOf<List<SearchSource>>(emptyList()) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Universal Search + AI Overview", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Search anything across the live web and your phone (contacts, SMS, emails, files, tasks).",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = searchQuery,
                            onValueChange = { searchQuery = it },
                            label = { Text("Search anything...") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        Button(onClick = {
                            if (searchQuery.isNotBlank()) {
                                onBusyChange(true)
                                scope.launch {
                                    try {
                                        searchResult = SearchAndOverviewEngine.searchEverything(
                                            query = searchQuery,
                                            apiKey = geminiKey,
                                            context = context,
                                            memory = memory,
                                            contacts = contacts,
                                            messages = messages,
                                            emails = emails,
                                            tasks = tasks,
                                            notes = notes,
                                            fileManager = fileManager
                                        )
                                    } finally {
                                        onBusyChange(false)
                                    }
                                }
                            }
                        }) { Text("AI Overview") }
                    }
                }
            }
        }

        item {
            AnimatedVisibility(
                visible = searchResult != null,
                enter = fadeIn(tween(260)) + expandVertically(),
                exit = fadeOut(tween(180))
            ) {
                searchResult?.let { res ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("✦ AI Overview", style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { onSpeak(res.overview.take(300)) }) { Text("Speak") }
                            }
                            Text(fileManager.formatReadableText(res.overview), style = MaterialTheme.typography.bodyMedium)
                            if (res.sources.isNotEmpty()) {
                                Text("Web Sources", style = MaterialTheme.typography.labelMedium)
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(res.sources) { src ->
                                        AssistChip(
                                            onClick = { runCatching { uriHandler.openUri(src.url) } },
                                            label = { Text(src.title.take(28)) }
                                        )
                                    }
                                }
                            }
                            if (res.localMatches.isNotEmpty()) {
                                Text("Phone Matches (${res.localMatches.size})", style = MaterialTheme.typography.labelMedium)
                                res.localMatches.forEach { m ->
                                    Text("• [${m.category}] ${m.title} — ${m.detail}", style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                }
            }
        }

        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Screen Reader & Cross-App AI Helper", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Turn on the Floating ✦ AI Bubble to capture any app screen and ask questions about what you see.",
                        style = MaterialTheme.typography.bodySmall
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onToggleBubble) {
                            Text(if (bubbleActive) "Bubble: ON" else "Start Floating Bubble")
                        }
                        OutlinedButton(onClick = onCaptureScreenNow) {
                            Text("Capture Screen")
                        }
                    }
                    if (capturedApp.isNotBlank()) {
                        Text("Captured App: $capturedApp", style = MaterialTheme.typography.labelSmall)
                    }
                    if (capturedImagePath.isNotBlank()) {
                        Text("Temporary whole-screen screenshot attached (auto-deleted after AI answers).", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                    }
                    OutlinedTextField(
                        value = capturedScreen,
                        onValueChange = onUpdateCapturedScreen,
                        label = { Text("Captured screen text") },
                        modifier = Modifier.fillMaxWidth().height(100.dp)
                    )
                    LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        items(listOf("Summarize this screen", "What should I reply?", "Explain any difficult terms", "List key action items")) { preset ->
                            FilterChip(
                                selected = screenQuestion == preset,
                                onClick = { screenQuestion = preset },
                                label = { Text(preset) }
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        OutlinedTextField(
                            value = screenQuestion,
                            onValueChange = { screenQuestion = it },
                            label = { Text("Ask anything about this screen...") },
                            modifier = Modifier.weight(1f),
                            singleLine = true
                        )
                        Button(onClick = {
                            val q = screenQuestion.ifBlank { "Summarize and help me with what is on this screen." }
                            if (capturedScreen.isNotBlank() || capturedImagePath.isNotBlank()) {
                                onBusyChange(true)
                                scope.launch {
                                    try {
                                        val (ans, srcs) = SearchAndOverviewEngine.askAboutScreen(
                                            appPackage = capturedApp,
                                            screenText = capturedScreen,
                                            screenImagePath = capturedImagePath,
                                            userQuestion = q,
                                            apiKey = geminiKey,
                                            context = context,
                                            memory = memory
                                        )
                                        screenAnswer = ans
                                        screenSources = srcs
                                        onClearCapturedImage()
                                    } finally {
                                        onBusyChange(false)
                                    }
                                }
                            }
                        }) { Text("Ask AI") }
                    }
                    AnimatedVisibility(
                        visible = screenAnswer.isNotBlank(),
                        enter = fadeIn(tween(240)) + expandVertically()
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Screen AI Answer", style = MaterialTheme.typography.titleSmall)
                                TextButton(onClick = { onSpeak(screenAnswer.take(300)) }) { Text("Speak") }
                            }
                            Text(fileManager.formatReadableText(screenAnswer), style = MaterialTheme.typography.bodyMedium)
                            if (screenSources.isNotEmpty()) {
                                LazyRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    items(screenSources) { src ->
                                        AssistChip(
                                            onClick = { runCatching { uriHandler.openUri(src.url) } },
                                            label = { Text(src.title.take(28)) }
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

private data class TourStep(
    val title: String,
    val subtitle: String,
    val howToUse: String,
    val tabIndex: Int
)

@Composable
fun InteractiveFeatureTourDialog(
    onDismiss: () -> Unit,
    onJumpToTab: (Int) -> Unit
) {
    val steps = remember {
        listOf(
            TourStep(
                title = "1. Universal Search + AI Overview",
                subtitle = "Live Web + Your Phone in One Place",
                howToUse = "Open the Search tab, type any question or topic, and tap 'AI Overview' to get a grounded web summary with source links plus matching contacts, SMS, emails, and files.",
                tabIndex = 0
            ),
            TourStep(
                title = "2. Screen Reader & Floating ✦ AI Bubble",
                subtitle = "Get Help Inside Any App",
                howToUse = "Tap 'UI Access' in the top bar to enable Accessibility, then tap 'Start Floating Bubble' in Search. Switch to WhatsApp, Chrome, or any app and tap the floating ✦ AI pill to read the screen and ask questions.",
                tabIndex = 0
            ),
            TourStep(
                title = "3. Autonomous Gemini Agent & Voice",
                subtitle = "Hands-Free Multi-Step Actions",
                howToUse = "Use the top command bar or tap 'Voice' to ask Gemini to schedule events, send SMS/emails, generate files, or check your briefing. Sensitive actions always ask for your confirmation first.",
                tabIndex = 1
            ),
            TourStep(
                title = "4. Universal File Manager & Generator",
                subtitle = "Open, Search, Share, Delete & Create Any File",
                howToUse = "Open the Files tab to browse Photos, Audio, Video, and Docs, or generate brand-new .pdf, .png, .wav, .csv, .json, and .html files from a short description.",
                tabIndex = 6
            ),
            TourStep(
                title = "5. Smart Mail, SMS & Contacts",
                subtitle = "Priority Scoring & One-Tap Compose",
                howToUse = "Sync Gmail (using a 16-char Google App Password) and SMS to surface high-priority messages, or use Compose to draft replies with Gemini and save your Gemini API Key.",
                tabIndex = 5
            ),
            TourStep(
                title = "6. 24/7 Monitor & Health Care",
                subtitle = "Steps, Hydration, Medications & SOS",
                howToUse = "Toggle '24/7 ON' in the top bar for background alerts, and use the Health tab to track daily steps, water intake, medication reminders, vitals, and your Emergency SOS contact.",
                tabIndex = 7
            )
        )
    }

    var currentStep by remember { mutableIntStateOf(0) }
    val step = steps[currentStep]

    val pulse = rememberInfiniteTransition(label = "tourPulse")
    val badgeScale by pulse.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(750), RepeatMode.Reverse),
        label = "badgeScale"
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(
                    modifier = Modifier.size(14.dp).scale(badgeScale).background(Color(0xFF00B4D8), CircleShape)
                )
                Text("App Guide (${currentStep + 1}/${steps.size})")
            }
        },
        text = {
            AnimatedContent(
                targetState = currentStep,
                transitionSpec = {
                    (fadeIn(tween(220)) + slideInHorizontally(tween(220)) { it / 4 }) togetherWith
                        (fadeOut(tween(160)) + slideOutHorizontally(tween(160)) { -it / 4 })
                },
                label = "tourStepAnim"
            ) { idx ->
                val s = steps[idx]
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.title, style = MaterialTheme.typography.titleMedium)
                    Text(s.subtitle, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                    Text(s.howToUse, style = MaterialTheme.typography.bodyMedium)
                    LinearProgressIndicator(
                        progress = { (idx + 1).toFloat() / steps.size },
                        modifier = Modifier.fillMaxWidth().padding(top = 4.dp)
                    )
                }
            }
        },
        confirmButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                TextButton(onClick = { onJumpToTab(step.tabIndex) }) { Text("Try Tab") }
                if (currentStep < steps.lastIndex) {
                    Button(onClick = { currentStep += 1 }) { Text("Next") }
                } else {
                    Button(onClick = onDismiss) { Text("Done") }
                }
            }
        },
        dismissButton = {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                if (currentStep > 0) {
                    TextButton(onClick = { currentStep -= 1 }) { Text("Back") }
                }
                TextButton(onClick = onDismiss) { Text("Close") }
            }
        }
    )
}
