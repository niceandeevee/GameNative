# Performance Control Architecture for GameNative

## Overview

GameNative's performance control system provides CPU and GPU tuning capabilities for Android gaming devices. It supports Samsung Galaxy devices via the Samsung Performance SDK through an extensible driver architecture. The system allows users to adjust CPU and GPU performance levels to optimize game performance. Additionally, it features an **automatic performance tuning system** that uses PID controllers to dynamically adjust CPU/GPU settings based on target FPS and real-time utilization metrics, maintaining optimal performance while minimizing resource consumption.

## Architecture

### Core Components

1. **PerformanceDriver** (Abstract Base Class)
   - Location: `drivers/PerformanceDriver.kt`
   - Defines the interface for all device-specific performance drivers
   - Provides common functionality like frequency formatting
   - **Abstract methods** (must be implemented):
     - `isDriverSupported()` - Driver availability detection
     - `getDisplayUnit()` - Returns display unit for frequency values (HZ or INTEGER)
   - **Open methods with defaults** (can be overridden):
     - `isGovernorSupported()` - CPU governor control support (default: false)
     - `isGpuSupported()` - GPU control support (default: false)
     - `isBusSupported()` - RAM bus control support (default: false)
     - `start()` - Initialize driver when game starts (default: no-op)
     - `stop()` - Cleanup driver when game stops (default: no-op)
     - `getDefaultProfile()` - Returns default Balanced profile for the device
     - CPU: `getCurrentMinCpuValue()`, `getCurrentMaxCpuValue()`, `getCurrentGovernor()`
     - CPU: `setMinCpuValue(value)`, `setMaxCpuValue(value)`, `setGovernor(governor)`
     - CPU: `getAvailableGovernors()`, `getAvailableCpuFrequencies()`
     - GPU: `getCurrentGpuValue()`, `getAvailableGpuFrequencies()`
     - GPU: `getCurrentMinGpuPowerLevel()`, `getCurrentMaxGpuPowerLevel()`, `getNumGpuPowerLevels()`
     - GPU: `setMinGpuPowerLevel(level)`, `setMaxGpuPowerLevel(level)`
     - Bus: `getCurrentMinBusLevel()`, `getCurrentMaxBusLevel()`, `getNumBusLevels()`
     - Bus: `setMinBusLevel(level)`, `setMaxBusLevel(level)`

2. **SamsungPerformanceDriver** (Implementation)
3. **SamsungPerformanceDriver** (Implementation)
   - Location: `drivers/SamsungPerformanceDriver.kt`
   - Concrete implementation using Samsung Performance SDK
   - Supports: Samsung Galaxy devices running Android 10+ (since March 2020)
   - Uses performance levels (1-4) instead of raw frequencies (level 0 = disabled)
   - Communicates with system daemon via socket (requires INTERNET permission)
   - Supports CPU and GPU performance control through CustomParams API
   - No CPU governor control (Samsung SDK manages this internally)
   - **Lifecycle**: `start()` is no-op (controls started by individual setters), `stop()` calls `performanceManager.stop()` to stop all active controls

3. **PowerManager** (Facade)
   - Location: `PowerManager.kt`
   - High-level API for UI components
   - Delegates all operations to the active PerformanceDriver
   - Provides data classes: `CpuInfo`, `GpuInfo`
   - Exposes methods for CPU governor, frequency, and GPU control
   - **Profile Management**: Tracks `currentProfile` and synchronizes it with driver state
   - **Profile Persistence**: Saves/restores profiles via `PrefManager` using JSON serialization
   - **Automatic Sync**: All setter methods update both driver and `currentProfile` data
   - **Auto-Tuning Management**:
     - Tracks target FPS (from XServer frame rate limiter)
     - Tracks current FPS, CPU usage, GPU usage (from Performance HUD)
     - Manages `PerformanceAutoTuner` lifecycle (start/stop)
     - Provides callbacks for auto-tuner to adjust CPU/GPU settings
   - Maintains backward compatibility with existing UI code

4. **PowerProfile** (Data Class)
   - Location: `PowerProfile.kt`
   - Serializable data class representing a complete performance configuration
   - Fields (all mutable `var`):
     - `enableAutoTuning: Boolean` - Enable automatic performance tuning (default: false)
     - `name: String` - Profile name (e.g., "Balanced", "Performance", "Custom")
     - `governor: CpuGovernor` - CPU governor enum
     - `minCpuFreq: Long` - Minimum CPU frequency/level
     - `maxCpuFreq: Long` - Maximum CPU frequency/level
     - `minGpuPowerLevel: Int` - Minimum GPU power level (default: 0)
     - `maxGpuPowerLevel: Int` - Maximum GPU power level (default: 0)
   - Used for profile persistence, UI state, and default profiles

5. **PowerProfiles** (Object)
   - Location: `PowerProfile.kt`
   - Provides `getDefaultProfiles()` factory method
   - Generates level-range preset profiles:
     - **Power Save**: Lowest to middle CPU level, GPU up to 50%
     - **Balanced**: Full CPU and GPU range (the phone's own scheduling)
     - **Performance**: 75-100% CPU, 75-100% GPU
   - Dynamically calculates level tiers based on available levels
   - GPU power levels calculated as percentages of max GPU power level

6. **PerformanceAutoTuner** (Auto-Tuning)
   - Location: `autotuning/PerformanceAutoTuner.kt`
   - Automatic performance tuner using PID controllers
   - Dynamically adjusts CPU frequencies, GPU power levels and, when supported, RAM bus level based on target/current FPS; CPU/GPU utilization also informs CPU/GPU adjustments:
     - Target FPS (from XServer frame rate limiter)
     - Current FPS (from Performance HUD)
     - CPU usage percentage
     - GPU usage percentage
   - **Adaptive Performance Scaling**:
     - Reduces performance when hitting target FPS with low utilization
     - Increases performance when missing target FPS or high utilization
     - Uses PID controllers for smooth, responsive adjustments
   - **Configurable Thresholds**:
     - FPS error threshold: 2.0 FPS (small), 5.0 FPS (large)
     - Usage low threshold: 70% (reduce performance)
     - Usage high threshold: 85% (increase performance)
     - Performance range: 20-100%
   - **Tuning Cycle**: Runs every 2 seconds on background thread
   - **Integration**: Enabled via `PowerProfile.enableAutoTuning` flag

7. **PidController** (Control Theory)
   - Location: `autotuning/PidController.kt`
   - Proportional-Integral-Derivative controller for smooth performance adjustments
   - **Tuning Parameters**:
     - Kp (Proportional gain): 0.5 - Immediate response to FPS error
     - Ki (Integral gain): 0.2 - Eliminates steady-state error over time
     - Kd (Derivative gain): 0.1 - Dampens oscillations for stability
   - **Anti-Windup Protection**: Integral term limited to ±50.0
   - **Output Clamping**: Constrains output to valid range (-100.0 to +100.0)
   - **State Management**: Tracks integral, previous error, and time delta
   - Separate controllers for CPU and GPU tuning

## Supported Features

### Current (SamsungPerformanceDriver)

**CPU Control:**
- ✅ CPU performance level control (1-4 scale, 0 = disabled)
- ✅ Min/Max CPU performance levels
- ✅ Automatic timeout management (0 = indefinite)
- ❌ CPU governor control (managed by Samsung SDK)
- ❌ Raw frequency control (uses performance levels)

**GPU Control:**
- ✅ GPU performance level control (1-4 scale, 0 = disabled)
- ✅ Min/Max GPU performance levels
- ✅ Automatic resource management
- ❌ Direct GPU frequency setting (not supported)

**Lifecycle:**
- ✅ `start(containerDir)` - Restores saved profile from container-specific file (or applies default Balanced profile)
- ✅ `stop()` - Calls `performanceManager.stop()` to stop all active performance controls. PowerManager saves the current profile before calling this method.

### Future Candidates
- ⏳ Fan speed control
- ⏳ Additional device-specific drivers
- ⏳ Mali GPU support (non-Samsung)

## Key Design Decisions

### Generic Abstraction
- **Parameter naming**: Methods use generic `value: Long` instead of `frequency: Long`
- **Generic comments**: Base class uses "CPU performance value" instead of "frequency in KHz"
- This allows future drivers to use different units (percentages, performance levels, etc.)

### Display Units

The `PerformanceDriver.DisplayUnit` enum defines how frequency values are displayed:
- `HZ`: Raw hertz values (e.g., 2400000000 Hz)
- `INTEGER`: Human-readable format (e.g., 2.4 GHz)

Currently:
- SamsungPerformanceDriver uses `INTEGER` format (for performance levels)

### GPU Power Level Semantics

All drivers expose a **normalized power level interface** where **higher = better performance**.

**Unified API Semantics (All Drivers):**
- Level 0 = Minimum performance
- Level N = Maximum performance
- Higher power level = Better performance
- This applies to both `getCurrentMinGpuPowerLevel()` and `getCurrentMaxGpuPowerLevel()`

**Driver-Specific Internal Handling:**

*SamsungPerformanceDriver:*
- Samsung SDK uses natural ordering: Level 1-4 where higher = better
- No conversion needed, passes values directly

**GPU Power Level Controls:**
- `setMinGpuPowerLevel(level)` - Sets the minimum GPU performance level
- `setMaxGpuPowerLevel(level)` - Sets the maximum GPU performance level
- GPU frequency is read-only and managed by the GPU governor within the power level constraints

### Profile Persistence

PowerManager automatically saves and restores performance profiles across app sessions:

**Persistence Mechanism:**
- Profiles are serialized to JSON using `kotlinx.serialization`
- Stored per-container in `<container_dir>/.config/.power-profile`
- Each container maintains its own independent power profile
- Includes all profile fields: name, governor, CPU frequencies, GPU power levels, bus levels, auto-tuning settings

**Lifecycle Integration:**
1. **On `start(containerDir)`**:
   - Accepts container directory path for per-container profile storage
   - Attempts to restore saved profile from `<container_dir>/.config/.power-profile`
   - If no saved profile exists, applies default Balanced profile from `driver.getDefaultProfile()`
   - Applies the profile to hardware via driver methods
   - `.config` directory is created automatically when the profile is saved

2. **On `stop()`**:
   - Saves `currentProfile` to container-specific file (if not null)
   - Ensures user's last settings are preserved for next session per container

3. **During Runtime**:
   - All setter methods (`setGovernor`, `setMinCpuValue`, etc.) automatically update `currentProfile`
   - Profile name is set to "Custom" when individual settings are changed
   - Profile name is preserved when applying preset profiles

**Profile Synchronization:**
- `PowerManager.currentProfile` always reflects the actual driver state
- Setter methods update both driver and `currentProfile` atomically
- Only updates profile if driver operation succeeds
- Ensures persistence data matches hardware state

**UI Integration:**
- UI matches profiles by name against `PowerManager.currentProfile?.name`
- Dropdown shows "Custom" when settings don't match any preset
- Profile selection updates both UI state and PowerManager immediately

## Driver Selection

PowerManager automatically selects the appropriate driver during initialization:

1. **Samsung Performance SDK** - Checked for Samsung devices
2. **Fallback** - Uses NoOpPerformanceDriver (no functionality)

The selection happens in `PowerManager.initialize(context)` which should be called during app startup.

## Driver Lifecycle

Drivers follow a game lifecycle pattern with automatic profile persistence:

1. **Game Environment Setup** (`XServerScreen.kt`)
   - After `PluviaApp.xEnvironment` is initialized
   - `PowerManager.start(container.rootDir)` is called with container directory
   - **Profile Restoration**:
     - Attempts to load saved profile from `<container_dir>/.config/.power-profile`
     - If no saved profile, applies default Balanced profile from `driver.getDefaultProfile()`
     - Applies profile settings to hardware via driver methods
   - Driver-specific initialization occurs

2. **Game Running**
   - User can adjust performance settings via UI
   - Each setting change calls the appropriate driver method
   - **Automatic Profile Sync**:
     - All setter methods update both driver and `PowerManager.currentProfile`
     - Profile name changes to "Custom" when individual settings are modified
     - Preset profile names are preserved when applying complete profiles
   - SamsungPerformanceDriver: Calls `performanceManager.start(params)` with new settings

3. **Game Environment Shutdown** (`PluviaApp.shutdownEnvironment()`)
   - `PowerManager.stop()` is called
   - **Profile Persistence**:
     - Saves `currentProfile` to container-specific file for next session
   - **Hardware Restoration**:
     - SamsungPerformanceDriver: Calls `performanceManager.stop()` to stop all performance controls

## Adding New Drivers

To add support for a new device:

1. Create a new driver class in `drivers/` folder extending `PerformanceDriver`
2. Implement all abstract methods according to device capabilities:
   - **Required**: `getDefaultProfile()` - Return a Balanced profile for the device
     - Should return middle-performance settings (50% CPU, 50% GPU)
     - Use `PerformancePreset.BALANCED.displayName` for the profile name
     - Calculate appropriate values based on device's available frequencies/levels
3. Add necessary imports:
   ```kotlin
   import app.gamenative.powercontrol.PowerProfile
   import app.gamenative.powercontrol.profiles.CpuGovernor
   import app.gamenative.powercontrol.profiles.PerformancePreset
   ```
4. Update `PowerManager.initialize()` to include the new driver in the selection logic:

```kotlin
fun initialize(context: Context) {
    driver = when {
        NewDriver(context).isDriverSupported() -> NewDriver(context)
        SamsungPerformanceDriver(context).isDriverSupported() -> SamsungPerformanceDriver(context)
        else -> NoOpPerformanceDriver() // Fallback
    }
}
```

## Implementation Details

### SamsungPerformanceDriver

**Samsung Performance SDK Integration:**
- Uses `com.samsung.sdk.sperf` package
- Requires `perfsdk-v1.0.0.jar` in `app/src/main/lib/`
- Requires `INTERNET` permission in AndroidManifest.xml
- Initializes SDK with `SPerf.initialize(context)`
- Creates `PerformanceManager` instance for control

**Performance Levels:**
Samsung SDK uses performance levels (1-4) instead of raw frequencies:
- Level 0: Disabled (system default, not used in driver)
- Level 1: Low performance
- Level 2: Medium performance
- Level 3: High performance
- Level 4: Maximum performance

**CustomParams API:**
```kotlin
val params = CustomParams()
params.add(CustomParams.TYPE_CPU_MIN, level, timeout)
performanceManager.start(params)
```

Available parameter types:
- `TYPE_CPU_MIN` - Minimum CPU performance level
- `TYPE_CPU_MAX` - Maximum CPU performance level
- `TYPE_GPU_MIN` - Minimum GPU performance level
- `TYPE_GPU_MAX` - Maximum GPU performance level

**Timeout Management:**
- Timeout in milliseconds (0 = indefinite)
- Performance controls auto-stop when timeout reached
- `performanceManager.stop()` called automatically when game stops (via `SamsungPerformanceDriver.stop()`)

**Start/Stop Behavior:**
- `start()`: No-op - Performance controls are started individually by setter methods
  - Each setter (`setMinCpuValue`, `setMaxCpuValue`, etc.) calls `performanceManager.start(params)`
  - This allows fine-grained control per parameter
- `stop()`: Calls `performanceManager.stop()` to stop ALL active performance controls
  - Called automatically when game environment shuts down
  - Releases all performance locks

**Preset Support:**
Samsung SDK also provides preset performance profiles:
- `PRESET_TYPE_CPU` - CPU intensive scenario
- `PRESET_TYPE_GPU` - GPU intensive scenario
- `PRESET_TYPE_BUS` - I/O or memory access-intensive scenario

Currently not used in SamsungPerformanceDriver (uses CustomParams for fine control).

### Auto-Tuning Implementation

**Overview:**
The auto-tuning system uses PID (Proportional-Integral-Derivative) controllers to automatically adjust CPU frequencies and GPU power levels based on real-time performance metrics. This maintains target FPS while optimizing resource consumption.

**Architecture:**

*PerformanceAutoTuner:*
- Manages two independent PID controllers (CPU and GPU)
- Runs on background thread with 2-second tuning cycles
- Monitors: target FPS, current FPS, CPU usage, GPU usage
- Adjusts performance levels between 20-100%
- Maps performance percentages to actual hardware frequencies/levels

*PidController:*
- Implements classic PID control algorithm
- **Proportional term (Kp=0.5)**: Immediate response to FPS error
- **Integral term (Ki=0.2)**: Eliminates steady-state error over time
- **Derivative term (Kd=0.1)**: Dampens oscillations for stability
- **Anti-windup protection**: Integral term clamped to ±50.0
- **Output clamping**: Constrains adjustments to ±100.0 range

**Tuning Logic:**

*Reduce Performance (Conservative):*
```
if (fpsError < 2.0 && usage < 70% && performance > 25%) {
    performance -= 2.0%  // Gradual reduction
    reset PID controller
}
```

*Increase Performance (Aggressive):*
```
if (fpsError > 5.0 || usage > 85%) {
    adjustment = PID.calculate(targetFps, currentFps)
    performance += adjustment * 0.3  // Damped increase
}
```

*Maintain Performance (Stable):*
```
else {
    reset PID controller  // Clear integral/derivative state
}
```

**Integration Points:**

1. **XServerScreen** → Sets `PowerManager.targetFps` from frame rate limiter
2. **PerformanceHudView** → Updates `PowerManager.currentFps`, `currentCpuUsage`, `currentGpuUsage`
3. **PowerManager** → Creates `PerformanceAutoTuner` with callbacks:
   - `onCpuFrequencyChange(freq)` → Calls `setMinCpuValue()` and `setMaxCpuValue()`
   - `onGpuLevelChange(level)` → Calls `setMinGpuPowerLevel()` and `setMaxGpuPowerLevel()`
4. **PowerProfile** → `enableAutoTuning` flag controls auto-tuner lifecycle

**UI Behavior:**
- When auto-tuning is enabled, manual CPU/GPU controls are hidden
- Auto-tuning toggle is only shown when driver supports both CPU and GPU control
- Profile name changes to "Custom" when auto-tuning is toggled

**Performance Characteristics:**

*Startup Phase (0-10 seconds):*
- PID controllers initialize with zero state
- Performance starts at 50% baseline
- Rapid adjustments as integral term accumulates

*Steady State (10+ seconds):*
- Small oscillations around target FPS (±2 FPS)
- Integral term compensates for steady-state error
- Derivative term prevents overshoot

*Load Changes:*
- Scene complexity increase → FPS drops → PID increases performance
- Scene complexity decrease → FPS stable, usage drops → Gradual performance reduction
- Sudden FPS spike → Derivative term dampens response

**Example Tuning Session (Simplified/Illustrative):**
```
[0s]  Target: 60 FPS, Current: 45 FPS, CPU usage: 50%, GPU usage: 50%
      → Large FPS error (15.0 > 5.0 threshold)
      → PID calculates adjustment, applies with decay factor (0.3)
      → CPU perf: 50% → 52%, GPU perf: 50% → 52%

[2s]  Target: 60 FPS, Current: 54 FPS, CPU usage: 88%, GPU usage: 87%
      → FPS error = 6.0 (> 5.0) OR CPU usage > 85%
      → PID continues adjustment with integral accumulation
      → CPU perf: 52% → 54%, GPU perf: 52% → 54%

[4s]  Target: 60 FPS, Current: 59 FPS, CPU usage: 78%, GPU usage: 75%
      → FPS error = 1.0, usage between thresholds (70%-85%)
      → Maintain current performance, reset PID
      → CPU perf: 54% (unchanged), GPU perf: 54% (unchanged)

[6s]  Target: 60 FPS, Current: 60 FPS, CPU usage: 65%, GPU usage: 60%
      → FPS stable (error < 2.0), usage below 70% threshold
      → Gradual reduction (-2% step)
      → CPU perf: 54% → 52%, GPU perf: 54% → 52%
```
*Note: Actual PID calculations use Kp=0.5, Ki=0.2, Kd=0.1 with ADJUSTMENT_DECAY_FACTOR=0.3.
Enable verbose logging to see exact P/I/D terms and outputs.*

**Logging:**
- Enable verbose logging via `PerformanceAutoTuner(enableLogging = true)`
- Logs PID calculations: error, P/I/D terms, output
- Logs tuning decisions: FPS, usage, performance adjustments
- Logs frequency/level changes applied to hardware

## File Structure

```
powercontrol/
├── autotuning/
│   ├── PerformanceAutoTuner.kt        # Automatic performance tuner
│   └── PidController.kt               # PID controller implementation
├── drivers/
│   ├── PerformanceDriver.kt           # Abstract base class
│   ├── SamsungPerformanceDriver.kt    # Samsung SDK implementation
│   └── NoOpPerformanceDriver.kt       # No-op fallback implementation
├── profiles/
│   ├── CpuGovernor.kt                 # CPU governor enum
│   └── PerformancePreset.kt           # Performance preset enum
├── PowerManager.kt                    # High-level facade
├── PowerProfile.kt                    # Profile data class and factory
└── README.md                          # This file
```

## References

### Acknowledgments

This implementation was inspired by and references the following projects:

- [GameMode](https://github.com/FeralInteractive/gamemode) - Linux daemon for optimizing system performance on demand (by Feral Interactive)

### Additional Resources

- [Samsung Performance SDK - Overview](https://developer.samsung.com/galaxy-performance/overview.html)
- [Samsung Performance SDK - Programming Guide](https://developer.samsung.com/galaxy-performance/programming-guide.html)
- [Samsung Performance SDK - API Reference](https://developer.samsung.com/galaxy-performance/api-reference)
- [Linux CPU Frequency Scaling](https://www.kernel.org/doc/html/latest/admin-guide/pm/cpufreq.html)
