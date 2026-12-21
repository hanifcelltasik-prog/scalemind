package com.scalemind.ai

import android.Manifest
import android.content.pm.PackageManager
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scalemind.core.ai.backend.OfflineCommandBackend
import com.scalemind.core.ai.contract.AgentBackendType
import com.scalemind.core.ai.contract.AgentConfig
import com.scalemind.core.ai.contract.AgentState
import com.scalemind.core.ai.contract.ListenMode
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.PredictionDecision
import com.scalemind.core.ai.proactive.AutoTareMode
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ProactiveCard
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.ProactiveTtsMode
import com.scalemind.core.ai.proactive.QuickActionChip
import com.scalemind.core.ai.recipe.NoteRecipeParser
import com.scalemind.core.ai.recipe.RecipeSessionStatus
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import com.scalemind.core.data.entity.AgentMemoryEntity
import com.scalemind.core.data.entity.AgentNoteEntity
import com.scalemind.core.data.entity.ContainerProfileEntity
import com.scalemind.core.data.entity.ItemPriceEntity
import com.scalemind.core.data.entity.MeasurementLogEntity
import org.json.JSONObject
import com.scalemind.core.scalelink.permissions.BluetoothPermissionHelper
import com.scalemind.core.scalelink.protocol.LedPulseMode
import com.scalemind.core.scalelink.protocol.LedTarget
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.protocol.TelemetryFrame
import com.scalemind.core.scalelink.transport.ScaleConnectionState
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.ScaleMindSkeuoTheme
import com.scalemind.feature.assistant.AssistantScreen
import com.scalemind.feature.assistant.FloatingAgentMiniDock
import com.scalemind.feature.cockpit.CockpitScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

private enum class MainTab { ASSISTANT, COCKPIT }

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val app = application as ScaleMindApplication
        setContent {
            val settings by app.settingsStore.settings.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)

            LaunchedEffect(settings.keepScreenOn) {
                if (settings.keepScreenOn) {
                    window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                } else {
                    window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }

            ScaleMindSkeuoTheme(mode = settings.themeMode) {
                ScaleMindShell(app)
            }
        }
    }
}

@Composable
private fun ScaleMindShell(app: ScaleMindApplication) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by app.settingsStore.settings.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val connState by app.transport.connectionState.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val lastAck by app.transport.lastAck.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    var latestFrame by remember { mutableStateOf<TelemetryFrame?>(null) }
    val devices by app.transport.discoveredDevices.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val isScanning by app.transport.isScanning.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)

    val agentState by app.agentController.state.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val agentEmotion by app.agentController.emotion.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val agentBackend by app.agentController.backendType.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val transcript by app.agentController.transcript.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val pendingConfirm by app.agentController.pendingConfirmation.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val isMicCapturing by app.agentController.isMicCapturing.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val agentError by app.agentController.lastError.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val inputLevel by app.agentController.audioPipeline.inputLevel.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val outputLevel by app.agentController.audioPipeline.outputLevel.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val recentLogs by app.database.measurementLogDao().observeRecent(30)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val rawMemories by app.database.agentMemoryDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val rawNotes by app.database.agentNoteDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val rawPatterns by app.database.scalePatternDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val rawItemPrices by app.database.itemPriceDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val rawContainers by app.database.containerProfileDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val proactiveCard by app.agentController.proactiveCard.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val activeContainer by app.agentController.activeContainer.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val recipeState by app.recipeRunner.state.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val trainerStats by app.trainerStats.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val availableIntents = remember(trainerStats.totalClasses) {
        listOf("scale_tare", "scale_get_status", "maker_get_thermal_risk", "price_calculate_live", "recipe_control", "note_list", "container_list")
    }
    val memories = remember(rawMemories) { rawMemories.map { it.toDomain() } }
    val notes = remember(rawNotes) { rawNotes.map { it.toDomain() } }
    val patterns = remember(rawPatterns) { rawPatterns.map { it.toDomain() } }
    val itemPrices = remember(rawItemPrices) { rawItemPrices.map { it.toDomain() } }
    val containers = remember(rawContainers) { rawContainers.map { it.toDomain() } }

    LaunchedEffect(itemPrices, containers, settings.autoTareMode, settings.proactiveTtsMode, settings.quietModeEnabled) {
        app.proactiveEngine.itemPrices = itemPrices
        app.proactiveEngine.containers = containers
        app.proactiveEngine.autoTareMode = AutoTareMode.fromName(settings.autoTareMode)
        app.agentController.proactiveTtsMode = ProactiveTtsMode.fromName(settings.proactiveTtsMode)
        app.agentController.quietModeEnabled = settings.quietModeEnabled
    }

    var activeTab by rememberSaveable { mutableStateOf(MainTab.ASSISTANT) }
    var showBt by rememberSaveable { mutableStateOf(false) }
    var showCal by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    var unit by rememberSaveable(settings.defaultUnit) { mutableStateOf(settings.defaultUnit) }
    var isHeld by rememberSaveable { mutableStateOf(false) }
    var heldWeight by rememberSaveable { mutableFloatStateOf(0f) }
    var timerRunning by rememberSaveable { mutableStateOf(false) }
    var timerElapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    var flowRateGs by remember { mutableFloatStateOf(0f) }
    val flowEstimator = remember { FlowRateEstimator(0.05f) }

    val isConnected = connState is ScaleConnectionState.Connected
    val liveWeight = if (isConnected) (latestFrame?.weightGrams ?: 0f) else 0f
    val liveTemp = if (isConnected) latestFrame?.temperatureCelsius else null
    val isStable = isConnected && latestFrame?.isStable == true
    val displayWeight = if (isHeld) heldWeight else liveWeight
    val isThermalAlert = liveTemp != null && liveTemp >= settings.thermalAlertThresholdC

    // Always-fresh thread-safe snapshot for AI/MCP tools (avoids stale closures inside LaunchedEffect).
    val liveSnapshotRef = remember {
        AtomicReference(
            LiveScaleSnapshot(
                connected = false,
                weightGrams = 0f,
                tempCelsius = null,
                isStable = false,
                flowRateGs = 0f,
                unit = unit,
                isHeld = isHeld,
                timerRunning = timerRunning,
                thermalThresholdC = settings.thermalAlertThresholdC,
            ),
        )
    }
    val currentLiveWeight by rememberUpdatedState(liveWeight)
    val currentIsHeld by rememberUpdatedState(isHeld)
    val currentHeldWeight by rememberUpdatedState(heldWeight)
    val currentUnit by rememberUpdatedState(unit)
    val currentTimerRunning by rememberUpdatedState(timerRunning)
    val currentThermalThreshold by rememberUpdatedState(settings.thermalAlertThresholdC)
    val currentProactiveEnabled by rememberUpdatedState(settings.proactiveAutoRespondEnabled)

    LaunchedEffect(isConnected, displayWeight, liveTemp, isStable, flowRateGs, unit, isHeld, timerRunning, settings.thermalAlertThresholdC) {
        liveSnapshotRef.set(
            LiveScaleSnapshot(
                connected = isConnected,
                weightGrams = displayWeight,
                tempCelsius = liveTemp,
                isStable = isStable,
                flowRateGs = flowRateGs,
                unit = unit,
                isHeld = isHeld,
                timerRunning = timerRunning,
                thermalThresholdC = settings.thermalAlertThresholdC,
            ),
        )
    }

    val micDeniedMsg = stringResource(R.string.mic_perm_denied)
    val audioPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) app.agentController.startVoiceCapture(ListenMode.AUTO)
        else Toast.makeText(context, micDeniedMsg, Toast.LENGTH_LONG).show()
    }
    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        app.transport.refreshBondedDevices()
    }

    val connectConfiguredAgent: () -> Unit = {
        val type = AgentBackendType.fromName(settings.aiBackendName)
        app.agentController.ttsReadoutEnabled = settings.aiTtsReadoutEnabled
        app.agentController.bargeInEnabled = settings.aiBargeInEnabled
        app.agentController.syncLanguage()
        app.agentController.connect(
            AgentConfig(
                backendType = type,
                languageTag = DynamicLocaleManager.activeLanguageTag(),
                xiaozhiServerUrl = settings.xiaozhiServerUrl,
                xiaozhiBearerToken = app.credentialStore.getXiaozhiBearerToken(),
                geminiApiKey = app.credentialStore.getGeminiApiKey(),
                geminiModel = settings.geminiModel,
                geminiVoiceName = settings.geminiVoiceName,
            ),
        )
    }

    // Bind MCP / AI tools to ALWAYS-FRESH state on every Activity launch (prevents stale closures
    // after rotation/locale change or first composition), without killing an active agent session.
    LaunchedEffect(Unit) {
        // Attach Phase 2 on-device trained intent classifier & active learning disambiguation
        app.agentController.offlineFallbackMatcher = { text, _ ->
            val pred = app.offlineTrainer.predict(text)
            if (pred != null && pred.decision == PredictionDecision.EXECUTE) {
                OfflineCommandBackend.ParsedIntent(toolName = pred.topIntent)
            } else {
                null
            }
        }
        app.agentController.offlineDisambiguateHandler = { text, lang ->
            val pred = app.offlineTrainer.predict(text)
            if (pred != null && pred.decision == PredictionDecision.DISAMBIGUATE && pred.topCandidates.isNotEmpty()) {
                val isId = lang == "id" || lang == "in"
                val chips = pred.topCandidates.mapIndexed { idx, cand ->
                    QuickActionChip(
                        id = "teach_$idx",
                        label = OfflineIntentTrainer.friendlyIntentLabel(cand.intentName, isId),
                        actionType = "TEACH_INTENT",
                        payloadJson = JSONObject()
                            .put("text", text)
                            .put("intent", cand.intentName)
                            .toString(),
                        isPrimary = idx == 0,
                    )
                } + QuickActionChip("dismiss", if (isId) "Batal" else "Cancel", "DISMISS")
                app.agentController.presentProactiveCard(
                    ProactiveCard(
                        id = System.currentTimeMillis(),
                        kind = "LEARN_INTENT",
                        title = if (isId) "Bantu AI Offline Belajar" else "Teach Offline AI",
                        body = if (isId) "Maksud '$text' ini apa?" else "What did you mean by '$text'?",
                        chips = chips,
                    ),
                )
                true
            } else {
                false
            }
        }

        val registry = app.agentController.toolRegistry
        registry.registerAll(
            SmartScaleToolAdapters.createAll(
                snapshotProvider = {
                    val liveConn = app.transport.connectionState.value is ScaleConnectionState.Connected
                    liveSnapshotRef.get().copy(connected = liveConn)
                },
                transport = app.transport,
                database = app.database,
                onSetUnit = { newUnit ->
                    unit = newUnit
                    scope.launch(Dispatchers.IO) {
                        app.recordPatternObservation(
                            domain = "GENERAL",
                            label = "Preferred unit ${newUnit.symbol}",
                            unitSymbol = newUnit.symbol,
                        )
                    }
                },
                onToggleHold = {
                    val nextHeld = !currentIsHeld
                    if (nextHeld) heldWeight = currentLiveWeight
                    isHeld = nextHeld
                    nextHeld
                },
                onTimerAction = { action ->
                    when (action.lowercase(Locale.US)) {
                        "start" -> timerRunning = true
                        "pause", "stop" -> timerRunning = false
                        "reset" -> {
                            timerRunning = false
                            timerElapsedMs = 0L
                        }
                    }
                },
                onMemoryChanged = { summary ->
                    app.agentController.notifyMemoryContextUpdated(summary)
                },
                onObservation = { domain, label, w, t, u ->
                    scope.launch(Dispatchers.IO) {
                        app.recordPatternObservation(domain, label, w, t, u)
                    }
                },
                onContainerApplied = { info, grossG ->
                    app.proactiveEngine.onContainerApplied(info, grossG)
                    app.agentController.setActiveContainer(info)
                },
                onActiveItemHint = { hint ->
                    app.proactiveEngine.activeItemHint = hint
                },
                recipeRunner = app.recipeRunner,
                onRecipeChanged = {
                    scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                },
                onTeachOfflineAi = { text, intentName ->
                    app.teachOfflineIntent(text, intentName)
                },
            ),
        )
        // Hydrate last 50 persisted messages so chat & context continue cleanly across restarts.
        val hydrated = app.loadHydratedTranscript(50)
        app.agentController.hydrateTranscript(hydrated)
        if (app.agentController.state.value == AgentState.DISCONNECTED) {
            connectConfiguredAgent()
        }
    }

    // Flow rate estimator, live tool snapshot & proactive thermal alert hook (20 Hz math, throttled UI state updates)
    LaunchedEffect(isConnected, app.transport.telemetry) {
        if (isConnected) {
            var lastUiPushMs = 0L
            app.transport.telemetry.collect { frame ->
                val computedFlow = flowEstimator.pushAndCompute(frame.weightGrams, frame.timestampMs)
                // Keep tool snapshot at FULL 20 Hz freshness regardless of UI throttling.
                val effectiveWeight = if (currentIsHeld) currentHeldWeight else frame.weightGrams
                liveSnapshotRef.set(
                    LiveScaleSnapshot(
                        connected = true,
                        weightGrams = effectiveWeight,
                        tempCelsius = frame.temperatureCelsius,
                        isStable = frame.isStable,
                        flowRateGs = computedFlow,
                        unit = currentUnit,
                        isHeld = currentIsHeld,
                        timerRunning = currentTimerRunning,
                        thermalThresholdC = currentThermalThreshold,
                    ),
                )
                val now = System.currentTimeMillis()
                if (app.recipeRunner.isRecipeActive()) {
                    app.recipeRunner.evaluateLive(effectiveWeight, frame.temperatureCelsius, computedFlow, now)
                }
                if (currentProactiveEnabled) {
                    val events = app.proactiveEngine.onFrame(
                        weightGrams = effectiveWeight,
                        tempCelsius = frame.temperatureCelsius,
                        isStable = frame.isStable,
                        flowRateGs = computedFlow,
                        thermalThresholdC = currentThermalThreshold,
                        nowMs = now,
                    )
                    events.forEach { ev ->
                        if (ev is ProactiveEvent.ContainerDetected && ev.shouldAutoTare) {
                            val matchedContainer = ev.matched
                            if (matchedContainer != null) {
                                scope.launch { app.transport.sendCommand(ScaleCommand.Tare) }
                                app.proactiveEngine.onContainerApplied(matchedContainer, ev.grossGrams)
                                app.agentController.setActiveContainer(matchedContainer)
                                scope.launch(Dispatchers.IO) {
                                    app.database.containerProfileDao().incrementUse(matchedContainer.id, now)
                                }
                            }
                        } else if (ev is ProactiveEvent.ObjectRemoved && ev.containerRemoved) {
                            app.agentController.setActiveContainer(null)
                        }
                        ProactiveCardBuilder.build(ev, DynamicLocaleManager.isIndonesian())?.let { card ->
                            app.agentController.presentProactiveCard(card)
                        }
                    }
                } else {
                    frame.temperatureCelsius?.let { t ->
                        app.agentController.notifyThermalAlertIfNeeded(t, currentThermalThreshold)
                    }
                }
                val changedMeaningfully = latestFrame == null ||
                    latestFrame?.isStable != frame.isStable ||
                    kotlin.math.abs((latestFrame?.weightGrams ?: 0f) - frame.weightGrams) >= 0.05f ||
                    latestFrame?.temperatureCelsius != frame.temperatureCelsius
                if (changedMeaningfully && now - lastUiPushMs >= 100L) {
                    lastUiPushMs = now
                    latestFrame = frame
                    flowRateGs = computedFlow
                } else if (now - lastUiPushMs >= 250L) {
                    lastUiPushMs = now
                    latestFrame = frame
                    flowRateGs = computedFlow
                }
            }
        } else {
            flowEstimator.reset()
            app.proactiveEngine.reset()
            app.agentController.setActiveContainer(null)
            flowRateGs = 0f
            latestFrame = null
            liveSnapshotRef.updateAndGet {
                it.copy(connected = false, weightGrams = 0f, tempCelsius = null, isStable = false, flowRateGs = 0f)
            }
        }
    }

    // Sync AI state & thermal alerts to ESP32 v1.1 physical LEDs (GPIO 2 BT / GPIO 15 TEMP)
    var lastBtLedMode by remember(isConnected) { mutableStateOf<LedPulseMode?>(null) }
    var lastTempLedMode by remember(isConnected) { mutableStateOf<LedPulseMode?>(null) }
    LaunchedEffect(isConnected, agentState, isThermalAlert, settings.ledPulseSyncEnabled) {
        if (!isConnected) {
            lastBtLedMode = null
            lastTempLedMode = null
            return@LaunchedEffect
        }
        val targetBtMode = if (!settings.ledPulseSyncEnabled) {
            LedPulseMode.IDLE
        } else {
            when (agentState) {
                AgentState.LISTENING -> LedPulseMode.LISTEN
                AgentState.THINKING -> LedPulseMode.THINK
                AgentState.ALERT -> LedPulseMode.ALERT
                else -> LedPulseMode.IDLE
            }
        }
        val targetTempMode = if (settings.ledPulseSyncEnabled && isThermalAlert) {
            LedPulseMode.ALERT
        } else {
            LedPulseMode.IDLE
        }
        if (targetBtMode != lastBtLedMode) {
            lastBtLedMode = targetBtMode
            app.transport.sendCommand(ScaleCommand.LedPulse(LedTarget.BT, targetBtMode))
        }
        if (targetTempMode != lastTempLedMode) {
            lastTempLedMode = targetTempMode
            app.transport.sendCommand(ScaleCommand.LedPulse(LedTarget.TEMP, targetTempMode))
        }
    }

    LaunchedEffect(timerRunning) {
        while (timerRunning && isActive) {
            delay(100L)
            timerElapsedMs += 100L
        }
    }

    // Keep WAIT_TIMER recipe steps updating smoothly once per second even when scale weight is static
    LaunchedEffect(recipeState.status) {
        while (recipeState.status == RecipeSessionStatus.RUNNING && isActive) {
            delay(1_000L)
            val snap = liveSnapshotRef.get()
            app.recipeRunner.evaluateLive(snap.weightGrams, snap.tempCelsius, snap.flowRateGs)
        }
    }

    BackHandler(enabled = showBt || showCal || showSettings) {
        showBt = false
        showCal = false
        showSettings = false
    }

    val toggleMic: () -> Unit = {
        if (isMicCapturing) {
            app.agentController.stopVoiceCapture()
        } else {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) {
                app.agentController.startVoiceCapture(ListenMode.AUTO)
            } else {
                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val locale = Locale.getDefault()
    val formattedWeight = ScaleFormatting.formatWeight(displayWeight, unit, locale)
    val formattedTemp = liveTemp?.let { ScaleFormatting.formatTemperature(it, locale) }
    val timerSec = timerElapsedMs / 1000L
    val timerFormatted = String.format(Locale.US, "%02d:%02d.%d", timerSec / 60, timerSec % 60, (timerElapsedMs % 1000L) / 100L)

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .safeDrawingPadding(),
    ) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Top Instrument Bar
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.tab_assistant),
                    onClick = { activeTab = MainTab.ASSISTANT },
                    selected = activeTab == MainTab.ASSISTANT,
                    accentColor = colors.accentCyan,
                    height = 36.dp,
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.tab_cockpit),
                    onClick = { activeTab = MainTab.COCKPIT },
                    selected = activeTab == MainTab.COCKPIT,
                    accentColor = colors.ledEmeraldActive,
                    height = 36.dp,
                )
                Spacer(Modifier.weight(1f))
                SkeuoTactileButton(
                    label = stringResource(R.string.bt_label),
                    onClick = {
                        app.transport.refreshBondedDevices()
                        showBt = true
                    },
                    selected = isConnected,
                    accentColor = if (isConnected) colors.ledEmeraldActive else colors.ledAmberThermal,
                    height = 36.dp,
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.cal_label),
                    onClick = { showCal = true },
                    height = 36.dp,
                )
                SkeuoTactileButton(
                    label = stringResource(R.string.set_label),
                    onClick = { showSettings = true },
                    height = 36.dp,
                )
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    MainTab.ASSISTANT -> AssistantScreen(
                        state = agentState,
                        emotion = agentEmotion,
                        backendType = agentBackend,
                        audioLevel = maxOf(inputLevel, outputLevel),
                        isMicCapturing = isMicCapturing,
                        transcript = transcript,
                        pendingConfirmation = pendingConfirm,
                        lastError = agentError,
                        formattedWeight = formattedWeight,
                        unitSymbol = unit.symbol,
                        formattedTemp = formattedTemp,
                        isScaleConnected = isConnected,
                        memories = memories,
                        notes = notes,
                        patterns = patterns,
                        itemPrices = itemPrices,
                        containers = containers,
                        proactiveCard = proactiveCard,
                        activeContainer = activeContainer,
                        onClearActiveContainer = {
                            app.proactiveEngine.clearActiveContainer()
                            app.agentController.setActiveContainer(null)
                        },
                        onProactiveAction = { chip ->
                            val isId = DynamicLocaleManager.isIndonesian()
                            val payload = runCatching { JSONObject(chip.payloadJson) }.getOrDefault(JSONObject())
                            when (chip.actionType) {
                                "DISMISS" -> app.agentController.dismissProactiveCard()
                                "TARE_ZERO" -> {
                                    scope.launch { app.transport.sendCommand(ScaleCommand.Tare) }
                                    app.proactiveEngine.clearActiveContainer()
                                    app.agentController.setActiveContainer(null)
                                    app.agentController.dismissProactiveCard()
                                }
                                "UNDO_TARE" -> {
                                    app.proactiveEngine.clearActiveContainer()
                                    app.agentController.setActiveContainer(null)
                                    app.agentController.dismissProactiveCard()
                                    app.agentController.recordSystemEvent(
                                        if (isId) "Kunci wadah dilepas. Tekan Tare bila perlu." else "Vessel lock cleared. Press Tare if needed.",
                                    )
                                }
                                "TARE_CONTAINER" -> {
                                    val cId = payload.optLong("id", -1L)
                                    val grossG = payload.optDouble("gross_g", liveSnapshotRef.get().weightGrams.toDouble()).toFloat()
                                    val matched = containers.firstOrNull { it.id == cId }
                                    scope.launch { app.transport.sendCommand(ScaleCommand.Tare) }
                                    if (matched != null) {
                                        app.proactiveEngine.onContainerApplied(matched, grossG)
                                        app.agentController.setActiveContainer(matched)
                                        scope.launch(Dispatchers.IO) {
                                            app.database.containerProfileDao().incrementUse(matched.id, System.currentTimeMillis())
                                        }
                                        app.agentController.recordSystemEvent(
                                            if (isId) "Wadah '${matched.name}' di-tare (neto 0.00 g)." else "Container '${matched.name}' tared (net 0.00 g).",
                                        )
                                    }
                                    app.agentController.dismissProactiveCard()
                                }
                                "CONFIRM_PRICE" -> {
                                    val itemId = payload.optLong("item_id", -1L)
                                    val name = payload.optString("display_name", "Item")
                                    val total = payload.optLong("total", 0L)
                                    val currency = payload.optString("currency", "IDR")
                                    val weightG = payload.optDouble("weight_g", liveSnapshotRef.get().weightGrams.toDouble()).toFloat()
                                    val tempC = if (payload.has("temp_c") && !payload.isNull("temp_c")) payload.optDouble("temp_c").toFloat() else null
                                    val fmt = ContainerAndPriceMatcher.formatCurrency(total, currency)
                                    app.proactiveEngine.activeItemHint = name
                                    scope.launch(Dispatchers.IO) {
                                        val now = System.currentTimeMillis()
                                        if (itemId > 0L) app.database.itemPriceDao().incrementUse(itemId, now)
                                        app.database.measurementLogDao().insert(
                                            MeasurementLogEntity(
                                                category = "PRICE",
                                                label = "$name ($fmt)",
                                                weightGrams = weightG,
                                                tempCelsius = tempC,
                                                note = "Verified total: $fmt",
                                                loggedAtMs = now,
                                            ),
                                        )
                                        app.recordPatternObservation("PRICE", name, weightG, tempC, currentUnit.symbol)
                                    }
                                    app.agentController.recordSystemEvent(
                                        if (isId) "Tercatat: $name · %.1f g · $fmt".format(Locale.US, weightG) else "Logged: $name · %.1f g · $fmt".format(Locale.US, weightG),
                                    )
                                    app.agentController.dismissProactiveCard()
                                }
                                "SAVE_CONTAINER" -> {
                                    val w = payload.optDouble("weight_g", liveSnapshotRef.get().weightGrams.toDouble()).toFloat()
                                    val name = payload.optString(
                                        "name",
                                        if (isId) "Wadah %.0fg".format(Locale.US, w) else "Vessel %.0fg".format(Locale.US, w),
                                    )
                                    if (w >= 5.0f) {
                                        val key = PatternLearnerEngine.normalizeKey(name)
                                        val tol = ContainerAndPriceMatcher.computeToleranceGrams(w)
                                        val now = System.currentTimeMillis()
                                        scope.launch(Dispatchers.IO) {
                                            val existing = app.database.containerProfileDao().getByKey(key)
                                            val entity = ContainerProfileEntity(
                                                id = existing?.id ?: 0,
                                                containerKey = key,
                                                name = name,
                                                tareWeightGrams = w,
                                                toleranceGrams = tol,
                                                autoTareEnabled = existing?.autoTareEnabled ?: false,
                                                useCount = (existing?.useCount ?: 0) + 1,
                                                lastUsedMs = now,
                                                source = "USER",
                                            )
                                            val newId = app.database.containerProfileDao().upsert(entity)
                                            val info = entity.copy(id = newId).toDomain()
                                            app.proactiveEngine.onContainerApplied(info, w)
                                            app.agentController.setActiveContainer(info)
                                        }
                                        app.agentController.recordSystemEvent(
                                            if (isId) "Wadah '$name' disimpan (%.1f g).".format(Locale.US, w) else "Container '$name' saved (%.1f g).".format(Locale.US, w),
                                        )
                                    }
                                    app.agentController.dismissProactiveCard()
                                }
                                "SAVE_NOTE" -> {
                                    val w = payload.optDouble("weight_g", liveSnapshotRef.get().weightGrams.toDouble()).toFloat()
                                    val tempC = if (payload.has("temp_c") && !payload.isNull("temp_c")) payload.optDouble("temp_c").toFloat() else null
                                    val now = System.currentTimeMillis()
                                    scope.launch(Dispatchers.IO) {
                                        app.database.agentNoteDao().insert(
                                            AgentNoteEntity(
                                                title = if (isId) "Timbang %.1f g".format(Locale.US, w) else "Weighed %.1f g".format(Locale.US, w),
                                                body = if (isId) "Dicatat dari respons proaktif timbangan." else "Saved from proactive scale prompt.",
                                                category = "GENERAL",
                                                weightGrams = w,
                                                tempCelsius = tempC,
                                                pinned = false,
                                                createdAtMs = now,
                                                updatedAtMs = now,
                                            ),
                                        )
                                    }
                                    app.agentController.recordSystemEvent(
                                        if (isId) "Catatan tersimpan (%.1f g).".format(Locale.US, w) else "Note saved (%.1f g).".format(Locale.US, w),
                                    )
                                    app.agentController.dismissProactiveCard()
                                }
                                "RECIPE_NEXT" -> {
                                    app.recipeRunner.nextStep()
                                    scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                                    app.agentController.dismissProactiveCard()
                                }
                                "RECIPE_PAUSE" -> {
                                    app.recipeRunner.pauseOrResume()
                                    scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                                    app.agentController.dismissProactiveCard()
                                }
                                "TEACH_INTENT" -> {
                                    val phrase = payload.optString("text", "")
                                    val intentName = payload.optString("intent", "")
                                    app.agentController.dismissProactiveCard()
                                    if (phrase.isNotBlank() && intentName.isNotBlank()) {
                                        scope.launch {
                                            app.teachOfflineIntent(phrase, intentName)
                                            app.agentController.recordSystemEvent(
                                                if (isId) "AI offline belajar: '$phrase' → ${OfflineIntentTrainer.friendlyIntentLabel(intentName, true)}"
                                                else "Offline AI learned: '$phrase' → ${OfflineIntentTrainer.friendlyIntentLabel(intentName, false)}",
                                            )
                                            app.agentController.sendText(phrase)
                                        }
                                    }
                                }
                            }
                        },
                        onSaveItemPrice = { name, amount, baseLabel ->
                            val baseG = when (baseLabel) {
                                "ons", "100g" -> ContainerAndPriceMatcher.GRAMS_PER_ONS_ID
                                "g" -> 1f
                                else -> ContainerAndPriceMatcher.GRAMS_PER_KG
                            }
                            val key = PatternLearnerEngine.normalizeKey(name)
                            val now = System.currentTimeMillis()
                            scope.launch(Dispatchers.IO) {
                                val existing = app.database.itemPriceDao().getByKey(key)
                                app.database.itemPriceDao().upsert(
                                    ItemPriceEntity(
                                        id = existing?.id ?: 0,
                                        itemKey = key,
                                        displayName = name,
                                        aliasesCsv = existing?.aliasesCsv.orEmpty(),
                                        pricePerBaseUnit = amount,
                                        baseUnitGrams = baseG,
                                        baseUnitLabel = baseLabel,
                                        currency = "IDR",
                                        typicalUnitWeightG = existing?.typicalUnitWeightG,
                                        useCount = (existing?.useCount ?: 0) + 1,
                                        updatedAtMs = now,
                                    ),
                                )
                            }
                        },
                        onDeleteItemPrice = { id ->
                            scope.launch(Dispatchers.IO) { app.database.itemPriceDao().deleteById(id) }
                        },
                        onSaveContainer = { name ->
                            val snap = liveSnapshotRef.get()
                            if (snap.connected && snap.weightGrams >= 5.0f) {
                                val key = PatternLearnerEngine.normalizeKey(name)
                                val tol = ContainerAndPriceMatcher.computeToleranceGrams(snap.weightGrams)
                                val now = System.currentTimeMillis()
                                scope.launch(Dispatchers.IO) {
                                    val existing = app.database.containerProfileDao().getByKey(key)
                                    app.database.containerProfileDao().upsert(
                                        ContainerProfileEntity(
                                            id = existing?.id ?: 0,
                                            containerKey = key,
                                            name = name,
                                            tareWeightGrams = snap.weightGrams,
                                            toleranceGrams = tol,
                                            autoTareEnabled = existing?.autoTareEnabled ?: false,
                                            useCount = (existing?.useCount ?: 0) + 1,
                                            lastUsedMs = now,
                                            source = "USER",
                                        ),
                                    )
                                }
                            } else {
                                Toast.makeText(
                                    context,
                                    if (DynamicLocaleManager.isIndonesian()) "Taruh wadah (>= 5g) di timbangan dulu." else "Place a container (>= 5g) on the scale first.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onToggleContainerAutoTare = { id, enabled ->
                            scope.launch(Dispatchers.IO) { app.database.containerProfileDao().updateAutoTare(id, enabled) }
                        },
                        onDeleteContainer = { id ->
                            scope.launch(Dispatchers.IO) { app.database.containerProfileDao().deleteById(id) }
                        },
                        recipeState = recipeState,
                        onStartRecipeFromNote = { note ->
                            val steps = NoteRecipeParser.parseFromNote(note.title, note.body)
                            val snap = liveSnapshotRef.get()
                            app.recipeRunner.start(
                                title = note.title,
                                steps = steps,
                                noteId = note.id,
                                currentWeightG = snap.weightGrams,
                                isId = DynamicLocaleManager.isIndonesian(),
                            )
                            scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                        },
                        onRecipeControl = { action, sf ->
                            when (action) {
                                "prev" -> app.recipeRunner.previousStep()
                                "toggle" -> app.recipeRunner.pauseOrResume()
                                "next" -> app.recipeRunner.nextStep()
                                "scale" -> if (sf != null) app.recipeRunner.setScaleFactor(sf)
                                "complete" -> {
                                    val cur = app.recipeRunner.state.value
                                    val noteId = cur.noteId
                                    val sid = cur.sessionId
                                    val appendix = app.recipeRunner.buildNoteUpdateAppendix(DynamicLocaleManager.isIndonesian())
                                    val finalW = cur.currentWeightG
                                    val finalT = cur.currentTempC
                                    app.recipeRunner.stop()
                                    scope.launch(Dispatchers.IO) {
                                        if (noteId != null) {
                                            val existing = app.database.agentNoteDao().getById(noteId)
                                            if (existing != null) {
                                                app.database.agentNoteDao().updateFull(
                                                    id = existing.id,
                                                    title = existing.title,
                                                    body = (existing.body + appendix).take(1000),
                                                    category = existing.category,
                                                    weightGrams = finalW,
                                                    tempCelsius = finalT,
                                                    updatedAtMs = System.currentTimeMillis(),
                                                )
                                            }
                                        }
                                        if (sid > 0L) app.database.recipeSessionDao().deleteById(sid)
                                    }
                                    if (noteId != null) {
                                        app.agentController.recordSystemEvent(
                                            if (DynamicLocaleManager.isIndonesian()) "Resep selesai & catatan diperbarui." else "Recipe complete & note updated.",
                                        )
                                    }
                                }
                                "cancel" -> {
                                    val sid = app.recipeRunner.state.value.sessionId
                                    app.recipeRunner.stop()
                                    if (sid > 0L) {
                                        scope.launch(Dispatchers.IO) { app.database.recipeSessionDao().deleteById(sid) }
                                    }
                                }
                            }
                            scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                        },
                        trainerStats = trainerStats,
                        availableIntents = availableIntents,
                        onTeachOfflineAi = { phrase, intentName ->
                            scope.launch {
                                val ok = app.teachOfflineIntent(phrase, intentName)
                                val msg = if (ok) {
                                    if (DynamicLocaleManager.isIndonesian()) "Frasa disimpan & model offline dilatih ulang." else "Phrase saved & offline model retrained."
                                } else {
                                    if (DynamicLocaleManager.isIndonesian()) "Ditolak oleh kebijakan keamanan atau input kosong." else "Rejected by safety policy or empty input."
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onExportOfflineAi = {
                            val json = app.offlineTrainer.exportUserExamplesJson()
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("scalemind_offline_training.json", json))
                            Toast.makeText(
                                context,
                                if (DynamicLocaleManager.isIndonesian()) "Dataset JSON disalin ke clipboard." else "Training JSON copied to clipboard.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onImportOfflineAi = {
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val json = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty()
                            scope.launch {
                                val count = app.importOfflineTrainingJson(json)
                                Toast.makeText(
                                    context,
                                    if (DynamicLocaleManager.isIndonesian()) "$count sampel diimpor & dilatih." else "$count examples imported & trained.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onResetOfflineAi = {
                            scope.launch {
                                app.resetOfflineTrainerToSeed()
                                Toast.makeText(
                                    context,
                                    if (DynamicLocaleManager.isIndonesian()) "Model offline dikembalikan ke seed." else "Offline model reset to seed.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onToggleMic = toggleMic,
                        onAbort = { app.agentController.abort() },
                        onSendText = { txt -> app.agentController.sendText(txt) },
                        onResolveConfirmation = { app.agentController.resolveConfirmation(it) },
                        onReconnectBackend = connectConfiguredAgent,
                        onDismissError = { app.agentController.clearError() },
                        onAddMemory = { rawKey, content, category ->
                            scope.launch(Dispatchers.IO) {
                                val normKey = PatternLearnerEngine.normalizeKey(rawKey)
                                val existing = app.database.agentMemoryDao().getByKey(normKey)
                                app.database.agentMemoryDao().upsert(
                                    AgentMemoryEntity(
                                        id = existing?.id ?: 0,
                                        key = normKey,
                                        category = category,
                                        content = content,
                                        confidence = 1.0f,
                                        source = "USER",
                                        hitCount = (existing?.hitCount ?: 0) + 1,
                                        pinned = existing?.pinned ?: true,
                                        updatedAtMs = System.currentTimeMillis(),
                                    ),
                                )
                                app.agentController.notifyMemoryContextUpdated("$normKey: $content")
                            }
                        },
                        onTogglePinMemory = { id, pinned ->
                            scope.launch(Dispatchers.IO) {
                                app.database.agentMemoryDao().updatePin(id, pinned, System.currentTimeMillis())
                            }
                        },
                        onDeleteMemory = { id ->
                            scope.launch(Dispatchers.IO) {
                                app.database.agentMemoryDao().deleteById(id)
                            }
                        },
                        onRefreshContext = {
                            scope.launch {
                                val ctx = app.buildLiveAgentContext()
                                if (ctx.isNotBlank()) app.agentController.notifyMemoryContextUpdated(ctx)
                                connectConfiguredAgent()
                            }
                        },
                        onSaveNote = { editId, title, body, category, attachLive ->
                            scope.launch(Dispatchers.IO) {
                                val now = System.currentTimeMillis()
                                if (editId != null) {
                                    app.database.agentNoteDao().update(editId, title, body, category, now)
                                } else {
                                    val snap = liveSnapshotRef.get()
                                    val w = if (attachLive && snap.connected) snap.weightGrams else null
                                    val t = if (attachLive && snap.connected) snap.tempCelsius else null
                                    app.database.agentNoteDao().insert(
                                        AgentNoteEntity(
                                            title = title,
                                            body = body,
                                            category = category,
                                            weightGrams = w,
                                            tempCelsius = t,
                                            pinned = false,
                                            createdAtMs = now,
                                            updatedAtMs = now,
                                        ),
                                    )
                                    if (w != null) {
                                        app.recordPatternObservation(category, title, w, t, snap.unit.symbol)
                                    }
                                }
                            }
                        },
                        onTogglePinNote = { id, pinned ->
                            scope.launch(Dispatchers.IO) {
                                app.database.agentNoteDao().updatePin(id, pinned, System.currentTimeMillis())
                            }
                        },
                        onDeleteNote = { id ->
                            scope.launch(Dispatchers.IO) {
                                app.database.agentNoteDao().deleteById(id)
                            }
                        },
                    )
                    MainTab.COCKPIT -> Column(modifier = Modifier.fillMaxSize()) {
                        CockpitScreen(
                            formattedWeight = formattedWeight,
                            unitSymbol = unit.symbol,
                            liveWeightGrams = displayWeight,
                            formattedTemp = formattedTemp,
                            isThermalAlert = isThermalAlert,
                            flowRateGs = flowRateGs,
                            isStable = isStable,
                            isConnected = isConnected,
                            isHeld = isHeld,
                            timerFormatted = timerFormatted,
                            timerRunning = timerRunning,
                            recentLogs = recentLogs,
                            onTare = {
                                val prevW = liveSnapshotRef.get().weightGrams
                                scope.launch { app.transport.sendCommand(ScaleCommand.Tare) }
                                app.agentController.setActiveContainer(null)
                                app.proactiveEngine.onManualTare(prevW)?.let { suggestion ->
                                    ProactiveCardBuilder.build(suggestion, DynamicLocaleManager.isIndonesian())?.let { card ->
                                        app.agentController.presentProactiveCard(card)
                                    }
                                }
                                flowEstimator.reset()
                                flowRateGs = 0f
                            },
                            onToggleHold = {
                                if (!isHeld) heldWeight = liveWeight
                                isHeld = !isHeld
                            },
                            onNextUnit = { unit = unit.next() },
                            onToggleTimer = { timerRunning = !timerRunning },
                            onResetTimer = {
                                timerRunning = false
                                timerElapsedMs = 0L
                            },
                            onSaveLog = { cat ->
                                scope.launch(Dispatchers.IO) {
                                    val snap = liveSnapshotRef.get()
                                    app.database.measurementLogDao().insert(
                                        MeasurementLogEntity(
                                            category = cat,
                                            label = "Scale Log",
                                            weightGrams = snap.weightGrams,
                                            tempCelsius = snap.tempCelsius,
                                            loggedAtMs = System.currentTimeMillis(),
                                        ),
                                    )
                                    app.recordPatternObservation(cat, "Scale Log", snap.weightGrams, snap.tempCelsius, snap.unit.symbol)
                                }
                            },
                            onAskAiSkill = { cmd ->
                                scope.launch(Dispatchers.IO) {
                                    val snap = liveSnapshotRef.get()
                                    app.recordPatternObservation("SKILL", cmd.take(24), snap.weightGrams, snap.tempCelsius, snap.unit.symbol)
                                }
                                activeTab = MainTab.ASSISTANT
                                app.agentController.sendText(cmd)
                            },
                            modifier = Modifier.weight(1f),
                        )
                        if (settings.aiOverlayEnabled) {
                            FloatingAgentMiniDock(
                                state = agentState,
                                isMicCapturing = isMicCapturing,
                                lastSnippet = transcript.lastOrNull()?.text,
                                onOpenAssistant = { activeTab = MainTab.ASSISTANT },
                                onToggleMic = toggleMic,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }
        }

        if (showBt) {
            BluetoothOverlayScreen(
                connectionState = connState,
                devices = devices,
                isScanning = isScanning,
                hasBtPermissions = BluetoothPermissionHelper.hasAllPermissions(context),
                onRequestBtPermissions = {
                    btPermLauncher.launch(BluetoothPermissionHelper.requiredPermissions().toTypedArray())
                },
                onStartScan = { app.transport.startDiscovery() },
                onStopScan = { app.transport.stopDiscovery() },
                onConnectSpp = { app.transport.connectSpp(it) },
                onConnectBle = { app.transport.connectBle(it) },
                onStartSim = { app.transport.startSimulatedScenario(it, probeConnected = true) },
                onDisconnect = { app.transport.disconnect() },
                onClose = {
                    app.transport.stopDiscovery()
                    showBt = false
                },
            )
        }

        if (showCal) {
            CalibrationWizardScreen(
                transport = app.transport,
                settingsStore = app.settingsStore,
                onOpenBluetoothManager = {
                    showCal = false
                    showBt = true
                },
                onClose = { showCal = false },
            )
        }

        if (showSettings) {
            SettingsOverlayScreen(
                settings = settings,
                settingsStore = app.settingsStore,
                credentialStore = app.credentialStore,
                onReconnectAgent = connectConfiguredAgent,
                onSendScaleCommand = { cmd -> scope.launch { app.transport.sendCommand(cmd) } },
                onLanguageChanged = { app.agentController.syncLanguage() },
                onClearChat = {
                    app.agentController.clearTranscript()
                    scope.launch(Dispatchers.IO) { app.database.agentMessageDao().clearAll() }
                },
                onClose = { showSettings = false },
            )
        }
    }
}
