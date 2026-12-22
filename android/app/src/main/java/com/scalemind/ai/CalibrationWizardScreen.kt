package com.scalemind.ai

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scalemind.core.scalelink.calibration.CalibrationAccuracyMath
import com.scalemind.core.scalelink.calibration.CalibrationHealth
import com.scalemind.core.scalelink.protocol.AckFrame
import com.scalemind.core.scalelink.protocol.FilterPreset
import com.scalemind.core.scalelink.protocol.LoadCellType
import com.scalemind.core.scalelink.protocol.ScaleCommand
import com.scalemind.core.scalelink.transport.ScaleConnectionState
import com.scalemind.core.scalelink.transport.ScaleTransportManager
import com.scalemind.core.ui.components.RecessedBezelBox
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.settings.ScaleSettingsStore
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.core.ui.time.AppTimeManager
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

private val CAPACITY_PRESETS_G = listOf(500f, 1000f, 2000f, 5000f, 10_000f, 20_000f, 50_000f, 150_000f)
private val TEMP_PRESETS_C = listOf(0.0f, 25.0f, 100.0f)

private const val TAB_STATUS = 0
private const val TAB_PREP = 1
private const val TAB_ZERO = 2
private const val TAB_SPAN = 3
private const val TAB_VERIFY = 4
private const val TAB_ADVANCED = 5

@Composable
fun CalibrationWizardScreen(
    transport: ScaleTransportManager,
    settingsStore: ScaleSettingsStore,
    onOpenBluetoothManager: () -> Unit,
    onClose: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    val settings by settingsStore.settings.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val connState by transport.connectionState.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val latestFrame by transport.telemetry.collectAsStateWithLifecycle(initialValue = null, context = Dispatchers.Main.immediate)
    val lastAck by transport.lastAck.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)

    val isConnected = connState is ScaleConnectionState.Connected
    val liveWeight = if (isConnected) (latestFrame?.weightGrams ?: 0f) else 0f
    val liveTemp = if (isConnected) latestFrame?.temperatureCelsius else null
    val isStable = isConnected && latestFrame?.isStable == true

    var activeTab by rememberSaveable { mutableIntStateOf(TAB_STATUS) }
    var isBusy by remember { mutableStateOf(false) }
    var feedbackMsg by rememberSaveable { mutableStateOf<String?>(null) }
    var feedbackIsError by rememberSaveable { mutableStateOf(false) }
    var confirmReset by remember { mutableStateOf(false) }

    // Prep checklist
    var chkSurface by rememberSaveable { mutableStateOf(false) }
    var chkEmpty by rememberSaveable { mutableStateOf(false) }
    var chkDraft by rememberSaveable { mutableStateOf(false) }
    var chkWarmup by rememberSaveable { mutableStateOf(false) }

    // Live device / NVS v3 diagnostics state
    var fwVersion by rememberSaveable { mutableStateOf<String?>(null) }
    var nvsStatus by rememberSaveable { mutableStateOf(settings.lastCalNvsStatus.ifEmpty { null }) }
    var calFlags by rememberSaveable { mutableStateOf<Int?>(null) }
    var calCount by rememberSaveable { mutableStateOf<Int?>(null) }
    var zeroOffset by rememberSaveable { mutableStateOf(settings.lastCalZeroOffset.takeIf { it != 0L }) }
    var prevZeroOffset by rememberSaveable { mutableStateOf<Long?>(null) }
    var scaleFactor by rememberSaveable { mutableStateOf(settings.lastCalScaleFactor.takeIf { it > 0f }) }
    var tempCalRef by rememberSaveable { mutableStateOf<Float?>(null) }
    var tempOffset by rememberSaveable { mutableStateOf<Float?>(null) }
    var kTemp by rememberSaveable { mutableStateOf<Float?>(null) }
    var hx711Ready by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var tempOk by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var rawAdc by rememberSaveable { mutableStateOf<Long?>(null) }
    var spsHz by rememberSaveable { mutableStateOf<Float?>(null) }
    var noiseRmsG by rememberSaveable { mutableStateOf<Float?>(null) }
    var p2pAdc by rememberSaveable { mutableStateOf<Long?>(null) }
    var heapFreeBytes by rememberSaveable { mutableStateOf<Long?>(null) }
    var partition by rememberSaveable { mutableStateOf<String?>(null) }
    var isOverload by rememberSaveable { mutableStateOf(false) }
    var isSaturated by rememberSaveable { mutableStateOf(false) }
    var rateHz by rememberSaveable { mutableStateOf<Int?>(null) }
    var uptimeS by rememberSaveable { mutableStateOf<Long?>(null) }

    // Active loadcell configuration mirrored in UI editors
    var cfgTypeId by rememberSaveable { mutableIntStateOf(settings.lastCalLoadCellType) }
    var cfgCapText by rememberSaveable { mutableStateOf(formatNumCompact(settings.lastCalCapacityG)) }
    var cfgResText by rememberSaveable { mutableStateOf("0.02") }
    var cfgFilterId by rememberSaveable { mutableIntStateOf(FilterPreset.BALANCED.wireId) }
    var cfgAztText by rememberSaveable { mutableStateOf("0.08") }
    var cfgDeadbandText by rememberSaveable { mutableStateOf("0.05") }
    var cfgKTempText by rememberSaveable { mutableStateOf("0.0") }
    var cfgOverloadText by rememberSaveable { mutableStateOf("105") }
    var cfgMvText by rememberSaveable { mutableStateOf("1.0") }

    // Reference mass / temp inputs
    var refMassText by rememberSaveable { mutableStateOf("500") }
    var verifyMassText by rememberSaveable { mutableStateOf("500") }
    var refTempText by rememberSaveable { mutableStateOf("25.0") }
    var zeroCaptured by rememberSaveable { mutableStateOf(false) }
    var spanCaptured by rememberSaveable { mutableStateOf(false) }

    val activeCapG = cfgCapText.replace(',', '.').toFloatOrNull()?.takeIf { it >= 50f } ?: 5000f
    val activeResG = cfgResText.replace(',', '.').toFloatOrNull()?.takeIf { it > 0f } ?: 0.01f

    fun applyAck(ack: AckFrame) {
        ack.firmwareVersion?.let { fwVersion = it }
        ack.nvsStatus?.let { nvsStatus = it }
        ack.calFlags?.let { calFlags = it }
        ack.calCount?.let { calCount = it }
        ack.zeroOffset?.let { zeroOffset = it }
        ack.scaleFactor?.let { scaleFactor = it }
        ack.tempCalRef?.let { tempCalRef = it }
        ack.tempOffsetCelsius?.let { tempOffset = it }
        ack.thermalDriftCoeff?.let {
            kTemp = it
            cfgKTempText = String.format(Locale.US, "%.4f", it)
        }
        ack.hx711Ready?.let { hx711Ready = it }
        ack.tempOk?.let { tempOk = it }
        ack.rawAdc?.let { rawAdc = it }
        ack.spsHz?.let { spsHz = it }
        ack.noiseRmsGrams?.let { noiseRmsG = it }
        ack.p2pAdc?.let { p2pAdc = it }
        ack.heapFreeBytes?.let { heapFreeBytes = it }
        ack.partition?.let { partition = it }
        ack.overload?.let { isOverload = it }
        ack.saturated?.let { isSaturated = it }
        ack.rateHz?.let { rateHz = it }
        ack.uptimeSeconds?.let { uptimeS = it }
        ack.loadCellType?.let { cfgTypeId = it }
        ack.filterPreset?.let { cfgFilterId = it }
        ack.capacityGrams?.let { cfgCapText = formatNumCompact(it) }
        ack.readabilityGrams?.let { cfgResText = String.format(Locale.US, "%.3f", it).trimEnd('0').trimEnd('.') }
        ack.aztBandGrams?.let { cfgAztText = String.format(Locale.US, "%.3f", it).trimEnd('0').trimEnd('.') }
        ack.zeroDeadbandGrams?.let { cfgDeadbandText = String.format(Locale.US, "%.3f", it).trimEnd('0').trimEnd('.') }
        ack.overloadPct?.let { cfgOverloadText = formatNumCompact(it) }
        ack.ratedMvPerV?.let { cfgMvText = String.format(Locale.US, "%.2f", it).trimEnd('0').trimEnd('.') }
        ack.refMassGrams?.takeIf { it > 0f }?.let {
            if (ack.command == "CAL_STATUS") {
                refMassText = formatNumCompact(it)
                verifyMassText = formatNumCompact(it)
            }
        }
    }

    suspend fun sendAndAwaitAck(
        command: ScaleCommand,
        expectedAck: String,
        timeoutMs: Long = 7_500L,
    ): AckFrame? = coroutineScope {
        val ackDeferred = async(start = CoroutineStart.UNDISPATCHED) {
            withTimeoutOrNull(timeoutMs) {
                transport.acks.filter { it.command == expectedAck }.first()
            }
        }
        val sent = transport.sendCommand(command)
        if (!sent) {
            ackDeferred.cancel()
            return@coroutineScope null
        }
        ackDeferred.await()
    }

    LaunchedEffect(isConnected) {
        if (isConnected) {
            val sysAck = sendAndAwaitAck(ScaleCommand.SysInfo, "SYS_INFO", timeoutMs = 2_500L)
            sysAck?.let { applyAck(it) }
            val calAck = sendAndAwaitAck(ScaleCommand.CalStatus, "CAL_STATUS", timeoutMs = 2_500L)
            calAck?.let { applyAck(it) }
        }
    }

    LaunchedEffect(lastAck) {
        lastAck?.let { if (it.ok) applyAck(it) }
    }

    val health = CalibrationAccuracyMath.evaluateHealth(
        calFlags = calFlags,
        nvsStatus = nvsStatus,
        lastVerifyAccuracyPct = settings.lastCalVerifyAccuracyPct.takeIf { it > 0f },
    )
    val healthColor = when (health) {
        CalibrationHealth.EXCELLENT, CalibrationHealth.GOOD -> colors.ledEmeraldActive
        CalibrationHealth.NEEDS_CALIBRATION -> colors.ledAmberThermal
        CalibrationHealth.DEFAULTS -> colors.ledCrimsonAlert
    }

    val utilPct = CalibrationAccuracyMath.utilizationPercent(liveWeight, activeCapG)
    val nearOverload = isOverload || isSaturated || CalibrationAccuracyMath.isNearOverload(liveWeight, activeCapG)
    val weightDecimals = when {
        activeResG <= 0.005f -> 3
        activeResG >= 1.0f -> 0
        activeResG >= 0.1f -> 1
        else -> 2
    }
    val formattedWeight = if (isConnected) {
        String.format(Locale.US, "%.${weightDecimals}f g", liveWeight)
    } else {
        "--.-- g"
    }

    val tabLabels = listOf(
        stringResource(R.string.cal_tab_status),
        stringResource(R.string.cal_tab_prep),
        stringResource(R.string.cal_tab_zero),
        stringResource(R.string.cal_tab_span),
        stringResource(R.string.cal_tab_verify),
        stringResource(R.string.cal_tab_advanced),
    )

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.chassisBackground)
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = stringResource(R.string.cal_title),
                    style = SkeuoTypography.tactileLabel,
                    color = colors.lcdDigitPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(R.string.cal_safety_note),
                    style = SkeuoTypography.microLabel,
                    color = colors.ledAmberThermal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(8.dp))
            SkeuoTactileButton(stringResource(R.string.settings_close), onClick = onClose, height = 34.dp)
        }

        // Live Telemetry & Capacity Utilization Bar
        RecessedBezelBox(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SkeuoLedDot(
                        color = when {
                            !isConnected -> colors.labelEngraved
                            nearOverload -> colors.ledCrimsonAlert
                            isStable -> colors.ledEmeraldActive
                            else -> colors.ledAmberThermal
                        },
                        active = isConnected,
                        size = 8.dp,
                    )
                    Column {
                        Text(
                            text = formattedWeight,
                            style = SkeuoTypography.readoutSecondary.copy(fontWeight = FontWeight.Bold, fontSize = 22.sp),
                            color = if (nearOverload) colors.ledCrimsonAlert else colors.lcdDigitPrimary,
                        )
                        Text(
                            text = when {
                                !isConnected -> stringResource(R.string.cal_live_disconnected)
                                isSaturated -> stringResource(R.string.cal_badge_saturated)
                                isOverload -> stringResource(R.string.cal_badge_overload)
                                isStable -> stringResource(R.string.cal_live_stable)
                                else -> stringResource(R.string.cal_live_settling)
                            },
                            style = SkeuoTypography.microLabel,
                            color = when {
                                !isConnected -> colors.labelEngraved
                                nearOverload -> colors.ledCrimsonAlert
                                isStable -> colors.ledEmeraldActive
                                else -> colors.ledAmberThermal
                            },
                        )
                    }
                }
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = liveTemp?.let { String.format(Locale.US, "%.1f °C", it) } ?: "TEMP N/A",
                        style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                        color = if (liveTemp != null) colors.ledAmberThermal else colors.labelEngraved,
                    )
                    Text(
                        text = buildString {
                            append(spsHz?.let { String.format(Locale.US, "%.0f SPS", it) } ?: "-- SPS")
                            noiseRmsG?.let { append(String.format(Locale.US, " · ±%.3fg", it)) }
                        },
                        style = SkeuoTypography.microLabel,
                        color = colors.accentCyan,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            UtilizationBar(
                percent = utilPct,
                barColor = when {
                    nearOverload -> colors.ledCrimsonAlert
                    utilPct >= 80f -> colors.ledAmberThermal
                    else -> colors.ledEmeraldActive
                },
                trackColor = colors.bezelRecessed,
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(
                    text = String.format(Locale.US, "%s: %.0f%% / %s", stringResource(R.string.cal_capacity_util), utilPct, formatCapacityLabel(activeCapG)),
                    style = SkeuoTypography.microLabel.copy(fontSize = 10.sp),
                    color = colors.labelEngraved,
                )
                Text(
                    text = "NVS: ${nvsStatus ?: "—"}",
                    style = SkeuoTypography.microLabel.copy(fontSize = 10.sp, fontWeight = FontWeight.Bold),
                    color = healthColor,
                )
            }
        }

        if (!isConnected) {
            SkeuoTactileButton(
                label = stringResource(R.string.cal_connect_btn),
                onClick = onOpenBluetoothManager,
                accentColor = colors.ledAmberThermal,
                modifier = Modifier.fillMaxWidth(),
                height = 38.dp,
            )
        }

        // Scrollable Tab Bar
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            tabLabels.forEachIndexed { idx, label ->
                SkeuoTactileButton(
                    label = label,
                    onClick = {
                        activeTab = idx
                        feedbackMsg = null
                    },
                    selected = activeTab == idx,
                    accentColor = if (idx == TAB_ADVANCED) colors.accentCyan else colors.ledEmeraldActive,
                    height = 34.dp,
                )
            }
        }

        feedbackMsg?.let { msg ->
            SkeuoSectionCard {
                Text(
                    text = msg,
                    style = SkeuoTypography.body,
                    color = if (feedbackIsError) colors.ledCrimsonAlert else colors.ledEmeraldActive,
                )
            }
        }

        // Tab Body
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when (activeTab) {
                TAB_STATUS -> StatusTabContent(
                    health = health,
                    healthColor = healthColor,
                    fwVersion = fwVersion,
                    nvsStatus = nvsStatus,
                    calFlags = calFlags,
                    calCount = calCount,
                    zeroOffset = zeroOffset,
                    scaleFactor = scaleFactor,
                    tempCalRef = tempCalRef,
                    tempOffset = tempOffset,
                    kTemp = kTemp,
                    hx711Ready = hx711Ready,
                    tempOk = tempOk,
                    rawAdc = rawAdc,
                    spsHz = spsHz,
                    noiseRmsG = noiseRmsG,
                    p2pAdc = p2pAdc,
                    heapFreeBytes = heapFreeBytes,
                    partition = partition,
                    rateHz = rateHz,
                    uptimeS = uptimeS,
                    capacityG = activeCapG,
                    loadCellType = LoadCellType.fromWireId(cfgTypeId),
                    filterPreset = FilterPreset.fromWireId(cfgFilterId),
                    lastCalTsMs = settings.lastCalTimestampMs,
                    lastVerifyAcc = settings.lastCalVerifyAccuracyPct,
                    lastVerifyErrG = settings.lastCalVerifyErrorG,
                    onRefreshStatus = {
                        scope.launch {
                            isBusy = true
                            val sys = sendAndAwaitAck(ScaleCommand.SysInfo, "SYS_INFO", 3_000L)
                            val cal = sendAndAwaitAck(ScaleCommand.CalStatus, "CAL_STATUS", 3_000L)
                            isBusy = false
                            if (cal != null && cal.ok) {
                                applyAck(cal)
                                sys?.let { if (it.ok) applyAck(it) }
                                settingsStore.saveCalibrationSnapshot(
                                    scaleFactor = cal.scaleFactor,
                                    zeroOffset = cal.zeroOffset,
                                    capacityG = cal.capacityGrams,
                                    loadCellType = cal.loadCellType,
                                    nvsStatus = cal.nvsStatus,
                                )
                                feedbackIsError = false
                                feedbackMsg = context.getString(R.string.cal_status_refreshed)
                            } else {
                                feedbackIsError = true
                                feedbackMsg = context.getString(R.string.cal_err_ack, cal?.error ?: "TIMEOUT")
                            }
                        }
                    },
                    onPing = {
                        scope.launch {
                            val ack = sendAndAwaitAck(ScaleCommand.Ping, "PING", 2_500L)
                            if (ack != null && ack.ok) {
                                applyAck(ack)
                                feedbackIsError = false
                                feedbackMsg = "PING OK · up=${ack.uptimeSeconds ?: 0}s · rate=${ack.rateHz ?: 20}Hz · heap=${(ack.heapFreeBytes ?: 0) / 1024}KB"
                            } else {
                                feedbackIsError = true
                                feedbackMsg = context.getString(R.string.cal_err_ack, ack?.error ?: "TIMEOUT")
                            }
                        }
                    },
                )

                TAB_PREP -> {
                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_prep_desc, formatCapacityLabel(activeCapG)), style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
                    }
                    ChecklistItem(stringResource(R.string.cal_chk_surface), chkSurface) { chkSurface = !chkSurface }
                    ChecklistItem(stringResource(R.string.cal_chk_empty), chkEmpty) { chkEmpty = !chkEmpty }
                    ChecklistItem(stringResource(R.string.cal_chk_draft), chkDraft) { chkDraft = !chkDraft }
                    ChecklistItem(stringResource(R.string.cal_chk_warmup), chkWarmup) { chkWarmup = !chkWarmup }
                    SkeuoTactileButton(
                        label = stringResource(R.string.cal_next_to_zero),
                        onClick = { activeTab = TAB_ZERO },
                        accentColor = colors.ledEmeraldActive,
                        enabled = isConnected,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                TAB_ZERO -> {
                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_zero_desc), style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
                        Spacer(Modifier.height(6.dp))
                        DiagRow(stringResource(R.string.cal_lbl_zero_offset), zeroOffset?.toString() ?: "—")
                        prevZeroOffset?.let { prev ->
                            val cur = zeroOffset ?: prev
                            DiagRow(stringResource(R.string.cal_lbl_zero_delta), String.format(Locale.US, "%+d counts", cur - prev))
                        }
                        DiagRow(stringResource(R.string.cal_lbl_raw_adc), rawAdc?.toString() ?: "—")
                        DiagRow(stringResource(R.string.cal_lbl_noise_rms), noiseRmsG?.let { String.format(Locale.US, "±%.3f g", it) } ?: "—")
                    }
                    SkeuoTactileButton(
                        label = if (isBusy) stringResource(R.string.cal_sampling_busy) else stringResource(R.string.cal_zero_btn),
                        onClick = {
                            if (isBusy || !isConnected) return@SkeuoTactileButton
                            scope.launch {
                                prevZeroOffset = zeroOffset
                                isBusy = true
                                val ack = try {
                                    sendAndAwaitAck(ScaleCommand.CalibrateZero, "CAL_ZERO", 8_500L)
                                } finally {
                                    isBusy = false
                                }
                                if (ack != null && ack.ok) {
                                    zeroCaptured = true
                                    applyAck(ack)
                                    settingsStore.saveCalibrationSnapshot(
                                        zeroOffset = ack.zeroOffset,
                                        nvsStatus = ack.nvsStatus ?: "OK",
                                    )
                                    feedbackIsError = false
                                    feedbackMsg = context.getString(R.string.cal_zero_success, ack.zeroOffset ?: 0L)
                                } else {
                                    feedbackIsError = true
                                    feedbackMsg = context.getString(R.string.cal_err_ack, ack?.error ?: "TIMEOUT")
                                }
                            }
                        },
                        selected = zeroCaptured,
                        accentColor = if (zeroCaptured) colors.ledEmeraldActive else colors.ledAmberThermal,
                        enabled = isConnected && !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                TAB_SPAN -> {
                    val presets = CalibrationAccuracyMath.recommendedReferenceMasses(activeCapG)
                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_span_desc), style = SkeuoTypography.body, color = colors.lcdDigitPrimary)
                        Spacer(Modifier.height(6.dp))
                        Text(stringResource(R.string.cal_recommended_masses), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(4.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            presets.forEach { g ->
                                val txt = formatNumCompact(g)
                                SkeuoTactileButton(
                                    label = formatCapacityLabel(g),
                                    onClick = {
                                        refMassText = txt
                                        verifyMassText = txt
                                    },
                                    selected = refMassText.toFloatOrNull() == g,
                                    modifier = Modifier.weight(1f),
                                    height = 36.dp,
                                )
                            }
                        }
                        Spacer(Modifier.height(8.dp))
                        OutlinedTextField(
                            value = refMassText,
                            onValueChange = { refMassText = it },
                            label = { Text(stringResource(R.string.cal_field_ref_mass)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    SkeuoTactileButton(
                        label = if (isBusy) stringResource(R.string.cal_sampling_busy) else stringResource(R.string.cal_span_capture_btn),
                        onClick = {
                            if (isBusy || !isConnected) return@SkeuoTactileButton
                            val refG = refMassText.replace(',', '.').toFloatOrNull() ?: 0f
                            if (!CalibrationAccuracyMath.isValidReferenceMass(refG, activeCapG)) {
                                feedbackIsError = true
                                feedbackMsg = context.getString(R.string.cal_err_mass_range, formatCapacityLabel(activeCapG))
                                return@SkeuoTactileButton
                            }
                            scope.launch {
                                isBusy = true
                                val ack = try {
                                    sendAndAwaitAck(ScaleCommand.Calibrate(refG), "CAL", 8_500L)
                                } finally {
                                    isBusy = false
                                }
                                if (ack != null && ack.ok) {
                                    spanCaptured = true
                                    verifyMassText = formatNumCompact(refG)
                                    applyAck(ack)
                                    settingsStore.saveCalibrationSnapshot(
                                        scaleFactor = ack.scaleFactor,
                                        nvsStatus = ack.nvsStatus ?: "OK",
                                        capacityG = activeCapG,
                                        loadCellType = cfgTypeId,
                                    )
                                    feedbackIsError = false
                                    feedbackMsg = context.getString(R.string.cal_span_success, ack.scaleFactor ?: 0f)
                                } else {
                                    feedbackIsError = true
                                    feedbackMsg = context.getString(R.string.cal_err_ack, ack?.error ?: "TIMEOUT")
                                }
                            }
                        },
                        selected = spanCaptured,
                        accentColor = if (spanCaptured) colors.ledEmeraldActive else colors.ledAmberThermal,
                        enabled = isConnected && !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }

                TAB_VERIFY -> {
                    val verifyRefG = verifyMassText.replace(',', '.').toFloatOrNull() ?: 500f
                    val verify = CalibrationAccuracyMath.evaluateVerification(
                        measuredGrams = liveWeight,
                        referenceGrams = verifyRefG,
                        readabilityGrams = activeResG,
                    )
                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_verify_title), style = SkeuoTypography.microLabel, color = colors.accentCyan)
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = verifyMassText,
                            onValueChange = { verifyMassText = it },
                            label = { Text(stringResource(R.string.cal_field_check_mass)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        DiagRow(stringResource(R.string.cal_lbl_measured), formattedWeight)
                        DiagRow(stringResource(R.string.cal_lbl_error), String.format(Locale.US, "%+.3f g (%.3f%%)", verify.errorGrams, verify.errorPercent))
                        DiagRow(
                            stringResource(R.string.cal_lbl_accuracy),
                            String.format(Locale.US, "%.2f%% (%s)", verify.accuracyPercent, if (verify.withinTolerance) "PASS" else "CHECK"),
                            valueColor = if (verify.withinTolerance) colors.ledEmeraldActive else colors.ledAmberThermal,
                        )
                        Spacer(Modifier.height(6.dp))
                        SkeuoTactileButton(
                            label = stringResource(R.string.cal_save_verify_btn),
                            onClick = {
                                settingsStore.saveCalibrationSnapshot(
                                    scaleFactor = scaleFactor,
                                    zeroOffset = zeroOffset,
                                    verifyAccuracyPct = verify.accuracyPercent,
                                    verifyErrorG = verify.errorGrams,
                                    capacityG = activeCapG,
                                    loadCellType = cfgTypeId,
                                    nvsStatus = nvsStatus ?: "OK",
                                )
                                feedbackIsError = false
                                feedbackMsg = context.getString(R.string.cal_verify_saved, verify.accuracyPercent)
                            },
                            accentColor = colors.ledEmeraldActive,
                            modifier = Modifier.fillMaxWidth(),
                            height = 38.dp,
                        )
                    }

                    // DS18B20 Temperature Offset Calibration
                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_temp_title), style = SkeuoTypography.microLabel, color = colors.ledAmberThermal)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            TEMP_PRESETS_C.forEach { preset ->
                                SkeuoTactileButton(
                                    label = "${preset.toInt()}°C",
                                    onClick = { refTempText = String.format(Locale.US, "%.1f", preset) },
                                    selected = refTempText.toFloatOrNull() == preset,
                                    accentColor = colors.ledAmberThermal,
                                    modifier = Modifier.weight(1f),
                                    height = 34.dp,
                                )
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        OutlinedTextField(
                            value = refTempText,
                            onValueChange = { refTempText = it },
                            label = { Text(stringResource(R.string.cal_field_ref_temp)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(6.dp))
                        SkeuoTactileButton(
                            label = stringResource(R.string.cal_temp_btn),
                            onClick = {
                                if (isBusy || !isConnected) return@SkeuoTactileButton
                                val refC = refTempText.replace(',', '.').toFloatOrNull()
                                if (refC == null || !CalibrationAccuracyMath.isValidReferenceTemp(refC)) {
                                    feedbackIsError = true
                                    feedbackMsg = context.getString(R.string.cal_err_temp_range)
                                    return@SkeuoTactileButton
                                }
                                scope.launch {
                                    isBusy = true
                                    val ack = sendAndAwaitAck(ScaleCommand.CalibrateTemperature(refC), "CAL_TEMP", 3_500L)
                                    isBusy = false
                                    if (ack != null && ack.ok) {
                                        applyAck(ack)
                                        feedbackIsError = false
                                        feedbackMsg = context.getString(R.string.cal_temp_success, ack.tempOffsetCelsius ?: 0f)
                                    } else {
                                        feedbackIsError = true
                                        feedbackMsg = context.getString(R.string.cal_err_ack, ack?.error ?: "TIMEOUT")
                                    }
                                }
                            },
                            accentColor = colors.ledAmberThermal,
                            enabled = isConnected && !isBusy && liveTemp != null,
                            modifier = Modifier.fillMaxWidth(),
                            height = 38.dp,
                        )
                    }

                    // Two-step Factory Reset
                    if (!confirmReset) {
                        SkeuoTactileButton(
                            label = stringResource(R.string.cal_reset_btn),
                            onClick = { confirmReset = true },
                            accentColor = colors.ledCrimsonAlert,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    } else {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            SkeuoTactileButton(
                                label = stringResource(R.string.cal_reset_confirm_btn),
                                onClick = {
                                    confirmReset = false
                                    scope.launch {
                                        val ack = sendAndAwaitAck(ScaleCommand.FactoryReset, "FACTORY_RESET", 4_000L)
                                        if (ack != null && ack.ok) {
                                            zeroCaptured = false
                                            spanCaptured = false
                                            nvsStatus = "DEFAULTS"
                                            calFlags = 0
                                            calCount = 0
                                            scaleFactor = 420.0f
                                            zeroOffset = 0L
                                            feedbackIsError = false
                                            feedbackMsg = context.getString(R.string.cal_reset_success)
                                        } else {
                                            feedbackIsError = true
                                            feedbackMsg = context.getString(R.string.cal_err_ack, ack?.error ?: "TIMEOUT")
                                        }
                                    }
                                },
                                accentColor = colors.ledCrimsonAlert,
                                modifier = Modifier.weight(1f),
                            )
                            SkeuoTactileButton(
                                label = stringResource(R.string.cal_cancel_btn),
                                onClick = { confirmReset = false },
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }

                TAB_ADVANCED -> {
                    val selectedType = LoadCellType.fromWireId(cfgTypeId)
                    val selectedFilter = FilterPreset.fromWireId(cfgFilterId)
                    val divisions = CalibrationAccuracyMath.estimateResolutionDivisions(activeCapG, activeResG)

                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_adv_lc_type), style = SkeuoTypography.microLabel, color = colors.accentCyan)
                        Spacer(Modifier.height(6.dp))
                        val typeRows = LoadCellType.entries.chunked(2)
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            typeRows.forEach { row ->
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                                    row.forEach { type ->
                                        SkeuoTactileButton(
                                            label = loadCellTypeLabel(type),
                                            onClick = {
                                                cfgTypeId = type.wireId
                                                if (type != LoadCellType.CUSTOM) {
                                                    cfgCapText = formatNumCompact(type.defaultCapacityG)
                                                    cfgResText = formatNumCompact(type.defaultReadabilityG)
                                                    cfgAztText = formatNumCompact(type.defaultAztG)
                                                    cfgDeadbandText = formatNumCompact(type.defaultDeadbandG)
                                                    cfgMvText = formatNumCompact(type.defaultMvPerV)
                                                }
                                            },
                                            selected = selectedType == type,
                                            accentColor = colors.accentCyan,
                                            modifier = Modifier.weight(1f),
                                            height = 36.dp,
                                        )
                                    }
                                }
                            }
                        }
                    }

                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_adv_capacity_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        CAPACITY_PRESETS_G.chunked(4).forEach { row ->
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(bottom = 6.dp)) {
                                row.forEach { cap ->
                                    SkeuoTactileButton(
                                        label = formatCapacityLabel(cap),
                                        onClick = { cfgCapText = formatNumCompact(cap) },
                                        selected = activeCapG == cap,
                                        modifier = Modifier.weight(1f),
                                        height = 32.dp,
                                    )
                                }
                            }
                        }
                        OutlinedTextField(
                            value = cfgCapText,
                            onValueChange = { cfgCapText = it },
                            label = { Text(stringResource(R.string.cal_adv_cap_field)) },
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = stringResource(R.string.cal_adv_divisions, divisions),
                            style = SkeuoTypography.microLabel,
                            color = colors.accentCyan,
                        )
                    }

                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_adv_filter_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
                            listOf(
                                FilterPreset.FAST to stringResource(R.string.cal_flt_fast),
                                FilterPreset.BALANCED to stringResource(R.string.cal_flt_balanced),
                                FilterPreset.PRECISION to stringResource(R.string.cal_flt_precision),
                            ).forEach { (preset, lbl) ->
                                SkeuoTactileButton(
                                    label = lbl,
                                    onClick = { cfgFilterId = preset.wireId },
                                    selected = selectedFilter == preset,
                                    accentColor = colors.ledEmeraldActive,
                                    modifier = Modifier.weight(1f),
                                    height = 36.dp,
                                )
                            }
                        }
                    }

                    SkeuoSectionCard {
                        Text(stringResource(R.string.cal_adv_tuning_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = cfgResText,
                                onValueChange = { cfgResText = it },
                                label = { Text(stringResource(R.string.cal_adv_res_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = cfgAztText,
                                onValueChange = { cfgAztText = it },
                                label = { Text(stringResource(R.string.cal_adv_azt_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = cfgDeadbandText,
                                onValueChange = { cfgDeadbandText = it },
                                label = { Text(stringResource(R.string.cal_adv_dz_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = cfgKTempText,
                                onValueChange = { cfgKTempText = it },
                                label = { Text(stringResource(R.string.cal_adv_ktemp_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                            OutlinedTextField(
                                value = cfgOverloadText,
                                onValueChange = { cfgOverloadText = it },
                                label = { Text(stringResource(R.string.cal_adv_ovl_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                            OutlinedTextField(
                                value = cfgMvText,
                                onValueChange = { cfgMvText = it },
                                label = { Text(stringResource(R.string.cal_adv_mv_field)) },
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
                                singleLine = true,
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = stringResource(R.string.cal_adv_note),
                            style = SkeuoTypography.microLabel,
                            color = colors.ledAmberThermal,
                        )
                    }

                    SkeuoTactileButton(
                        label = stringResource(R.string.cal_adv_apply_btn),
                        onClick = {
                            if (isBusy || !isConnected) return@SkeuoTactileButton
                            val cap = cfgCapText.replace(',', '.').toFloatOrNull()
                            if (cap == null || !CalibrationAccuracyMath.isValidCapacity(cap)) {
                                feedbackIsError = true
                                feedbackMsg = context.getString(R.string.cal_err_capacity_range)
                                return@SkeuoTactileButton
                            }
                            val cmd = ScaleCommand.SetLoadCellConfig(
                                type = selectedType,
                                capacityGrams = cap,
                                usePresetDefaults = false,
                                filterPreset = selectedFilter,
                                readabilityGrams = cfgResText.replace(',', '.').toFloatOrNull()?.coerceIn(0.001f, 100f),
                                aztBandGrams = cfgAztText.replace(',', '.').toFloatOrNull()?.coerceIn(0f, 50f),
                                zeroDeadbandGrams = cfgDeadbandText.replace(',', '.').toFloatOrNull()?.coerceIn(0f, 50f),
                                thermalDriftCoeff = cfgKTempText.replace(',', '.').toFloatOrNull()?.coerceIn(-50f, 50f),
                                overloadPct = cfgOverloadText.replace(',', '.').toFloatOrNull()?.coerceIn(100f, 150f),
                                ratedMvPerV = cfgMvText.replace(',', '.').toFloatOrNull()?.coerceIn(0.1f, 10f),
                            )
                            scope.launch {
                                isBusy = true
                                val ack = sendAndAwaitAck(cmd, "SET_LOADCELL", 4_500L)
                                isBusy = false
                                if (ack != null && ack.ok) {
                                    applyAck(ack)
                                    settingsStore.saveCalibrationSnapshot(
                                        capacityG = cap,
                                        loadCellType = selectedType.wireId,
                                        nvsStatus = ack.nvsStatus ?: "OK",
                                    )
                                    feedbackIsError = false
                                    feedbackMsg = context.getString(R.string.cal_adv_saved, loadCellTypeLabel(selectedType), formatCapacityLabel(cap))
                                } else {
                                    feedbackIsError = true
                                    feedbackMsg = context.getString(R.string.cal_err_ack, ack?.error ?: "TIMEOUT")
                                }
                            }
                        },
                        selected = true,
                        accentColor = colors.accentCyan,
                        enabled = isConnected && !isBusy,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun StatusTabContent(
    health: CalibrationHealth,
    healthColor: Color,
    fwVersion: String?,
    nvsStatus: String?,
    calFlags: Int?,
    calCount: Int?,
    zeroOffset: Long?,
    scaleFactor: Float?,
    tempCalRef: Float?,
    tempOffset: Float?,
    kTemp: Float?,
    hx711Ready: Boolean?,
    tempOk: Boolean?,
    rawAdc: Long?,
    spsHz: Float?,
    noiseRmsG: Float?,
    p2pAdc: Long?,
    heapFreeBytes: Long?,
    partition: String?,
    rateHz: Int?,
    uptimeS: Long?,
    capacityG: Float,
    loadCellType: LoadCellType,
    filterPreset: FilterPreset,
    lastCalTsMs: Long,
    lastVerifyAcc: Float,
    lastVerifyErrG: Float,
    onRefreshStatus: () -> Unit,
    onPing: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val zeroOk = calFlags != null && (calFlags and 1) != 0
    val spanOk = calFlags != null && (calFlags and 2) != 0
    val tempCalOk = calFlags != null && (calFlags and 4) != 0

    SkeuoSectionCard {
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.cal_nvs_card_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
            Text(health.name, style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold), color = healthColor)
        }
        Spacer(Modifier.height(6.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth()) {
            StatusBadge("ZERO", zeroOk, Modifier.weight(1f))
            StatusBadge("SPAN", spanOk, Modifier.weight(1f))
            StatusBadge("TEMP", tempCalOk, Modifier.weight(1f))
        }
        Spacer(Modifier.height(6.dp))
        DiagRow(stringResource(R.string.cal_lbl_nvs_state), nvsStatus ?: "—", valueColor = healthColor)
        DiagRow(stringResource(R.string.cal_lbl_cal_count), calCount?.toString() ?: "—")
        DiagRow(stringResource(R.string.cal_lbl_zero_offset), zeroOffset?.toString() ?: "—")
        DiagRow(stringResource(R.string.cal_lbl_scale_factor), scaleFactor?.let { String.format(Locale.US, "%.4f cnt/g", it) } ?: "—")
        DiagRow(stringResource(R.string.cal_lbl_temp_cal), "${tempOffset?.let { String.format(Locale.US, "%+.2f°C", it) } ?: "—"} / ref ${tempCalRef?.let { String.format(Locale.US, "%.1f°C", it) } ?: "—"}")
        DiagRow(stringResource(R.string.cal_lbl_ktemp), kTemp?.let { String.format(Locale.US, "%.4f g/°C", it) } ?: "0.0000 g/°C")
    }

    SkeuoSectionCard {
        Text(stringResource(R.string.cal_hw_card_title), style = SkeuoTypography.microLabel, color = colors.accentCyan)
        Spacer(Modifier.height(4.dp))
        DiagRow(stringResource(R.string.cal_lbl_loadcell), "${loadCellTypeLabel(loadCellType)} · ${formatCapacityLabel(capacityG)} (${filterPreset.name})")
        DiagRow("HX711 / RAW", "${if (hx711Ready == true) "OK" else if (hx711Ready == false) "NO SIGNAL" else "—"} · ${rawAdc ?: "—"}")
        DiagRow("SPS / NOISE / P2P", "${spsHz?.let { String.format(Locale.US, "%.1f", it) } ?: "—"} · ${noiseRmsG?.let { String.format(Locale.US, "%.3fg", it) } ?: "—"} · ${p2pAdc ?: "—"}")
        DiagRow("DS18B20 / STREAM", "${if (tempOk == true) "OK" else if (tempOk == false) "N/A" else "—"} · ${rateHz ?: "—"} Hz")
        DiagRow("FW / PART / HEAP", "${fwVersion ?: "—"} · ${partition ?: "—"} · ${heapFreeBytes?.let { "${it / 1024}KB" } ?: "—"} · up ${uptimeS ?: 0}s")
    }

    if (lastCalTsMs > 0L) {
        val dateStr = remember(lastCalTsMs) {
            AppTimeManager.formatTimestamp(
                ms = lastCalTsMs,
                locale = Locale.getDefault(),
                includeSeconds = false,
                includeZone = true,
            )
        }
        SkeuoSectionCard {
            Text(stringResource(R.string.cal_local_history_title), style = SkeuoTypography.microLabel, color = colors.labelEngraved)
            DiagRow(stringResource(R.string.cal_lbl_last_sync), dateStr)
            if (lastVerifyAcc > 0f) {
                DiagRow(
                    stringResource(R.string.cal_lbl_last_verify),
                    String.format(Locale.US, "%.2f%% (%+.3f g)", lastVerifyAcc, lastVerifyErrG),
                    valueColor = if (lastVerifyAcc >= 99.5f) colors.ledEmeraldActive else colors.ledAmberThermal,
                )
            }
        }
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        SkeuoTactileButton(stringResource(R.string.cal_refresh_btn), onClick = onRefreshStatus, accentColor = colors.accentCyan, modifier = Modifier.weight(1f))
        SkeuoTactileButton(stringResource(R.string.cal_ping_btn), onClick = onPing, accentColor = colors.ledEmeraldActive, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun StatusBadge(label: String, ok: Boolean, modifier: Modifier = Modifier) {
    val colors = LocalSkeuoColors.current
    val tint = if (ok) colors.ledEmeraldActive else colors.labelEngraved
    val fg = if (ok) colors.emeraldText else colors.labelEngraved
    Box(
        modifier = modifier
            .background(tint.copy(alpha = 0.14f))
            .padding(vertical = 4.dp, horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(
                text = if (ok) label else "$label —",
                style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                color = fg,
                maxLines = 1,
            )
            if (ok) {
                Icon(
                    imageVector = SkeuoIcons.Check,
                    contentDescription = null,
                    tint = fg,
                    modifier = Modifier.height(11.dp).width(11.dp),
                )
            }
        }
    }
}

@Composable
private fun DiagRow(label: String, value: String, valueColor: Color? = null) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 1.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = SkeuoTypography.microLabel, color = colors.labelEngraved)
        Text(
            value,
            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
            color = valueColor ?: colors.lcdDigitPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun ChecklistItem(label: String, checked: Boolean, onToggle: () -> Unit) {
    val colors = LocalSkeuoColors.current
    SkeuoTactileButton(
        label = label,
        icon = if (checked) SkeuoIcons.Check else null,
        onClick = onToggle,
        selected = checked,
        accentColor = colors.ledEmeraldActive,
        modifier = Modifier.fillMaxWidth(),
        height = 42.dp,
    )
}

@Composable
private fun UtilizationBar(percent: Float, barColor: Color, trackColor: Color) {
    val frac = (percent / 100f).coerceIn(0f, 1f)
    Canvas(modifier = Modifier.fillMaxWidth().height(8.dp)) {
        val r = CornerRadius(4.dp.toPx(), 4.dp.toPx())
        drawRoundRect(color = trackColor, size = size, cornerRadius = r)
        if (frac > 0.005f) {
            drawRoundRect(color = barColor, size = Size(size.width * frac, size.height), cornerRadius = r)
        }
    }
}

private fun loadCellTypeLabel(type: LoadCellType): String = when (type) {
    LoadCellType.BAR_PRECISION -> "PRECISION BAR"
    LoadCellType.BAR_STANDARD -> "STANDARD BAR"
    LoadCellType.PLATFORM_HEAVY -> "PLATFORM"
    LoadCellType.HALF_BRIDGE -> "HALF-BRIDGE"
    LoadCellType.S_TYPE -> "S-TYPE"
    LoadCellType.CUSTOM -> "CUSTOM"
}

private fun formatCapacityLabel(grams: Float): String =
    if (grams >= 1000f) {
        val kg = grams / 1000f
        if (kg % 1f == 0f) "${kg.toInt()} kg" else String.format(Locale.US, "%.1f kg", kg)
    } else {
        "${grams.toInt()} g"
    }

private fun formatNumCompact(v: Float): String =
    if (v % 1f == 0f) v.toInt().toString() else String.format(Locale.US, "%.3f", v).trimEnd('0').trimEnd('.')
