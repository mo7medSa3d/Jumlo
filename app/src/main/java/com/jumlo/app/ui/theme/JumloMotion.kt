package com.jumlo.app.ui.theme

import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.SuspendingPointerInputModifierNode
import androidx.compose.ui.layout.Measurable
import androidx.compose.ui.layout.MeasureResult
import androidx.compose.ui.layout.MeasureScope
import androidx.compose.ui.node.CompositionLocalConsumerModifierNode
import androidx.compose.ui.node.DelegatingNode
import androidx.compose.ui.node.LayoutModifierNode
import androidx.compose.ui.node.ModifierNodeElement
import androidx.compose.ui.node.PointerInputModifierNode
import androidx.compose.ui.node.currentValueOf
import androidx.compose.ui.platform.InspectorInfo
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import kotlinx.coroutines.launch

/**
 * Centralized Modern Paper Atelier spring-physics motion system.
 * Strictly transform/opacity-only on the render thread for 60/120fps stability,
 * with instant snap() fallbacks whenever Reduce Motion is enabled.
 */
object JumloMotion {
    // Critically damped iOS-style ease-out curve: fast launch, smooth settle, zero overshoot.
    val atelierEase = CubicBezierEasing(0.28f, 0.11f, 0.0f, 1.0f)
    /** Legacy alias retained for source compatibility. */
    val iosEase: CubicBezierEasing get() = atelierEase
    const val fastMs = 160
    const val standardMs = 260
    const val exitMs = 200
    const val stateChangeMs = 180
    const val tabCrossfadeMs = 140
    const val navEnterMs = 260
    const val navExitMs = 220
    const val loadingPulseMs = 1200
    const val pressScale = 0.975f
    const val pressAlpha = 0.94f
    const val revealTravelPx = 10f
    const val staggerMs = 28L
    const val maxStaggered = 8
    const val pressDamping = Spring.DampingRatioNoBouncy
    const val pressStiffness = 700f
    const val enterDamping = Spring.DampingRatioNoBouncy
    const val indicatorDamping = Spring.DampingRatioNoBouncy
    const val fluidDamping = Spring.DampingRatioNoBouncy
    const val fluidStiffness = 460f
    const val bouncyDamping = Spring.DampingRatioNoBouncy
    const val bouncyStiffness = 460f
    const val navDamping = Spring.DampingRatioNoBouncy
    const val navStiffness = 420f
    const val navSlideDamping = Spring.DampingRatioNoBouncy
    const val navSlideStiffness = 420f
    const val printScaleDamping = Spring.DampingRatioNoBouncy

    private val snapSpecAny: FiniteAnimationSpec<Any> = snap()
    private val fluidSpringSpecAny: FiniteAnimationSpec<Any> =
        spring(dampingRatio = fluidDamping, stiffness = fluidStiffness)
    private val bouncySpringSpecAny: FiniteAnimationSpec<Any> =
        spring(dampingRatio = bouncyDamping, stiffness = bouncyStiffness)
    private val navSpringSpecAny: FiniteAnimationSpec<Any> =
        spring(dampingRatio = navSlideDamping, stiffness = navSlideStiffness)
    private val fadeSpringSpec: FiniteAnimationSpec<Float> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = 500f)
    internal val pressScaleSpringSpec: FiniteAnimationSpec<Float> =
        spring(dampingRatio = pressDamping, stiffness = pressStiffness)
    internal val pressAlphaSpringSpec: FiniteAnimationSpec<Float> =
        spring(dampingRatio = Spring.DampingRatioNoBouncy, stiffness = pressStiffness)

    @Suppress("UNCHECKED_CAST")
    fun <T> fluidSpring(reduced: Boolean): FiniteAnimationSpec<T> =
        (if (reduced) snapSpecAny else fluidSpringSpecAny) as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> bouncySpring(reduced: Boolean): FiniteAnimationSpec<T> =
        (if (reduced) snapSpecAny else bouncySpringSpecAny) as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun <T> navSpring(reduced: Boolean): FiniteAnimationSpec<T> =
        (if (reduced) snapSpecAny else navSpringSpecAny) as FiniteAnimationSpec<T>

    @Suppress("UNCHECKED_CAST")
    fun fadeSpring(reduced: Boolean): FiniteAnimationSpec<Float> =
        if (reduced) snapSpecAny as FiniteAnimationSpec<Float> else fadeSpringSpec

    // Pure opacity crossfade on tab switches so page text and layout never scale or shift.
    fun tabSwitchEnter(reduced: Boolean): EnterTransition =
        if (reduced) fadeIn(tween(0))
        else fadeIn(tween(tabCrossfadeMs, easing = atelierEase))

    fun tabSwitchExit(reduced: Boolean): ExitTransition =
        if (reduced) fadeOut(tween(0))
        else fadeOut(tween(tabCrossfadeMs, easing = atelierEase))

    // iOS UINavigationController-style horizontal parallax slide without text-blurring scale.
    fun screenPushEnter(reduced: Boolean, rtl: Boolean): EnterTransition =
        if (reduced) fadeIn(tween(0))
        else fadeIn(tween(180, easing = atelierEase)) +
            slideInHorizontally(navSpring<IntOffset>(false)) { (if (rtl) -1 else 1) * it }

    fun screenPushExit(reduced: Boolean, rtl: Boolean): ExitTransition =
        if (reduced) fadeOut(tween(0))
        else fadeOut(tween(240, easing = atelierEase)) +
            slideOutHorizontally(navSpring<IntOffset>(false)) { (if (rtl) 1 else -1) * it / 4 }

    fun screenPopEnter(reduced: Boolean, rtl: Boolean): EnterTransition =
        if (reduced) fadeIn(tween(0))
        else fadeIn(tween(220, easing = atelierEase)) +
            slideInHorizontally(navSpring<IntOffset>(false)) { (if (rtl) 1 else -1) * it / 4 }

    fun screenPopExit(reduced: Boolean, rtl: Boolean): ExitTransition =
        if (reduced) fadeOut(tween(0))
        else fadeOut(tween(220, easing = atelierEase)) +
            slideOutHorizontally(navSpring<IntOffset>(false)) { (if (rtl) -1 else 1) * it }

    fun modalEnter(reduced: Boolean): EnterTransition =
        if (reduced) fadeIn(tween(0))
        else fadeIn(tween(200, easing = atelierEase)) +
            slideInVertically(navSpring<IntOffset>(false)) { it / 12 }

    fun modalExit(reduced: Boolean): ExitTransition =
        if (reduced) fadeOut(tween(0))
        else fadeOut(tween(160, easing = atelierEase)) +
            slideOutVertically(navSpring<IntOffset>(false)) { it / 12 }

    fun overlayEnter(reduced: Boolean): EnterTransition =
        if (reduced) EnterTransition.None
        else fadeIn(tween(160, easing = atelierEase)) + scaleIn(fluidSpring(false), initialScale = 0.97f)

    fun overlayExit(reduced: Boolean): ExitTransition =
        if (reduced) ExitTransition.None
        else fadeOut(tween(140, easing = atelierEase)) + scaleOut(fluidSpring(false), targetScale = 0.97f)

    fun topChromeEnter(reduced: Boolean): EnterTransition =
        if (reduced) EnterTransition.None
        else fadeIn(tween(160, easing = atelierEase)) + slideInVertically(fluidSpring(false)) { -it }

    fun topChromeExit(reduced: Boolean): ExitTransition =
        if (reduced) ExitTransition.None
        else fadeOut(tween(140, easing = atelierEase)) + slideOutVertically(fluidSpring(false)) { -it }

    fun bottomChromeEnter(reduced: Boolean): EnterTransition =
        if (reduced) EnterTransition.None
        else fadeIn(tween(160, easing = atelierEase)) + slideInVertically(fluidSpring(false)) { it }

    fun bottomChromeExit(reduced: Boolean): ExitTransition =
        if (reduced) ExitTransition.None
        else fadeOut(tween(140, easing = atelierEase)) + slideOutVertically(fluidSpring(false)) { it }
}

/**
 * High-performance Modifier.Node press feedback observer (zero composed{} allocation).
 * Never consumes pointer events so existing clickable/combinedClickable semantics stay intact.
 */
fun Modifier.pressFeedback(): Modifier = this then PressFeedbackElement

private object PressFeedbackElement : ModifierNodeElement<PressFeedbackNode>() {
    override fun create(): PressFeedbackNode = PressFeedbackNode()
    override fun update(node: PressFeedbackNode) = Unit
    override fun InspectorInfo.inspectableProperties() {
        name = "pressFeedback"
    }
    override fun equals(other: Any?): Boolean = other === this
    override fun hashCode(): Int = System.identityHashCode(this)
}

private class PressFeedbackNode :
    DelegatingNode(),
    LayoutModifierNode,
    PointerInputModifierNode,
    CompositionLocalConsumerModifierNode {

    private val scaleAnim = Animatable(1f)
    private val alphaAnim = Animatable(1f)

    private val pointerNode = delegate(SuspendingPointerInputModifierNode {
        awaitEachGesture {
            awaitFirstDown(requireUnconsumed = false)
            animatePressed(true)
            try {
                waitForUpOrCancellation()
            } finally {
                animatePressed(false)
            }
        }
    })

    private fun animatePressed(pressed: Boolean) {
        if (!isAttached) return
        val reduced = currentValueOf(LocalReducedMotion)
        val targetScale = if (pressed && !reduced) JumloMotion.pressScale else 1f
        val targetAlpha = if (pressed) JumloMotion.pressAlpha else 1f
        coroutineScope.launch {
            if (reduced) {
                scaleAnim.snapTo(1f)
            } else {
                scaleAnim.animateTo(targetScale, JumloMotion.pressScaleSpringSpec)
            }
        }
        coroutineScope.launch {
            if (reduced) {
                alphaAnim.snapTo(targetAlpha)
            } else {
                alphaAnim.animateTo(targetAlpha, JumloMotion.pressAlphaSpringSpec)
            }
        }
    }

    override fun MeasureScope.measure(
        measurable: Measurable,
        constraints: Constraints
    ): MeasureResult {
        val placeable = measurable.measure(constraints)
        return layout(placeable.width, placeable.height) {
            placeable.placeWithLayer(0, 0) {
                val s = scaleAnim.value.coerceIn(0.92f, 1.0f)
                scaleX = s
                scaleY = s
                alpha = alphaAnim.value
            }
        }
    }

    override fun onPointerEvent(
        pointerEvent: PointerEvent,
        pass: PointerEventPass,
        bounds: IntSize
    ) {
        pointerNode.onPointerEvent(pointerEvent, pass, bounds)
    }

    override fun onCancelPointerInput() {
        pointerNode.onCancelPointerInput()
        animatePressed(false)
    }
}
