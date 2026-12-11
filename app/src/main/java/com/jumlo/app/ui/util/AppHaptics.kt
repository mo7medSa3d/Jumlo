package com.jumlo.app.ui.util

import android.content.Context
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.view.View
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.hapticfeedback.HapticFeedback
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalView
import com.jumlo.app.model.HapticIntensity

/**
 * Modern Paper Atelier tactile system.
 * Uses hardware VibrationEffect.Composition primitives (CLICK / TICK / THUD / QUICK_RISE)
 * with areAllPrimitivesSupported() capability checks on API 30+, falling back cleanly
 * to amplitude-scaled waveforms, Compose HapticFeedback, and View.performHapticFeedback.
 * Respects both in-app toggles and Android's global touch feedback preference.
 */
class AppHaptics(
    private val context: Context,
    private val view: View,
    private val composeHaptics: HapticFeedback?,
    private val enabled: Boolean,
    private val intensity: HapticIntensity,
    private val soundEnabled: Boolean,
    private val sound: UiSoundPlayer?
) {
    /** Backward-compatible constructor for tests and non-Compose callers. */
    constructor(
        context: Context,
        view: View,
        enabled: Boolean,
        intensity: HapticIntensity,
        soundEnabled: Boolean,
        sound: UiSoundPlayer?
    ) : this(context, view, null, enabled, intensity, soundEnabled, sound)

    @Suppress("DEPRECATION")
    private fun legacySystemHapticsAllowed(): Boolean = runCatching {
        Settings.System.getInt(context.contentResolver, Settings.System.HAPTIC_FEEDBACK_ENABLED, 1) != 0
    }.getOrDefault(true)

    private fun allowed(): Boolean = enabled && intensity != HapticIntensity.OFF &&
        view.isHapticFeedbackEnabled && (Build.VERSION.SDK_INT >= 33 || legacySystemHapticsAllowed())

    @Suppress("DEPRECATION")
    private val vibrator: Vibrator? by lazy(LazyThreadSafetyMode.NONE) {
        runCatching {
            if (Build.VERSION.SDK_INT >= 31) {
                context.getSystemService(VibratorManager::class.java)?.defaultVibrator
            } else {
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }.getOrNull()
    }

    private val touchAttributes: VibrationAttributes? by lazy(LazyThreadSafetyMode.NONE) {
        if (Build.VERSION.SDK_INT >= 33) {
            VibrationAttributes.Builder().setUsage(VibrationAttributes.USAGE_TOUCH).build()
        } else null
    }

    private fun scaleForIntensity(): Float = when (intensity) {
        HapticIntensity.OFF -> 0f
        HapticIntensity.LIGHT -> 0.45f
        HapticIntensity.MEDIUM -> 0.72f
        HapticIntensity.STRONG -> 1.0f
    }

    private fun playCompositionIfSupported(activeVibrator: Vibrator, event: Event, scale: Float): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) return false
        return runCatching {
            val comp = VibrationEffect.startComposition()
            val supported = when (event) {
                Event.TICK -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (0.55f * scale).coerceIn(0.15f, 1f))
                    activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_TICK)
                }
                Event.START -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.75f * scale).coerceIn(0.2f, 1f))
                    activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
                }
                Event.SUCCESS -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, (0.65f * scale).coerceIn(0.2f, 1f))
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.95f * scale).coerceIn(0.25f, 1f), 42)
                        activeVibrator.areAllPrimitivesSupported(
                            VibrationEffect.Composition.PRIMITIVE_QUICK_RISE,
                            VibrationEffect.Composition.PRIMITIVE_CLICK
                        )
                    } else {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (0.6f * scale).coerceIn(0.2f, 1f))
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.9f * scale).coerceIn(0.25f, 1f), 40)
                        activeVibrator.areAllPrimitivesSupported(
                            VibrationEffect.Composition.PRIMITIVE_TICK,
                            VibrationEffect.Composition.PRIMITIVE_CLICK
                        )
                    }
                }
                Event.ERROR -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, (0.85f * scale).coerceIn(0.25f, 1f))
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, (1.0f * scale).coerceIn(0.3f, 1f), 55)
                        activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD)
                    } else {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.85f * scale).coerceIn(0.25f, 1f))
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (1.0f * scale).coerceIn(0.3f, 1f), 55)
                        activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
                    }
                }
                Event.DELETE -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_THUD, (0.75f * scale).coerceIn(0.2f, 1f))
                        activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_THUD)
                    } else {
                        comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.75f * scale).coerceIn(0.2f, 1f))
                        activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
                    }
                }
                Event.HOLD -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.82f * scale).coerceIn(0.2f, 1f))
                    activeVibrator.areAllPrimitivesSupported(VibrationEffect.Composition.PRIMITIVE_CLICK)
                }
                Event.DRAG -> {
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_TICK, (0.5f * scale).coerceIn(0.15f, 1f))
                    comp.addPrimitive(VibrationEffect.Composition.PRIMITIVE_CLICK, (0.75f * scale).coerceIn(0.2f, 1f), 32)
                    activeVibrator.areAllPrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        VibrationEffect.Composition.PRIMITIVE_CLICK
                    )
                }
            }
            if (!supported) return false
            val effect = comp.compose()
            val attrs = touchAttributes
            if (Build.VERSION.SDK_INT >= 33 && attrs != null) {
                activeVibrator.vibrate(effect, attrs)
            } else {
                @Suppress("DEPRECATION")
                activeVibrator.vibrate(effect)
            }
            true
        }.getOrDefault(false)
    }

    private fun effect(event: Event) {
        if (!allowed()) return
        val fallback = when (event) {
            Event.TICK -> if (Build.VERSION.SDK_INT >= 34) HapticFeedbackConstants.SEGMENT_TICK else HapticFeedbackConstants.VIRTUAL_KEY
            Event.START, Event.SUCCESS -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.CONFIRM else HapticFeedbackConstants.VIRTUAL_KEY
            Event.ERROR, Event.DELETE -> if (Build.VERSION.SDK_INT >= 30) HapticFeedbackConstants.REJECT else HapticFeedbackConstants.LONG_PRESS
            Event.HOLD, Event.DRAG -> HapticFeedbackConstants.LONG_PRESS
        }

        val activeVibrator = vibrator
        val hasVibrator = runCatching { activeVibrator?.hasVibrator() == true }.getOrDefault(false)
        if (hasVibrator && activeVibrator != null) {
            val scale = scaleForIntensity()
            if (playCompositionIfSupported(activeVibrator, event, scale)) return
            if (intensity != HapticIntensity.LIGHT) {
                val multiplier = scale.toDouble()
                val (timings, amplitudes) = when (event) {
                    Event.SUCCESS -> longArrayOf(0, 18, 35, 28) to intArrayOf(0, (90 * multiplier).toInt(), 0, (140 * multiplier).toInt())
                    Event.ERROR -> longArrayOf(0, 35, 55, 48) to intArrayOf(0, (160 * multiplier).toInt(), 0, (175 * multiplier).toInt())
                    Event.DELETE -> longArrayOf(0, 22) to intArrayOf(0, (140 * multiplier).toInt())
                    Event.HOLD -> longArrayOf(0, 30) to intArrayOf(0, (130 * multiplier).toInt())
                    Event.DRAG -> longArrayOf(0, 12, 40, 18) to intArrayOf(0, (70 * multiplier).toInt(), 0, (110 * multiplier).toInt())
                    Event.START -> longArrayOf(0, 20) to intArrayOf(0, (125 * multiplier).toInt())
                    Event.TICK -> longArrayOf(0, 10) to intArrayOf(0, (65 * multiplier).toInt())
                }
                val playedWaveform = runCatching {
                    val waveform = VibrationEffect.createWaveform(timings, amplitudes, -1)
                    val attrs = touchAttributes
                    if (Build.VERSION.SDK_INT >= 33 && attrs != null) {
                        activeVibrator.vibrate(waveform, attrs)
                    } else {
                        @Suppress("DEPRECATION")
                        activeVibrator.vibrate(waveform)
                    }
                    true
                }.getOrDefault(false)
                if (playedWaveform) return
            }
        }

        // Compose HapticFeedback fallback when hardware primitives aren't available
        when (event) {
            Event.HOLD, Event.DRAG -> composeHaptics?.performHapticFeedback(HapticFeedbackType.LongPress)
                ?: view.performHapticFeedback(fallback)
            Event.TICK -> composeHaptics?.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                ?: view.performHapticFeedback(fallback)
            else -> view.performHapticFeedback(fallback)
        }
    }

    private enum class Event { TICK, START, SUCCESS, ERROR, DELETE, HOLD, DRAG }

    private fun trigger(event: Event, cue: UiSoundPlayer.Cue?) {
        effect(event)
        if (cue != null) sound?.play(cue, soundEnabled)
    }

    fun navigationTab() = trigger(Event.TICK, null)
    fun screenTransition() = trigger(Event.TICK, null)
    fun toolExecute() = trigger(Event.START, UiSoundPlayer.Cue.CONFIRM)
    fun toolSelect() = trigger(Event.TICK, UiSoundPlayer.Cue.TAP)
    fun selectionToggle() = trigger(Event.TICK, UiSoundPlayer.Cue.TOGGLE)
    fun secondaryAction() = trigger(Event.DELETE, UiSoundPlayer.Cue.DELETE)
    fun actionClick() = trigger(Event.TICK, null)
    fun longPress() = trigger(Event.HOLD, null)
    fun sliderTick() = trigger(Event.TICK, null)
    /** A drag was picked up. Distinct from the click tick so lifts feel different from taps. */
    fun dragStart() = trigger(Event.DRAG, null)
    /** A drag was released. */
    fun dragEnd() = trigger(Event.TICK, null)
    /** A value snapped to a step, grid line or neighbour. */
    fun snap() = trigger(Event.TICK, null)
    /** Camera/ML frame capture or scan page milestone. */
    fun captureSuccess() = trigger(Event.START, UiSoundPlayer.Cue.CAPTURE)
    fun downloadComplete() = trigger(Event.SUCCESS, UiSoundPlayer.Cue.SUCCESS)
    fun error() = trigger(Event.ERROR, UiSoundPlayer.Cue.ERROR)
}

val LocalAppHapticsEnabled = staticCompositionLocalOf { true }
val LocalHapticIntensity = staticCompositionLocalOf { HapticIntensity.LIGHT }
val LocalAppSoundsEnabled = staticCompositionLocalOf { true }
val LocalUiSoundPlayer = staticCompositionLocalOf<UiSoundPlayer?> { null }

@Composable
fun rememberAppHaptics(enabled: Boolean = LocalAppHapticsEnabled.current): AppHaptics {
    val context = LocalContext.current
    val view = LocalView.current
    val composeHaptics = LocalHapticFeedback.current
    val level = LocalHapticIntensity.current
    val soundEnabled = LocalAppSoundsEnabled.current
    val sound = LocalUiSoundPlayer.current
    return remember(context, view, composeHaptics, enabled, level, soundEnabled, sound) {
        AppHaptics(context, view, composeHaptics, enabled, level, soundEnabled, sound)
    }
}
