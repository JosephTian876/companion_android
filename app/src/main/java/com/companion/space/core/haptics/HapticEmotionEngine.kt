package com.companion.space.core.haptics

import android.content.Context
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import com.companion.space.core.datastore.PrivacySettingsStore
import com.companion.space.core.model.HapticEmotion
import com.companion.space.core.model.HapticFeedbackEngine
import com.companion.space.core.model.HapticIntensity
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Tactile emotional language tuned for flagship Android X-axis linear motors.
 * Honors [PrivacySettings.hapticIntensity] (`OFF` / `SUBTLE` / `STANDARD`).
 */
@Singleton
class HapticEmotionEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val privacySettingsStore: PrivacySettingsStore,
) : HapticFeedbackEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var currentIntensity = HapticIntensity.OFF

    private val vibrator: Vibrator? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val manager = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
            manager?.defaultVibrator
        } else {
            @Suppress("DEPRECATION")
            context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        }
    }

    init {
        scope.launch {
            privacySettingsStore.settings.collect { settings ->
                currentIntensity = settings.hapticIntensity
            }
        }
    }

    override fun perform(emotion: HapticEmotion) {
        vibrate(emotion, currentIntensity)
    }

    override fun preview(intensity: HapticIntensity) {
        vibrate(HapticEmotion.COMPANION_REPLY, intensity)
    }

    private fun vibrate(emotion: HapticEmotion, intensity: HapticIntensity) {
        if (intensity == HapticIntensity.OFF) return

        val vib = vibrator ?: return
        if (!runCatching { vib.hasVibrator() }.getOrDefault(false)) return

        val scale = when (intensity) {
            HapticIntensity.OFF -> return
            HapticIntensity.SUBTLE -> 0.45f
            HapticIntensity.STANDARD -> 0.85f
        }

        runCatching { buildEffect(vib, emotion, scale)?.let { vib.vibrate(it) } }
    }

    private fun buildEffect(
        vib: Vibrator,
        emotion: HapticEmotion,
        scale: Float,
    ): VibrationEffect? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            buildPrimitiveComposition(vib, emotion, scale)?.let { return it }
        }
        return buildWaveformFallback(emotion, scale)
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun buildPrimitiveComposition(
        vib: Vibrator,
        emotion: HapticEmotion,
        scale: Float,
    ): VibrationEffect? {
        val composition = VibrationEffect.startComposition()
        val ok = when (emotion) {
            HapticEmotion.TAB_TICK -> addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_TICK, 0.55f * scale, 0)
            HapticEmotion.COMPANION_REPLY -> {
                addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.7f * scale, 0) &&
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_TICK, 0.5f * scale, 45)
            }
            HapticEmotion.HOME_ARRIVAL -> {
                addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_SLOW_RISE, 0.75f * scale, 0) &&
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_CLICK, 0.8f * scale, 90)
            }
            HapticEmotion.CALL_CONNECT -> {
                addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_CLICK, 0.85f * scale, 0) &&
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_QUICK_RISE, 0.75f * scale, 60)
            }
            HapticEmotion.CALL_END -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_THUD, 0.65f * scale, 0)
                } else {
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_CLICK, 0.5f * scale, 0)
                }
            }
            HapticEmotion.MOMENT_SENT -> {
                addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_CLICK, 0.75f * scale, 0) &&
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f * scale, 55)
            }
            HapticEmotion.GENTLE_ALERT -> {
                addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_TICK, 0.6f * scale, 0) &&
                    addIfSupported(vib, composition, VibrationEffect.Composition.PRIMITIVE_TICK, 0.75f * scale, 80)
            }
        }
        return if (ok) runCatching { composition.compose() }.getOrNull() else null
    }

    @RequiresApi(Build.VERSION_CODES.R)
    private fun addIfSupported(
        vib: Vibrator,
        composition: VibrationEffect.Composition,
        primitiveId: Int,
        scale: Float,
        delayMs: Int,
    ): Boolean {
        val supported = runCatching { vib.areAllPrimitivesSupported(primitiveId) }.getOrDefault(false)
        if (!supported) return false
        composition.addPrimitive(primitiveId, scale.coerceIn(0.1f, 1.0f), delayMs)
        return true
    }

    private fun buildWaveformFallback(emotion: HapticEmotion, scale: Float): VibrationEffect {
        val amp = { base: Int -> (base * scale).toInt().coerceIn(20, 255) }
        return when (emotion) {
            HapticEmotion.TAB_TICK -> VibrationEffect.createOneShot(12L, amp(90))
            HapticEmotion.COMPANION_REPLY -> VibrationEffect.createWaveform(
                longArrayOf(0L, 18L, 40L, 14L),
                intArrayOf(0, amp(130), 0, amp(100)),
                -1,
            )
            HapticEmotion.HOME_ARRIVAL -> VibrationEffect.createWaveform(
                longArrayOf(0L, 28L, 65L, 22L),
                intArrayOf(0, amp(140), 0, amp(175)),
                -1,
            )
            HapticEmotion.CALL_CONNECT -> VibrationEffect.createWaveform(
                longArrayOf(0L, 20L, 50L, 24L),
                intArrayOf(0, amp(170), 0, amp(190)),
                -1,
            )
            HapticEmotion.CALL_END -> VibrationEffect.createOneShot(32L, amp(130))
            HapticEmotion.MOMENT_SENT -> VibrationEffect.createWaveform(
                longArrayOf(0L, 16L, 45L, 16L),
                intArrayOf(0, amp(155), 0, amp(120)),
                -1,
            )
            HapticEmotion.GENTLE_ALERT -> VibrationEffect.createWaveform(
                longArrayOf(0L, 18L, 70L, 20L),
                intArrayOf(0, amp(120), 0, amp(155)),
                -1,
            )
        }
    }
}
