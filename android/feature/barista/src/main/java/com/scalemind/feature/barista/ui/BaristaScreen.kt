package com.scalemind.feature.barista.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scalemind.core.data.ScaleMindDatabase
import com.scalemind.core.data.entity.BaristaSessionEntity
import com.scalemind.core.data.entity.BaristaTelemetryPointEntity
import com.scalemind.core.ui.components.SkeuoIconButton
import com.scalemind.core.ui.components.SkeuoLedDot
import com.scalemind.core.ui.components.SkeuoSectionCard
import com.scalemind.core.ui.components.SkeuoSectionHeader
import com.scalemind.core.ui.components.SkeuoTactileButton
import com.scalemind.core.ui.i18n.MassUnit
import com.scalemind.core.ui.i18n.ScaleFormatting
import com.scalemind.core.ui.icons.SkeuoIcons
import com.scalemind.core.ui.theme.LocalSkeuoColors
import com.scalemind.core.ui.theme.SkeuoTypography
import com.scalemind.feature.barista.R
import com.scalemind.feature.barista.components.CircularArcRatioGauge
import com.scalemind.feature.barista.components.DualAxisBrewCurveCanvas
import com.scalemind.feature.barista.engine.BaristaBrewController
import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.engine.BaristaBrewState
import com.scalemind.feature.barista.engine.BaristaUiState
import com.scalemind.feature.barista.engine.BrewThermalZone
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private enum class BaristaSubTab { BREW, RECIPES, HISTORY, COACH }

@Composable
fun BaristaScreen(
    controller: BaristaBrewController,
    database: ScaleMindDatabase,
    isConnected: Boolean,
    onOpenBluetoothManager: () -> Unit,
    onAskAiPrompt: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val scope = rememberCoroutineScope()

    val uiState by controller.state.collectAsStateWithLifecycle(context = Dispatchers.Main.immediate)
    val recipes by database.baristaRecipeDao().observeAllRecipesWithSteps()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val sessions by database.baristaSessionDao().observeRecentSessions(50)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)

    var activeSubTab by rememberSaveable { mutableStateOf(BaristaSubTab.BREW) }

    // Refresh displayed timer smoothly between telemetry packets
    LaunchedEffect(uiState.snapshot.state) {
        if (uiState.snapshot.state == BaristaBrewState.BREWING || uiState.snapshot.state == BaristaBrewState.PAUSED) {
            while (true) {
                delay(200L)
                controller.refreshTimerTick()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.chassisBackground),
    ) {
        // 4-sub-tab compact bar (Brew | Recipes | History | Coach)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            val tabs = listOf(
                Triple(BaristaSubTab.BREW, R.string.barista_tab_brew, SkeuoIcons.PourOver),
                Triple(BaristaSubTab.RECIPES, R.string.barista_tab_recipes, SkeuoIcons.Receipt),
                Triple(BaristaSubTab.HISTORY, R.string.barista_tab_history, SkeuoIcons.History),
                Triple(BaristaSubTab.COACH, R.string.barista_tab_coach, SkeuoIcons.Sliders),
            )
            tabs.forEach { (tab, labelRes, icon) ->
                val selected = activeSubTab == tab
                SkeuoTactileButton(
                    label = stringResource(labelRes),
                    icon = icon,
                    selected = selected,
                    height = 38.dp,
                    horizontalPadding = 6.dp,
                    accentColor = if (selected) accents.peelAmber else null,
                    onClick = { activeSubTab = tab },
                    modifier = Modifier.weight(1f),
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            when (activeSubTab) {
                BaristaSubTab.BREW -> {
                    BaristaBrewBody(
                        uiState = uiState,
                        isConnected = isConnected,
                        onOpenBluetoothManager = onOpenBluetoothManager,
                        onToggleUnit = { controller.toggleUnit() },
                        onToggleAudio = { controller.setAudioCueEnabled(!uiState.audioCueEnabled) },
                        onToggleTtsCoach = { controller.setTtsCoachEnabled(!uiState.ttsCoachEnabled) },
                        onClearGhost = { controller.clearGhostCurve() },
                        onClearRecipe = { controller.clearActiveRecipe() },
                        onModeSelect = { controller.setMode(it) },
                        onLockDose = { controller.lockDoseAndArm() },
                        onTimingClick = { controller.toggleTiming() },
                        onFinishClick = { controller.stopAndFreeze() },
                        onResetClick = { controller.reset() },
                        onTareClick = { controller.requestTare() },
                        onAskAiDialIn = {
                            val snap = uiState.snapshot
                            val recipeName = uiState.activeRecipe?.recipe?.title
                            val prompt = if (recipeName != null) {
                                "Analyze my live $recipeName brew (${snap.mode.name}, ${String.format(Locale.US, "%.1fg", snap.doseGrams)} dose, ${String.format(Locale.US, "%.1fg", snap.currentWeightGrams)} yield, ratio 1:${String.format(Locale.US, "%.1f", snap.liveRatio)}, flow ${String.format(Locale.US, "%.1f", snap.flowRateGs)} g/s) and give concise dial-in tips."
                            } else {
                                "Give concise dial-in tips for my live ${snap.mode.name} brew (${String.format(Locale.US, "%.1fg", snap.doseGrams)} dose, ratio 1:${String.format(Locale.US, "%.1f", snap.liveRatio)}, flow ${String.format(Locale.US, "%.1f", snap.flowRateGs)} g/s)."
                            }
                            onAskAiPrompt(prompt)
                        },
                    )
                }

                BaristaSubTab.RECIPES -> {
                    BaristaRecipesTab(
                        recipes = recipes,
                        activeRecipeId = uiState.activeRecipe?.recipe?.id,
                        onSelectRecipe = { bundle ->
                            controller.loadRecipe(bundle)
                            activeSubTab = BaristaSubTab.BREW
                        },
                        onToggleFavorite = { recipe ->
                            scope.launch(Dispatchers.IO) {
                                database.baristaRecipeDao().setFavorite(recipe.id, !recipe.isFavorite)
                            }
                        },
                        onSaveCustomRecipe = { recipe, steps ->
                            scope.launch(Dispatchers.IO) {
                                database.baristaRecipeDao().saveRecipeWithSteps(recipe, steps)
                            }
                        },
                        onDeleteCustomRecipe = { id ->
                            scope.launch(Dispatchers.IO) {
                                database.baristaRecipeDao().deleteCustomRecipe(id)
                            }
                        },
                    )
                }

                BaristaSubTab.HISTORY -> {
                    BaristaHistoryTab(
                        sessions = sessions,
                        loadTelemetry = { sessionId ->
                            database.baristaSessionDao().getTelemetryForSession(sessionId)
                        },
                        onUseAsGhostCurve = { session, pts ->
                            controller.setGhostCurve(session.beanName, pts)
                            activeSubTab = BaristaSubTab.BREW
                        },
                        onAskAiReview = { session ->
                            val prompt = "Review my ${session.beanName} (${session.brewMode}) brew: " +
                                String.format(
                                    Locale.US,
                                    "%.1fg -> %.1fg (1:%.1f), %02d:%02d, peak %.1f g/s, rating %.1f/5, acidity %.1f, sweetness %.1f, body %.1f, bitterness %.1f, clarity %.1f. Notes: %s. Suggest one adjustment for the next cup.",
                                    session.actualCoffeeGrams,
                                    session.actualWaterGrams,
                                    session.finalRatio,
                                    session.durationSeconds / 60,
                                    session.durationSeconds % 60,
                                    session.peakFlowGs,
                                    session.overallRating,
                                    session.ratingAcidity,
                                    session.ratingSweetness,
                                    session.ratingBody,
                                    session.ratingBitterness,
                                    session.ratingClarity,
                                    session.tastingNotes.ifBlank { "none" },
                                )
                            onAskAiPrompt(prompt)
                        },
                        onDeleteSession = { sessionId ->
                            scope.launch(Dispatchers.IO) {
                                database.baristaSessionDao().deleteSession(sessionId)
                            }
                        },
                    )
                }

                BaristaSubTab.COACH -> {
                    BaristaCoachTab(
                        uiState = uiState,
                        isConnected = isConnected,
                        onToggleAudio = { controller.setAudioCueEnabled(it) },
                        onToggleTtsCoach = { controller.setTtsCoachEnabled(it) },
                        onOpenBluetoothManager = onOpenBluetoothManager,
                        onAskAiPrompt = onAskAiPrompt,
                    )
                }
            }
        }
    }

    uiState.frozenDraft?.let { draft ->
        BaristaSensorySheet(
            draft = draft,
            onSave = { entity ->
                val ptsToSave = draft.recordedPoints.map {
                    BaristaTelemetryPointEntity(
                        sessionId = entity.id,
                        timestampMs = it.timestampMs,
                        weightGrams = it.massGrams,
                        flowRateGs = it.flowRateGs,
                        temperatureCelsius = it.temperatureCelsius,
                    )
                }
                scope.launch(Dispatchers.IO) {
                    database.baristaSessionDao().saveSessionWithTelemetry(entity, ptsToSave)
                }
                controller.markSensoryCompleted()
            },
            onDiscard = { controller.dismissSensoryDraft() },
        )
    }
}

@Composable
private fun BaristaBrewBody(
    uiState: BaristaUiState,
    isConnected: Boolean,
    onOpenBluetoothManager: () -> Unit,
    onToggleUnit: () -> Unit,
    onToggleAudio: () -> Unit,
    onToggleTtsCoach: () -> Unit,
    onClearGhost: () -> Unit,
    onClearRecipe: () -> Unit,
    onModeSelect: (BaristaBrewMode) -> Unit,
    onLockDose: () -> Unit,
    onTimingClick: () -> Unit,
    onFinishClick: () -> Unit,
    onResetClick: () -> Unit,
    onTareClick: () -> Unit,
    onAskAiDialIn: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val snapshot = uiState.snapshot
    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    var moreExpanded by rememberSaveable { mutableStateOf(false) }

    val totalSec = (snapshot.elapsedMillis / 1000L).toInt()
    val timerText = String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
    val ratioText = String.format(Locale.US, "1:%.1f", snapshot.liveRatio)
    val weightStr = if (isConnected || snapshot.currentWeightGrams > 0f) {
        ScaleFormatting.formatWeight(snapshot.currentWeightGrams, uiState.displayUnit)
    } else {
        "--.--"
    }
    val tempText = uiState.liveTempCelsius?.let { String.format(Locale.US, "%.1f C", it) }
    val thermalColor = when (uiState.thermalZone) {
        BrewThermalZone.OPTIMAL -> colors.ledEmeraldActive
        BrewThermalZone.TOO_HOT -> colors.ledCrimsonAlert
        BrewThermalZone.TOO_COOL -> colors.ledAmberThermal
        BrewThermalZone.NO_PROBE -> colors.labelEngraved
    }
    val thermalLabel = when (uiState.thermalZone) {
        BrewThermalZone.OPTIMAL -> stringResource(R.string.barista_temp_optimal)
        BrewThermalZone.TOO_HOT -> stringResource(R.string.barista_temp_hot)
        BrewThermalZone.TOO_COOL -> stringResource(R.string.barista_temp_cool)
        BrewThermalZone.NO_PROBE -> stringResource(R.string.barista_temp_no_probe)
    }
    val stateText = when (snapshot.state) {
        BaristaBrewState.IDLE -> stringResource(R.string.barista_state_idle)
        BaristaBrewState.DOSING -> stringResource(R.string.barista_state_dosing)
        BaristaBrewState.ARMED -> stringResource(R.string.barista_state_armed)
        BaristaBrewState.TARE_SETTLING -> stringResource(R.string.barista_state_tare_settling)
        BaristaBrewState.BREWING -> stringResource(R.string.barista_state_brewing)
        BaristaBrewState.PAUSED -> stringResource(R.string.barista_state_paused, snapshot.pauseRemainingSeconds ?: 0)
        BaristaBrewState.AUTO_FREEZE -> stringResource(R.string.barista_state_frozen)
        BaristaBrewState.COMPLETED -> stringResource(R.string.barista_state_completed)
    }
    val stateLed = when (snapshot.state) {
        BaristaBrewState.BREWING -> colors.ledEmeraldActive
        BaristaBrewState.PAUSED, BaristaBrewState.ARMED -> colors.ledAmberThermal
        BaristaBrewState.AUTO_FREEZE -> accents.peelAmber
        else -> colors.labelEngraved
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        val isLandscape = maxWidth >= 560.dp && maxWidth > maxHeight
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            // Primary Hero Telemetry Strip (one thing leads: weight readout)
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val r = 14.dp.toPx()
                        drawRoundRect(color = colors.bezelRecessed, cornerRadius = CornerRadius(r, r))
                        drawRoundRect(
                            color = colors.lcdScreenBackground,
                            topLeft = androidx.compose.ui.geometry.Offset(3.dp.toPx(), 3.dp.toPx()),
                            size = androidx.compose.ui.geometry.Size(size.width - 6.dp.toPx(), size.height - 6.dp.toPx()),
                            cornerRadius = CornerRadius(r - 2.dp.toPx(), r - 2.dp.toPx()),
                        )
                    }
                    .padding(horizontal = 14.dp, vertical = if (isLandscape) 6.dp else 10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        SkeuoLedDot(color = stateLed, active = snapshot.state == BaristaBrewState.BREWING, size = 8.dp)
                        Text(
                            text = "${snapshot.mode.name.replace('_', ' ')} | $stateText",
                            style = SkeuoTypography.microLabel,
                            color = colors.labelEngraved,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tempText?.let { "$it ($thermalLabel)" } ?: thermalLabel,
                            style = SkeuoTypography.microLabel,
                            color = if (uiState.thermalZone == BrewThermalZone.OPTIMAL) colors.emeraldText else thermalColor,
                            maxLines = 1,
                        )
                        if (!isConnected) {
                            SkeuoTactileButton(
                                label = "BT",
                                icon = SkeuoIcons.Bluetooth,
                                height = 28.dp,
                                horizontalPadding = 8.dp,
                                onClick = onOpenBluetoothManager,
                                accentColor = colors.ledCrimsonAlert,
                            )
                        }
                    }
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.Bottom,
                ) {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = weightStr,
                            style = SkeuoTypography.weightPrimary.copy(fontSize = if (isLandscape) 40.sp else 48.sp),
                            color = colors.lcdDigitPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = uiState.displayUnit.symbol,
                            style = SkeuoTypography.readoutSecondary.copy(fontSize = 16.sp),
                            color = colors.labelEngraved,
                            modifier = Modifier.padding(bottom = 8.dp),
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = timerText,
                            style = SkeuoTypography.readoutSecondary.copy(fontSize = if (isLandscape) 20.sp else 24.sp),
                            color = if (snapshot.state == BaristaBrewState.BREWING) colors.emeraldText else colors.lcdDigitPrimary,
                        )
                        Text(
                            text = String.format(Locale.US, "%.1f g/s | %s", snapshot.flowRateGs, ratioText),
                            style = SkeuoTypography.microLabel,
                            color = accents.flowCurveAmberText,
                        )
                    }
                }
            }

            // Active Coach Step Banner
            uiState.coachStatus?.activeStage?.let { stage ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawRoundRect(
                                color = if (uiState.coachStatus.isWithinTargetWindow) {
                                    colors.ledEmeraldActive.copy(alpha = 0.18f)
                                } else {
                                    colors.surfaceElevated
                                },
                                cornerRadius = CornerRadius(10.dp.toPx()),
                            )
                            drawRoundRect(
                                color = if (uiState.coachStatus.isWithinTargetWindow) {
                                    colors.ledEmeraldActive
                                } else {
                                    colors.dividerHairline
                                },
                                cornerRadius = CornerRadius(10.dp.toPx()),
                                style = Stroke(width = 1.dp.toPx()),
                            )
                        }
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(
                            R.string.barista_coach_step_format,
                            stage.title,
                            stage.targetCumulativeGrams,
                            uiState.coachStatus.remainingStageSeconds,
                        ),
                        style = SkeuoTypography.microLabel,
                        color = colors.lcdDigitPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (uiState.coachStatus.isWithinTargetWindow) {
                        Text(
                            text = stringResource(R.string.barista_coach_in_zone),
                            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                            color = colors.emeraldText,
                        )
                    }
                }
            }

            // Active Visualization (Landscape: side-by-side; Portrait: swipeable Gauge/Curve + metrics strip)
            if (isLandscape) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    CircularArcRatioGauge(
                        currentWeightGrams = snapshot.currentWeightGrams,
                        targetWaterGrams = snapshot.targetWaterGrams,
                        liveRatio = snapshot.liveRatio,
                        targetRatio = snapshot.targetRatio,
                        isEspressoMode = snapshot.mode == BaristaBrewMode.ESPRESSO,
                        isInTargetZone = uiState.coachStatus?.isWithinTargetWindow == true,
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight(),
                    )
                    DualAxisBrewCurveCanvas(
                        points = uiState.recordedPoints,
                        ghostPoints = uiState.ghostPoints,
                        targetMaxMassGrams = snapshot.targetWaterGrams,
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight(),
                    )
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_label_stage_gauge),
                        icon = SkeuoIcons.Gauge,
                        selected = pagerState.currentPage == 0,
                        height = 34.dp,
                        onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                        accentColor = if (pagerState.currentPage == 0) accents.peelAmber else null,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_label_stage_curve),
                        icon = SkeuoIcons.LineChart,
                        selected = pagerState.currentPage == 1,
                        height = 34.dp,
                        onClick = { scope.launch { pagerState.animateScrollToPage(1) } },
                        accentColor = if (pagerState.currentPage == 1) accents.massCurveCyan else null,
                        modifier = Modifier.weight(1f),
                    )
                }

                HorizontalPager(
                    state = pagerState,
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                ) { page ->
                    if (page == 0) {
                        CircularArcRatioGauge(
                            currentWeightGrams = snapshot.currentWeightGrams,
                            targetWaterGrams = snapshot.targetWaterGrams,
                            liveRatio = snapshot.liveRatio,
                            targetRatio = snapshot.targetRatio,
                            isEspressoMode = snapshot.mode == BaristaBrewMode.ESPRESSO,
                            isInTargetZone = uiState.coachStatus?.isWithinTargetWindow == true,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        DualAxisBrewCurveCanvas(
                            points = uiState.recordedPoints,
                            ghostPoints = uiState.ghostPoints,
                            targetMaxMassGrams = snapshot.targetWaterGrams,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }

                // Compact Dose / Peak Flow / Target Water readout strip
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    MetricMiniTile(
                        label = stringResource(R.string.barista_label_dose),
                        value = "${ScaleFormatting.formatWeight(snapshot.doseGrams, uiState.displayUnit)}${uiState.displayUnit.symbol}",
                        modifier = Modifier.weight(1f),
                    )
                    MetricMiniTile(
                        label = stringResource(R.string.barista_label_target_ratio),
                        value = "${snapshot.targetWaterGrams.toInt()}g ($ratioText)",
                        modifier = Modifier.weight(1.2f),
                    )
                    MetricMiniTile(
                        label = stringResource(R.string.barista_label_flow),
                        value = String.format(Locale.US, "%.1f g/s", uiState.peakFlowGs),
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            // Expandable Options Tray (Mode Switcher, Lock Dose, Unit, Audio, TTS Coach, Ghost/Recipe, Ask AI)
            AnimatedVisibility(visible = moreExpanded) {
                SkeuoSectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            listOf(
                                BaristaBrewMode.MANUAL to R.string.barista_mode_manual,
                                BaristaBrewMode.POUR_OVER to R.string.barista_mode_pour_over,
                                BaristaBrewMode.ESPRESSO to R.string.barista_mode_espresso,
                            ).forEach { (mode, resId) ->
                                SkeuoTactileButton(
                                    label = stringResource(resId),
                                    selected = snapshot.mode == mode,
                                    height = 36.dp,
                                    horizontalPadding = 6.dp,
                                    accentColor = if (snapshot.mode == mode) accents.peelAmber else null,
                                    onClick = { onModeSelect(mode) },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            if (snapshot.state == BaristaBrewState.IDLE || snapshot.state == BaristaBrewState.DOSING) {
                                SkeuoTactileButton(
                                    label = stringResource(R.string.barista_btn_lock_arm),
                                    icon = SkeuoIcons.Lock,
                                    height = 36.dp,
                                    onClick = {
                                        onLockDose()
                                        moreExpanded = false
                                    },
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            if (snapshot.state == BaristaBrewState.BREWING ||
                                snapshot.state == BaristaBrewState.PAUSED ||
                                snapshot.state == BaristaBrewState.AUTO_FREEZE
                            ) {
                                SkeuoTactileButton(
                                    label = stringResource(R.string.barista_btn_finish),
                                    icon = SkeuoIcons.Check,
                                    height = 36.dp,
                                    onClick = {
                                        onFinishClick()
                                        moreExpanded = false
                                    },
                                    accentColor = colors.ledEmeraldActive,
                                    modifier = Modifier.weight(1f),
                                )
                            }
                            SkeuoTactileButton(
                                label = stringResource(R.string.barista_btn_reset),
                                icon = SkeuoIcons.Reset,
                                height = 36.dp,
                                onClick = {
                                    onResetClick()
                                    moreExpanded = false
                                },
                                modifier = Modifier.weight(0.85f),
                            )
                            SkeuoTactileButton(
                                label = if (uiState.displayUnit == MassUnit.GRAMS) {
                                    stringResource(R.string.barista_unit_g)
                                } else {
                                    stringResource(R.string.barista_unit_oz)
                                },
                                icon = SkeuoIcons.UnitSwap,
                                height = 36.dp,
                                horizontalPadding = 8.dp,
                                onClick = onToggleUnit,
                            )
                            SkeuoIconButton(
                                icon = if (uiState.audioCueEnabled) SkeuoIcons.Volume else SkeuoIcons.VolumeOff,
                                contentDescription = stringResource(R.string.barista_cd_toggle_audio),
                                selected = uiState.audioCueEnabled,
                                accentColor = if (uiState.audioCueEnabled) colors.ledEmeraldActive else null,
                                onClick = onToggleAudio,
                                size = 36.dp,
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            SkeuoTactileButton(
                                label = stringResource(R.string.barista_btn_ask_ai_dialin),
                                icon = SkeuoIcons.Assistant,
                                height = 36.dp,
                                accentColor = colors.accentCyan,
                                onClick = onAskAiDialIn,
                                modifier = Modifier.weight(1f),
                            )
                            if (uiState.ghostTitle != null) {
                                SkeuoTactileButton(
                                    label = stringResource(R.string.barista_btn_clear_ghost),
                                    icon = SkeuoIcons.Close,
                                    height = 36.dp,
                                    onClick = onClearGhost,
                                )
                            } else if (uiState.activeRecipe != null) {
                                SkeuoTactileButton(
                                    label = stringResource(R.string.barista_btn_clear_recipe),
                                    icon = SkeuoIcons.Close,
                                    height = 36.dp,
                                    onClick = onClearRecipe,
                                )
                            }
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.barista_coach_tts_title),
                                style = SkeuoTypography.microLabel,
                                color = colors.lcdDigitPrimary,
                            )
                            Switch(
                                checked = uiState.ttsCoachEnabled,
                                onCheckedChange = { onToggleTtsCoach() },
                                colors = SwitchDefaults.colors(
                                    checkedTrackColor = colors.ledEmeraldActive,
                                    checkedThumbColor = colors.surfaceElevated,
                                ),
                            )
                        }
                    }
                }
            }

            // Primary Action Dock (always visible, thumb-friendly 46dp)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_btn_tare),
                    icon = SkeuoIcons.Tare,
                    height = 46.dp,
                    onClick = onTareClick,
                    modifier = Modifier.weight(0.9f),
                )
                val primaryLabel = when (snapshot.state) {
                    BaristaBrewState.BREWING -> stringResource(R.string.barista_btn_pause)
                    BaristaBrewState.PAUSED -> stringResource(R.string.barista_btn_resume)
                    BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED -> stringResource(R.string.barista_btn_reset)
                    else -> stringResource(R.string.barista_btn_start)
                }
                val primaryIcon = when (snapshot.state) {
                    BaristaBrewState.BREWING -> SkeuoIcons.Pause
                    BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED -> SkeuoIcons.Reset
                    else -> SkeuoIcons.Play
                }
                val primaryAccent = when (snapshot.state) {
                    BaristaBrewState.BREWING -> colors.ledAmberThermal
                    BaristaBrewState.AUTO_FREEZE, BaristaBrewState.COMPLETED -> accents.peelAmber
                    else -> colors.ledEmeraldActive
                }
                SkeuoTactileButton(
                    label = primaryLabel,
                    icon = primaryIcon,
                    selected = snapshot.state == BaristaBrewState.BREWING,
                    height = 46.dp,
                    accentColor = primaryAccent,
                    onClick = onTimingClick,
                    modifier = Modifier.weight(1.3f),
                )
                SkeuoTactileButton(
                    label = stringResource(if (moreExpanded) R.string.barista_label_less else R.string.barista_label_more),
                    icon = if (moreExpanded) SkeuoIcons.ChevronDown else SkeuoIcons.ChevronUp,
                    selected = moreExpanded,
                    height = 46.dp,
                    horizontalPadding = 8.dp,
                    onClick = { moreExpanded = !moreExpanded },
                    modifier = Modifier.weight(0.7f),
                )
            }
        }
    }
}

@Composable
private fun MetricMiniTile(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val colors = LocalSkeuoColors.current
    Column(
        modifier = modifier
            .drawBehind {
                val r = 10.dp.toPx()
                drawRoundRect(color = colors.surfaceElevated, cornerRadius = CornerRadius(r, r))
                drawRoundRect(
                    color = colors.dividerHairline,
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            text = label,
            style = SkeuoTypography.microLabel.copy(fontSize = 9.5.sp),
            color = colors.labelEngraved,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = value,
            style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold),
            color = colors.lcdDigitPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun BaristaCoachTab(
    uiState: BaristaUiState,
    isConnected: Boolean,
    onToggleAudio: (Boolean) -> Unit,
    onToggleTtsCoach: (Boolean) -> Unit,
    onOpenBluetoothManager: () -> Unit,
    onAskAiPrompt: (String) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        SkeuoSectionHeader(title = stringResource(R.string.barista_coach_title))

        SkeuoSectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.barista_coach_audio_title),
                            style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = stringResource(R.string.barista_coach_audio_desc),
                            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Normal),
                            color = colors.labelEngraved,
                        )
                    }
                    Switch(
                        checked = uiState.audioCueEnabled,
                        onCheckedChange = onToggleAudio,
                        colors = SwitchDefaults.colors(checkedTrackColor = colors.ledEmeraldActive),
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = stringResource(R.string.barista_coach_tts_title),
                            style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = stringResource(R.string.barista_coach_tts_desc),
                            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Normal),
                            color = colors.labelEngraved,
                        )
                    }
                    Switch(
                        checked = uiState.ttsCoachEnabled,
                        onCheckedChange = onToggleTtsCoach,
                        colors = SwitchDefaults.colors(checkedTrackColor = accents.peelAmber),
                    )
                }
            }
        }

        SkeuoSectionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    SkeuoLedDot(
                        color = if (isConnected) colors.ledEmeraldActive else colors.ledCrimsonAlert,
                        active = isConnected,
                        size = 10.dp,
                    )
                    Column {
                        Text(
                            text = stringResource(R.string.barista_coach_hw_title),
                            style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold),
                            color = colors.lcdDigitPrimary,
                        )
                        Text(
                            text = stringResource(
                                if (isConnected) R.string.barista_coach_connected else R.string.barista_coach_disconnected,
                            ),
                            style = SkeuoTypography.microLabel,
                            color = if (isConnected) colors.emeraldText else colors.crimsonText,
                        )
                    }
                }
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_coach_open_bt),
                    icon = SkeuoIcons.Bluetooth,
                    height = 38.dp,
                    onClick = onOpenBluetoothManager,
                )
            }
        }

        SkeuoSectionHeader(title = stringResource(R.string.barista_coach_modes_title))
        SkeuoSectionCard {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                ModeExplainRow(stringResource(R.string.barista_mode_manual), stringResource(R.string.barista_coach_mode_manual_desc))
                ModeExplainRow(stringResource(R.string.barista_mode_pour_over), stringResource(R.string.barista_coach_mode_pour_desc))
                ModeExplainRow(stringResource(R.string.barista_mode_espresso), stringResource(R.string.barista_coach_mode_esp_desc))
            }
        }

        SkeuoSectionHeader(title = stringResource(R.string.barista_coach_prompts_title))
        val prompts = listOf(
            stringResource(R.string.barista_coach_prompt_recipe),
            stringResource(R.string.barista_coach_prompt_dialin),
            stringResource(R.string.barista_coach_prompt_review),
        )
        prompts.forEach { prompt ->
            SkeuoTactileButton(
                label = prompt,
                icon = SkeuoIcons.Assistant,
                height = 42.dp,
                accentColor = colors.accentCyan,
                onClick = { onAskAiPrompt(prompt) },
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun ModeExplainRow(title: String, desc: String) {
    val colors = LocalSkeuoColors.current
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(
            text = title,
            style = SkeuoTypography.chipLabel.copy(fontWeight = FontWeight.SemiBold),
            color = colors.cyanText,
        )
        Text(
            text = desc,
            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Normal),
            color = colors.labelEngraved,
        )
    }
}
