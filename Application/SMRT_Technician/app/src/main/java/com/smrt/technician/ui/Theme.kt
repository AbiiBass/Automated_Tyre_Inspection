package com.smrt.technician.ui

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background

// SMRT design tokens (from style.css)
val Red = Color(0xFFC8102E)
val RedDark = Color(0xFF9C0C24)
val Ink = Color(0xFF14100D)
val InkSoft = Color(0xFF211A14)
val Paper = Color(0xFFFDFCFA)
val Gold = Color(0xFFA9772C)
val GoldDeep = Color(0xFF7C591C)
val GoldLight = Color(0xFFE9D9B8)
val Hairline = Color(0xFFE7E1D6)
val GreyText = Color(0xFF5B5348)
val Success = Color(0xFF2E7D4F)
val Orange = Color(0xFFE67E22)          // "Manually Added"
val DarkBrown = Color(0xFF3A2316)       // login page background

private val scheme = lightColorScheme(
    primary = Red,
    onPrimary = Paper,
    secondary = Gold,
    onSecondary = Paper,
    background = Paper,
    onBackground = Ink,
    surface = Paper,
    onSurface = Ink,
    error = Red,
)

@Composable
fun SmrtTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

/** The red-and-gold hazard stripe used at the top of every page. */
@Composable
fun HazardRail(modifier: Modifier = Modifier, height: Dp = 6.dp) {
    Canvas(modifier.fillMaxWidth().height(height)) {
        val stripe = 18.dp.toPx()
        val w = size.width
        val h = size.height
        drawRect(Red)
        clipRect {
            var x = -h * 2
            var i = 0
            while (x < w + h * 2) {
                if (i % 2 == 1) {
                    val p = Path().apply {
                        moveTo(x, h)
                        lineTo(x + stripe, h)
                        lineTo(x + stripe + h, 0f)
                        lineTo(x + h, 0f)
                        close()
                    }
                    drawPath(p, Gold)
                }
                x += stripe
                i++
            }
        }
    }
}

/** Pulsing gold dot shown while a tyre box is listening for the ESP32. */
@Composable
fun PulseDot(size: Dp = 9.dp, color: Color = Gold) {
    val t = rememberInfiniteTransition(label = "pulse")
    val a by t.animateFloat(
        initialValue = 1f, targetValue = 0.25f,
        animationSpec = infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "alpha",
    )
    Box(Modifier.size(size).alpha(a).clip(CircleShape).background(color))
}
