package app.gamenative.powercontrol

sealed class PowerControlUiState {
    object Loading : PowerControlUiState()
    data class Success(
        val selectedProfile: PowerProfile,
        val availableProfiles: List<PowerProfile>,
        val cpuInfo: CpuDisplayInfo?,
        val gpuInfo: GpuDisplayInfo?,
        val ramInfo: RamDisplayInfo?,
    ) : PowerControlUiState()
}

data class CpuDisplayInfo(
    val availableFrequencies: List<Long>,
    val currentMinValue: Long,
    val currentMaxValue: Long,
    val selectedMinFreqIndex: Int,
    val selectedMaxFreqIndex: Int
)

data class GpuDisplayInfo(
    val minPowerLevel: Int,
    val maxPowerLevel: Int,
    val maxAvailablePowerLevel: Int
)

data class RamDisplayInfo(
    val minBusLevel: Int,
    val maxBusLevel: Int,
    val maxAvailableBusLevel: Int
)
