package com.scalemind.ai

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Bundle
import android.provider.Settings
import android.util.Log
import androidx.core.app.ActivityCompat
import androidx.compose.ui.platform.LocalConfiguration
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.sp
import com.scalemind.ai.ui.bluetooth.BluetoothManagerScreen
import com.scalemind.ai.ui.commerce.CommerceCartItem
import com.scalemind.ai.ui.commerce.CommerceScreen
import com.scalemind.ai.ui.components.ConnectionNotificationBanner
import com.scalemind.ai.ui.components.GlobalProactiveBanner
import com.scalemind.ai.ui.components.HistoryFormatters
import com.scalemind.ai.ui.components.SnapshotHistorySheet
import com.scalemind.core.ui.connection.ConnectionAlertEvent
import com.scalemind.core.ui.connection.ConnectionAlertKind
import com.scalemind.core.ui.connection.ConnectionAlertTracker
import com.scalemind.core.ui.connection.ConnectionSnapshot
import com.scalemind.core.ui.connection.ConnectionSnapshotStatus
import com.scalemind.core.ui.time.AppTimeConfig
import com.scalemind.core.ui.time.AppTimeManager
import com.scalemind.core.ui.time.HeaderClockMode
import com.scalemind.core.ui.time.TimeZoneMode
import com.scalemind.ai.ui.library.LibraryScreen
import com.scalemind.core.ai.contract.BargeInSensitivity
import com.scalemind.core.ai.contract.ConversationStyle
import com.scalemind.core.ai.contract.TtsEngineMode
import com.scalemind.core.ai.contract.VoiceInteractionMode
import com.scalemind.core.ai.proactive.ContainerProfileInfo
import com.scalemind.core.scalelink.protocol.AckFrame
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import com.scalemind.core.ui.components.BottomNavItem
import com.scalemind.core.ui.components.SkeuoBottomNavBar
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoNavigationRail
import com.scalemind.core.ui.layout.WindowLayoutMode
import com.scalemind.core.ui.layout.computeAdaptiveLayoutSpec
import com.scalemind.core.ui.icons.SkeuoIcons
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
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
import com.scalemind.core.ai.contract.OpenAiProviderPreset
import com.scalemind.core.ai.contract.ToolScopeMode
import com.scalemind.core.ai.memory.PatternLearnerEngine
import com.scalemind.core.ai.offline.OfflineIntentTrainer
import com.scalemind.core.ai.offline.OfflineSlotExtractor
import com.scalemind.core.ai.offline.PredictionDecision
import com.scalemind.core.ai.proactive.AppCluster
import com.scalemind.core.ai.proactive.AutoTareMode
import com.scalemind.core.ai.proactive.ClusterEventPolicy
import com.scalemind.core.ai.proactive.ContainerAndPriceMatcher
import com.scalemind.core.ai.proactive.ProactiveCard
import com.scalemind.core.ai.proactive.ProactiveEvent
import com.scalemind.core.ai.proactive.ProactiveTtsMode
import com.scalemind.core.ai.proactive.QuickActionChip
import com.scalemind.core.ai.proactive.ThermalLevel
import com.scalemind.core.ai.snapshot.SnapshotMetadata
import com.scalemind.core.ai.snapshot.SnapshotMetadataCodec
import com.scalemind.core.ui.audio.ScaleBeepEvent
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
import com.scalemind.core.scalelink.transport.TransportMode
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.DynamicLocaleManager
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.ScaleMindSkeuoTheme
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.assistant.AssistantScreen
import com.scalemind.feature.assistant.FloatingAgentMiniDock
import com.scalemind.feature.assistant.PttHudPhase
import com.scalemind.core.ui.haptics.HapticClickEngine
import com.scalemind.feature.barista.ui.BaristaScreen
import com.scalemind.feature.cockpit.CockpitScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.Locale
import java.util.concurrent.atomic.AtomicReference

private enum class MainTab { ASSISTANT, COCKPIT, BARISTA, COMMERCE, LIBRARY }

private fun MainTab.toCluster(): AppCluster = when (this) {
    MainTab.ASSISTANT -> AppCluster.ASSISTANT
    MainTab.COCKPIT -> AppCluster.COCKPIT
    MainTab.BARISTA -> AppCluster.BARISTA
    MainTab.COMMERCE -> AppCluster.COMMERCE
    MainTab.LIBRARY -> AppCluster.LIBRARY
}

class MainActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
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
    val isBtEnabled by app.transport.isBluetoothEnabledFlow.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val linkDiagnostics by app.transport.diagnostics.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val scanError by app.transport.scanError.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val lastConnectedScale by app.transport.lastConnectedDevice.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    var btPermAskedOnce by rememberSaveable { mutableStateOf(false) }
    var btPermPermanentlyDenied by rememberSaveable { mutableStateOf(false) }
    var autoConnectAttempted by rememberSaveable { mutableStateOf(false) }

    val agentState by app.agentController.state.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val agentEmotion by app.agentController.emotion.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val agentBackend by app.agentController.backendType.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val transcript by app.agentController.transcript.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val pendingConfirm by app.agentController.pendingConfirmation.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val isMicCapturing by app.agentController.isMicCapturing.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val isDuplexActive by app.agentController.isDuplexSessionActive.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val agentError by app.agentController.lastError.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val tokenUsage by app.agentController.tokenUsage.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val diagnostics by app.agentController.diagnostics.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    var showAssistantLiveInfo by rememberSaveable { mutableStateOf(false) }
    var liveTickNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(agentBackend, diagnostics.isConnected, diagnostics.connectedAtMs) {
        while (agentBackend == AgentBackendType.GEMINI_LIVE && diagnostics.isConnected && diagnostics.connectedAtMs > 0L) {
            liveTickNowMs = System.currentTimeMillis()
            delay(1_000L)
        }
    }
    val inputLevel by app.agentController.audioPipeline.inputLevel.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val outputLevel by app.agentController.audioPipeline.outputLevel.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val recentLogs by app.database.measurementLogDao().observeRecent(150)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val totalLogCount by app.database.measurementLogDao().observeCount()
        .collectAsStateWithLifecycle(initialValue = 0, context = Dispatchers.Main.immediate)
    val snapshotLogs by app.database.measurementLogDao().observeByCategory("GENERAL", 150)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val snapshotTotalCount by app.database.measurementLogDao().observeCountByCategory("GENERAL")
        .collectAsStateWithLifecycle(initialValue = 0, context = Dispatchers.Main.immediate)
    val priceLogs by app.database.measurementLogDao().observeByCategory("PRICE", 150)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val priceTotalCount by app.database.measurementLogDao().observeCountByCategory("PRICE")
        .collectAsStateWithLifecycle(initialValue = 0, context = Dispatchers.Main.immediate)
    val otherLogs by app.database.measurementLogDao().observeOthers(150)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val otherTotalCount by app.database.measurementLogDao().observeOthersCount()
        .collectAsStateWithLifecycle(initialValue = 0, context = Dispatchers.Main.immediate)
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
    val offlineTtsStatus by app.agentController.offlineTtsStatus.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val offlineVoices by app.agentController.offlineVoices.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val learnedExamples by app.database.offlineTrainingDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val availableIntents = remember(trainerStats.totalClasses) {
        OfflineIntentTrainer.TEACHABLE_INTENTS
    }
    val memories = remember(rawMemories) { rawMemories.map { it.toDomain() } }
    val notes = remember(rawNotes) { rawNotes.map { it.toDomain() } }
    val patterns = remember(rawPatterns) { rawPatterns.map { it.toDomain() } }
    val itemPrices = remember(rawItemPrices) { rawItemPrices.map { it.toDomain() } }
    val containers = remember(rawContainers) { rawContainers.map { it.toDomain() } }

    LaunchedEffect(
        itemPrices,
        containers,
        settings.autoTareMode,
        settings.proactiveTtsMode,
        settings.quietModeEnabled,
        settings.aiTtsReadoutEnabled,
        settings.aiBargeInEnabled,
        settings.voiceInteractionMode,
        settings.bargeInSensitivity,
        settings.audioCommRouteEnabled,
        settings.beepEnabled,
        settings.beepOnStable,
        settings.beepOnWeightChange,
        settings.offlineTtsRate,
        settings.offlineTtsPitch,
        settings.offlineTtsVoiceId,
        settings.offlineTtsVoiceEn,
        settings.offlineTtsEmotionProsody,
        settings.timeZoneMode,
        settings.timeManualOffsetMinutes,
        settings.timeUse24Hour,
        settings.timeShowSeconds,
        settings.headerClockMode,
    ) {
        AppTimeManager.currentConfig = AppTimeConfig(
            timeZoneMode = TimeZoneMode.fromName(settings.timeZoneMode),
            manualOffsetMinutes = settings.timeManualOffsetMinutes,
            use24Hour = settings.timeUse24Hour,
            showSeconds = settings.timeShowSeconds,
            headerClockMode = HeaderClockMode.fromName(settings.headerClockMode),
        )
        app.proactiveEngine.itemPrices = itemPrices
        app.proactiveEngine.containers = containers
        app.proactiveEngine.autoTareMode = AutoTareMode.fromName(settings.autoTareMode)
        app.agentController.proactiveTtsMode = ProactiveTtsMode.fromName(settings.proactiveTtsMode)
        app.agentController.quietModeEnabled = settings.quietModeEnabled
        app.agentController.updateTtsReadoutEnabled(settings.aiTtsReadoutEnabled)
        app.agentController.bargeInEnabled = settings.aiBargeInEnabled
        app.agentController.voiceInteractionMode = VoiceInteractionMode.fromName(settings.voiceInteractionMode)
        app.agentController.bargeInSensitivity = BargeInSensitivity.fromName(settings.bargeInSensitivity)
        app.agentController.useCommunicationAudioRoute = settings.audioCommRouteEnabled
        app.agentController.updateOfflineTtsPreferences(
            rate = settings.offlineTtsRate,
            pitch = settings.offlineTtsPitch,
            voiceId = settings.offlineTtsVoiceId,
            voiceEn = settings.offlineTtsVoiceEn,
            emotionProsody = settings.offlineTtsEmotionProsody,
        )
        app.beepEngine.masterEnabled = settings.beepEnabled
        app.beepEngine.beepOnStable = settings.beepOnStable
        app.beepEngine.beepOnWeightChange = settings.beepOnWeightChange
        app.beepEngine.quietModeEnabled = settings.quietModeEnabled
    }

    var activeTab by rememberSaveable { mutableStateOf(MainTab.ASSISTANT) }
    var showVisionStudio by rememberSaveable { mutableStateOf(false) }
    var showBt by rememberSaveable { mutableStateOf(false) }
    var showCal by rememberSaveable { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(showSettings) {
        if (showSettings) {
            app.agentController.refreshOfflineVoices()
        }
    }
    var showSnapshotSheet by rememberSaveable { mutableStateOf(false) }
    var libraryInitialSubTab by rememberSaveable { mutableIntStateOf(0) }
    var snapshotFeedback by remember { mutableStateOf<String?>(null) }
    var snapshotFeedbackIsError by remember { mutableStateOf(false) }
    var unit by rememberSaveable(settings.defaultUnit) { mutableStateOf(settings.defaultUnit) }
    var isHeld by rememberSaveable { mutableStateOf(false) }
    var heldWeight by rememberSaveable { mutableFloatStateOf(0f) }
    var timerRunning by rememberSaveable { mutableStateOf(false) }
    var timerElapsedMs by rememberSaveable { mutableLongStateOf(0L) }
    var flowRateGs by remember { mutableFloatStateOf(0f) }
    var flowSamples by remember { mutableStateOf<List<Float>>(emptyList()) }
    var cartItems by remember { mutableStateOf<List<CommerceCartItem>>(emptyList()) }
    var cartIdGen by rememberSaveable { mutableLongStateOf(1L) }
    var commerceSelectedItemId by rememberSaveable { mutableLongStateOf(0L) }
    var lastUsedCommerceItemName by rememberSaveable { mutableStateOf<String?>(null) }
    var virtualVessel by remember { mutableStateOf<ContainerProfileInfo?>(null) }
    var showCommerceItemPicker by rememberSaveable { mutableStateOf(false) }
    var showCommerceVesselPicker by rememberSaveable { mutableStateOf(false) }
    val flowEstimator = remember { FlowRateEstimator(0.05f) }

    LaunchedEffect(snapshotFeedback) {
        if (snapshotFeedback != null) {
            delay(3_500L)
            snapshotFeedback = null
        }
    }

    val isConnected = connState is ScaleConnectionState.Connected
    val liveWeight = if (isConnected) (latestFrame?.weightGrams ?: 0f) else 0f
    val liveTemp = if (isConnected) latestFrame?.temperatureCelsius else null
    val isStable = isConnected && latestFrame?.isStable == true
    val displayWeight = if (isHeld) heldWeight else liveWeight
    val isThermalAlert = liveTemp != null && liveTemp >= settings.thermalAlertThresholdC

    // Effective Commerce net weight: physical tare takes priority; virtual vessel deducts only when activeContainer == null.
    val commerceNetWeightGrams = remember(isConnected, liveWeight, activeContainer, virtualVessel) {
        val vv = virtualVessel
        if (isConnected && activeContainer == null && vv != null) {
            (liveWeight - vv.tareWeightGrams).coerceAtLeast(0f)
        } else {
            liveWeight
        }
    }

    // Keep hoisted commerce selection & virtual vessel valid against deletions, physical tare, and empty pan.
    LaunchedEffect(itemPrices) {
        if (commerceSelectedItemId != 0L && itemPrices.none { it.id == commerceSelectedItemId }) {
            commerceSelectedItemId = 0L
            app.proactiveEngine.activeItemHint = null
        }
    }
    LaunchedEffect(activeContainer) {
        if (activeContainer != null) {
            virtualVessel = null
        }
    }
    LaunchedEffect(isConnected, isStable, liveWeight) {
        val vv = virtualVessel
        if (!isConnected) {
            virtualVessel = null
        } else if (vv != null && isStable && (liveWeight < 5.0f || liveWeight < vv.tareWeightGrams - 5.0f)) {
            virtualVessel = null
        }
    }

    // Detect if a saved vessel is sitting UN-TARED on the scale (real-time live weight!)
    val unlockedContainerHint = remember(isConnected, liveWeight, activeContainer, virtualVessel, containers) {
        if (isConnected && activeContainer == null && virtualVessel == null) {
            app.proactiveEngine.detectUnLockedContainerHint(liveWeight)
        } else {
            null
        }
    }

    LaunchedEffect(activeTab) {
        app.agentController.updateActiveCluster(activeTab.toCluster().name)
    }

    // Auto-clear any non-allowed proactive card when switching clusters (prevents PRICE card bleeding into Cockpit/Library!)
    // Also re-check container/item detection when entering Niaga with Auto-Respond enabled.
    LaunchedEffect(activeTab, isConnected, settings.proactiveAutoRespondEnabled) {
        val cluster = activeTab.toCluster()
        val existingCard = app.agentController.proactiveCard.value
        if (existingCard != null && !ClusterEventPolicy.isCardAllowed(cluster, existingCard.kind, existingCard.isCritical)) {
            app.agentController.dismissProactiveCard()
        }
        if (activeTab == MainTab.COMMERCE && settings.proactiveAutoRespondEnabled && isConnected && isStable && activeContainer == null) {
            app.proactiveEngine.forceEvaluateCurrent(liveWeight, liveTemp, isStable = true, flowRateGs = flowRateGs)?.let { ev ->
                if (ClusterEventPolicy.isEventAllowed(cluster, ev)) {
                    ProactiveCardBuilder.build(ev, DynamicLocaleManager.isIndonesian())?.let { card ->
                        app.agentController.presentProactiveCard(card)
                    }
                }
            }
        }
    }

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
    val currentActiveTab by rememberUpdatedState(activeTab)
    val currentTimerElapsedMs by rememberUpdatedState(timerElapsedMs)
    val currentFlowRateGs by rememberUpdatedState(flowRateGs)
    val currentActiveContainer by rememberUpdatedState(activeContainer)
    val currentCartItems by rememberUpdatedState(cartItems)
    val currentThermalThreshold by rememberUpdatedState(settings.thermalAlertThresholdC)
    val currentProactiveEnabled by rememberUpdatedState(settings.proactiveAutoRespondEnabled)
    val currentAgentSpeaking by rememberUpdatedState(agentState == AgentState.SPEAKING)
    val connectionAlertTracker = remember { ConnectionAlertTracker() }
    var connectionBannerEvent by remember { mutableStateOf<ConnectionAlertEvent?>(null) }
    var dismissedNotConnectedOnTab by rememberSaveable { mutableStateOf(false) }

    val emitBeep: (ScaleBeepEvent) -> Unit = { event ->
        if (app.beepEngine.shouldPlay(event, agentSpeaking = currentAgentSpeaking)) {
            app.beepPlayer.play(event)
        }
    }

    // Smart connection notification state machine (connecting, reconnecting, connected, link lost, stale, error)
    LaunchedEffect(connState, linkDiagnostics.isStreamStale, settings.connectionAlertsEnabled, settings.connectionAlertsTtsEnabled) {
        val snap = when (val cs = connState) {
            is ScaleConnectionState.Disconnected -> ConnectionSnapshot(status = ConnectionSnapshotStatus.DISCONNECTED)
            is ScaleConnectionState.Connecting -> ConnectionSnapshot(
                status = ConnectionSnapshotStatus.CONNECTING,
                deviceName = cs.deviceName.orEmpty(),
                modeLabel = if (cs.mode == TransportMode.SPP_CLASSIC) "SPP" else "BLE",
                stageLabel = cs.stage.name.replace('_', ' ').lowercase(Locale.US)
                    .replaceFirstChar { it.titlecase(Locale.getDefault()) },
            )
            is ScaleConnectionState.Reconnecting -> ConnectionSnapshot(
                status = ConnectionSnapshotStatus.RECONNECTING,
                deviceName = cs.deviceName.orEmpty(),
                modeLabel = cs.mode?.let { if (it == TransportMode.SPP_CLASSIC) "SPP" else "BLE" }.orEmpty(),
                attempt = cs.attempt,
                nextDelaySeconds = ((cs.nextDelayMs + 999L) / 1_000L).toInt().coerceAtLeast(1),
            )
            is ScaleConnectionState.Connected -> ConnectionSnapshot(
                status = ConnectionSnapshotStatus.CONNECTED,
                deviceName = cs.deviceName,
                modeLabel = if (cs.mode == TransportMode.SPP_CLASSIC) "SPP" else "BLE",
                isStreamStale = linkDiagnostics.isStreamStale,
            )
            is ScaleConnectionState.Error -> ConnectionSnapshot(
                status = ConnectionSnapshotStatus.ERROR,
                errorCode = cs.reason.name,
            )
        }
        val ev = connectionAlertTracker.onSnapshot(snap, System.currentTimeMillis())
        if (ev != null) {
            if (ev.kind == ConnectionAlertKind.CONNECTED) {
                dismissedNotConnectedOnTab = false
            }
            if (ev.shouldBeepConnected) emitBeep(ScaleBeepEvent.LINK_CONNECTED)
            if (ev.shouldBeepStale) emitBeep(ScaleBeepEvent.STREAM_STALE)
            if (ev.shouldBeepLinkLost) emitBeep(ScaleBeepEvent.LINK_LOST)
            if (ev.shouldSpeak && settings.connectionAlertsTtsEnabled && !settings.quietModeEnabled) {
                val isId = DynamicLocaleManager.isIndonesian()
                val msg = when (ev.kind) {
                    ConnectionAlertKind.CONNECTED -> if (isId) {
                        "Timbangan ${ev.deviceName.ifBlank { "SmartScale" }} berhasil tersambung."
                    } else {
                        "Scale ${ev.deviceName.ifBlank { "SmartScale" }} connected."
                    }
                    ConnectionAlertKind.LINK_LOST, ConnectionAlertKind.RECONNECTING -> if (isId) {
                        "Koneksi timbangan terputus."
                    } else {
                        "Scale connection lost."
                    }
                    else -> ""
                }
                if (msg.isNotBlank()) app.agentController.speakProactiveNotice(msg)
            }
            connectionBannerEvent = if (ev.kind == ConnectionAlertKind.NONE) null else ev
        }
    }

    LaunchedEffect(connectionBannerEvent) {
        val autoMs = connectionBannerEvent?.autoDismissMs ?: return@LaunchedEffect
        delay(autoMs)
        connectionBannerEvent = null
    }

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
    val btPermLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        btPermAskedOnce = true
        val allGranted = result.values.all { it } && BluetoothPermissionHelper.hasAllPermissions(context)
        if (allGranted) {
            btPermPermanentlyDenied = false
            app.transport.refreshSystemState()
        } else {
            val activity = context as? AppCompatActivity
            btPermPermanentlyDenied = if (activity != null) {
                BluetoothPermissionHelper.requiredPermissions().any { perm ->
                    ContextCompat.checkSelfPermission(context, perm) != PackageManager.PERMISSION_GRANTED &&
                        !ActivityCompat.shouldShowRequestPermissionRationale(activity, perm)
                }
            } else {
                false
            }
        }
    }
    val btEnableLauncher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        app.transport.refreshSystemState()
    }

    // Load last connected scale metadata into transport & optionally auto-reconnect once on startup.
    LaunchedEffect(settings.lastBtAddress, settings.lastBtName, settings.lastBtMode) {
        val addr = settings.lastBtAddress
        if (addr.isNotBlank()) {
            val mode = runCatching { TransportMode.valueOf(settings.lastBtMode) }.getOrNull() ?: TransportMode.SPP_CLASSIC
            app.transport.setPreferredDevice(addr, settings.lastBtName, mode)
        } else {
            app.transport.setPreferredDevice(null, null, null)
        }
    }
    LaunchedEffect(connState) {
        if (connState is ScaleConnectionState.Connected) {
            val c = connState as ScaleConnectionState.Connected
            settingsStoreSaveLastScale(app, c.address, c.deviceName, c.mode.name)
        }
    }
    LaunchedEffect(Unit) {
        if (!autoConnectAttempted && settings.autoConnectLastScale && settings.lastBtAddress.isNotBlank()) {
            autoConnectAttempted = true
            if (app.transport.isBluetoothEnabled() && app.transport.hasBluetoothPermissions() &&
                app.transport.connectionState.value is ScaleConnectionState.Disconnected
            ) {
                app.transport.retryLastConnection()
            }
        }
    }

    val buildAgentConfigFrom: (com.scalemind.core.ui.settings.ScaleMindSettings) -> AgentConfig = { s ->
        val preset = OpenAiProviderPreset.fromId(s.openAiPresetId)
        val effKey = app.credentialStore.resolveEffectiveProviderKey(preset.id)
        AgentConfig(
            backendType = AgentBackendType.fromName(s.aiBackendName),
            languageTag = DynamicLocaleManager.activeLanguageTag(),
            openAiPresetId = preset.id,
            openAiBaseUrl = s.presetBaseUrl(preset.id, s.openAiBaseUrl),
            openAiApiKey = effKey,
            openAiModel = s.presetModel(preset.id, s.openAiModel),
            groqApiKeyForStt = app.credentialStore.getProviderApiKey(OpenAiProviderPreset.GROQ.id),
            geminiApiKey = app.credentialStore.resolveEffectiveGeminiKey(),
            geminiModel = s.geminiModel,
            geminiVoiceName = s.geminiVoiceName,
            lowTokenMode = s.lowTokenMode,
            toolScopeMode = ToolScopeMode.fromName(s.toolScopeMode),
            hybridOfflineFirst = s.hybridOfflineFirst,
            autoFallbackOffline = s.autoFallbackOffline,
            groqWhisperSttEnabled = s.groqWhisperSttEnabled,
            sseStreamingEnabled = s.sseStreamingEnabled,
            ttsEngineMode = TtsEngineMode.fromName(s.ttsEngineMode),
            geminiTtsModel = s.geminiTtsModel,
            conversationStyle = ConversationStyle.fromName(s.conversationStyle),
            activeClusterName = currentActiveTab.toCluster().name,
            visionEnabled = s.visionEnabled,
            bargeInEnabled = s.aiBargeInEnabled,
            voiceInteractionMode = VoiceInteractionMode.fromName(s.voiceInteractionMode),
            bargeInSensitivity = BargeInSensitivity.fromName(s.bargeInSensitivity),
            useCommunicationAudioRoute = s.audioCommRouteEnabled,
        )
    }

    // Always read the synchronous StateFlow value so Save & Connect never races Compose recomposition.
    val connectConfiguredAgent: () -> Unit = {
        val latest = app.settingsStore.settings.value
        app.agentController.ttsReadoutEnabled = latest.aiTtsReadoutEnabled
        app.agentController.bargeInEnabled = latest.aiBargeInEnabled
        app.agentController.voiceInteractionMode = VoiceInteractionMode.fromName(latest.voiceInteractionMode)
        app.agentController.bargeInSensitivity = BargeInSensitivity.fromName(latest.bargeInSensitivity)
        app.agentController.useCommunicationAudioRoute = latest.audioCommRouteEnabled
        app.agentController.currentClusterProvider = { currentActiveTab.toCluster().name }
        app.agentController.syncLanguage()
        app.recipeRunner.setLanguage(DynamicLocaleManager.isIndonesian())
        app.agentController.connect(buildAgentConfigFrom(latest))
    }

    // ACK-safe Tare helper: only locks activeContainer after TARE command actually succeeds!
    val performTareVerified: (ContainerProfileInfo?, Float) -> Unit = { container, grossG ->
        val isId = DynamicLocaleManager.isIndonesian()
        scope.launch {
            val ok = sendTareAndAwaitOk(app.transport)
            if (ok) {
                flowEstimator.reset()
                flowRateGs = 0f
                virtualVessel = null
                app.beepEngine.reset()
                emitBeep(ScaleBeepEvent.TARE_OK)
                if (container != null) {
                    app.proactiveEngine.onContainerApplied(container, grossG)
                    app.agentController.setActiveContainer(container)
                    withContext(Dispatchers.IO) {
                        app.database.containerProfileDao().incrementUse(container.id, System.currentTimeMillis())
                    }
                    val msg = if (isId) "Wadah '${container.name}' di-tare (neto 0.00 g)." else "Vessel '${container.name}' tared (net 0.00 g)."
                    app.agentController.recordSystemEvent(msg)
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                } else {
                    app.agentController.setActiveContainer(null)
                    app.proactiveEngine.onManualTare(grossG)?.let { suggestion ->
                        ProactiveCardBuilder.build(suggestion, isId)?.let { card ->
                            app.agentController.presentProactiveCard(card)
                        }
                    }
                }
            } else {
                emitBeep(ScaleBeepEvent.TARE_ERROR)
                val errMsg = if (isId) "Gagal mengirim perintah Tare. Periksa koneksi Bluetooth." else "Failed to send Tare command. Check Bluetooth link."
                Toast.makeText(context, errMsg, Toast.LENGTH_SHORT).show()
            }
        }
    }

    // Single source of truth for proactive action chips (used in BOTH AssistantScreen & GlobalProactiveBanner!)
    val handleProactiveChip: (QuickActionChip) -> Unit = { chip ->
        val isId = DynamicLocaleManager.isIndonesian()
        val payload = runCatching { JSONObject(chip.payloadJson) }.getOrDefault(JSONObject())
        when (chip.actionType) {
            "DISMISS" -> app.agentController.dismissProactiveCard()
            "OPEN_ITEM_PICKER" -> {
                app.agentController.dismissProactiveCard()
                activeTab = MainTab.COMMERCE
                showCommerceItemPicker = true
            }
            "OPEN_VESSEL_PICKER" -> {
                app.agentController.dismissProactiveCard()
                activeTab = MainTab.COMMERCE
                showCommerceVesselPicker = true
            }
            "TARE_ZERO" -> {
                app.agentController.dismissProactiveCard()
                performTareVerified(null, 0f)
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
                val grossG = payload.optDouble("gross_g", liveWeight.toDouble()).toFloat()
                val matched = containers.firstOrNull { it.id == cId }
                app.agentController.dismissProactiveCard()
                performTareVerified(matched, grossG)
            }
            "CONFIRM_PRICE" -> {
                val itemId = payload.optLong("item_id", -1L)
                val name = payload.optString("display_name", "Item")
                val total = payload.optLong("total", 0L)
                val currency = payload.optString("currency", "IDR")
                val weightG = payload.optDouble("weight_g", liveWeight.toDouble()).toFloat()
                val tempC = if (payload.has("temp_c") && !payload.isNull("temp_c")) payload.optDouble("temp_c").toFloat() else null
                val fmt = ContainerAndPriceMatcher.formatCurrency(total, currency)
                lastUsedCommerceItemName = name
                commerceSelectedItemId = 0L
                app.proactiveEngine.activeItemHint = null
                if (activeTab == MainTab.COMMERCE) {
                    cartItems = cartItems + CommerceCartItem(cartIdGen++, name, weightG, total, currency)
                }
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
                val msg = if (isId) "Tercatat: $name · %.1f g · $fmt".format(Locale.US, weightG) else "Logged: $name · %.1f g · $fmt".format(Locale.US, weightG)
                app.agentController.recordSystemEvent(msg)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                app.agentController.dismissProactiveCard()
            }
            "SAVE_CONTAINER" -> {
                val w = payload.optDouble("weight_g", liveWeight.toDouble()).toFloat()
                val name = payload.optString(
                    "name",
                    if (isId) "Wadah %.0fg".format(Locale.US, w) else "Vessel %.0fg".format(Locale.US, w),
                )
                app.agentController.dismissProactiveCard()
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
                    val msg = if (isId) "Wadah '$name' disimpan (%.1f g).".format(Locale.US, w) else "Vessel '$name' saved (%.1f g).".format(Locale.US, w)
                    app.agentController.recordSystemEvent(msg)
                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                }
            }
            "SAVE_NOTE" -> {
                val w = payload.optDouble("weight_g", displayWeight.toDouble()).toFloat()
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
                val msg = if (isId) "Catatan tersimpan (%.1f g).".format(Locale.US, w) else "Note saved (%.1f g).".format(Locale.US, w)
                app.agentController.recordSystemEvent(msg)
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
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
                            if (isId) "AI offline belajar: '$phrase' -> ${OfflineIntentTrainer.friendlyIntentLabel(intentName, true)}"
                            else "Offline AI learned: '$phrase' -> ${OfflineIntentTrainer.friendlyIntentLabel(intentName, false)}",
                        )
                        app.agentController.sendText(phrase)
                    }
                }
            }
        }
    }

    val copySnapshotDetail: (MeasurementLogEntity, Int, SnapshotMetadata) -> Unit = { log, seq, meta ->
        val isId = DynamicLocaleManager.isIndonesian()
        val detail = buildString {
            appendLine(if (isId) "Snapshot #$seq — ${HistoryFormatters.formatTimestamp(log.loggedAtMs)}" else "Snapshot #$seq — ${HistoryFormatters.formatTimestamp(log.loggedAtMs)}")
            appendLine((if (isId) "Berat: " else "Weight: ") + String.format(Locale.US, "%.2f g", log.weightGrams))
            log.tempCelsius?.let { appendLine((if (isId) "Suhu: " else "Temp: ") + String.format(Locale.US, "%.1f °C", it)) }
            meta.timerFormatted?.let { appendLine("Timer: $it") }
            meta.flowRateGs?.let { appendLine((if (isId) "Laju alir: " else "Flow rate: ") + String.format(Locale.US, "%+.2f g/s", it)) }
            meta.vesselName?.let { appendLine((if (isId) "Wadah: " else "Vessel: ") + it) }
            if (meta.plainNote.isNotBlank()) appendLine((if (isId) "Catatan: " else "Note: ") + meta.plainNote)
        }.trim()
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        cm.setPrimaryClip(ClipData.newPlainText("scalemind_snapshot_$seq.txt", detail))
        Toast.makeText(
            context,
            if (isId) "Detail snapshot #$seq disalin." else "Snapshot #$seq detail copied.",
            Toast.LENGTH_SHORT,
        ).show()
    }

    val askAiAboutSnapshot: (MeasurementLogEntity, Int, SnapshotMetadata) -> Unit = { log, seq, meta ->
        val isId = DynamicLocaleManager.isIndonesian()
        val parts = buildList {
            add(String.format(Locale.US, "%.2f g", log.weightGrams))
            log.tempCelsius?.let { add(String.format(Locale.US, "%.1f°C", it)) }
            meta.timerFormatted?.let { add("timer $it") }
            meta.flowRateGs?.let { add(String.format(Locale.US, "%+.2f g/s", it)) }
            meta.vesselName?.let { add(if (isId) "wadah $it" else "vessel $it") }
        }.joinToString(", ")
        val prompt = if (isId) {
            "Analisa snapshot kokpit #$seq (${HistoryFormatters.formatTimestamp(log.loggedAtMs)}): $parts"
        } else {
            "Analyze cockpit snapshot #$seq (${HistoryFormatters.formatTimestamp(log.loggedAtMs)}): $parts"
        }
        activeTab = MainTab.ASSISTANT
        app.agentController.sendText(prompt)
    }

    val saveSnapshotWithFeedback: (String) -> Unit = { cat ->
        val isId = DynamicLocaleManager.isIndonesian()
        val snap = liveSnapshotRef.get()
        val snapTimerMs = currentTimerElapsedMs
        val snapFlowGs = currentFlowRateGs
        val snapVessel = currentActiveContainer?.name
        if (!snap.connected) {
            val err = if (isId) "Gagal: timbangan belum terhubung." else "Failed: scale is disconnected."
            snapshotFeedback = err
            snapshotFeedbackIsError = true
            Toast.makeText(context, err, Toast.LENGTH_SHORT).show()
        } else {
            scope.launch {
                val result = withContext(Dispatchers.IO) {
                    runCatching {
                        val label = if (isId) "Snapshot Kokpit" else "Cockpit Snapshot"
                        val encodedMeta = SnapshotMetadataCodec.encode(
                            timerMs = if (snapTimerMs > 0L) snapTimerMs else null,
                            flowRateGs = snapFlowGs,
                            unitSymbol = snap.unit.symbol,
                            vesselName = snapVessel,
                        )
                        val id = app.database.measurementLogDao().insert(
                            MeasurementLogEntity(
                                category = cat,
                                label = label,
                                weightGrams = snap.weightGrams,
                                tempCelsius = snap.tempCelsius,
                                note = encodedMeta,
                                loggedAtMs = System.currentTimeMillis(),
                            ),
                        )
                        val seq = app.database.measurementLogDao().getCountByCategory(cat)
                        app.recordPatternObservation(cat, label, snap.weightGrams, snap.tempCelsius, snap.unit.symbol)
                        id to seq
                    }
                }
                result.onSuccess { (_, seq) ->
                    emitBeep(ScaleBeepEvent.SNAPSHOT_SAVED)
                    val timerPart = if (snapTimerMs > 0L) " · ${SnapshotMetadataCodec.formatTimer(snapTimerMs)}" else ""
                    val okMsg = if (isId) {
                        "Snapshot #$seq tersimpan (%.2f g$timerPart)".format(Locale.US, snap.weightGrams)
                    } else {
                        "Snapshot #$seq saved (%.2f g$timerPart)".format(Locale.US, snap.weightGrams)
                    }
                    snapshotFeedback = okMsg
                    snapshotFeedbackIsError = false
                    Toast.makeText(context, okMsg, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    val failMsg = if (isId) "Gagal menyimpan snapshot: ${err.message}" else "Failed to save snapshot: ${err.message}"
                    snapshotFeedback = failMsg
                    snapshotFeedbackIsError = true
                    Toast.makeText(context, failMsg, Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    // Bind MCP / AI tools to ALWAYS-FRESH state on every Activity launch (prevents stale closures
    // after rotation/locale change or first composition), without killing an active agent session.
    LaunchedEffect(Unit) {
        // Attach Phase 2 on-device trained intent classifier & active learning disambiguation
        app.agentController.offlineFallbackMatcher = { text, lang ->
            val pred = app.offlineTrainer.predict(text, lang)
            if (pred != null && pred.decision == PredictionDecision.EXECUTE) {
                OfflineCommandBackend.ParsedIntent(
                    toolName = pred.topIntent,
                    argsJson = OfflineSlotExtractor.extract(pred.topIntent, text, lang),
                )
            } else {
                null
            }
        }
        app.agentController.offlineDisambiguateHandler = { text, lang ->
            val pred = app.offlineTrainer.predict(text, lang)
            if (pred != null && pred.decision == PredictionDecision.DISAMBIGUATE && pred.topCandidates.isNotEmpty()) {
                val isId = lang == "id" || lang == "in"
                val chips = pred.topCandidates.mapIndexed { idx, cand ->
                    val pct = (cand.probability * 100f).toInt()
                    QuickActionChip(
                        id = "teach_$idx",
                        label = "${OfflineIntentTrainer.friendlyIntentLabel(cand.intentName, isId)} ($pct%)",
                        actionType = "TEACH_INTENT",
                        payloadJson = JSONObject()
                            .put("text", text)
                            .put("intent", cand.intentName)
                            .toString(),
                        isPrimary = idx == 0,
                    )
                } + QuickActionChip("dismiss", if (isId) "Jangan Simpan" else "Dismiss", "DISMISS")
                app.agentController.presentProactiveCard(
                    ProactiveCard(
                        id = System.currentTimeMillis(),
                        kind = "LEARN_INTENT",
                        title = if (isId) "Bantu AI Offline Belajar" else "Teach Offline AI",
                        body = if (isId) "Maksud '$text' ini yang mana?" else "What did you mean by '$text'?",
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
                baristaController = app.baristaController,
                onRecipeChanged = {
                    scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                },
                onTeachOfflineAi = { text, intentName ->
                    app.teachOfflineIntent(text, intentName)
                },
                onCommerceSelectItem = { itemId, itemName ->
                    commerceSelectedItemId = itemId
                    lastUsedCommerceItemName = itemName
                },
                onCommerceCartAdd = { itemName, weightG, totalAmount, currency ->
                    cartItems = cartItems + CommerceCartItem(cartIdGen++, itemName, weightG, totalAmount, currency)
                    lastUsedCommerceItemName = itemName
                },
                onCommerceCartList = {
                    currentCartItems.map { row ->
                        CommerceCartSnapshotItem(row.id, row.itemName, row.weightGrams, row.totalAmount, row.currency)
                    }
                },
                onCommerceCartClear = {
                    cartItems = emptyList()
                },
                onCommerceCartCheckout = {
                    val itemsToSave = currentCartItems
                    if (itemsToSave.isNotEmpty()) {
                        withContext(Dispatchers.IO) {
                            val now = System.currentTimeMillis()
                            itemsToSave.forEach { row ->
                                val fmt = ContainerAndPriceMatcher.formatCurrency(row.totalAmount, row.currency)
                                app.database.measurementLogDao().insert(
                                    MeasurementLogEntity(
                                        category = "PRICE",
                                        label = "${row.itemName} ($fmt)",
                                        weightGrams = row.weightGrams,
                                        tempCelsius = liveSnapshotRef.get().tempCelsius,
                                        note = "Niaga session: $fmt",
                                        loggedAtMs = now,
                                    ),
                                )
                            }
                        }
                        cartItems = emptyList()
                    }
                    itemsToSave.size
                },
                onNavigateTab = { rawTab ->
                    val target = when (rawTab.trim().uppercase(Locale.US)) {
                        "ASSISTANT", "ASISTEN", "CHAT" -> MainTab.ASSISTANT
                        "COCKPIT", "KOKPIT", "SCALE", "TIMBANGAN" -> MainTab.COCKPIT
                        "BARISTA", "BREW", "KOPI", "COFFEE", "TIMEMORE", "V60", "ESPRESSO", "SEDUH" -> MainTab.BARISTA
                        "COMMERCE", "NIAGA", "POS", "HARGA" -> MainTab.COMMERCE
                        "LIBRARY", "PUSTAKA", "NOTES", "CATATAN" -> MainTab.LIBRARY
                        else -> null
                    }
                    if (target != null) {
                        activeTab = target
                        true
                    } else {
                        false
                    }
                },
                visionCoordinatorProvider = {
                    if (app.settingsStore.settings.value.visionEnabled) {
                        app.visionCoordinatorOrNull()
                    } else {
                        null
                    }
                },
                onSendLiveFrame = { jpegBytes, mimeType ->
                    app.agentController.sendLiveVideoFrameAndReport(
                        jpegBytes = jpegBytes,
                        mimeType = mimeType,
                        forceImmediate = true,
                    )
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
                // Always feed live 20 Hz frames into BaristaBrewController so brewing persists across tabs.
                app.baristaController.onTelemetry(frame)
                val brewActive = app.baristaController.state.value.isBrewActive
                val cluster = currentActiveTab.toCluster()
                // Smart laboratory audio beep state machine (isolated from calm Library/Barista tabs & active brews)
                if (!brewActive && ClusterEventPolicy.shouldPlayTelemetryBeep(cluster)) {
                    app.beepEngine.onFrame(
                        weightGrams = frame.weightGrams,
                        isStable = frame.isStable,
                        agentSpeaking = currentAgentSpeaking,
                        nowMs = now,
                    )?.let { beepEv -> app.beepPlayer.play(beepEv) }
                }
                // Feed RAW live sensor weight (never frozen HOLD weight!) so vessel/object detection stays accurate!
                if (app.settingsStore.settings.value.visionEnabled) {
                    app.visionCoordinatorOrNull()?.onScaleReading(frame.weightGrams, frame.isStable, now)
                }
                if (app.recipeRunner.isRecipeActive()) {
                    app.recipeRunner.evaluateLive(frame.weightGrams, frame.temperatureCelsius, computedFlow, now)
                }
                if (currentProactiveEnabled) {
                    val events = app.proactiveEngine.onFrame(
                        weightGrams = frame.weightGrams,
                        tempCelsius = frame.temperatureCelsius,
                        isStable = frame.isStable,
                        flowRateGs = computedFlow,
                        thermalThresholdC = currentThermalThreshold,
                        nowMs = now,
                    )
                    events.forEach { ev ->
                        // Always clear container lock & reset explicit selection when load is removed
                        if (ev is ProactiveEvent.ObjectRemoved) {
                            if (ev.containerRemoved) {
                                app.agentController.setActiveContainer(null)
                            }
                            virtualVessel = null
                            commerceSelectedItemId = 0L
                            app.proactiveEngine.activeItemHint = null
                        }
                        // Safety-critical thermal alerts ALWAYS cross clusters
                        if (ev is ProactiveEvent.ThermalChange && ev.level == ThermalLevel.CRITICAL) {
                            emitBeep(ScaleBeepEvent.THERMAL_CRITICAL)
                        }
                        if (!ClusterEventPolicy.isEventAllowed(cluster, ev)) {
                            return@forEach
                        }
                        when (ev) {
                            is ProactiveEvent.ContainerDetected -> emitBeep(ScaleBeepEvent.CONTAINER_DETECTED)
                            is ProactiveEvent.ZeroDriftWarning -> emitBeep(ScaleBeepEvent.ZERO_DRIFT)
                            is ProactiveEvent.RecipeHint -> emitBeep(ScaleBeepEvent.RECIPE_STEP_DONE)
                            else -> Unit
                        }
                        if (ev is ProactiveEvent.ContainerDetected && ev.shouldAutoTare) {
                            val matchedContainer = ev.matched
                            if (matchedContainer != null) {
                                performTareVerified(matchedContainer, ev.grossGrams)
                            }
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
                    flowSamples = (flowSamples + computedFlow).takeLast(60)
                } else if (now - lastUiPushMs >= 250L) {
                    lastUiPushMs = now
                    latestFrame = frame
                    flowRateGs = computedFlow
                    flowSamples = (flowSamples + computedFlow).takeLast(60)
                }
            }
        } else {
            flowEstimator.reset()
            app.proactiveEngine.reset()
            app.beepEngine.reset()
            virtualVessel = null
            commerceSelectedItemId = 0L
            app.proactiveEngine.activeItemHint = null
            app.agentController.setActiveContainer(null)
            flowRateGs = 0f
            flowSamples = emptyList()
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
        if (showBt) app.transport.stopDiscovery()
        showBt = false
        showCal = false
        showSettings = false
    }

    val pttHaptics = remember(context) { HapticClickEngine(context) }
    var pttHudPhase by remember { mutableStateOf(PttHudPhase.HIDDEN) }
    var pttSourceIsHw by remember { mutableStateOf(false) }
    var pttStartJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var pttHideJob by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    var wasMicCapturing by remember { mutableStateOf(false) }

    DisposableEffect(Unit) {
        onDispose {
            pttStartJob?.cancel()
            pttHideJob?.cancel()
        }
    }

    LaunchedEffect(isMicCapturing) {
        if (wasMicCapturing && !isMicCapturing && pttHudPhase == PttHudPhase.LISTENING) {
            pttHudPhase = PttHudPhase.STOPPED
            pttHideJob?.cancel()
            pttHideJob = scope.launch {
                delay(1_100L)
                if (pttHudPhase == PttHudPhase.STOPPED) pttHudPhase = PttHudPhase.HIDDEN
            }
        }
        wasMicCapturing = isMicCapturing
    }

    val triggerPtt: (Boolean) -> Unit = { fromHardware ->
        if (isMicCapturing || pttStartJob?.isActive == true) {
            pttStartJob?.cancel()
            pttStartJob = null
            pttHaptics.tick(15L)
            if (isMicCapturing) {
                app.agentController.stopVoiceCapture()
            }
            emitBeep(ScaleBeepEvent.PTT_STOP)
            pttHudPhase = PttHudPhase.STOPPED
            pttHideJob?.cancel()
            pttHideJob = scope.launch {
                delay(1_100L)
                if (pttHudPhase == PttHudPhase.STOPPED) pttHudPhase = PttHudPhase.HIDDEN
            }
        } else {
            val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (granted) {
                pttSourceIsHw = fromHardware
                pttHideJob?.cancel()
                pttHaptics.tick(20L)
                pttHudPhase = PttHudPhase.LISTENING
                emitBeep(ScaleBeepEvent.PTT_START)
                pttStartJob?.cancel()
                pttStartJob = scope.launch {
                    delay(140L) // Echo avoidance: open mic right after ~135 ms rising chirp finishes
                    val mode = if (VoiceInteractionMode.fromName(settings.voiceInteractionMode) == VoiceInteractionMode.LIVE_DUPLEX) {
                        ListenMode.REALTIME
                    } else {
                        ListenMode.AUTO
                    }
                    app.agentController.startVoiceCapture(mode)
                    // Safety guard: read live StateFlow values so we never leave composer stuck
                    delay(650L)
                    if (!app.agentController.isMicCapturing.value &&
                        app.agentController.state.value != AgentState.LISTENING &&
                        pttHudPhase == PttHudPhase.LISTENING
                    ) {
                        pttHudPhase = PttHudPhase.HIDDEN
                    }
                }
            } else {
                pttHaptics.alertPulse()
                emitBeep(ScaleBeepEvent.PTT_DENIED)
                pttHudPhase = PttHudPhase.DENIED
                pttHideJob?.cancel()
                pttHideJob = scope.launch {
                    delay(1_800L)
                    if (pttHudPhase == PttHudPhase.DENIED) pttHudPhase = PttHudPhase.HIDDEN
                }
                audioPermLauncher.launch(Manifest.permission.RECORD_AUDIO)
            }
        }
    }

    val toggleMic: () -> Unit = { triggerPtt(false) }

    // Listen for physical GPIO 27 button events from ESP32 (SHORT = PTT, DOUBLE = TARE, LONG = log/event)
    LaunchedEffect(Unit) {
        app.transport.acks.collect { ack ->
            if (ack.command == "BTN" && ack.ok) {
                when (ack.action) {
                    "SHORT" -> {
                        activeTab = MainTab.ASSISTANT
                        triggerPtt(true)
                    }
                    "DOUBLE" -> {
                        // Local TARE already executed directly on ESP32 Core 1
                        Log.i("ScaleMind", "GPIO 27 DOUBLE press -> local TARE executed")
                    }
                    "LONG" -> {
                        Log.i("ScaleMind", "GPIO 27 LONG press event received")
                    }
                }
            }
        }
    }

    val locale = Locale.getDefault()
    val formattedWeight = ScaleFormatting.formatWeight(displayWeight, unit, locale)
    val formattedTemp = liveTemp?.let { ScaleFormatting.formatTemperature(it, locale) }
    val timerSec = timerElapsedMs / 1000L
    val timerFormatted = String.format(Locale.US, "%02d:%02d.%d", timerSec / 60, timerSec % 60, (timerElapsedMs % 1000L) / 100L)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .safeDrawingPadding(),
    ) {
        val layoutSpec = computeAdaptiveLayoutSpec(maxWidth, maxHeight)
        val isLandscape = layoutSpec.mode == WindowLayoutMode.COMPACT_LANDSCAPE ||
            LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
        val navItems = listOf(
            BottomNavItem("assistant", stringResource(R.string.nav_assistant), SkeuoIcons.Assistant),
            BottomNavItem("cockpit", stringResource(R.string.nav_cockpit), SkeuoIcons.Gauge),
            BottomNavItem("barista", stringResource(R.string.nav_barista), SkeuoIcons.CoffeeCup),
            BottomNavItem("commerce", stringResource(R.string.nav_commerce), SkeuoIcons.Store),
            BottomNavItem("library", stringResource(R.string.nav_library), SkeuoIcons.Library),
        )
        val headerClockMode = HeaderClockMode.fromName(settings.headerClockMode)
        val activeTimeConfig = AppTimeConfig(
            timeZoneMode = TimeZoneMode.fromName(settings.timeZoneMode),
            manualOffsetMinutes = settings.timeManualOffsetMinutes,
            use24Hour = settings.timeUse24Hour,
            showSeconds = settings.timeShowSeconds,
            headerClockMode = headerClockMode,
        )
        var headerClockNowMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(headerClockMode, settings.timeShowSeconds) {
            if (headerClockMode == HeaderClockMode.OFF) return@LaunchedEffect
            while (isActive) {
                headerClockNowMs = System.currentTimeMillis()
                delay(AppTimeManager.nextDelayToTickMs(headerClockNowMs, settings.timeShowSeconds))
            }
        }
        val headerLocale = if (DynamicLocaleManager.isIndonesian()) Locale("id", "ID") else Locale.US
        val headerClockText = remember(
            headerClockNowMs,
            headerLocale,
            settings.timeZoneMode,
            settings.timeManualOffsetMinutes,
            settings.timeUse24Hour,
            settings.timeShowSeconds,
            headerClockMode,
        ) {
            AppTimeManager.formatHeaderClock(headerClockNowMs, headerLocale, activeTimeConfig)
        }
        val headerLedColor = when (connState) {
            is ScaleConnectionState.Connected -> if (linkDiagnostics.isStreamStale) colors.ledAmberThermal else colors.ledEmeraldActive
            is ScaleConnectionState.Connecting, is ScaleConnectionState.Reconnecting -> colors.accentCyan
            is ScaleConnectionState.Error -> colors.ledCrimsonAlert
            ScaleConnectionState.Disconnected -> colors.ledAmberThermal
        }
        val mainContentColumn: @Composable (Modifier) -> Unit = { colMod ->
        Column(modifier = colMod) {
            // Minimal Top Instrument Bar (compact height in landscape, proportional clock near ScaleMind)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(layoutSpec.topBarHeight)
                    .padding(horizontal = layoutSpec.contentPaddingH),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(10.dp))
                        .clickable { activeTab = MainTab.COCKPIT }
                        .padding(horizontal = 6.dp, vertical = 3.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    SkeuoLedDot(
                        color = headerLedColor,
                        active = true,
                        size = 8.dp,
                    )
                    if (isLandscape && headerClockText.isNotEmpty()) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.weight(1f, fill = false),
                        ) {
                            Text(
                                text = if (activeTab != MainTab.COCKPIT && isConnected) {
                                    "$formattedWeight ${unit.symbol}"
                                } else {
                                    stringResource(R.string.app_name)
                                },
                                style = SkeuoTypography.cardTitle.copy(fontWeight = FontWeight.Bold, fontSize = 15.sp),
                                color = colors.lcdDigitPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "· $headerClockText",
                                style = SkeuoTypography.microLabel.copy(
                                    fontSize = 11.sp,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = colors.labelEngraved,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    } else {
                        Column(
                            verticalArrangement = Arrangement.spacedBy(1.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Text(
                                text = if (activeTab != MainTab.COCKPIT && isConnected) {
                                    "$formattedWeight ${unit.symbol}"
                                } else {
                                    stringResource(R.string.app_name)
                                },
                                style = SkeuoTypography.cardTitle.copy(
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 16.5.sp,
                                    lineHeight = 18.sp,
                                ),
                                color = colors.lcdDigitPrimary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (headerClockText.isNotEmpty()) {
                                Text(
                                    text = headerClockText,
                                    style = SkeuoTypography.microLabel.copy(
                                        fontSize = 11.sp,
                                        lineHeight = 13.sp,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = colors.labelEngraved,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }
                SkeuoIconButton(
                    icon = SkeuoIcons.Bluetooth,
                    contentDescription = stringResource(R.string.bt_label),
                    onClick = {
                        app.transport.refreshBondedDevices()
                        showBt = true
                    },
                    selected = isConnected,
                    accentColor = headerLedColor,
                    showBadgeDot = true,
                    badgeColor = headerLedColor,
                    size = 40.dp,
                )
                SkeuoIconButton(
                    icon = SkeuoIcons.Calibration,
                    contentDescription = stringResource(R.string.cal_label),
                    onClick = { showCal = true },
                    size = 40.dp,
                )
                SkeuoIconButton(
                    icon = SkeuoIcons.Settings,
                    contentDescription = stringResource(R.string.set_label),
                    onClick = { showSettings = true },
                    size = 40.dp,
                )
            }

            if (settings.connectionAlertsEnabled) {
                val activeConnBanner = connectionBannerEvent ?: if (
                    connState is ScaleConnectionState.Disconnected &&
                    !dismissedNotConnectedOnTab &&
                    (activeTab == MainTab.COCKPIT || activeTab == MainTab.COMMERCE)
                ) {
                    ConnectionAlertEvent(kind = ConnectionAlertKind.NOT_CONNECTED)
                } else {
                    null
                }
                if (activeConnBanner != null && activeConnBanner.kind != ConnectionAlertKind.NONE) {
                    ConnectionNotificationBanner(
                        event = activeConnBanner,
                        onOpenBluetooth = {
                            app.transport.refreshBondedDevices()
                            showBt = true
                        },
                        onRetryConnect = {
                            if (!app.transport.retryLastConnection()) {
                                app.transport.refreshBondedDevices()
                                showBt = true
                            }
                        },
                        onCancelReconnect = {
                            connectionAlertTracker.markManualDisconnect()
                            app.transport.disconnect()
                            connectionBannerEvent = null
                        },
                        onDismiss = {
                            if (activeConnBanner.kind == ConnectionAlertKind.NOT_CONNECTED) {
                                dismissedNotConnectedOnTab = true
                            } else {
                                connectionBannerEvent = null
                            }
                        },
                    )
                }
            }

            val pttHudLabel = when (pttHudPhase) {
                PttHudPhase.LISTENING -> if (pttSourceIsHw) {
                    stringResource(R.string.ptt_hud_listening_hw)
                } else {
                    stringResource(R.string.ptt_hud_listening)
                }
                PttHudPhase.STOPPED -> stringResource(R.string.ptt_hud_stopped)
                PttHudPhase.DENIED -> stringResource(R.string.ptt_hud_denied)
                PttHudPhase.HIDDEN -> ""
            }

            Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                when (activeTab) {
                    MainTab.ASSISTANT -> AssistantScreen(
                        state = agentState,
                        emotion = agentEmotion,
                        backendType = agentBackend,
                        audioLevel = if (pttHudPhase == PttHudPhase.LISTENING) inputLevel else maxOf(inputLevel, outputLevel),
                        isMicCapturing = isMicCapturing,
                        isDuplexActive = isDuplexActive,
                        bargeInEnabled = settings.aiBargeInEnabled,
                        pttHudPhase = pttHudPhase,
                        pttHudLabel = pttHudLabel,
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
                        visionPanelSlot = if (settings.visionEnabled) {
                            {
                                VisionMiniPreviewPanel(
                                    app = app,
                                    rawWeightGrams = liveSnapshotRef.get().weightGrams,
                                    formattedWeight = formattedWeight,
                                    unitSymbol = unit.symbol,
                                    formattedTemp = formattedTemp,
                                    isScaleConnected = isConnected,
                                    isScaleStable = isStable,
                                    pausedForStudio = showVisionStudio,
                                    onOpenStudio = { showVisionStudio = true },
                                    compactLandscape = layoutSpec.mode == WindowLayoutMode.COMPACT_LANDSCAPE,
                                    previewHeight = layoutSpec.visionPreviewHeight,
                                )
                            }
                        } else {
                            null
                        },
                        onProactiveAction = handleProactiveChip,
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
                            var shouldPersist = true
                            when (action) {
                                "prev" -> app.recipeRunner.previousStep()
                                "toggle" -> app.recipeRunner.pauseOrResume()
                                "next" -> app.recipeRunner.nextStep()
                                "scale" -> if (sf != null) app.recipeRunner.setScaleFactor(sf)
                                "complete" -> {
                                    shouldPersist = false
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
                                    shouldPersist = false
                                    val sid = app.recipeRunner.state.value.sessionId
                                    app.recipeRunner.stop()
                                    if (sid > 0L) {
                                        scope.launch(Dispatchers.IO) { app.database.recipeSessionDao().deleteById(sid) }
                                    }
                                }
                            }
                            if (shouldPersist) {
                                scope.launch(Dispatchers.IO) { app.persistActiveRecipeSession() }
                            }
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
                            val isId = DynamicLocaleManager.isIndonesian()
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val json = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty().trim()
                            if (json.isBlank()) {
                                Toast.makeText(
                                    context,
                                    if (isId) "Clipboard kosong. Salin JSON dataset dulu." else "Clipboard is empty. Copy a JSON dataset first.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                scope.launch {
                                    val count = app.importOfflineTrainingJson(json)
                                    val msg = when {
                                        count > 0 && isId -> "$count sampel diimpor & dilatih."
                                        count > 0 -> "$count examples imported & trained."
                                        isId -> "Gagal impor: format JSON tidak valid atau ditolak kebijakan keamanan."
                                        else -> "Import failed: invalid JSON format or blocked by safety policy."
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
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
                        onAbort = {
                            val hadPttActive = isMicCapturing || pttStartJob?.isActive == true || pttHudPhase == PttHudPhase.LISTENING
                            pttStartJob?.cancel()
                            pttStartJob = null
                            app.agentController.abort()
                            if (hadPttActive) {
                                pttHaptics.tick(15L)
                                emitBeep(ScaleBeepEvent.PTT_STOP)
                                pttHudPhase = PttHudPhase.STOPPED
                                pttHideJob?.cancel()
                                pttHideJob = scope.launch {
                                    delay(1_100L)
                                    if (pttHudPhase == PttHudPhase.STOPPED) pttHudPhase = PttHudPhase.HIDDEN
                                }
                            }
                        },
                        onSendText = { txt -> app.agentController.sendText(txt) },
                        onResolveConfirmation = { app.agentController.resolveConfirmation(it) },
                        onReconnectBackend = connectConfiguredAgent,
                        onDismissError = { app.agentController.clearError() },
                        liveSessionInfo = if (agentBackend == AgentBackendType.GEMINI_LIVE && diagnostics.isConnected) {
                            val up = if (diagnostics.connectedAtMs > 0L) {
                                formatDurationMmSs(((liveTickNowMs - diagnostics.connectedAtMs) / 1000L).coerceAtLeast(0L))
                            } else "00:00"
                            val idleLeft = if (diagnostics.lastActivityAtMs > 0L) {
                                (120L - ((liveTickNowMs - diagnostics.lastActivityAtMs) / 1000L).coerceAtLeast(0L)).coerceAtLeast(0L)
                            } else null
                            val rtt = if (diagnostics.lastLatencyMs > 0L) " | ${diagnostics.lastLatencyMs} ms" else ""
                            val goAway = diagnostics.goAwayTimeLeft?.let { " | End $it" }.orEmpty()
                            val idleTxt = idleLeft?.let { " | Idle ${formatDurationMmSs(it)}" }.orEmpty()
                            "${diagnostics.model} | $up$rtt | ${diagnostics.activeToolCount}/${diagnostics.totalToolCount}$idleTxt$goAway"
                        } else null,
                        liveSessionWarning = !diagnostics.goAwayTimeLeft.isNullOrBlank() || (
                            agentBackend == AgentBackendType.GEMINI_LIVE &&
                                diagnostics.isConnected &&
                                diagnostics.lastActivityAtMs > 0L &&
                                ((liveTickNowMs - diagnostics.lastActivityAtMs) / 1000L) >= 90L
                            ),
                        onOpenLiveInfo = { showAssistantLiveInfo = true },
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
                        onSavePricesFromReply = { replyText ->
                            val extracted = ContainerAndPriceMatcher.extractPriceEntriesFromText(replyText)
                            if (extracted.isNotEmpty()) {
                                scope.launch(Dispatchers.IO) {
                                    val now = System.currentTimeMillis()
                                    extracted.forEach { item ->
                                        val existing = app.database.itemPriceDao().getByKey(item.itemKey)
                                        app.database.itemPriceDao().upsert(
                                            ItemPriceEntity(
                                                id = existing?.id ?: 0,
                                                itemKey = item.itemKey,
                                                displayName = item.displayName,
                                                aliasesCsv = existing?.aliasesCsv.orEmpty(),
                                                pricePerBaseUnit = item.pricePerBaseUnit,
                                                baseUnitGrams = item.baseUnitGrams,
                                                baseUnitLabel = item.baseUnitLabel,
                                                currency = item.currency,
                                                typicalUnitWeightG = existing?.typicalUnitWeightG,
                                                useCount = (existing?.useCount ?: 0) + 1,
                                                updatedAtMs = now,
                                            ),
                                        )
                                    }
                                    app.agentController.notifyMemoryContextUpdated("prices:${extracted.size}")
                                }
                            }
                            extracted.size
                        },
                        onSaveNote = { editId, title, body, category, attachLive ->
                            val isId = DynamicLocaleManager.isIndonesian()
                            scope.launch(Dispatchers.IO) {
                                val now = System.currentTimeMillis()
                                if (editId != null) {
                                    app.database.agentNoteDao().update(editId, title, body, category, now)
                                } else {
                                    val snap = liveSnapshotRef.get()
                                    val w = if (attachLive && snap.connected && snap.weightGrams >= 1.0f) snap.weightGrams else null
                                    val t = if (attachLive && snap.connected && snap.weightGrams >= 1.0f) snap.tempCelsius else null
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
                                app.agentController.notifyMemoryContextUpdated("note:$title")
                            }
                            Toast.makeText(
                                context,
                                if (isId) "Catatan '$title' tersimpan di Pustaka." else "Note '$title' saved to Library.",
                                Toast.LENGTH_SHORT,
                            ).show()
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
                            flowSamples = flowSamples,
                            isStable = isStable,
                            isConnected = isConnected,
                            isHeld = isHeld,
                            timerFormatted = timerFormatted,
                            timerRunning = timerRunning,
                            activeContainerLabel = activeContainer?.let { "${it.name} (${String.format(Locale.US, "%.1fg", it.tareWeightGrams)})" },
                            onClearActiveContainer = {
                                app.proactiveEngine.clearActiveContainer()
                                app.agentController.setActiveContainer(null)
                            },
                            snapshotCount = maxOf(snapshotTotalCount, snapshotLogs.size),
                            snapshotFeedback = snapshotFeedback,
                            snapshotFeedbackIsError = snapshotFeedbackIsError,
                            onOpenHistorySheet = { showSnapshotSheet = true },
                            recentLogs = snapshotLogs,
                            onTare = { performTareVerified(null, liveWeight) },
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
                            onSaveLog = saveSnapshotWithFeedback,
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

                    MainTab.BARISTA -> BaristaScreen(
                        controller = app.baristaController,
                        database = app.database,
                        isConnected = isConnected,
                        onOpenBluetoothManager = { showBt = true },
                        onAskAiPrompt = { prompt ->
                            activeTab = MainTab.ASSISTANT
                            app.agentController.sendText(prompt)
                        },
                        modifier = Modifier.fillMaxSize(),
                    )

                    MainTab.COMMERCE -> CommerceScreen(
                        isScaleConnected = isConnected,
                        liveNetWeightGrams = commerceNetWeightGrams,
                        liveRawWeightGrams = liveWeight,
                        unitSymbol = "g",
                        activeContainer = activeContainer,
                        virtualVessel = virtualVessel,
                        unlockedContainerHint = unlockedContainerHint,
                        selectedItemId = commerceSelectedItemId,
                        lastUsedItemName = lastUsedCommerceItemName,
                        showItemPickerSheet = showCommerceItemPicker,
                        showVesselPickerSheet = showCommerceVesselPicker,
                        itemPrices = itemPrices,
                        containers = containers,
                        cartItems = cartItems,
                        priceLogs = priceLogs,
                        priceLogTotalCount = priceTotalCount,
                        onSelectItem = { item ->
                            commerceSelectedItemId = item?.id ?: 0L
                            app.proactiveEngine.activeItemHint = item?.displayName
                            if (item != null) {
                                lastUsedCommerceItemName = item.displayName
                                if (isConnected && isStable) {
                                    app.proactiveEngine.forceEvaluateCurrent(
                                        weightGrams = commerceNetWeightGrams,
                                        tempCelsius = liveTemp,
                                        isStable = true,
                                        flowRateGs = flowRateGs,
                                    )?.let { ev ->
                                        if (ClusterEventPolicy.isEventAllowed(AppCluster.COMMERCE, ev)) {
                                            ProactiveCardBuilder.build(ev, DynamicLocaleManager.isIndonesian())?.let { card ->
                                                app.agentController.presentProactiveCard(card)
                                            }
                                        }
                                    }
                                }
                            }
                        },
                        onSelectVirtualVessel = { vessel ->
                            virtualVessel = vessel
                            if (vessel != null && isConnected) {
                                val netG = (liveWeight - vessel.tareWeightGrams).coerceAtLeast(0f)
                                val msg = if (DynamicLocaleManager.isIndonesian()) {
                                    "Potong wadah '${vessel.name}' (-${ScaleFormatting.formatCommerceWeight(vessel.tareWeightGrams)}) → Neto ${ScaleFormatting.formatCommerceWeight(netG)}"
                                } else {
                                    "Deducted '${vessel.name}' (-${ScaleFormatting.formatCommerceWeight(vessel.tareWeightGrams)}) → Net ${ScaleFormatting.formatCommerceWeight(netG)}"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        onSetItemPickerVisible = { showCommerceItemPicker = it },
                        onSetVesselPickerVisible = { showCommerceVesselPicker = it },
                        onCopyPriceHistory = {
                            val isId = DynamicLocaleManager.isIndonesian()
                            val effTotal = maxOf(priceTotalCount, priceLogs.size)
                            val summary = buildString {
                                appendLine(if (isId) "Rekap Riwayat Niaga ScaleMind" else "ScaleMind Commerce Recap")
                                priceLogs.take(50).forEachIndexed { idx, row ->
                                    val seq = (effTotal - idx).coerceAtLeast(1)
                                    val ts = HistoryFormatters.formatTimestamp(row.loggedAtMs)
                                    appendLine("#$seq [$ts] ${row.label} (${ScaleFormatting.formatCommerceWeight(row.weightGrams)})")
                                }
                            }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("scalemind_niaga_history.txt", summary))
                            Toast.makeText(
                                context,
                                if (isId) "Rekap niaga disalin." else "Commerce recap copied.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onDeletePriceLog = { id ->
                            scope.launch(Dispatchers.IO) { app.database.measurementLogDao().deleteById(id) }
                        },
                        onManualTare = {
                            performTareVerified(null, liveWeight)
                        },
                        onAddCartItem = { name, w, total, curr ->
                            cartItems = cartItems + CommerceCartItem(cartIdGen++, name, w, total, curr)
                            lastUsedCommerceItemName = name
                            commerceSelectedItemId = 0L
                            app.proactiveEngine.activeItemHint = null
                            app.agentController.dismissProactiveCard()
                        },
                        onRemoveCartItem = { id ->
                            cartItems = cartItems.filterNot { it.id == id }
                        },
                        onClearCart = { cartItems = emptyList() },
                        onCopyCartReceipt = {
                            val isId = DynamicLocaleManager.isIndonesian()
                            val subtotal = cartItems.sumOf { it.totalAmount }
                            val text = buildString {
                                appendLine(if (isId) "Struk Niaga ScaleMind" else "ScaleMind Receipt")
                                cartItems.forEachIndexed { idx, row ->
                                    appendLine(
                                        "${idx + 1}. ${row.itemName} (${ScaleFormatting.formatCommerceWeight(row.weightGrams)}) = ${
                                            ContainerAndPriceMatcher.formatCurrency(row.totalAmount, row.currency)
                                        }",
                                    )
                                }
                                append("TOTAL = ${ContainerAndPriceMatcher.formatCurrency(subtotal, "IDR")}")
                            }
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("scalemind_receipt.txt", text))
                            Toast.makeText(
                                context,
                                if (isId) "Struk disalin ke clipboard." else "Receipt copied to clipboard.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onCommitCartToLog = {
                            val itemsToSave = cartItems
                            val isId = DynamicLocaleManager.isIndonesian()
                            scope.launch {
                                val res = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val now = System.currentTimeMillis()
                                        itemsToSave.forEach { row ->
                                            val fmt = ContainerAndPriceMatcher.formatCurrency(row.totalAmount, row.currency)
                                            app.database.measurementLogDao().insert(
                                                MeasurementLogEntity(
                                                    category = "PRICE",
                                                    label = "${row.itemName} ($fmt)",
                                                    weightGrams = row.weightGrams,
                                                    tempCelsius = liveSnapshotRef.get().tempCelsius,
                                                    note = "Niaga session: $fmt",
                                                    loggedAtMs = now,
                                                ),
                                            )
                                        }
                                    }
                                }
                                res.onSuccess {
                                    cartItems = emptyList()
                                    Toast.makeText(
                                        context,
                                        if (isId) "${itemsToSave.size} item disimpan ke Riwayat." else "${itemsToSave.size} items saved to History.",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }.onFailure { err ->
                                    Toast.makeText(
                                        context,
                                        if (isId) "Gagal menyimpan sesi: ${err.message}" else "Failed to save session: ${err.message}",
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        onSaveItemPrice = { editId, name, amount, baseLabel ->
                            val isId = DynamicLocaleManager.isIndonesian()
                            val baseG = when (baseLabel) {
                                "ons", "100g" -> ContainerAndPriceMatcher.GRAMS_PER_ONS_ID
                                "g" -> 1f
                                else -> ContainerAndPriceMatcher.GRAMS_PER_KG
                            }
                            val key = PatternLearnerEngine.normalizeKey(name)
                            val now = System.currentTimeMillis()
                            scope.launch {
                                withContext(Dispatchers.IO) {
                                    if (editId != null && editId > 0L) {
                                        app.database.itemPriceDao().updatePrice(editId, key, name, amount, baseG, baseLabel, now)
                                    } else {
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
                                }
                                Toast.makeText(
                                    context,
                                    if (isId) "Harga '$name' tersimpan." else "Price '$name' saved.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onDeleteItemPrice = { id ->
                            scope.launch(Dispatchers.IO) { app.database.itemPriceDao().deleteById(id) }
                        },
                        onSaveContainer = { editId, name, manualTareG, autoTareOpt ->
                            val isId = DynamicLocaleManager.isIndonesian()
                            val snap = liveSnapshotRef.get()
                            val tareToSave = manualTareG ?: liveWeight
                            if (editId == null && (!snap.connected || tareToSave < 5.0f)) {
                                Toast.makeText(
                                    context,
                                    if (isId) "Gagal: hubungkan timbangan & taruh wadah (>= 5g)." else "Failed: connect scale & place vessel (>= 5g).",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else if (tareToSave < 5.0f) {
                                Toast.makeText(
                                    context,
                                    if (isId) "Berat wadah minimal 5 g." else "Vessel weight must be at least 5 g.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                val key = PatternLearnerEngine.normalizeKey(name)
                                val tol = ContainerAndPriceMatcher.computeToleranceGrams(tareToSave)
                                val now = System.currentTimeMillis()
                                scope.launch {
                                    withContext(Dispatchers.IO) {
                                        if (editId != null && editId > 0L) {
                                            app.database.containerProfileDao().updateProfile(
                                                id = editId,
                                                containerKey = key,
                                                name = name,
                                                tareWeightGrams = tareToSave,
                                                toleranceGrams = tol,
                                                autoTareEnabled = autoTareOpt ?: false,
                                                lastUsedMs = now,
                                            )
                                        } else {
                                            val existing = app.database.containerProfileDao().getByKey(key)
                                            app.database.containerProfileDao().upsert(
                                                ContainerProfileEntity(
                                                    id = existing?.id ?: 0,
                                                    containerKey = key,
                                                    name = name,
                                                    tareWeightGrams = tareToSave,
                                                    toleranceGrams = tol,
                                                    autoTareEnabled = autoTareOpt ?: existing?.autoTareEnabled ?: false,
                                                    useCount = (existing?.useCount ?: 0) + 1,
                                                    lastUsedMs = now,
                                                    source = "USER",
                                                ),
                                            )
                                        }
                                    }
                                    Toast.makeText(
                                        context,
                                        if (isId) "Wadah '$name' tersimpan (%.1f g).".format(Locale.US, tareToSave) else "Vessel '$name' saved (%.1f g).".format(Locale.US, tareToSave),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                            }
                        },
                        onTareWithContainer = { vessel ->
                            performTareVerified(vessel, liveWeight)
                        },
                        onClearActiveContainer = {
                            app.proactiveEngine.clearActiveContainer()
                            app.agentController.setActiveContainer(null)
                        },
                        onToggleContainerAutoTare = { id, enabled ->
                            scope.launch(Dispatchers.IO) { app.database.containerProfileDao().updateAutoTare(id, enabled) }
                        },
                        onDeleteContainer = { id ->
                            scope.launch(Dispatchers.IO) { app.database.containerProfileDao().deleteById(id) }
                        },
                    )

                    MainTab.LIBRARY -> LibraryScreen(
                        notes = notes,
                        memories = memories,
                        patterns = patterns,
                        logs = recentLogs,
                        totalLogCount = totalLogCount,
                        snapshotLogs = snapshotLogs,
                        snapshotTotalCount = snapshotTotalCount,
                        priceLogs = priceLogs,
                        priceTotalCount = priceTotalCount,
                        otherLogs = otherLogs,
                        otherTotalCount = otherTotalCount,
                        initialSubTab = libraryInitialSubTab,
                        isScaleConnected = isConnected,
                        liveWeightLabel = "$formattedWeight ${unit.symbol}",
                        liveTempLabel = formattedTemp,
                        visionTrainingSlot = {
                            VisionTrainingSection(
                                app = app,
                                onOpenStudio = { showVisionStudio = true },
                            )
                        },
                        trainerStats = trainerStats,
                        availableIntents = availableIntents,
                        learnedExamples = learnedExamples,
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
                                }
                            }
                        },
                        onTogglePinNote = { id, pinned ->
                            scope.launch(Dispatchers.IO) { app.database.agentNoteDao().updatePin(id, pinned, System.currentTimeMillis()) }
                        },
                        onDeleteNote = { id ->
                            scope.launch(Dispatchers.IO) { app.database.agentNoteDao().deleteById(id) }
                        },
                        onStartRecipe = { note ->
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
                            activeTab = MainTab.ASSISTANT
                        },
                        onAskAiAboutNote = { note ->
                            activeTab = MainTab.ASSISTANT
                            val prompt = if (DynamicLocaleManager.isIndonesian()) {
                                "Berdasarkan catatan '${note.title}': ${note.body}"
                            } else {
                                "Based on note '${note.title}': ${note.body}"
                            }
                            app.agentController.sendText(prompt)
                        },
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
                            scope.launch(Dispatchers.IO) { app.database.agentMemoryDao().updatePin(id, pinned, System.currentTimeMillis()) }
                        },
                        onDeleteMemory = { id ->
                            scope.launch(Dispatchers.IO) { app.database.agentMemoryDao().deleteById(id) }
                        },
                        onDeleteLog = { id ->
                            scope.launch(Dispatchers.IO) { app.database.measurementLogDao().deleteById(id) }
                        },
                        onCopySnapshotDetail = copySnapshotDetail,
                        onAskAiAboutSnapshot = askAiAboutSnapshot,
                        onTeachOfflineAi = { phrase, intentName ->
                            scope.launch {
                                val ok = app.teachOfflineIntent(phrase, intentName)
                                Toast.makeText(
                                    context,
                                    if (ok) {
                                        if (DynamicLocaleManager.isIndonesian()) "Frasa disimpan & model offline dilatih." else "Phrase saved & model retrained."
                                    } else {
                                        if (DynamicLocaleManager.isIndonesian()) "Ditolak kebijakan keamanan." else "Rejected by safety policy."
                                    },
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onUpdateOfflineExample = { existing, newPhrase, newIntent ->
                            scope.launch {
                                val ok = app.updateOfflineExample(existing, newPhrase, newIntent)
                                Toast.makeText(
                                    context,
                                    if (ok) {
                                        if (DynamicLocaleManager.isIndonesian()) "Frasa diperbarui & dilatih ulang." else "Phrase updated & retrained."
                                    } else {
                                        if (DynamicLocaleManager.isIndonesian()) "Gagal memperbarui (ditolak kebijakan keamanan)." else "Update failed (blocked by safety policy)."
                                    },
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onDeleteOfflineExample = { entity ->
                            scope.launch {
                                app.deleteOfflineExample(entity)
                                Toast.makeText(
                                    context,
                                    if (DynamicLocaleManager.isIndonesian()) "Frasa dihapus & model dilatih ulang." else "Phrase deleted & model retrained.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                        onDiagnoseOfflinePhrase = { phrase ->
                            app.offlineTrainer.diagnose(phrase, DynamicLocaleManager.activeLanguageTag())
                        },
                        onExportOfflineAi = {
                            val json = app.offlineTrainer.exportUserExamplesJson()
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            cm.setPrimaryClip(ClipData.newPlainText("scalemind_offline_training.json", json))
                            Toast.makeText(
                                context,
                                if (DynamicLocaleManager.isIndonesian()) "Dataset JSON disalin." else "JSON copied.",
                                Toast.LENGTH_SHORT,
                            ).show()
                        },
                        onImportOfflineAi = {
                            val isId = DynamicLocaleManager.isIndonesian()
                            val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val json = cm.primaryClip?.getItemAt(0)?.text?.toString().orEmpty().trim()
                            if (json.isBlank()) {
                                Toast.makeText(
                                    context,
                                    if (isId) "Clipboard kosong. Salin JSON dataset dulu." else "Clipboard is empty. Copy a JSON dataset first.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                scope.launch {
                                    val count = app.importOfflineTrainingJson(json)
                                    val msg = when {
                                        count > 0 && isId -> "$count sampel diimpor & dilatih."
                                        count > 0 -> "$count examples imported & trained."
                                        isId -> "Gagal impor: format JSON tidak valid atau ditolak kebijakan keamanan."
                                        else -> "Import failed: invalid JSON format or blocked by safety policy."
                                    }
                                    Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onResetOfflineAi = {
                            scope.launch {
                                app.resetOfflineTrainerToSeed()
                                Toast.makeText(
                                    context,
                                    if (DynamicLocaleManager.isIndonesian()) "Model direset ke seed." else "Model reset to seed.",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        },
                    )
                }
            }

            // Global Cross-Cluster Proactive Banner strictly gated by ClusterEventPolicy
            val activeCard = proactiveCard
            if (
                activeTab != MainTab.ASSISTANT &&
                activeCard != null &&
                ClusterEventPolicy.isCardAllowed(activeTab.toCluster(), activeCard.kind, activeCard.isCritical)
            ) {
                GlobalProactiveBanner(
                    card = activeCard,
                    onAction = handleProactiveChip,
                )
            }

            // 4-Cluster Bottom Navigation Bar (portrait / narrow split-screen only; landscape/tablet uses SkeuoNavigationRail)
            if (!layoutSpec.useNavRail) {
                SkeuoBottomNavBar(
                    items = navItems,
                    selectedIndex = activeTab.ordinal,
                    onSelect = { idx -> activeTab = MainTab.entries[idx] },
                    compact = layoutSpec.compactVertical,
                )
            }
        }
        }

        if (layoutSpec.useNavRail) {
            Row(modifier = Modifier.fillMaxSize()) {
                SkeuoNavigationRail(
                    items = navItems,
                    selectedIndex = activeTab.ordinal,
                    onSelect = { idx -> activeTab = MainTab.entries[idx] },
                    railWidth = layoutSpec.navRailWidth,
                )
                mainContentColumn(Modifier.weight(1f).fillMaxSize())
            }
        } else {
            mainContentColumn(Modifier.fillMaxSize())
        }

        if (showBt) {
            val hasBtPermsNow = BluetoothPermissionHelper.hasAllPermissions(context)
            BluetoothManagerScreen(
                connectionState = connState,
                devices = devices,
                isScanning = isScanning,
                isBtAvailable = app.transport.isBluetoothAvailable(),
                isBtEnabled = isBtEnabled,
                hasBtPermissions = hasBtPermsNow,
                isPermPermanentlyDenied = btPermAskedOnce && !hasBtPermsNow && btPermPermanentlyDenied,
                isLocationReady = app.transport.isLocationReady(),
                diagnostics = linkDiagnostics,
                scanError = scanError,
                lastConnectedScale = lastConnectedScale,
                autoConnectLastScale = settings.autoConnectLastScale,
                onRefreshSystemState = {
                    app.transport.refreshSystemState()
                    if (BluetoothPermissionHelper.hasAllPermissions(context)) {
                        btPermPermanentlyDenied = false
                    }
                },
                onRequestBtPermissions = {
                    btPermLauncher.launch(BluetoothPermissionHelper.requiredPermissions().toTypedArray())
                },
                onOpenAppSettings = {
                    runCatching {
                        val intent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", context.packageName, null)
                        }
                        context.startActivity(intent)
                    }
                },
                onEnableBluetooth = {
                    runCatching {
                        btEnableLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
                    }.onFailure {
                        runCatching { context.startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS)) }
                    }
                },
                onOpenLocationSettings = {
                    runCatching { context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }
                },
                onStartScan = { includeClassic -> app.transport.startDiscovery(includeClassicImmediately = includeClassic) },
                onStopScan = { app.transport.stopDiscovery() },
                onConnectSmart = { dev -> app.transport.connectSmart(dev) },
                onConnectSpp = { addr, name -> app.transport.connectSpp(addr, name) },
                onConnectBle = { addr, name -> app.transport.connectBle(addr, name) },
                onRetryLast = { app.transport.retryLastConnection() },
                onForgetLast = {
                    app.settingsStore.clearLastConnectedScale()
                    app.transport.setPreferredDevice(null, null, null)
                },
                onAutoConnectToggle = { enabled -> app.settingsStore.setAutoConnectLastScale(enabled) },
                onDisconnect = {
                    connectionAlertTracker.markManualDisconnect()
                    app.transport.disconnect()
                },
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

        if (showSnapshotSheet) {
            SnapshotHistorySheet(
                logs = snapshotLogs,
                totalCount = snapshotTotalCount,
                onCopySummary = {
                    val isId = DynamicLocaleManager.isIndonesian()
                    val effTotal = maxOf(snapshotTotalCount, snapshotLogs.size)
                    val summary = buildString {
                        appendLine(if (isId) "Riwayat Snapshot ScaleMind" else "ScaleMind Snapshot History")
                        snapshotLogs.take(30).forEachIndexed { idx, row ->
                            val seq = (effTotal - idx).coerceAtLeast(1)
                            val ts = HistoryFormatters.formatTimestamp(row.loggedAtMs)
                            val meta = SnapshotMetadataCodec.decode(row.note)
                            val tempPart = row.tempCelsius?.let { String.format(Locale.US, " · %.1f°C", it) }.orEmpty()
                            val timerPart = meta.timerFormatted?.let { " · $it" }.orEmpty()
                            appendLine("#$seq [$ts] %.2f g$tempPart$timerPart".format(Locale.US, row.weightGrams))
                        }
                    }
                    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    cm.setPrimaryClip(ClipData.newPlainText("scalemind_snapshots.txt", summary))
                    Toast.makeText(
                        context,
                        if (isId) "Ringkasan disalin." else "Summary copied.",
                        Toast.LENGTH_SHORT,
                    ).show()
                },
                onCopyDetail = copySnapshotDetail,
                onAskAiSnapshot = askAiAboutSnapshot,
                onDeleteLog = { id ->
                    scope.launch(Dispatchers.IO) { app.database.measurementLogDao().deleteById(id) }
                },
                onOpenFullLibrary = {
                    libraryInitialSubTab = 2
                    activeTab = MainTab.LIBRARY
                },
                onDismiss = { showSnapshotSheet = false },
            )
        }

        if (showAssistantLiveInfo) {
            GeminiLiveInfoSheet(
                agentState = agentState,
                diagnostics = diagnostics,
                tokenUsage = tokenUsage,
                onReconnect = connectConfiguredAgent,
                onDismiss = { showAssistantLiveInfo = false },
            )
        }

        if (showSettings) {
            SettingsOverlayScreen(
                settings = settings,
                settingsStore = app.settingsStore,
                credentialStore = app.credentialStore,
                catalogCache = app.agentController.modelCatalogCache,
                agentState = agentState,
                agentLastError = agentError,
                tokenUsage = tokenUsage,
                diagnostics = diagnostics,
                onTestAgentConnection = { cfg -> app.agentController.testConnection(cfg) },
                onDisconnectAgent = { app.agentController.disconnect() },
                onResetTokenUsage = { app.agentController.resetTokenUsage() },
                onReconnectAgent = connectConfiguredAgent,
                onSendScaleCommand = { cmd -> scope.launch { app.transport.sendCommand(cmd) } },
                onLanguageChanged = {
                    app.agentController.syncLanguage()
                    app.recipeRunner.setLanguage(DynamicLocaleManager.isIndonesian())
                },
                onTestBeep = {
                    app.beepPlayer.play(ScaleBeepEvent.STABLE_LOCK)
                },
                onClearChat = {
                    app.agentController.clearTranscript()
                    scope.launch(Dispatchers.IO) { app.database.agentMessageDao().clearAll() }
                },
                offlineTtsStatus = offlineTtsStatus,
                offlineVoices = offlineVoices,
                onTestOfflineVoice = { app.agentController.previewOfflineTts() },
                onRefreshOfflineVoices = { app.agentController.refreshOfflineVoices(forceApply = true) },
                onOpenVisionStudio = { showVisionStudio = true },
                onClose = { showSettings = false },
            )
        }
    }

    if (showVisionStudio) {
        VisionStudioScreen(
            app = app,
            rawWeightGrams = liveSnapshotRef.get().weightGrams,
            isScaleConnected = isConnected,
            isScaleStable = isStable,
            onClose = { showVisionStudio = false },
        )
    }
}

/**
 * Sends TARE and awaits ACK (up to 900 ms) so activeContainer is never falsely locked if link drops.
 */
private suspend fun sendTareAndAwaitOk(transport: com.scalemind.core.scalelink.transport.ScaleTransportManager): Boolean =
    coroutineScope {
        val waiter = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(900L) {
                transport.acks.first { it.command == "TARE" }
            }
        }
        val sent = transport.sendCommand(ScaleCommand.Tare)
        if (!sent) {
            waiter.cancel()
            return@coroutineScope false
        }
        val ack: AckFrame? = waiter.await()
        ack?.ok == true
    }

private fun settingsStoreSaveLastScale(app: ScaleMindApplication, address: String, name: String, mode: String) {
    app.settingsStore.saveLastConnectedScale(address = address, name = name, mode = mode)
}
