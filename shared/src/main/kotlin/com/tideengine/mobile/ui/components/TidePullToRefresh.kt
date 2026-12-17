package com.tideengine.mobile.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animate
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.Velocity
import androidx.compose.ui.unit.dp
import com.tideengine.mobile.shared.R
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.roundToInt

private const val PULL_THRESHOLD_DP = 60f
private const val PULL_MAX_DP = 96f
private const val REFRESH_HOLD_DP = 60f
private const val INDICATOR_BLOCK_DP = 46f
private const val MIN_REFRESH_SHOW_MS = 550L
private const val COMPLETE_SHOW_MS = 420L
private const val COLLAPSE_MS = 260

private enum class TideRefreshPhase {
    Idle,
    Pulling,
    Armed,
    Refreshing,
    Complete,
}

@Stable
private class TidePullState {
    var phase by mutableStateOf(TideRefreshPhase.Idle)
    var dragOffset by mutableFloatStateOf(0f)
    var rawTouch by mutableFloatStateOf(0f)
    var animationJob: Job? = null
    var refreshStartedAt: Long = 0L

    fun cancelAnimation() {
        animationJob?.cancel()
        animationJob = null
    }

    fun dragBy(delta: Float, maxPullPx: Float, thresholdPx: Float) {
        if (phase == TideRefreshPhase.Refreshing || phase == TideRefreshPhase.Complete) return
        if (phase == TideRefreshPhase.Idle && dragOffset > 0f) {
            rawTouch = inverseDamped(dragOffset, maxPullPx)
        }
        cancelAnimation()
        rawTouch = (rawTouch + delta).coerceAtLeast(0f)
        dragOffset = damped(rawTouch, maxPullPx).coerceIn(0f, maxPullPx)
        phase = when {
            dragOffset >= thresholdPx -> TideRefreshPhase.Armed
            dragOffset > 0.5f -> TideRefreshPhase.Pulling
            else -> {
                rawTouch = 0f
                TideRefreshPhase.Idle
            }
        }
    }

    private fun damped(raw: Float, maxPullPx: Float): Float =
        maxPullPx * (1f - exp(-raw / maxPullPx))

    private fun inverseDamped(offset: Float, maxPullPx: Float): Float =
        -maxPullPx * ln((1f - offset / maxPullPx).coerceIn(0.001f, 1f))
}

/**
 * 自定义下拉刷新容器：阻尼位移有上限，使用进度圆环、旋转指示器与短促的完成态，
 * 避免系统组件在长距离拖动时把指示器拉成长条并大幅顶开列表。
 */
@Composable
fun TidePullToRefresh(
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(0.dp),
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()
    val state = remember { TidePullState() }
    val thresholdPx = with(density) { PULL_THRESHOLD_DP.dp.toPx() }
    val maxPullPx = with(density) { PULL_MAX_DP.dp.toPx() }
    val refreshHoldPx = with(density) { REFRESH_HOLD_DP.dp.toPx() }
    val indicatorBlockPx = with(density) { INDICATOR_BLOCK_DP.dp.toPx() }
    val onRefreshState = rememberUpdatedState(onRefresh)
    val haptic = LocalHapticFeedback.current

    val connection = remember(state, thresholdPx, maxPullPx, enabled) {
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || source != NestedScrollSource.UserInput) return Offset.Zero
                if (state.phase == TideRefreshPhase.Refreshing || state.phase == TideRefreshPhase.Complete) return Offset.Zero
                if (available.y < 0f && state.dragOffset > 0f) {
                    val before = state.dragOffset
                    state.dragBy(available.y, maxPullPx, thresholdPx)
                    val consumedY = state.dragOffset - before
                    if (consumedY < 0f) return Offset(0f, consumedY)
                }
                return Offset.Zero
            }

            override fun onPostScroll(consumed: Offset, available: Offset, source: NestedScrollSource): Offset {
                if (!enabled || source != NestedScrollSource.UserInput) return Offset.Zero
                if (state.phase == TideRefreshPhase.Refreshing || state.phase == TideRefreshPhase.Complete) return Offset.Zero
                if (available.y > 0f) {
                    state.dragBy(available.y, maxPullPx, thresholdPx)
                    return Offset(0f, available.y)
                }
                return Offset.Zero
            }

            override suspend fun onPreFling(available: Velocity): Velocity = Velocity.Zero

            override suspend fun onPostFling(consumed: Velocity, available: Velocity): Velocity = Velocity.Zero
        }
    }

    LaunchedEffect(state.phase) {
        if (state.phase == TideRefreshPhase.Armed) {
            haptic.performHapticFeedback(HapticFeedbackType.GestureThresholdActivate)
        }
    }

    LaunchedEffect(state.phase, isRefreshing) {
        if (state.phase != TideRefreshPhase.Refreshing) return@LaunchedEffect
        if (isRefreshing) return@LaunchedEffect
        val elapsed = System.currentTimeMillis() - state.refreshStartedAt
        if (elapsed < MIN_REFRESH_SHOW_MS) delay(MIN_REFRESH_SHOW_MS - elapsed)
        if (state.phase == TideRefreshPhase.Refreshing) {
            state.phase = TideRefreshPhase.Complete
        }
    }

    LaunchedEffect(state.phase) {
        if (state.phase != TideRefreshPhase.Complete) return@LaunchedEffect
        delay(COMPLETE_SHOW_MS)
        if (state.phase == TideRefreshPhase.Complete) {
            animate(
                initialValue = state.dragOffset,
                targetValue = 0f,
                animationSpec = tween(durationMillis = COLLAPSE_MS, easing = FastOutSlowInEasing),
            ) { value, _ -> state.dragOffset = value }
            if (state.phase == TideRefreshPhase.Complete) {
                state.dragOffset = 0f
                state.rawTouch = 0f
                state.phase = TideRefreshPhase.Idle
            }
        }
    }

    Box(
        modifier = modifier
            .nestedScroll(connection)
            .pointerInput(state, refreshHoldPx, enabled) {
                awaitPointerEventScope {
                    while (true) {
                        val event = awaitPointerEvent()
                        val phase = state.phase
                        if ((phase == TideRefreshPhase.Pulling || phase == TideRefreshPhase.Armed) &&
                            event.changes.all { !it.pressed }
                        ) {
                            if (phase == TideRefreshPhase.Armed && enabled) {
                                state.phase = TideRefreshPhase.Refreshing
                                state.refreshStartedAt = System.currentTimeMillis()
                                state.rawTouch = 0f
                                state.cancelAnimation()
                                state.animationJob = scope.launch {
                                    animate(
                                        initialValue = state.dragOffset,
                                        targetValue = refreshHoldPx,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    ) { value, _ -> state.dragOffset = value }
                                }
                                onRefreshState.value()
                            } else {
                                state.cancelAnimation()
                                state.animationJob = scope.launch {
                                    animate(
                                        initialValue = state.dragOffset,
                                        targetValue = 0f,
                                        animationSpec = spring(
                                            dampingRatio = Spring.DampingRatioNoBouncy,
                                            stiffness = Spring.StiffnessMediumLow,
                                        ),
                                    ) { value, _ -> state.dragOffset = value }
                                    if (state.phase != TideRefreshPhase.Refreshing && state.phase != TideRefreshPhase.Complete) {
                                        state.dragOffset = 0f
                                        state.rawTouch = 0f
                                        state.phase = TideRefreshPhase.Idle
                                    }
                                }
                            }
                        }
                    }
                }
            }
    ) {
        Column(Modifier.fillMaxSize()) {
            Spacer(Modifier.height(with(density) { state.dragOffset.toDp() }))
            Box(Modifier.weight(1f).fillMaxWidth()) { content() }
        }
        val progress = if (thresholdPx > 0f) (state.dragOffset / thresholdPx).coerceIn(0f, 1f) else 0f
        TideRefreshIndicator(
            phase = state.phase,
            progress = progress,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .offset {
                    // 指示器贴在列表顶部，随下拉打开的间隙一起下移，避免压住列表首项。
                    val gapTop = contentPadding.calculateTopPadding().toPx() - 12.dp.toPx()
                    val gapHeight = 12.dp.toPx() + state.dragOffset
                    val top = gapTop + max(0f, gapHeight - indicatorBlockPx)
                    IntOffset(0, top.roundToInt())
                },
        )
    }
}

@Composable
private fun TideRefreshIndicator(
    phase: TideRefreshPhase,
    progress: Float,
    modifier: Modifier = Modifier,
) {
    val scheme = COUITheme.colorScheme
    val label = stringResource(
        when (phase) {
            TideRefreshPhase.Armed -> R.string.pull_refresh_release
            TideRefreshPhase.Refreshing -> R.string.pull_refresh_refreshing
            TideRefreshPhase.Complete -> R.string.pull_refresh_complete
            else -> R.string.pull_refresh_down
        },
    )
    val color = when (phase) {
        TideRefreshPhase.Armed, TideRefreshPhase.Refreshing, TideRefreshPhase.Complete -> scheme.primary
        else -> scheme.labelSecondary
    }
    val alpha = when (phase) {
        TideRefreshPhase.Idle -> 0f
        TideRefreshPhase.Pulling -> ((progress - 0.2f) / 0.4f).coerceIn(0f, 1f)
        TideRefreshPhase.Complete -> progress.coerceIn(0f, 1f)
        else -> 1f
    }
    val scale = when (phase) {
        TideRefreshPhase.Pulling -> 0.75f + 0.25f * progress
        TideRefreshPhase.Complete -> 0.85f + 0.15f * progress
        else -> 1f
    }

    val rotation = remember { mutableFloatStateOf(0f) }
    LaunchedEffect(phase) {
        if (phase != TideRefreshPhase.Refreshing) {
            rotation.floatValue = 0f
            return@LaunchedEffect
        }
        var last = withFrameNanos { it }
        while (isActive) {
            val now = withFrameNanos { it }
            val deltaSeconds = (now - last) / 1_000_000_000f
            last = now
            rotation.floatValue = (rotation.floatValue + deltaSeconds * 400f) % 360f
        }
    }

    Column(
        modifier = modifier.graphicsLayer {
            this.alpha = alpha
            scaleX = scale
            scaleY = scale
        },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Canvas(Modifier.size(24.dp)) {
            val strokeWidth = 2.5.dp.toPx()
            val radius = (size.minDimension - strokeWidth) / 2f
            val center = Offset(size.width / 2f, size.height / 2f)
            val topLeft = Offset(center.x - radius, center.y - radius)
            val arcSize = Size(radius * 2f, radius * 2f)
            drawCircle(
                color = color.copy(alpha = 0.16f),
                radius = radius,
                center = center,
                style = Stroke(strokeWidth, cap = StrokeCap.Round),
            )
            when (phase) {
                TideRefreshPhase.Refreshing -> {
                    rotate(rotation.floatValue) {
                        drawArc(
                            color = color,
                            startAngle = -90f,
                            sweepAngle = 270f,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(strokeWidth, cap = StrokeCap.Round),
                        )
                    }
                }

                TideRefreshPhase.Complete -> {
                    val path = Path().apply {
                        moveTo(size.width * 0.28f, size.height * 0.52f)
                        lineTo(size.width * 0.44f, size.height * 0.68f)
                        lineTo(size.width * 0.74f, size.height * 0.34f)
                    }
                    drawPath(
                        path = path,
                        color = color,
                        style = Stroke(strokeWidth, cap = StrokeCap.Round, join = StrokeJoin.Round),
                    )
                }

                else -> {
                    if (progress > 0.01f) {
                        drawArc(
                            color = color,
                            startAngle = -90f,
                            sweepAngle = 360f * progress,
                            useCenter = false,
                            topLeft = topLeft,
                            size = arcSize,
                            style = Stroke(strokeWidth, cap = StrokeCap.Round),
                        )
                    }
                }
            }
        }
        Text(
            text = label,
            style = COUITheme.textStyles.bodyS,
            color = color,
        )
    }
}
