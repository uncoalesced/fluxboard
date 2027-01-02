// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.haptics

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.annotation.RequiresApi
import androidx.compose.runtime.Stable
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.pow

/** Full-scale amplitude for [VibrationEffect.createOneShot]. */
internal const val MAX_AMPLITUDE = 255

/**
 * The hard ceiling, as a share of the motor's full scale.
 *
 * The slider is a percentage of *this*, not of the motor: 100 on the slider is 80% power and
 * nothing ever reaches full scale. Full-amplitude one-shots at typing cadence are audible
 * across a quiet room and unpleasant to hold.
 */
internal const val POWER_CAP = 0.80f

/** Slider percent applied when the user has never touched the setting. */
internal const val DEFAULT_HAPTICS_PERCENT = 50

/**
 * Motor amplitude for a slider position.
 *
 * Deliberately linear with a cap and no easing: `(percent / 100) * 80` of full scale, exactly
 * as specified. Zero means silent -- not "very light" -- so the slider alone can turn haptics
 * off without also flipping the enable switch.
 *
 * Pure, so the curve is assertable without a motor: 0 -> 0, 50 -> 40% (102), 100 -> 80% (204).
 */
internal fun amplitudeFor(sliderPercent: Int): Int {
    val percent = sliderPercent.coerceIn(0, 100)
    return Math.round(MAX_AMPLITUDE * (percent / 100f) * POWER_CAP)
}

/**
 * Keyboard key-press primitive strength on API 30+ (0f..1.0f).
 *
 * Uses a steeper perceptual curve than the soft app UI controls so the 0-100% slider
 * delivers a clearly noticeable, punchy dynamic range across Android vibration motors:
 * 0 -> 0f (silent), 50 -> ~0.59f, 100 -> 1.0f.
 */
internal fun keyPressPrimitiveStrength(sliderPercent: Int): Float {
    val percent = sliderPercent.coerceIn(0, 100)
    if (percent == 0) return 0f
    return (percent / 100f).pow(0.75f).coerceIn(0.18f, 1.0f)
}

/** Keyboard key-press fallback amplitude on pre-API-30 or devices without PRIMITIVE_CLICK. */
internal fun keyPressAmplitudeFor(sliderPercent: Int): Int {
    val strength = keyPressPrimitiveStrength(sliderPercent)
    if (strength <= 0f) return 0
    return Math.round(MAX_AMPLITUDE * strength).coerceIn(1, MAX_AMPLITUDE)
}

/** Short, crisp one-shot duration (10..18 ms) for keyboard key presses without mushy buzzing. */
internal fun keyPressDurationMs(sliderPercent: Int): Long {
    val percent = sliderPercent.coerceIn(0, 100)
    if (percent == 0) return 0L
    return 10L + (percent * 8L) / 100L
}

@Stable
@Singleton
class HapticsManager
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val preferences: KeyboardPreferences,
    ) {
        private val vibrator: Vibrator? by lazy {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vibratorManager =
                    context.getSystemService(
                        Context.VIBRATOR_MANAGER_SERVICE,
                    ) as? VibratorManager
                vibratorManager?.defaultVibrator
            } else {
                @Suppress("DEPRECATION")
                context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
            }
        }

        private val hasVibrator: Boolean by lazy {
            vibrator?.hasVibrator() == true
        }

        private val primitiveEffectCache = ConcurrentHashMap<Long, VibrationEffect>()
        private val oneShotEffectCache = ConcurrentHashMap<Long, VibrationEffect>()

        private val supportedPrimitives: PrimitiveCapabilities by lazy {
            val v = vibrator
            if (v == null || !hasVibrator || Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
                PrimitiveCapabilities.NONE
            } else {
                val status =
                    v.arePrimitivesSupported(
                        VibrationEffect.Composition.PRIMITIVE_CLICK,
                        VibrationEffect.Composition.PRIMITIVE_TICK,
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                        VibrationEffect.Composition.PRIMITIVE_THUD,
                    )
                PrimitiveCapabilities(
                    click = status.getOrElse(0) { false },
                    tick = status.getOrElse(1) { false },
                    lowTick = status.getOrElse(2) { false },
                    thud = status.getOrElse(3) { false },
                )
            }
        }

        /** One tap: a key on the keyboard, crisp punchy hardware click on API 30+. */
        fun performKeyPressHaptic() {
            if (!canVibrate()) return
            val sliderPercent = preferences.hapticsIntensity.value.coerceIn(0, 100)
            if (sliderPercent <= 0) return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val primitiveId = resolvePrimitive(PrimitiveKind.CLICK)
                if (primitiveId != null) {
                    val cacheKey =
                        (PrimitiveKind.CLICK.ordinal.toLong() shl 40) or
                            ((primitiveId.toLong() and 0xFFFFL) shl 16) or
                            (sliderPercent.toLong() and 0xFFFFL)
                    val effect =
                        primitiveEffectCache.getOrPut(cacheKey) {
                            VibrationEffect
                                .startComposition()
                                .addPrimitive(primitiveId, keyPressPrimitiveStrength(sliderPercent))
                                .compose()
                        }
                    dispatchEffect(effect)
                    return
                }
            }
            val durationMillis = keyPressDurationMs(sliderPercent)
            val amplitude = keyPressAmplitudeFor(sliderPercent)
            if (durationMillis <= 0L || amplitude <= 0) return
            val cacheKey = (durationMillis shl 16) or (amplitude.toLong() and 0xFFFFL)
            val effect =
                oneShotEffectCache.getOrPut(cacheKey) {
                    VibrationEffect.createOneShot(durationMillis, amplitude)
                }
            dispatchEffect(effect)
        }

        /** Light tap for toolbar, media capsule, emoji grid, and UI controls. */
        fun performSubtleTapHaptic() =
            triggerPrimitiveOrFallback(
                primitive = PrimitiveKind.TICK,
                primitiveScale = SUBTLE_TAP_PRIMITIVE_SCALE,
                fallbackDurationMs = SUBTLE_TAP_MS,
                fallbackSliderScale = SUBTLE_TAP_FALLBACK_SCALE,
            )

        /** Delicate micro-detent tick for sliders, color stops, and tab switches. */
        fun performDetentTick() =
            triggerPrimitiveOrFallback(
                primitive = PrimitiveKind.LOW_TICK,
                primitiveScale = DETENT_PRIMITIVE_SCALE,
                fallbackDurationMs = DETENT_MS,
                fallbackSliderScale = DETENT_FALLBACK_SCALE,
            )

        /** Crisp rising confirmation when voice capture starts. */
        fun performVoiceStartHaptic() {
            if (!canVibrate()) return
            val scale = intensityScale()
            if (scale <= 0f) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                supportedPrimitives.tick &&
                supportedPrimitives.click
            ) {
                val comp =
                    VibrationEffect
                        .startComposition()
                        .addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_TICK,
                            (0.45f * scale).coerceIn(0.05f, POWER_CAP),
                        ).addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_CLICK,
                            (0.65f * scale).coerceIn(0.05f, POWER_CAP),
                            20,
                        ).compose()
                dispatchEffect(comp)
            } else {
                vibrate(VOICE_START_MS, (preferences.hapticsIntensity.value * 0.85f).toInt())
            }
        }

        /** Soft double-pulse confirmation when voice auto-endpointing finishes speech. */
        fun performVoiceStopHaptic() {
            if (!canVibrate()) return
            val scale = intensityScale()
            if (scale <= 0f) return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                supportedPrimitives.click &&
                supportedPrimitives.lowTick
            ) {
                val comp =
                    VibrationEffect
                        .startComposition()
                        .addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_CLICK,
                            (0.50f * scale).coerceIn(0.05f, POWER_CAP),
                        ).addPrimitive(
                            VibrationEffect.Composition.PRIMITIVE_LOW_TICK,
                            (0.45f * scale).coerceIn(0.05f, POWER_CAP),
                            35,
                        ).compose()
                dispatchEffect(comp)
            } else {
                vibrate(VOICE_STOP_MS, (preferences.hapticsIntensity.value * 0.65f).toInt())
            }
        }

        /** Tactile volume step: higher crisp tick for up, softer low tick for down. */
        fun performVolumeStepHaptic(isUp: Boolean) =
            if (isUp) {
                triggerPrimitiveOrFallback(
                    primitive = PrimitiveKind.TICK,
                    primitiveScale = VOLUME_UP_PRIMITIVE_SCALE,
                    fallbackDurationMs = SUBTLE_TAP_MS,
                    fallbackSliderScale = 0.65f,
                )
            } else {
                triggerPrimitiveOrFallback(
                    primitive = PrimitiveKind.LOW_TICK,
                    primitiveScale = VOLUME_DOWN_PRIMITIVE_SCALE,
                    fallbackDurationMs = DETENT_MS,
                    fallbackSliderScale = 0.50f,
                )
            }

        /**
         * The caret had nowhere left to go: a scrub, or an arrow, run to the end of the text.
         */
        fun performCaretLimitHaptic() =
            triggerPrimitiveOrFallback(
                primitive = PrimitiveKind.THUD,
                primitiveScale = CARET_LIMIT_SCALE,
                fallbackDurationMs = CARET_LIMIT_MS,
                fallbackSliderScale = CARET_LIMIT_SCALE,
            )

        /**
         * Sending a sticker: longer and softer than a keystroke, so a committed action does
         * not land in the hand as though it were a typo.
         */
        fun performStickerSendHaptic() =
            triggerPrimitiveOrFallback(
                primitive = PrimitiveKind.THUD,
                primitiveScale = STICKER_SEND_SCALE,
                fallbackDurationMs = STICKER_SEND_MS,
                fallbackSliderScale = STICKER_SEND_SCALE,
            )

        private fun canVibrate(): Boolean {
            if (!preferences.hapticsEnabled.value) return false
            if (preferences.hapticsIntensity.value <= 0) return false
            return hasVibrator
        }

        private fun intensityScale(): Float =
            (preferences.hapticsIntensity.value.coerceIn(0, 100) / 100f)

        private fun triggerPrimitiveOrFallback(
            primitive: PrimitiveKind,
            primitiveScale: Float,
            fallbackDurationMs: Long,
            fallbackSliderScale: Float,
        ) {
            if (!canVibrate()) return
            val scale = intensityScale()
            if (scale <= 0f) return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                val primitiveId = resolvePrimitive(primitive)
                if (primitiveId != null) {
                    val sliderPercent = preferences.hapticsIntensity.value.coerceIn(0, 100)
                    val cacheKey =
                        (primitive.ordinal.toLong() shl 40) or
                            ((primitiveId.toLong() and 0xFFFFL) shl 16) or
                            (sliderPercent.toLong() and 0xFFFFL)
                    val effect =
                        primitiveEffectCache.getOrPut(cacheKey) {
                            val strength =
                                (primitiveScale * scale * POWER_CAP).coerceIn(0.05f, POWER_CAP)
                            VibrationEffect
                                .startComposition()
                                .addPrimitive(primitiveId, strength)
                                .compose()
                        }
                    dispatchEffect(effect)
                    return
                }
            }
            vibrate(
                fallbackDurationMs,
                (preferences.hapticsIntensity.value * fallbackSliderScale).toInt(),
            )
        }

        @RequiresApi(Build.VERSION_CODES.R)
        private fun resolvePrimitive(kind: PrimitiveKind): Int? =
            when (kind) {
                PrimitiveKind.CLICK ->
                    if (supportedPrimitives.click) {
                        VibrationEffect.Composition.PRIMITIVE_CLICK
                    } else if (supportedPrimitives.tick) {
                        VibrationEffect.Composition.PRIMITIVE_TICK
                    } else {
                        null
                    }
                PrimitiveKind.TICK ->
                    if (supportedPrimitives.tick) {
                        VibrationEffect.Composition.PRIMITIVE_TICK
                    } else if (supportedPrimitives.lowTick) {
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                    } else {
                        null
                    }
                PrimitiveKind.LOW_TICK ->
                    if (supportedPrimitives.lowTick) {
                        VibrationEffect.Composition.PRIMITIVE_LOW_TICK
                    } else if (supportedPrimitives.tick) {
                        VibrationEffect.Composition.PRIMITIVE_TICK
                    } else {
                        null
                    }
                PrimitiveKind.THUD ->
                    if (supportedPrimitives.thud) {
                        VibrationEffect.Composition.PRIMITIVE_THUD
                    } else {
                        null
                    }
            }

        private fun vibrate(
            durationMillis: Long,
            sliderPercent: Int,
        ) {
            if (!preferences.hapticsEnabled.value) return

            val amplitude = amplitudeFor(sliderPercent)
            if (amplitude <= 0) return

            if (!hasVibrator) return

            val cacheKey = (durationMillis shl 16) or (amplitude.toLong() and 0xFFFFL)
            val effect =
                oneShotEffectCache.getOrPut(cacheKey) {
                    VibrationEffect.createOneShot(durationMillis, amplitude)
                }
            dispatchEffect(effect)
        }

        private fun dispatchEffect(effect: VibrationEffect) {
            val v = vibrator ?: return
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                v.vibrate(effect, touchVibrationAttributes)
            } else {
                @Suppress("DEPRECATION")
                v.vibrate(effect, touchAudioAttributes)
            }
        }

        private enum class PrimitiveKind {
            CLICK,
            TICK,
            LOW_TICK,
            THUD,
        }

        private data class PrimitiveCapabilities(
            val click: Boolean,
            val tick: Boolean,
            val lowTick: Boolean,
            val thud: Boolean,
        ) {
            companion object {
                val NONE = PrimitiveCapabilities(false, false, false, false)
            }
        }

        private companion object {
            const val KEY_PRESS_MS = 10L
            const val KEY_PRESS_PRIMITIVE_SCALE = 0.68f
            const val SUBTLE_TAP_MS = 7L
            const val SUBTLE_TAP_PRIMITIVE_SCALE = 0.50f
            const val SUBTLE_TAP_FALLBACK_SCALE = 0.55f
            const val DETENT_MS = 5L
            const val DETENT_PRIMITIVE_SCALE = 0.38f
            const val DETENT_FALLBACK_SCALE = 0.40f
            const val VOLUME_UP_PRIMITIVE_SCALE = 0.60f
            const val VOLUME_DOWN_PRIMITIVE_SCALE = 0.50f
            const val VOICE_START_MS = 12L
            const val VOICE_STOP_MS = 16L
            const val STICKER_SEND_MS = 20L
            const val STICKER_SEND_SCALE = 0.7f
            const val CARET_LIMIT_MS = 25L
            const val CARET_LIMIT_SCALE = 0.6f

            val touchVibrationAttributes: VibrationAttributes by lazy {
                VibrationAttributes
                    .Builder()
                    .setUsage(VibrationAttributes.USAGE_TOUCH)
                    .build()
            }

            val touchAudioAttributes: AudioAttributes by lazy {
                AudioAttributes
                    .Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            }
        }
    }
