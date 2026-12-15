package com.tideengine.mobile.ui.components

import android.graphics.BitmapFactory
import android.os.SystemClock
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tideengine.mobile.ServiceLocator
import com.tideengine.mobile.api.dto.NextCaptchaChallengeResponse
import com.tideengine.mobile.api.dto.NextCaptchaTrackInput
import com.tideengine.mobile.api.dto.NextCaptchaTrackPoint
import com.tideengine.mobile.shared.R
import io.github.suqi8.coui.kmp.basic.Card
import io.github.suqi8.coui.kmp.basic.Text
import io.github.suqi8.coui.kmp.theme.COUITheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_TRACK_POINTS = 512

/**
 * 邮箱验证码前的滑块验证。挑战与 CAP 证明均由服务端签发，
 * 这里只采集真实手指轨迹并提交，不伪造位置或速度。
 */
@Composable
internal fun CaptchaSliderDialog(
    email: String,
    onDismiss: () -> Unit,
    onVerified: (String) -> Unit,
) {
    val scheme = COUITheme.colorScheme
    val resources = LocalResources.current
    val scope = rememberCoroutineScope()

    var refreshKey by remember { mutableStateOf(0) }
    var challenge by remember { mutableStateOf<NextCaptchaChallengeResponse?>(null) }
    var masterImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var tileImage by remember { mutableStateOf<ImageBitmap?>(null) }
    var capToken by remember { mutableStateOf<String?>(null) }
    var loading by remember { mutableStateOf(true) }
    var solvingCap by remember { mutableStateOf(false) }
    var verifying by remember { mutableStateOf(false) }
    var success by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }
    var sliderX by remember { mutableStateOf(0.0) }

    val loadingMessage = stringResource(R.string.captcha_loading)
    val solvingMessage = stringResource(R.string.captcha_solving)
    val incompleteMessage = stringResource(R.string.captcha_incomplete)
    val capFailedMessage = stringResource(R.string.captcha_cap_failed)
    val imageFailedMessage = stringResource(R.string.captcha_image_failed)
    val tooFastMessage = stringResource(R.string.captcha_too_fast)
    val failedMessage = stringResource(R.string.captcha_failed)

    val latestOnVerified by rememberUpdatedState(onVerified)

    LaunchedEffect(refreshKey, email) {
        challenge = null
        masterImage = null
        tileImage = null
        capToken = null
        error = null
        verifying = false
        success = false
        loading = true
        solvingCap = false
        sliderX = 0.0
        try {
            val next = ServiceLocator.auth.nextCaptchaChallenge(email)
            challenge = next
            val decoded = withContext(Dispatchers.Default) {
                decodeCapImage(next.masterImage) to decodeCapImage(next.tileImage)
            }
            masterImage = decoded.first
            tileImage = decoded.second
            if (decoded.first == null || decoded.second == null) {
                error = imageFailedMessage
            } else if (next.capRequired) {
                val proof = next.capChallenge
                if (proof == null) {
                    error = incompleteMessage
                } else {
                    solvingCap = true
                    try {
                        capToken = ServiceLocator.capVerifier.verify(
                            ServiceLocator.apiBaseUrl,
                            action = "email_code",
                            subject = email,
                            capChallenge = proof,
                        )
                    } catch (throwable: Throwable) {
                        if (throwable is CancellationException) throw throwable
                        error = capFailedMessage
                    } finally {
                        solvingCap = false
                    }
                }
            }
        } catch (throwable: Throwable) {
            if (throwable is CancellationException) throw throwable
            error = errorText(throwable, resources)
        } finally {
            loading = false
        }
    }

    val currentChallenge = challenge
    val maxX = currentChallenge?.let {
        (it.imageWidth - it.tileWidth).coerceAtLeast(1).toDouble()
    } ?: 1.0
    val canDrag = currentChallenge != null && !loading && !verifying && !success &&
        error == null && masterImage != null && tileImage != null &&
        (!currentChallenge.capRequired || capToken != null)
    val currentCanDrag by rememberUpdatedState(canDrag)
    val currentCapToken by rememberUpdatedState(capToken)

    fun submit(x: Double, points: List<NextCaptchaTrackPoint>) {
        val active = challenge ?: return
        if (!currentCanDrag || verifying || success) return
        verifying = true
        error = null
        val track = NextCaptchaTrackInput(
            input = "touch",
            durationMs = points.last().t,
            points = points,
        )
        scope.launch {
            try {
                val result = ServiceLocator.auth.nextCaptchaVerify(
                    challengeId = active.challengeId,
                    x = x,
                    track = track,
                    capToken = currentCapToken,
                )
                if (result.success) {
                    success = true
                    verifying = false
                    sliderX = (active.imageWidth - active.tileWidth).coerceAtLeast(1).toDouble()
                    delay(250)
                    latestOnVerified(result.token)
                } else {
                    verifying = false
                    error = failedMessage
                    sliderX = 0.0
                }
            } catch (throwable: Throwable) {
                if (throwable is CancellationException) throw throwable
                verifying = false
                error = errorText(throwable, resources)
                sliderX = 0.0
            }
        }
    }

    Dialog(
        onDismissRequest = { if (!verifying && !success) onDismiss() },
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            dismissOnBackPress = !verifying && !success,
            dismissOnClickOutside = false,
        ),
    ) {
        Box(
            modifier = Modifier.fillMaxSize().padding(16.dp),
            contentAlignment = Alignment.Center,
        ) {
            Card(modifier = Modifier.fillMaxWidth().widthIn(max = 420.dp)) {
                Column(
                    modifier = Modifier.padding(20.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(
                        text = stringResource(R.string.captcha_title),
                        style = COUITheme.textStyles.buttonL,
                    )
                    Text(
                        text = stringResource(R.string.captcha_subtitle),
                        style = COUITheme.textStyles.bodyM,
                        color = scheme.labelSecondary,
                    )

                    val master = masterImage
                    val tile = tileImage
                    if (master != null && tile != null && currentChallenge != null) {
                        BoxWithConstraints(
                            modifier = Modifier
                                .fillMaxWidth()
                                .aspectRatio(
                                    currentChallenge.imageWidth.toFloat() /
                                        currentChallenge.imageHeight.coerceAtLeast(1).toFloat(),
                                )
                                .clip(RoundedCornerShape(12.dp))
                                .background(scheme.container4),
                        ) {
                            val containerWidth = maxWidth
                            val tileWidth = containerWidth *
                                (currentChallenge.tileWidth.toFloat() / currentChallenge.imageWidth.coerceAtLeast(1))
                            val tileHeight = containerWidth *
                                (currentChallenge.tileHeight.toFloat() / currentChallenge.imageWidth.coerceAtLeast(1))
                            val progress = (sliderX / maxX).coerceIn(0.0, 1.0).toFloat()
                            Image(
                                bitmap = master,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier.fillMaxSize(),
                            )
                            Image(
                                bitmap = tile,
                                contentDescription = null,
                                contentScale = ContentScale.FillBounds,
                                modifier = Modifier
                                    .width(tileWidth)
                                    .height(tileHeight)
                                    .offset(x = containerWidth * progress),
                            )
                        }
                    } else {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(160.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(scheme.container4),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = if (error != null) error.orEmpty() else loadingMessage,
                                style = COUITheme.textStyles.bodyM,
                                color = if (error != null) scheme.error else scheme.labelSecondary,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }

                    val errorMessage = error
                    val statusText = when {
                        errorMessage != null -> errorMessage
                        success -> stringResource(R.string.captcha_success)
                        verifying -> stringResource(R.string.captcha_verifying)
                        loading -> if (solvingCap) solvingMessage else loadingMessage
                        else -> null
                    }
                    if (statusText != null) {
                        Text(
                            text = statusText,
                            style = COUITheme.textStyles.bodyM,
                            color = when {
                                errorMessage != null -> scheme.error
                                success -> scheme.primary
                                else -> scheme.labelSecondary
                            },
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    val railChallenge = currentChallenge
                    val railProgress = (sliderX / maxX).coerceIn(0.0, 1.0).toFloat()
                    BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(58.dp)
                            .clip(RoundedCornerShape(29.dp))
                            .background(scheme.container4)
                            .pointerInput(railChallenge?.challengeId, maxX) {
                                if (railChallenge == null) return@pointerInput
                                val availablePx = (size.width - 48.dp.toPx()).coerceAtLeast(1f)
                                val scale = maxX / availablePx
                                awaitEachGesture {
                                    val down = awaitFirstDown(requireUnconsumed = false)
                                    if (!currentCanDrag) return@awaitEachGesture
                                    down.consume()
                                    sliderX = 0.0
                                    val startX = down.position.x
                                    val startY = down.position.y
                                    val startTime = SystemClock.elapsedRealtime()
                                    val points = mutableListOf(NextCaptchaTrackPoint(0.0, 0.0, 0L))
                                    var lastTrackX = 0.0
                                    var lastTrackY = 0.0
                                    var lastTrackT = 0L
                                    var latestX = 0.0
                                    var released = false
                                    val pointerId = down.id
                                    while (true) {
                                        val event = awaitPointerEvent()
                                        val change = event.changes.firstOrNull { it.id == pointerId } ?: break
                                        val t = (SystemClock.elapsedRealtime() - startTime).coerceIn(0L, 120_000L)
                                        val x = ((change.position.x - startX) * scale).coerceIn(0.0, maxX)
                                        val y = (change.position.y - startY) * scale
                                        latestX = x
                                        sliderX = x
                                        if (!change.pressed) {
                                            val finalT = when {
                                                t > lastTrackT -> t
                                                x != lastTrackX || y != lastTrackY ->
                                                    (lastTrackT + 1).coerceAtMost(120_000L)
                                                else -> lastTrackT
                                            }
                                            if (finalT > lastTrackT || x != lastTrackX || y != lastTrackY) {
                                                if (points.size < MAX_TRACK_POINTS) {
                                                    points.add(NextCaptchaTrackPoint(x, y, finalT))
                                                } else {
                                                    // 轨迹点已满时用真实抬起位置替换末点，保证提交坐标准确。
                                                    points[points.lastIndex] = NextCaptchaTrackPoint(x, y, finalT)
                                                }
                                                lastTrackX = x
                                                lastTrackY = y
                                                lastTrackT = finalT
                                            }
                                            released = true
                                            change.consume()
                                            break
                                        }
                                        // 同一毫秒内不记录带位移的点，避免服务端把 dt=0 的移动判为异常。
                                        if ((x != lastTrackX || y != lastTrackY) &&
                                            points.size < MAX_TRACK_POINTS && t > lastTrackT
                                        ) {
                                            points.add(NextCaptchaTrackPoint(x, y, t))
                                            lastTrackX = x
                                            lastTrackY = y
                                            lastTrackT = t
                                        }
                                        change.consume()
                                    }
                                    if (!released) {
                                        sliderX = 0.0
                                        return@awaitEachGesture
                                    }
                                    when {
                                        latestX <= 0.5 -> {
                                            sliderX = 0.0
                                        }
                                        !currentCanDrag -> {
                                            sliderX = 0.0
                                        }
                                        lastTrackT < 300L || !hasEnoughTrackPoints(points) -> {
                                            error = tooFastMessage
                                            sliderX = 0.0
                                        }
                                        else -> submit(latestX, points)
                                    }
                                }
                            },
                    ) {
                        val handleOffset = (maxWidth - 48.dp).coerceAtLeast(0.dp) * railProgress
                        if (sliderX <= 0.5 && !verifying && !success) {
                            Text(
                                text = stringResource(R.string.captcha_ready),
                                style = COUITheme.textStyles.bodyM,
                                color = scheme.labelSecondary,
                                textAlign = TextAlign.Center,
                                modifier = Modifier
                                    .align(Alignment.Center)
                                    .padding(start = 56.dp, end = 12.dp),
                            )
                        }
                        Box(
                            modifier = Modifier
                                .align(Alignment.CenterStart)
                                .offset(x = handleOffset)
                                .size(48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(
                                    if (canDrag || verifying || success) {
                                        scheme.primary
                                    } else {
                                        scheme.labelSecondary.copy(alpha = 0.45f)
                                    },
                                ),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "→",
                                style = COUITheme.textStyles.buttonL,
                                color = scheme.onPrimary,
                            )
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                    ) {
                        TideGhostButton(
                            text = stringResource(R.string.captcha_refresh),
                            enabled = !loading && !verifying && !success,
                            onClick = { refreshKey += 1 },
                        )
                        Spacer(Modifier.width(4.dp))
                        TideGhostButton(
                            text = stringResource(R.string.captcha_dismiss),
                            enabled = !verifying && !success,
                            onClick = onDismiss,
                        )
                    }
                }
            }
        }
    }
}

private fun decodeCapImage(dataUrl: String): ImageBitmap? = runCatching {
    val encoded = dataUrl.substringAfter(",", "")
    if (encoded.isEmpty()) return null
    val bytes = Base64.decode(encoded, Base64.DEFAULT)
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size)?.asImageBitmap()
}.getOrNull()

private fun hasEnoughTrackPoints(points: List<NextCaptchaTrackPoint>): Boolean {
    if (points.size < 2) return false
    var effective = 1
    for (index in 1 until points.size) {
        if (points[index].t > points[index - 1].t) effective += 1
    }
    return effective >= 10
}
