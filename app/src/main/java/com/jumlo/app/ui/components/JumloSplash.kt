package com.jumlo.app.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.jumlo.app.R
import com.jumlo.app.ui.theme.LocalColorSystem
import com.jumlo.app.ui.theme.LocalReducedMotion
import com.jumlo.app.ui.theme.QuietTheme

/**
 * Modern Paper Atelier splash screen:
 * - Clean Obsidian Pine ground with subtle Swiss registration crop marks (zero blur glows).
 * - Fold-Cut emblem springs into place; max ONE subtle infinite transition (pulse dot),
 *   strictly disabled when reduced motion is enabled.
 * - No blocking timer lives here: MainActivity owns SplashScreen API readiness.
 */
@Composable
fun JumloSplash(modifier: Modifier = Modifier) {
    val system = LocalColorSystem.current
    val reduced = LocalReducedMotion.current
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    var revealed by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { revealed = true }

    val logoScale by animateFloatAsState(
        targetValue = if (revealed) 1f else 0.84f,
        animationSpec = if (reduced) snap() else spring(
            dampingRatio = 0.76f,
            stiffness = Spring.StiffnessMedium
        ),
        label = "atelier-splash-scale"
    )
    val logoAlpha by animateFloatAsState(
        targetValue = if (revealed) 1f else 0f,
        animationSpec = if (reduced) snap() else tween(260),
        label = "atelier-splash-alpha"
    )
    val wordmarkRise by animateFloatAsState(
        targetValue = if (revealed) 0f else 18f,
        animationSpec = if (reduced) snap() else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "atelier-wordmark-rise"
    )
    // Max ONE infinite transition on the splash, omitted when reduced motion is enabled.
    val stampPulse = if (reduced) null else {
        rememberInfiniteTransition(label = "atelier-stamp-pulse").animateFloat(
            initialValue = 0.65f,
            targetValue = 1.0f,
            animationSpec = infiniteRepeatable(tween(950), RepeatMode.Reverse),
            label = "atelier-stamp-alpha"
        )
    }

    Box(
        modifier
            .fillMaxSize()
            .background(system.splashStart),
        contentAlignment = Alignment.Center
    ) {
        // Subtle Swiss registration corner ticks framing the atelier canvas
        Canvas(Modifier.fillMaxSize().padding(28.dp)) {
            val tick = 14.dp.toPx()
            val stroke = 1.dp.toPx()
            val tickColor = system.splashOrbit.copy(alpha = 0.22f)
            // Top-left
            drawLine(tickColor, Offset(0f, 0f), Offset(tick, 0f), stroke)
            drawLine(tickColor, Offset(0f, 0f), Offset(0f, tick), stroke)
            // Top-right
            drawLine(tickColor, Offset(size.width, 0f), Offset(size.width - tick, 0f), stroke)
            drawLine(tickColor, Offset(size.width, 0f), Offset(size.width, tick), stroke)
            // Bottom-left
            drawLine(tickColor, Offset(0f, size.height), Offset(tick, size.height), stroke)
            drawLine(tickColor, Offset(0f, size.height), Offset(0f, size.height - tick), stroke)
            // Bottom-right
            drawLine(tickColor, Offset(size.width, size.height), Offset(size.width - tick, size.height), stroke)
            drawLine(tickColor, Offset(size.width, size.height), Offset(size.width, size.height - tick), stroke)
        }

        Column(
            Modifier
                .padding(horizontal = 28.dp)
                .graphicsLayer {
                    alpha = logoAlpha
                    translationY = wordmarkRise
                },
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Box(
                Modifier
                    .size(116.dp)
                    .graphicsLayer {
                        scaleX = logoScale
                        scaleY = logoScale
                    }
                    .clip(QuietTheme.shapes.splashIcon)
                    .background(system.splashLogoStart),
                contentAlignment = Alignment.Center
            ) {
                Image(
                    painter = painterResource(R.drawable.ic_launcher_foreground),
                    contentDescription = null,
                    modifier = Modifier.size(116.dp)
                )
            }
            Spacer(Modifier.height(4.dp))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    stringResource(R.string.app_name),
                    style = QuietTheme.typography.display.copy(
                        fontSize = 38.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = if (isRtl) 0.sp else (-1.2).sp
                    ),
                    color = QuietTheme.documents.paperSurface
                )
                Box(
                    Modifier
                        .padding(top = 18.dp)
                        .size(8.dp)
                        .graphicsLayer { alpha = stampPulse?.value ?: 1f }
                        .background(system.splashGlow2, CircleShape)
                )
            }
            Text(
                stringResource(R.string.brand_splash_tagline),
                style = QuietTheme.typography.bodyMedium,
                color = system.splashTag,
                textAlign = TextAlign.Center
            )
        }
    }
}
