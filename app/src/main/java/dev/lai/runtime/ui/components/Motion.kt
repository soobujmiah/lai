package dev.lai.runtime.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/*
 * Motion building blocks. Every animated value here is read only inside a draw or graphics-layer
 * lambda, so an animation frame redraws pixels but never recomposes or re-measures the screen:
 * effects cost almost nothing next to inference and never touch the generation thread.
 * Compose follows the phone's "animation scale" setting, so turning animations off in Android's
 * accessibility or developer settings also stills every effect here.
 */

/** Three dots that rise and fall in turn: the "LAI is thinking" signal. */
@Composable
fun TypingDots(color: Color = MaterialTheme.colorScheme.primary, dotSize: Dp = 7.dp, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "typing-dots")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1100, easing = LinearEasing)),
        label = "typing-phase",
    )
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(dotSize * 0.7f), verticalAlignment = Alignment.CenterVertically) {
        repeat(3) { index ->
            Box(
                Modifier
                    .size(dotSize)
                    .graphicsLayer {
                        // Each dot runs the same wave a third of a cycle later than the previous one.
                        val local = ((phase - index * 0.18f) % 1f + 1f) % 1f
                        val lift = if (local < 0.4f) kotlin.math.sin(local / 0.4f * Math.PI).toFloat() else 0f
                        translationY = -lift * dotSize.toPx() * 0.8f
                        alpha = 0.45f + 0.55f * lift
                    }
                    .background(color, CircleShape),
            )
        }
    }
}

/** A softly pulsing dot that marks live work, such as a reply being written. */
@Composable
fun PulseDot(color: Color = MaterialTheme.colorScheme.primary, size: Dp = 8.dp, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "pulse")
    val pulse by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "pulse-value",
    )
    Box(
        modifier
            .size(size)
            .graphicsLayer {
                scaleX = 0.8f + 0.25f * pulse
                scaleY = 0.8f + 0.25f * pulse
                alpha = 0.55f + 0.45f * pulse
            }
            .background(color, CircleShape),
    )
}

/** Text with a light band sweeping across it, used for live status lines. */
@Composable
fun ShimmerText(text: String, style: TextStyle, color: Color, modifier: Modifier = Modifier) {
    val transition = rememberInfiniteTransition(label = "shimmer")
    val sweep by transition.animateFloat(
        initialValue = -0.5f,
        targetValue = 1.5f,
        animationSpec = infiniteRepeatable(tween(1600, easing = LinearEasing)),
        label = "shimmer-sweep",
    )
    Text(
        text,
        style = style,
        color = color,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
        modifier = modifier
            .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
            .drawWithCache {
                onDrawWithContent {
                    drawContent()
                    val center = size.width * sweep
                    val band = size.width * 0.35f
                    drawRect(
                        brush = Brush.horizontalGradient(
                            0f to Color.Transparent,
                            0.5f to Color.White.copy(alpha = 0.55f),
                            1f to Color.Transparent,
                            startX = center - band,
                            endX = center + band,
                        ),
                        blendMode = BlendMode.SrcAtop,
                    )
                }
            },
    )
}

/** Shrinks an element slightly while it is pressed, with a springy release. */
@Composable
fun Modifier.pressScale(interactionSource: MutableInteractionSource, pressedScale: Float = 0.94f): Modifier {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = spring(dampingRatio = 0.55f, stiffness = 700f),
        label = "press-scale",
    )
    return this.graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
