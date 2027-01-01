package com.scalemind.feature.barista.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scalemind.core.data.ScaleMindDatabase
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
import com.scalemind.feature.barista.components.BaristaGuideCard
import com.scalemind.feature.barista.components.BrewModeWheel
import com.scalemind.feature.barista.components.CircularArcRatioGauge
import com.scalemind.feature.barista.components.DualAxisBrewCurveCanvas
import com.scalemind.feature.barista.components.FlowBarMeter
import com.scalemind.feature.barista.components.RatioProgressBar
import com.scalemind.feature.barista.engine.BaristaBrewController
import com.scalemind.feature.barista.engine.BaristaBrewMode
import com.scalemind.feature.barista.engine.BaristaBrewState
import com.scalemind.feature.barista.engine.BaristaUiState
import com.scalemind.feature.barista.engine.BrewThermalZone
import com.scalemind.feature.barista.engine.SaturationPhase
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.Locale

private enum class BaristaSubTab { BREW, RECIPES, BEANS, HISTORY, COACH }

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
    val beans by database.baristaBeanDao().observeAll()
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)
    val sessions by database.baristaSessionDao().observeRecentSessions(50)
        .collectAsStateWithLifecycle(initialValue = emptyList(), context = Dispatchers.Main.immediate)

    var activeSubTab by rememberSaveable { mutableStateOf(BaristaSubTab.BREW) }

    // Smooth timer, countdown 3-2-1, espresso saturation-slow warning & replay tick loop
    LaunchedEffect(uiState.snapshot.state, uiState.isReplaying, uiState.isReplayPaused) {
        if (uiState.isReplaying ||
            uiState.snapshot.state == BaristaBrewState.BREWING ||
            uiState.snapshot.state == BaristaBrewState.SATURATING ||
            uiState.snapshot.state == BaristaBrewState.PAUSED ||
            uiState.snapshot.state == BaristaBrewState.ARMED_COUNTDOWN
        ) {
            while (true) {
                delay(if (uiState.isReplaying) 80L else 150L)
                controller.refreshTimerTick()
            }
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.chassisBackground),
    ) {
        // 5-sub-tab compact bar (Brew | Recipes | Beans | History | Coach)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            val tabs = listOf(
                Triple(BaristaSubTab.BREW, R.string.barista_tab_brew, SkeuoIcons.PourOver),
                Triple(BaristaSubTab.RECIPES, R.string.barista_tab_recipes, SkeuoIcons.Receipt),
                Triple(BaristaSubTab.BEANS, R.string.barista_tab_beans, SkeuoIcons.CoffeeCup),
                Triple(BaristaSubTab.HISTORY, R.string.barista_tab_history, SkeuoIcons.History),
                Triple(BaristaSubTab.COACH, R.string.barista_tab_coach, SkeuoIcons.Sliders),
            )
            tabs.forEach { (tab, labelRes, icon) ->
                val selected = activeSubTab == tab
                SkeuoTactileButton(
                    label = stringResource(labelRes),
                    icon = icon,
                    selected = selected,
                    height = 36.dp,
                    horizontalPadding = 4.dp,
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
                        onToggleCountdown = { controller.setCountdownEnabled(!uiState.countdownEnabled) },
                        onClearGhost = { controller.clearGhostCurve() },
                        onClearRecipe = { controller.clearActiveRecipe() },
                        onModeSelect = { controller.setMode(it) },
                        onConfigureDoseRatio = { d, r -> controller.configureDoseAndRatio(d, r) },
                        onLockDose = { controller.lockDoseAndArm() },
                        onTimingClick = { controller.toggleTiming() },
                        onFinishClick = { controller.stopAndFreeze() },
                        onResetClick = { controller.reset() },
                        onTareClick = { controller.requestTare() },
                        onCycleReplaySpeed = {
                            val next = when (uiState.replaySpeed) {
                                1 -> 2
                                2 -> 4
                                else -> 1
                            }
                            controller.setReplaySpeed(next)
                        },
                        onStopReplay = { controller.stopReplay() },
                        onAskAiDialIn = {
                            val snap = uiState.snapshot
                            val recipeName = uiState.activeRecipe?.recipe?.title
                            val satInfo = if (snap.saturationElapsedMillis > 0L) {
                                ", saturation ${snap.saturationElapsedMillis / 1000L}s"
                            } else {
                                ""
                            }
                            val prompt = if (recipeName != null) {
                                "Analyze my live $recipeName brew (${snap.mode.name}, ${String.format(Locale.US, "%.1fg", snap.doseGrams)} dose, ${String.format(Locale.US, "%.1fg", snap.currentWeightGrams)} yield, ratio 1:${String.format(Locale.US, "%.1f", snap.liveRatio)}, flow ${String.format(Locale.US, "%.1f", snap.flowRateGs)} g/s$satInfo) and give concise dial-in tips."
                            } else {
                                "Give concise dial-in tips for my live ${snap.mode.name} brew (${String.format(Locale.US, "%.1fg", snap.doseGrams)} dose, ratio 1:${String.format(Locale.US, "%.1f", snap.liveRatio)}, flow ${String.format(Locale.US, "%.1f", snap.flowRateGs)} g/s$satInfo)."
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

                BaristaSubTab.BEANS -> {
                    BaristaBeansTab(
                        beans = beans,
                        activeBeanId = uiState.activeBeanId,
                        onSelectBean = { bean -> controller.selectActiveBean(bean) },
                        onSaveBean = { entity ->
                            scope.launch(Dispatchers.IO) {
                                database.baristaBeanDao().upsert(entity)
                            }
                        },
                        onDeleteBean = { id ->
                            scope.launch(Dispatchers.IO) {
                                database.baristaBeanDao().deleteById(id)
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
                        onReplaySession = { session, pts ->
                            controller.setGhostCurve(session.beanName, pts)
                            controller.startReplay(session.beanName, pts, speed = 2)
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
                        onToggleCountdown = { controller.setCountdownEnabled(it) },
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
            onSave = { entity, deductBeanGrams ->
                val ptsToSave = draft.recordedPoints.map {
                    BaristaTelemetryPointEntity(
                        sessionId = entity.id,
                        timestampMs = it.timestampMs,
                        weightGrams = it.massGrams,
                        flowRateGs = it.flowRateGs,
                        temperatureCelsius = it.temperatureCelsius,
                    )
                }
                val beanId = draft.activeBeanId
                scope.launch(Dispatchers.IO) {
                    database.baristaSessionDao().saveSessionWithTelemetry(entity, ptsToSave)
                    if (beanId != null && deductBeanGrams != null && deductBeanGrams > 0f) {
                        database.baristaBeanDao().deductWeight(
                            beanId = beanId,
                            usedGrams = deductBeanGrams,
                            updatedAtMs = System.currentTimeMillis(),
                        )
                    }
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
    onToggleCountdown: () -> Unit,
    onClearGhost: () -> Unit,
    onClearRecipe: () -> Unit,
    onModeSelect: (BaristaBrewMode) -> Unit,
    onConfigureDoseRatio: (Float, Float) -> Unit,
    onLockDose: () -> Unit,
    onTimingClick: () -> Unit,
    onFinishClick: () -> Unit,
    onResetClick: () -> Unit,
    onTareClick: () -> Unit,
    onCycleReplaySpeed: () -> Unit,
    onStopReplay: () -> Unit,
    onAskAiDialIn: () -> Unit,
) {
    val colors = LocalSkeuoColors.current
    val accents = rememberBaristaAccents()
    val snapshot = uiState.snapshot
    val pagerState = rememberPagerState(pageCount = { 2 })
    val scope = rememberCoroutineScope()
    var moreExpanded by rememberSaveable { mutableStateOf(false) }
    var showSetupDialog by remember { mutableStateOf(false) }

    // Timemore-style subtle 2000ms alpha pulse during WAIT_POUR / PAUSED / AUTO_FREEZE
    val shouldFlash = snapshot.state == BaristaBrewState.PAUSED ||
        snapshot.state == BaristaBrewState.AUTO_FREEZE ||
        snapshot.state == BaristaBrewState.ARMED
    val infiniteTransition = rememberInfiniteTransition(label = "metricFlash")
    val flashAlpha by infiniteTransition.animateFloat(
        initialValue = 1f,
        targetValue = 0.42f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_000),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "metricFlashAlpha",
    )
    val metricAlpha = if (shouldFlash) flashAlpha else 1f

    val totalSec = (snapshot.elapsedMillis / 1000L).toInt()
    val timerText = String.format(Locale.US, "%02d:%02d", totalSec / 60, totalSec % 60)
    val ratioText = if (snapshot.isSetupComplete) {
        String.format(Locale.US, "1:%.1f", snapshot.liveRatio)
    } else {
        "-:-"
    }
    val weightStr = if (isConnected || snapshot.currentWeightGrams > 0f || uiState.isReplaying) {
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
        BaristaBrewState.ARMED_COUNTDOWN -> stringResource(R.string.barista_state_countdown, snapshot.countdownRemainingSeconds ?: 3)
        BaristaBrewState.TARE_SETTLING -> stringResource(R.string.barista_state_tare_settling)
        BaristaBrewState.SATURATING -> stringResource(R.string.barista_state_saturating)
        BaristaBrewState.BREWING -> stringResource(R.string.barista_state_brewing)
        BaristaBrewState.PAUSED -> stringResource(R.string.barista_state_paused, snapshot.pauseRemainingSeconds ?: 0)
        BaristaBrewState.AUTO_FREEZE -> stringResource(R.string.barista_state_frozen)
        BaristaBrewState.COMPLETED -> stringResource(R.string.barista_state_completed)
    }
    val stateLed = when (snapshot.state) {
        BaristaBrewState.BREWING -> colors.ledEmeraldActive
        BaristaBrewState.SATURATING, BaristaBrewState.ARMED_COUNTDOWN -> accents.peelAmber
        BaristaBrewState.PAUSED, BaristaBrewState.ARMED -> colors.ledAmberThermal
        BaristaBrewState.AUTO_FREEZE -> accents.peelAmber
        else -> colors.labelEngraved
    }

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 10.dp, vertical = 2.dp),
    ) {
        val isLandscape = maxWidth >= 560.dp && maxWidth > maxHeight
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            // Always-visible tactile Mode Wheel (Manual | Pour-Over | Espresso)
            BrewModeWheel(
                selectedMode = snapshot.mode,
                enabled = !uiState.isBrewActive || uiState.isReplaying,
                onSelectMode = onModeSelect,
            )

            // Active Replay Banner
            if (uiState.isReplaying) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            drawRoundRect(color = accents.peelAmber.copy(alpha = 0.16f), cornerRadius = CornerRadius(10.dp.toPx()))
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.barista_replay_badge, uiState.replaySpeed, uiState.replaySourceTitle.orEmpty()),
                        style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                        color = accents.peelAmberText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SkeuoTactileButton(
                            label = "${uiState.replaySpeed}x",
                            height = 28.dp,
                            horizontalPadding = 8.dp,
                            onClick = onCycleReplaySpeed,
                        )
                        SkeuoTactileButton(
                            label = stringResource(R.string.barista_replay_stop),
                            height = 28.dp,
                            horizontalPadding = 8.dp,
                            isDestructive = true,
                            onClick = onStopReplay,
                        )
                    }
                }
            }

            // Primary Hero Telemetry Strip
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .drawBehind {
                        val r = 14.dp.toPx()
                        drawRoundRect(color = colors.bezelRecessed, cornerRadius = CornerRadius(r, r))
                        drawRoundRect(
                            color = colors.lcdScreenBackground,
                            topLeft = Offset(3.dp.toPx(), 3.dp.toPx()),
                            size = Size(size.width - 6.dp.toPx(), size.height - 6.dp.toPx()),
                            cornerRadius = CornerRadius(r - 2.dp.toPx(), r - 2.dp.toPx()),
                        )
                    }
                    .padding(horizontal = 12.dp, vertical = if (isLandscape) 6.dp else 8.dp),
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
                        SkeuoLedDot(
                            color = stateLed,
                            active = snapshot.state == BaristaBrewState.BREWING || snapshot.state == BaristaBrewState.SATURATING,
                            size = 8.dp,
                        )
                        Text(
                            text = stateText,
                            style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                            color = if (snapshot.state == BaristaBrewState.BREWING) colors.emeraldText else colors.lcdDigitPrimary,
                            maxLines = 1,
                        )
                        // 1-tap quick Dose & Ratio setup chip
                        Text(
                            text = String.format(Locale.US, "%.1fg | 1:%.1f", snapshot.doseGrams, snapshot.targetRatio),
                            style = SkeuoTypography.microLabel.copy(fontSize = 9.5.sp),
                            color = colors.cyanText,
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .clickable { showSetupDialog = true }
                                .drawBehind {
                                    drawRoundRect(color = colors.accentCyan.copy(alpha = 0.14f), cornerRadius = CornerRadius(6.dp.toPx()))
                                }
                                .padding(horizontal = 6.dp, vertical = 2.dp),
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = tempText?.let { "$it" } ?: thermalLabel,
                            style = SkeuoTypography.microLabel,
                            color = if (uiState.thermalZone == BrewThermalZone.OPTIMAL) colors.emeraldText else thermalColor,
                            maxLines = 1,
                        )
                        if (!isConnected && !uiState.isReplaying) {
                            SkeuoTactileButton(
                                label = "BT",
                                icon = SkeuoIcons.Bluetooth,
                                height = 26.dp,
                                horizontalPadding = 6.dp,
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
                    Row(
                        verticalAlignment = Alignment.Bottom,
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        modifier = Modifier.alpha(if (snapshot.state == BaristaBrewState.AUTO_FREEZE) metricAlpha else 1f),
                    ) {
                        Text(
                            text = weightStr,
                            style = SkeuoTypography.weightPrimary.copy(fontSize = if (isLandscape) 38.sp else 46.sp),
                            color = colors.lcdDigitPrimary,
                            maxLines = 1,
                        )
                        Text(
                            text = uiState.displayUnit.symbol,
                            style = SkeuoTypography.readoutSecondary.copy(fontSize = 15.sp),
                            color = colors.labelEngraved,
                            modifier = Modifier.padding(bottom = 7.dp),
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        Text(
                            text = if (snapshot.state == BaristaBrewState.ARMED_COUNTDOWN) {
                                "00:0${snapshot.countdownRemainingSeconds ?: 3}"
                            } else {
                                timerText
                            },
                            style = SkeuoTypography.readoutSecondary.copy(fontSize = if (isLandscape) 20.sp else 24.sp),
                            color = when (snapshot.state) {
                                BaristaBrewState.BREWING -> colors.emeraldText
                                BaristaBrewState.ARMED_COUNTDOWN, BaristaBrewState.SATURATING -> accents.peelAmberText
                                else -> colors.lcdDigitPrimary
                            },
                            modifier = Modifier.alpha(metricAlpha),
                        )
                        Text(
                            text = String.format(Locale.US, "%.1f g/s | %s", snapshot.flowRateGs, ratioText),
                            style = SkeuoTypography.microLabel,
                            color = accents.flowCurveAmberText,
                        )
                    }
                }
            }

            // Espresso Saturation / Pre-Infusion Badge (Black Mirror v2.8.1 parity)
            if (snapshot.mode == BaristaBrewMode.ESPRESSO &&
                (snapshot.saturationPhase == SaturationPhase.TIMING || snapshot.saturationElapsedMillis > 0L)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .drawBehind {
                            val bg = if (snapshot.saturationSlowWarning) colors.ledAmberThermal else colors.accentCyan
                            drawRoundRect(color = bg.copy(alpha = 0.16f), cornerRadius = CornerRadius(8.dp.toPx()))
                        }
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(R.string.barista_saturation_label, (snapshot.saturationElapsedMillis / 1000L).toInt()),
                        style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Bold),
                        color = if (snapshot.saturationSlowWarning) colors.amberText else colors.cyanText,
                    )
                    if (snapshot.saturationSlowWarning) {
                        Text(
                            text = stringResource(R.string.barista_saturation_slow),
                            style = SkeuoTypography.microLabel,
                            color = colors.amberText,
                        )
                    }
                }
            }

            // Active Recipe Coach Step Banner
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
                        .padding(horizontal = 10.dp, vertical = 4.dp),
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

            // Main Visualization Stage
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
                        ratioKind = snapshot.ratioKind,
                        setupComplete = snapshot.isSetupComplete,
                        isEspressoMode = snapshot.mode == BaristaBrewMode.ESPRESSO,
                        isInTargetZone = uiState.coachStatus?.isWithinTargetWindow == true,
                        modifier = Modifier
                            .weight(0.38f)
                            .fillMaxHeight(),
                    )
                    FlowBarMeter(
                        flowRateGs = snapshot.flowRateGs,
                        isEspressoMode = snapshot.mode == BaristaBrewMode.ESPRESSO,
                        modifier = Modifier.fillMaxHeight(),
                    )
                    DualAxisBrewCurveCanvas(
                        points = uiState.recordedPoints,
                        ghostPoints = uiState.ghostPoints,
                        targetMaxMassGrams = snapshot.targetWaterGrams,
                        modifier = Modifier
                            .weight(0.52f)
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
                        height = 32.dp,
                        onClick = { scope.launch { pagerState.animateScrollToPage(0) } },
                        accentColor = if (pagerState.currentPage == 0) accents.peelAmber else null,
                        modifier = Modifier.weight(1f),
                    )
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_label_stage_curve),
                        icon = SkeuoIcons.LineChart,
                        selected = pagerState.currentPage == 1,
                        height = 32.dp,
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
                        Row(
                            modifier = Modifier.fillMaxSize(),
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            CircularArcRatioGauge(
                                currentWeightGrams = snapshot.currentWeightGrams,
                                targetWaterGrams = snapshot.targetWaterGrams,
                                liveRatio = snapshot.liveRatio,
                                targetRatio = snapshot.targetRatio,
                                ratioKind = snapshot.ratioKind,
                                setupComplete = snapshot.isSetupComplete,
                                isEspressoMode = snapshot.mode == BaristaBrewMode.ESPRESSO,
                                isInTargetZone = uiState.coachStatus?.isWithinTargetWindow == true,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            )
                            FlowBarMeter(
                                flowRateGs = snapshot.flowRateGs,
                                isEspressoMode = snapshot.mode == BaristaBrewMode.ESPRESSO,
                                modifier = Modifier.fillMaxHeight(),
                            )
                        }
                    } else {
                        DualAxisBrewCurveCanvas(
                            points = uiState.recordedPoints,
                            ghostPoints = uiState.ghostPoints,
                            targetMaxMassGrams = snapshot.targetWaterGrams,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                }
            }

            // Fixed 80% target marker horizontal ratio progress bar
            RatioProgressBar(
                currentWeightGrams = snapshot.currentWeightGrams,
                targetWaterGrams = snapshot.targetWaterGrams,
                ratioKind = snapshot.ratioKind,
            )

            // Expandable Options Tray (Lock Dose, Unit, Audio, TTS Coach, Countdown, Ask AI, Clear Ghost/Recipe)
            AnimatedVisibility(visible = moreExpanded) {
                SkeuoSectionCard {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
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
                            SkeuoTactileButton(
                                label = stringResource(R.string.barista_btn_reset),
                                icon = SkeuoIcons.Reset,
                                height = 36.dp,
                                onClick = {
                                    onResetClick()
                                    moreExpanded = false
                                },
                                modifier = Modifier.weight(0.9f),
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
                                colors = SwitchDefaults.colors(checkedTrackColor = colors.ledEmeraldActive),
                            )
                        }

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = stringResource(R.string.barista_coach_countdown_title),
                                style = SkeuoTypography.microLabel,
                                color = colors.lcdDigitPrimary,
                            )
                            Switch(
                                checked = uiState.countdownEnabled,
                                onCheckedChange = { onToggleCountdown() },
                                colors = SwitchDefaults.colors(checkedTrackColor = accents.peelAmber),
                            )
                        }
                    }
                }
            }

            // 3-Slot Tactile BrewControlButtonView Dock: Tare | Start/Pause/Resume | Finish/More
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SkeuoTactileButton(
                    label = stringResource(R.string.barista_btn_tare),
                    icon = SkeuoIcons.Tare,
                    height = 46.dp,
                    onClick = onTareClick,
                    modifier = Modifier.weight(0.85f),
                )
                val primaryLabel = when {
                    uiState.isReplaying && uiState.isReplayPaused -> stringResource(R.string.barista_btn_resume)
                    uiState.isReplaying -> stringResource(R.string.barista_btn_pause)
                    snapshot.state == BaristaBrewState.BREWING || snapshot.state == BaristaBrewState.SATURATING -> stringResource(R.string.barista_btn_pause)
                    snapshot.state == BaristaBrewState.PAUSED -> stringResource(R.string.barista_btn_resume)
                    snapshot.state == BaristaBrewState.AUTO_FREEZE || snapshot.state == BaristaBrewState.COMPLETED -> stringResource(R.string.barista_btn_reset)
                    else -> stringResource(R.string.barista_btn_start)
                }
                val primaryIcon = when {
                    (uiState.isReplaying && !uiState.isReplayPaused) ||
                        snapshot.state == BaristaBrewState.BREWING ||
                        snapshot.state == BaristaBrewState.SATURATING -> SkeuoIcons.Pause
                    snapshot.state == BaristaBrewState.AUTO_FREEZE || snapshot.state == BaristaBrewState.COMPLETED -> SkeuoIcons.Reset
                    else -> SkeuoIcons.Play
                }
                val primaryAccent = when {
                    snapshot.state == BaristaBrewState.BREWING || snapshot.state == BaristaBrewState.SATURATING -> colors.ledAmberThermal
                    snapshot.state == BaristaBrewState.AUTO_FREEZE || snapshot.state == BaristaBrewState.COMPLETED -> accents.peelAmber
                    else -> colors.ledEmeraldActive
                }
                SkeuoTactileButton(
                    label = primaryLabel,
                    icon = primaryIcon,
                    selected = snapshot.state == BaristaBrewState.BREWING || snapshot.state == BaristaBrewState.SATURATING,
                    height = 46.dp,
                    accentColor = primaryAccent,
                    onClick = onTimingClick,
                    modifier = Modifier.weight(1.25f),
                )
                if (snapshot.state == BaristaBrewState.BREWING ||
                    snapshot.state == BaristaBrewState.PAUSED ||
                    snapshot.state == BaristaBrewState.SATURATING
                ) {
                    SkeuoTactileButton(
                        label = stringResource(R.string.barista_btn_finish),
                        icon = SkeuoIcons.Check,
                        height = 46.dp,
                        horizontalPadding = 8.dp,
                        accentColor = colors.ledEmeraldActive,
                        onClick = onFinishClick,
                        modifier = Modifier.weight(0.85f),
                    )
                } else {
                    SkeuoTactileButton(
                        label = stringResource(if (moreExpanded) R.string.barista_label_less else R.string.barista_label_more),
                        icon = if (moreExpanded) SkeuoIcons.ChevronDown else SkeuoIcons.ChevronUp,
                        selected = moreExpanded,
                        height = 46.dp,
                        horizontalPadding = 6.dp,
                        onClick = { moreExpanded = !moreExpanded },
                        modifier = Modifier.weight(0.75f),
                    )
                }
            }
        }
    }

    if (showSetupDialog) {
        DoseRatioSetupDialog(
            initialDose = snapshot.doseGrams,
            initialRatio = snapshot.targetRatio,
            onDismiss = { showSetupDialog = false },
            onApply = { d, r ->
                onConfigureDoseRatio(d, r)
                showSetupDialog = false
            },
        )
    }
}

@Composable
private fun DoseRatioSetupDialog(
    initialDose: Float,
    initialRatio: Float,
    onDismiss: () -> Unit,
    onApply: (Float, Float) -> Unit,
) {
    val colors = LocalSkeuoColors.current
    var doseStr by remember { mutableStateOf(String.format(Locale.US, "%.1f", initialDose)) }
    var ratioStr by remember { mutableStateOf(String.format(Locale.US, "%.1f", initialRatio)) }

    val fieldColors = OutlinedTextFieldDefaults.colors(
        focusedBorderColor = colors.accentCyan,
        unfocusedBorderColor = colors.dividerHairline,
        focusedTextColor = colors.lcdDigitPrimary,
        unfocusedTextColor = colors.lcdDigitPrimary,
        focusedLabelColor = colors.cyanText,
        unfocusedLabelColor = colors.labelEngraved,
        cursorColor = colors.accentCyan,
    )

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.chassisBackground,
        title = {
            Text(
                text = stringResource(R.string.barista_setup_dialog_title),
                style = SkeuoTypography.cardTitle,
                color = colors.lcdDigitPrimary,
            )
        },
        text = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = doseStr,
                    onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) doseStr = it },
                    label = { Text(stringResource(R.string.barista_builder_dose)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f),
                )
                OutlinedTextField(
                    value = ratioStr,
                    onValueChange = { if (it.all { c -> c.isDigit() || c == '.' }) ratioStr = it },
                    label = { Text(stringResource(R.string.barista_setup_ratio_label)) },
                    singleLine = true,
                    colors = fieldColors,
                    modifier = Modifier.weight(1f),
                )
            }
        },
        confirmButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_setup_apply),
                icon = SkeuoIcons.Check,
                height = 42.dp,
                accentColor = colors.ledEmeraldActive,
                onClick = {
                    val d = (doseStr.toFloatOrNull() ?: initialDose).coerceIn(1f, 500f)
                    val r = (ratioStr.toFloatOrNull() ?: initialRatio).coerceIn(0.5f, 40f)
                    onApply(d, r)
                },
            )
        },
        dismissButton = {
            SkeuoTactileButton(
                label = stringResource(R.string.barista_builder_cancel),
                height = 42.dp,
                onClick = onDismiss,
            )
        },
    )
}

@Composable
private fun BaristaCoachTab(
    uiState: BaristaUiState,
    isConnected: Boolean,
    onToggleAudio: (Boolean) -> Unit,
    onToggleTtsCoach: (Boolean) -> Unit,
    onToggleCountdown: (Boolean) -> Unit,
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
                ToggleRow(
                    title = stringResource(R.string.barista_coach_audio_title),
                    desc = stringResource(R.string.barista_coach_audio_desc),
                    checked = uiState.audioCueEnabled,
                    onCheckedChange = onToggleAudio,
                    accent = colors.ledEmeraldActive,
                )
                ToggleRow(
                    title = stringResource(R.string.barista_coach_tts_title),
                    desc = stringResource(R.string.barista_coach_tts_desc),
                    checked = uiState.ttsCoachEnabled,
                    onCheckedChange = onToggleTtsCoach,
                    accent = accents.peelAmber,
                )
                ToggleRow(
                    title = stringResource(R.string.barista_coach_countdown_title),
                    desc = stringResource(R.string.barista_coach_countdown_desc),
                    checked = uiState.countdownEnabled,
                    onCheckedChange = onToggleCountdown,
                    accent = colors.accentCyan,
                )
            }
        }

        // Interactive 6-step lightweight Canvas Brew Guide
        BaristaGuideCard()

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

        SkeuoSectionHeader(title = stringResource(R.string.barista_coach_prompts_title))
        listOf(
            stringResource(R.string.barista_coach_prompt_recipe),
            stringResource(R.string.barista_coach_prompt_dialin),
            stringResource(R.string.barista_coach_prompt_review),
        ).forEach { prompt ->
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
private fun ToggleRow(
    title: String,
    desc: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    accent: androidx.compose.ui.graphics.Color,
) {
    val colors = LocalSkeuoColors.current
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = SkeuoTypography.body.copy(fontWeight = FontWeight.SemiBold),
                color = colors.lcdDigitPrimary,
            )
            Text(
                text = desc,
                style = SkeuoTypography.microLabel.copy(fontWeight = FontWeight.Normal),
                color = colors.labelEngraved,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            colors = SwitchDefaults.colors(checkedTrackColor = accent),
        )
    }
}
