package com.example.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import com.example.audio.UiSoundFeedbackEngine
import com.example.audio.UiSoundType
import kotlinx.coroutines.launch
import kotlin.math.cos
import kotlin.math.sin

val LocalUiSoundEngine = compositionLocalOf<UiSoundFeedbackEngine?> { null }

/**
 * Plays a tactile click sound + haptic micro-pulse immediately via LocalUiSoundEngine.
 */
@Composable
fun rememberUiFeedbackAction(
    soundType: UiSoundType = UiSoundType.TAP
): () -> Unit {
    val engine = LocalUiSoundEngine.current
    val view = LocalView.current
    return remember(engine, view, soundType) {
        { engine?.trigger(soundType, view, forcePriority = true) }
    }
}

/**
 * Premium spring-scale tactile clickable modifier with M3 ripple, subtle press bounce,
 * and automatic synthesized click sound + haptic feedback.
 */
fun Modifier.tactileClickable(
    enabled: Boolean = true,
    soundType: UiSoundType = UiSoundType.TAP,
    pressedScale: Float = 0.965f,
    onClick: () -> Unit
): Modifier = composed {
    val engine = LocalUiSoundEngine.current
    val view = LocalView.current
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (isPressed && enabled) pressedScale else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "tactile_scale"
    )

    this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            enabled = enabled,
            interactionSource = interactionSource,
            indication = ripple(),
            onClick = {
                engine?.trigger(soundType, view, forcePriority = true)
                onClick()
            }
        )
}

/**
 * Adds a serene, atmospheric editorial gradient wash behind any screen canvas,
 * harmoniously tinted from the active Material 3 ColorScheme (works across all 4 themes & dark mode).
 */
fun Modifier.editorialAmbientBackground(): Modifier = composed {
    val bg = MaterialTheme.colorScheme.background
    val primary = MaterialTheme.colorScheme.primary
    val secondary = MaterialTheme.colorScheme.secondary
    val tertiary = MaterialTheme.colorScheme.tertiary

    this.drawBehind {
        drawRect(color = bg)

        // Top-end warm atmospheric bloom
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    primary.copy(alpha = 0.085f),
                    primary.copy(alpha = 0.025f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.88f, size.height * 0.06f),
                radius = size.maxDimension * 0.58f
            )
        )

        // Mid-start complementary wash
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    secondary.copy(alpha = 0.065f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.08f, size.height * 0.45f),
                radius = size.maxDimension * 0.52f
            )
        )

        // Lower-end subtle ochre/gold glow
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(
                    tertiary.copy(alpha = 0.055f),
                    Color.Transparent
                ),
                center = Offset(size.width * 0.82f, size.height * 0.90f),
                radius = size.maxDimension * 0.46f
            )
        )
    }
}

private data class TapRipplePulse(
    val id: Long,
    val origin: Offset,
    val progress: Animatable<Float, *> = Animatable(0f)
)

/**
 * Non-intrusive global touch-effect layer.
 * Observes pointer-down events in PointerEventPass.Initial without consuming them,
 * rendering an ultra-refined expanding ring & 6-point sparkle burst wherever the user taps,
 * and triggering a gentle fallback click sound if no semantic control played a higher-priority sound.
 */
@Composable
fun TapEffectsOverlayHost(
    visualEffectsEnabled: Boolean,
    soundEngine: UiSoundFeedbackEngine?,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit
) {
    val view = LocalView.current
    val primaryColor = MaterialTheme.colorScheme.primary
    val tertiaryColor = MaterialTheme.colorScheme.tertiary
    val pulses = remember { mutableStateListOf<TapRipplePulse>() }

    Box(
        modifier = modifier
            .fillMaxSize()
            .pointerInput(visualEffectsEnabled, soundEngine) {
                awaitPointerEventScope {
                    var nextId = 0L
                    while (true) {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val downChange = event.changes.firstOrNull {
                            it.pressed && !it.previousPressed
                        }
                        if (downChange != null) {
                            soundEngine?.trigger(
                                type = UiSoundType.TAP,
                                view = view,
                                forcePriority = false
                            )
                            if (visualEffectsEnabled) {
                                if (pulses.size >= 5) {
                                    pulses.removeAt(0)
                                }
                                pulses.add(
                                    TapRipplePulse(
                                        id = ++nextId,
                                        origin = downChange.position
                                    )
                                )
                            }
                        }
                    }
                }
            }
    ) {
        content()

        // Animate each active pulse independently
        pulses.forEach { pulse ->
            LaunchedEffect(pulse.id) {
                launch {
                    pulse.progress.animateTo(
                        targetValue = 1f,
                        animationSpec = tween(durationMillis = 380, easing = FastOutSlowInEasing)
                    )
                    pulses.remove(pulse)
                }
            }
        }

        if (visualEffectsEnabled && pulses.isNotEmpty()) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val maxRadius = 34.dp.toPx()
                val ringStroke = 2.dp.toPx()
                val sparkRadius = 2.2.dp.toPx()

                pulses.forEach { pulse ->
                    val p = pulse.progress.value
                    val fade = (1f - p).coerceIn(0f, 1f)
                    val radius = 6.dp.toPx() + maxRadius * p

                    // Soft radial glow
                    drawCircle(
                        color = primaryColor.copy(alpha = fade * 0.14f),
                        radius = radius * 0.85f,
                        center = pulse.origin
                    )

                    // Crisp expanding editorial ring
                    drawCircle(
                        color = primaryColor.copy(alpha = fade * 0.48f),
                        radius = radius,
                        center = pulse.origin,
                        style = Stroke(width = ringStroke * (1f - p * 0.45f))
                    )

                    // 6 delicate radiating micro-sparkles
                    val sparkDist = radius * 1.12f
                    for (i in 0 until 6) {
                        val angleRad = (i * 60.0 + p * 18.0) * (Math.PI / 180.0)
                        val sx = pulse.origin.x + (cos(angleRad) * sparkDist).toFloat()
                        val sy = pulse.origin.y + (sin(angleRad) * sparkDist).toFloat()
                        drawCircle(
                            color = (if (i % 2 == 0) primaryColor else tertiaryColor).copy(alpha = fade * 0.55f),
                            radius = sparkRadius * (1f - p * 0.5f),
                            center = Offset(sx, sy)
                        )
                    }
                }
            }
        }
    }
}
