package com.jumlo.app.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextOverflow
import com.jumlo.app.R
import com.jumlo.app.ui.icons.Icons
import com.jumlo.app.ui.icons.rounded.ChevronRight
import com.jumlo.app.ui.theme.LocalReducedMotion
import com.jumlo.app.ui.theme.QuietTheme
import com.jumlo.app.ui.util.rememberAppHaptics

/**
 * Signature Jumlo "Fold-Cut" emblem: a crisp document sheet with a 45-degree
 * folded top-end corner and the Vermilion Stamp registration dot.
 */
@Composable
fun FoldCutEmblem(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    sheetColor: Color = MaterialTheme.colorScheme.primaryContainer,
    outlineColor: Color = MaterialTheme.colorScheme.primary,
    stampColor: Color = MaterialTheme.colorScheme.tertiary
) {
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val pad = w * 0.14f
        val left = pad
        val top = pad * 0.65f
        val right = w - pad
        val bottom = h - pad * 0.65f
        val fold = (right - left) * 0.34f
        val strokePx = (w * 0.055f).coerceAtLeast(1.5f)

        val sheetPath = Path().apply {
            moveTo(left, top)
            lineTo(right - fold, top)
            lineTo(right, top + fold)
            lineTo(right, bottom)
            lineTo(left, bottom)
            close()
        }
        drawPath(path = sheetPath, color = sheetColor)
        drawPath(path = sheetPath, color = outlineColor, style = Stroke(width = strokePx))

        val foldPath = Path().apply {
            moveTo(right - fold, top)
            lineTo(right - fold, top + fold)
            lineTo(right, top + fold)
        }
        drawPath(path = foldPath, color = outlineColor, style = Stroke(width = strokePx))

        // Crisp typographic lines inside sheet
        val lineY1 = top + (bottom - top) * 0.56f
        val lineY2 = top + (bottom - top) * 0.72f
        drawLine(
            color = outlineColor.copy(alpha = 0.55f),
            start = Offset(left + w * 0.12f, lineY1),
            end = Offset(right - w * 0.14f, lineY1),
            strokeWidth = strokePx * 0.8f,
            cap = StrokeCap.Round
        )
        drawLine(
            color = outlineColor.copy(alpha = 0.38f),
            start = Offset(left + w * 0.12f, lineY2),
            end = Offset(right - w * 0.28f, lineY2),
            strokeWidth = strokePx * 0.8f,
            cap = StrokeCap.Round
        )

        // Vermilion Stamp dot anchored near the bottom-end corner
        drawCircle(
            color = stampColor,
            radius = w * 0.095f,
            center = Offset(right - w * 0.11f, bottom - h * 0.13f)
        )
    }
}

/**
 * Signature Fold-Cut loading indicator. Uses at most ONE infinite transition
 * and degrades gracefully to a crisp static emblem when Reduce Motion is active.
 */
@Composable
fun FoldCutLoader(
    modifier: Modifier = Modifier,
    size: Dp = 44.dp,
    contentDescription: String = stringResource(R.string.status_processing)
) {
    val reducedMotion = LocalReducedMotion.current
    val pulse = if (reducedMotion) {
        1f
    } else {
        val transition = rememberInfiniteTransition(label = "fold_cut_loader")
        val value by transition.animateFloat(
            initialValue = 0.92f,
            targetValue = 1.06f,
            animationSpec = infiniteRepeatable(
                animation = tween(durationMillis = 900, easing = FastOutSlowInEasing),
                repeatMode = RepeatMode.Reverse
            ),
            label = "fold_cut_pulse"
        )
        value
    }

    Box(
        modifier = modifier
            .size(size)
            .semantics {
                this.contentDescription = contentDescription
                this.progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate
            }
            .graphicsLayer {
                scaleX = pulse
                scaleY = pulse
            },
        contentAlignment = Alignment.Center
    ) {
        FoldCutEmblem(size = size)
    }
}

/**
 * Editorial Modern Paper Atelier empty state card with the Fold-Cut emblem
 * and an expressive morphing primary action button.
 */
@Composable
fun FoldCutEmptyState(
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    actionLabel: String? = null,
    onAction: (() -> Unit)? = null
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = QuietTheme.shapes.card,
        color = colors.surfaceContainerLow,
        border = BorderStroke(1.dp, colors.outlineVariant)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FoldCutEmblem(size = 56.dp)
            Text(
                text = title,
                style = QuietTheme.typography.sectionTitle,
                color = colors.onSurface,
                textAlign = TextAlign.Center
            )
            Text(
                text = subtitle,
                style = QuietTheme.typography.body,
                color = colors.onSurfaceVariant,
                textAlign = TextAlign.Center
            )
            if (actionLabel != null && onAction != null) {
                Spacer(Modifier.height(4.dp))
                ExpressiveMorphButton(
                    text = actionLabel,
                    onClick = onAction
                )
            }
        }
    }
}

/**
 * Expressive pill <-> squircle spring-morphing primary button.
 * Morphs from a full pill (28.dp) at rest to a crisp Atelier squircle (12.dp)
 * when pressed or active, with spring scale physics and Reduce Motion support.
 */
@Composable
fun ExpressiveMorphButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector? = null,
    selected: Boolean = false,
    enabled: Boolean = true
) {
    val reducedMotion = LocalReducedMotion.current
    val haptics = rememberAppHaptics()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    val targetCorner = if (pressed || selected) 12.dp else 28.dp
    val cornerRadius by animateDpAsState(
        targetValue = targetCorner,
        animationSpec = if (reducedMotion) tween(0) else spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "atelier_morph_corner"
    )
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.96f else 1f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessHigh
        ),
        label = "atelier_morph_scale"
    )

    Button(
        onClick = {
            haptics.actionClick()
            onClick()
        },
        enabled = enabled,
        interactionSource = interactionSource,
        shape = RoundedCornerShape(cornerRadius),
        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ),
        modifier = modifier
            .sizeIn(minHeight = 48.dp)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
    ) {
        if (icon != null) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(8.dp))
        }
        Text(text, style = QuietTheme.typography.button)
    }
}

/**
 * Swiss print-atelier registration / crop marks overlay for scanner and cropper screens.
 * Draws crisp L-brackets in all four corners with subtle crosshair ticks at mid-edges.
 */
@Composable
fun RegistrationMarksOverlay(
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.outlineVariant,
    markLength: Dp = 22.dp,
    strokeWidth: Dp = 2.dp,
    inset: Dp = 20.dp
) {
    Canvas(modifier = modifier.fillMaxSize()) {
        val len = markLength.toPx()
        val sw = strokeWidth.toPx()
        val pad = inset.toPx()
        val w = size.width
        val h = size.height
        if (w <= pad * 2f || h <= pad * 2f) return@Canvas

        val left = pad
        val top = pad
        val right = w - pad
        val bottom = h - pad

        // Top-left L
        drawLine(color, Offset(left, top), Offset(left + len, top), sw, StrokeCap.Square)
        drawLine(color, Offset(left, top), Offset(left, top + len), sw, StrokeCap.Square)
        // Top-right L
        drawLine(color, Offset(right - len, top), Offset(right, top), sw, StrokeCap.Square)
        drawLine(color, Offset(right, top), Offset(right, top + len), sw, StrokeCap.Square)
        // Bottom-left L
        drawLine(color, Offset(left, bottom), Offset(left + len, bottom), sw, StrokeCap.Square)
        drawLine(color, Offset(left, bottom - len), Offset(left, bottom), sw, StrokeCap.Square)
        // Bottom-right L
        drawLine(color, Offset(right - len, bottom), Offset(right, bottom), sw, StrokeCap.Square)
        drawLine(color, Offset(right, bottom - len), Offset(right, bottom), sw, StrokeCap.Square)

        // Subtle mid-edge registration ticks
        val tick = len * 0.35f
        val midX = w / 2f
        val midY = h / 2f
        val tickColor = color.copy(alpha = color.alpha * 0.55f)
        drawLine(tickColor, Offset(midX - tick, top), Offset(midX + tick, top), sw * 0.75f)
        drawLine(tickColor, Offset(midX - tick, bottom), Offset(midX + tick, bottom), sw * 0.75f)
        drawLine(tickColor, Offset(left, midY - tick), Offset(left, midY + tick), sw * 0.75f)
        drawLine(tickColor, Offset(right, midY - tick), Offset(right, midY + tick), sw * 0.75f)
    }
}

/**
 * Progressive-disclosure collapsible container for secondary/technical tool options.
 * Collapsed by default so ordinary users see only the 1-2 essential controls up front,
 * while power users can expand full controls in one tap.
 */
@Composable
fun AdvancedOptionsSection(
    modifier: Modifier = Modifier,
    title: String = stringResource(R.string.ux_advanced_options),
    summary: String? = stringResource(R.string.ux_advanced_options_hint),
    initiallyExpanded: Boolean = false,
    content: @Composable ColumnScope.() -> Unit
) {
    var expanded by rememberSaveable { mutableStateOf(initiallyExpanded) }
    val reducedMotion = LocalReducedMotion.current
    val haptics = rememberAppHaptics()
    val colors = MaterialTheme.colorScheme
    val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val stateLabel = stringResource(if (expanded) R.string.pref_enabled else R.string.pref_disabled)
    val chevronRotation by animateFloatAsState(
        targetValue = if (expanded) (if (isRtl) -90f else 90f) else 0f,
        animationSpec = if (reducedMotion) tween(0) else spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Spring.StiffnessMedium
        ),
        label = "advanced_options_chevron"
    )
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = QuietTheme.shapes.inputField,
        color = colors.surfaceContainerLowest,
        border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.75f))
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .sizeIn(minHeight = 48.dp)
                    .clip(QuietTheme.shapes.inputField)
                    .semantics {
                        role = Role.Button
                        stateDescription = stateLabel
                    }
                    .clickable {
                        haptics.selectionToggle()
                        expanded = !expanded
                    }
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(
                        text = title,
                        style = QuietTheme.typography.metadataStrong,
                        color = colors.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!summary.isNullOrBlank() && !expanded) {
                        Text(
                            text = summary,
                            style = QuietTheme.typography.metadata,
                            color = colors.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                val isRtl = LocalLayoutDirection.current == LayoutDirection.Rtl
                val chevronRotation by animateFloatAsState(
                    if (expanded) 90f else if (isRtl) 180f else 0f,
                    label = "disclosure"
                )
                Icon(
                    imageVector = Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = colors.onSurfaceVariant,
                    modifier = Modifier
                        .requiredSize(20.dp)
                        .graphicsLayer { rotationZ = chevronRotation }
                )
            }
            AnimatedVisibility(
                visible = expanded,
                enter = if (reducedMotion) fadeIn(tween(0)) else fadeIn(tween(150)) + expandVertically(),
                exit = if (reducedMotion) fadeOut(tween(0)) else fadeOut(tween(120)) + shrinkVertically()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 14.dp, end = 14.dp, top = 4.dp, bottom = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    content = content
                )
            }
        }
    }
}
