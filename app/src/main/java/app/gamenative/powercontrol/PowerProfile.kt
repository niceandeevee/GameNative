package app.gamenative.powercontrol

import app.gamenative.PrefManager
import androidx.annotation.StringRes
import app.gamenative.R
import app.gamenative.powercontrol.profiles.PerformancePreset
import kotlinx.serialization.Serializable

enum class AutoTuningStrategy(@param:StringRes val displayNameRes: Int, @param:StringRes val descriptionRes: Int) {
    POWER_EFFICIENT(R.string.power_control_strategy_power_efficient, R.string.power_control_strategy_power_efficient_desc),
    BALANCED(R.string.power_control_strategy_balanced, R.string.power_control_strategy_balanced_desc),
    AGGRESSIVE(R.string.power_control_strategy_aggressive, R.string.power_control_strategy_aggressive_desc),
    CONSERVATIVE(R.string.power_control_strategy_conservative, R.string.power_control_strategy_conservative_desc)
}

@Serializable
data class PowerProfile(
    var enablePowerControl: Boolean = PrefManager.powerControlDefaultEnabled,
    var adaptiveFpsCapEnabled: Boolean = false,
    var enableAutoTuning: Boolean = false,
    var tuningStrategy: AutoTuningStrategy = AutoTuningStrategy.BALANCED,
    // Unused since fan control was removed; kept so saved power profiles still load.
    var enableFanControl: Boolean = false,
    var name: String,
    var minCpuFreq: Long,
    var maxCpuFreq: Long,
    var minGpuPowerLevel: Int = 0,
    var maxGpuPowerLevel: Int = 0,
    var minBusLevel: Int = 0,
    var maxBusLevel: Int = 0,
)

object PowerProfiles {
    /**
     * Generate the default power profiles from the driver's CPU levels and GPU power levels.
     *
     * Level-based drivers (Samsung Performance SDK: CPU/GPU levels 0-4) take level ranges.
     * Balanced keeps the full range (no raised floor), i.e. the phone's own scheduling.
     */
    fun getDefaultProfiles(
        availableFrequencies: List<Long>,
        maxGpuPowerLevel: Int = 0
    ): List<PowerProfile> {
        if (availableFrequencies.isEmpty()) return emptyList()

        val minFreq = availableFrequencies.first()
        val maxFreq = availableFrequencies.last()
        val midFreq = availableFrequencies[availableFrequencies.size / 2]
        val highFreq = if (availableFrequencies.size > 4) {
            availableFrequencies[(availableFrequencies.size * 3) / 4]
        } else {
            maxFreq
        }

        val midGpuLevel = if (maxGpuPowerLevel > 0) {
            maxGpuPowerLevel / 2  // 50%
        } else {
            0
        }
        val highGpuLevel = if (maxGpuPowerLevel > 4) {
            (maxGpuPowerLevel * 3) / 4  // 75%
        } else {
            maxGpuPowerLevel
        }

        // Use Driver default profile and fill default values, for default profiles, automatic updates are disabled
        val defaultProfile = PowerManager.getDriverDefaultProfile().copy(
            enableAutoTuning = false,
        )

        return listOf(
            defaultProfile.copy(
                name = PerformancePreset.POWER_SAVE.displayName,
                minCpuFreq = minFreq,
                maxCpuFreq = midFreq,
                minGpuPowerLevel = 0,
                maxGpuPowerLevel = midGpuLevel,
            ),
            defaultProfile.copy(
                name = PerformancePreset.BALANCED.displayName,
                minCpuFreq = minFreq,
                maxCpuFreq = maxFreq,
                minGpuPowerLevel = 0,
                maxGpuPowerLevel = maxGpuPowerLevel,
            ),
            defaultProfile.copy(
                name = PerformancePreset.PERFORMANCE.displayName,
                minCpuFreq = highFreq,
                maxCpuFreq = maxFreq,
                minGpuPowerLevel = highGpuLevel,
                maxGpuPowerLevel = maxGpuPowerLevel,
            ),
        )
    }
}
