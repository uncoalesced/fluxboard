// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.voice

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import java.io.File

/**
 * Probes device RAM, CPU hwcaps (/proc/cpuinfo token match), max core clock, ABI,
 * and thermal state to select an offline STT model that holds the 50–500 ms UX latency cap.
 */
object DeviceVoiceProfile {
    private const val PROC_CPUINFO = "/proc/cpuinfo"
    private const val CPU_SYS_DIR = "/sys/devices/system/cpu"

    const val TARGET_MAX_LATENCY_MS = 500L
    const val BENCHMARK_AUDIO_MS = 5000L
    const val PARAKEET_MAX_15S_PROJECTED_MS = 500L

    fun probe(context: Context): HardwareVoiceAssessment {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)

        val totalRamMb = (memInfo.totalMem / (1024L * 1024L)).coerceAtLeast(1024L)
        val availableRamMb = (memInfo.availMem / (1024L * 1024L)).coerceAtLeast(0L)
        val cpuInfoText = runCatching { File(PROC_CPUINFO).readText() }.getOrDefault("")
        val maxClockKhz = readMaxCoreClockKhz()
        val abi = Build.SUPPORTED_ABIS.firstOrNull().orEmpty()
        val socModel =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Build.SOC_MODEL.takeUnless {
                    it.isNullOrBlank() || it == Build.UNKNOWN
                } ?: Build.HARDWARE
            } else {
                Build.HARDWARE
            }

        return assessFromSignals(
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            cpuInfoText = cpuInfoText,
            cpuCores = Runtime.getRuntime().availableProcessors(),
            maxCoreClockKhz = maxClockKhz,
            abi = abi,
            socModel = socModel,
        )
    }

    fun assessFromSignals(
        totalRamMb: Long,
        availableRamMb: Long,
        cpuInfoText: String,
        cpuCores: Int,
        maxCoreClockKhz: Int,
        abi: String,
        socModel: String,
    ): HardwareVoiceAssessment {
        val features = parseCpuFeatureTokens(cpuInfoText)
        val hasDotProd = "asimddp" in features
        val hasI8mm = "i8mm" in features
        val is64Bit = abi == "arm64-v8a" || abi == "x86_64"
        val ramBracket = ramBracketFor(totalRamMb)

        val initialClass =
            when {
                !is64Bit -> ChipClass.CLASS_A
                totalRamMb < 4500L -> ChipClass.CLASS_A
                !hasDotProd -> ChipClass.CLASS_A
                maxCoreClockKhz in 1 until 2_000_000 -> ChipClass.CLASS_A
                totalRamMb >= 7000L && hasI8mm && availableRamMb >= 2500L -> ChipClass.CLASS_D
                totalRamMb >= 7000L && availableRamMb >= 1400L -> ChipClass.CLASS_C
                availableRamMb >= 900L -> ChipClass.CLASS_B
                else -> ChipClass.CLASS_A
            }

        val recommendedModelId = VoiceModelManifest.MODEL_ID_TINYASR_EN

        val parakeetEligible = initialClass == ChipClass.CLASS_D
        val notes =
            buildString {
                append(ramBracket)
                append(", ")
                append(abi.ifBlank { "unknown-abi" })
                append(", dotprod=").append(hasDotProd)
                append(", i8mm=").append(hasI8mm)
                if (maxCoreClockKhz > 0) {
                    append(", maxFreq=").append(maxCoreClockKhz / 1000).append("MHz")
                }
            }

        return HardwareVoiceAssessment(
            totalRamMb = totalRamMb,
            availableRamMb = availableRamMb,
            ramBracketLabel = ramBracket,
            cpuCores = cpuCores,
            maxCoreClockKhz = maxCoreClockKhz,
            hasArmv82DotProd = hasDotProd,
            hasI8mm = hasI8mm,
            socModel = socModel,
            abi = abi,
            initialClass = initialClass,
            recommendedModelId = recommendedModelId,
            parakeetEligible = parakeetEligible,
            notes = notes,
        )
    }

    /**
     * Exact whitespace tokenization on `/proc/cpuinfo` `Features` lines so `svei8mm`
     * never falsely matches `i8mm`.
     */
    fun parseCpuFeatureTokens(cpuInfoText: String): Set<String> {
        val tokens = HashSet<String>()
        cpuInfoText.lineSequence().forEach { line ->
            val colonIdx = line.indexOf(':')
            if (colonIdx > 0) {
                val key = line.substring(0, colonIdx).trim()
                val isFeatures =
                    key.equals("Features", ignoreCase = true) ||
                        key.equals("flags", ignoreCase = true)
                if (isFeatures) {
                    line
                        .substring(colonIdx + 1)
                        .trim()
                        .split(Regex("\\s+"))
                        .forEach { token ->
                            if (token.isNotEmpty()) tokens.add(token.lowercase())
                        }
                }
            }
        }
        return tokens
    }

    /**
     * 10 physical RAM brackets matching Android OEM configurations from 2 GB to 24+ GB.
     */
    fun ramBracketFor(totalRamMb: Long): String =
        when {
            totalRamMb <= 2200L -> "<= 2 GB"
            totalRamMb <= 3200L -> "3 GB"
            totalRamMb <= 4500L -> "4 GB"
            totalRamMb <= 6500L -> "6 GB"
            totalRamMb <= 8600L -> "8 GB"
            totalRamMb <= 10800L -> "10 GB"
            totalRamMb <= 12900L -> "12 GB"
            totalRamMb <= 16800L -> "16 GB"
            totalRamMb <= 23500L -> "18-24 GB"
            else -> ">= 24 GB"
        }

    fun isParakeetPassingBenchmark(latency5sMs: Long): Boolean {
        if (latency5sMs <= 0L) return false
        val projected15sMs = (latency5sMs.toDouble() / BENCHMARK_AUDIO_MS) * 15_000.0
        return projected15sMs <= PARAKEET_MAX_15S_PROJECTED_MS
    }

    fun chooseActiveModelId(
        assessment: HardwareVoiceAssessment,
        preference: VoiceQualityPreference,
        manualOverrideModelId: String?,
        demotedTierModelId: String?,
        benchmarkLatency5sMs: Long,
        thermalStatus: Int,
        installedModelIds: Set<String>,
        benchmarkModelId: String? = null,
    ): String {
        if (!manualOverrideModelId.isNullOrBlank() && manualOverrideModelId in installedModelIds) {
            return manualOverrideModelId
        }

        val desired =
            when (preference) {
                VoiceQualityPreference.TINYASR -> VoiceModelManifest.MODEL_ID_TINYASR_EN
                VoiceQualityPreference.TINY -> VoiceModelManifest.MODEL_ID_TINY
                VoiceQualityPreference.BASE -> VoiceModelManifest.MODEL_ID_BASE
                VoiceQualityPreference.PARAKEET_110M -> VoiceModelManifest.MODEL_ID_PARAKEET_110M
                VoiceQualityPreference.PARAKEET_REDUX -> VoiceModelManifest.MODEL_ID_PARAKEET_REDUX
                VoiceQualityPreference.PARAKEET -> VoiceModelManifest.MODEL_ID_PARAKEET
                VoiceQualityPreference.AUTO -> {
                    val autoCandidate =
                        if (VoiceModelManifest.MODEL_ID_TINYASR_EN in installedModelIds) {
                            VoiceModelManifest.MODEL_ID_TINYASR_EN
                        } else if (assessment.parakeetEligible &&
                            benchmarkModelId == VoiceModelManifest.MODEL_ID_PARAKEET &&
                            isParakeetPassingBenchmark(benchmarkLatency5sMs)
                        ) {
                            VoiceModelManifest.MODEL_ID_PARAKEET
                        } else if (assessment.initialClass == ChipClass.CLASS_C &&
                            VoiceModelManifest.MODEL_ID_PARAKEET_REDUX in installedModelIds
                        ) {
                            VoiceModelManifest.MODEL_ID_PARAKEET_REDUX
                        } else if (assessment.initialClass == ChipClass.CLASS_B &&
                            VoiceModelManifest.MODEL_ID_PARAKEET_110M in installedModelIds
                        ) {
                            VoiceModelManifest.MODEL_ID_PARAKEET_110M
                        } else {
                            assessment.recommendedModelId
                        }
                    demotedTierModelId ?: autoCandidate
                }
            }

        val thermalAdjusted = applyThermalDemotion(desired, thermalStatus, installedModelIds)
        if (thermalAdjusted in installedModelIds) return thermalAdjusted

        // Safe fallback chain: TinyASR -> Parakeet Redux -> 110M -> Base -> Tiny
        if (VoiceModelManifest.MODEL_ID_TINYASR_EN in installedModelIds) {
            return VoiceModelManifest.MODEL_ID_TINYASR_EN
        }
        return VoiceModelManifest.TIER_DESCENDING_ORDER
            .drop(1)
            .firstOrNull { it in installedModelIds }
            ?: installedModelIds.firstOrNull()
            ?: thermalAdjusted
    }

    fun nextLowerTierModel(
        currentModelId: String,
        installedModelIds: Set<String>? = null,
    ): String {
        val order = VoiceModelManifest.TIER_DESCENDING_ORDER
        val idx = order.indexOf(currentModelId)
        val candidates =
            if (idx >= 0) order.drop(idx + 1) else listOf(VoiceModelManifest.MODEL_ID_TINY)
        if (installedModelIds != null) {
            candidates.firstOrNull { it in installedModelIds }?.let { return it }
        }
        return candidates.firstOrNull() ?: VoiceModelManifest.MODEL_ID_TINY
    }

    fun currentThermalStatus(context: Context): Int {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return 0
        val pm = context.getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return 0
        return runCatching { pm.currentThermalStatus }.getOrDefault(0)
    }

    private fun applyThermalDemotion(
        modelId: String,
        thermalStatus: Int,
        installedModelIds: Set<String>,
    ): String {
        // PowerManager.THERMAL_STATUS_SEVERE == 3
        if (thermalStatus < 3) return modelId
        return nextLowerTierModel(modelId, installedModelIds)
    }

    private fun readMaxCoreClockKhz(): Int {
        var maxKhz = 0
        val cpuRoot = File(CPU_SYS_DIR)
        val dirs = cpuRoot.listFiles { f -> f.isDirectory && f.name.startsWith("cpu") } ?: return 0
        for (dir in dirs) {
            val freqFile = File(dir, "cpufreq/cpuinfo_max_freq")
            if (freqFile.isFile) {
                val freq = runCatching { freqFile.readText().trim().toInt() }.getOrDefault(0)
                if (freq > maxKhz) maxKhz = freq
            }
        }
        return maxKhz
    }
}
