package app.gamenative.display

import app.gamenative.PluviaApp
import com.winlator.container.Container
import com.winlator.core.AppUtils
import java.io.File

/** The gamescope effects a session should have in effect: one value per effect domain. */
data class GamescopeState(
    val filter: GamescopeScalingFilter? = null,
    val sharpness: Int? = null,
    val look: GamescopeLook? = null,
    val scaler: GamescopeScalingMode? = null,
)

/** Where a container's last-used gamescope effects live, plus the bundled LUT location. */
object GamescopeSettings {
    const val EXTRA_FILTER = "gamescopeScalingFilter"
    const val EXTRA_SHARPNESS = "gamescopeScalingSharpness"
    const val EXTRA_LOOK = "gamescopeLook"

    /** ReShade effect file name last chosen for the container; empty = off. */
    const val EXTRA_RESHADE = "gamescopeReshade"
    const val EXTRA_SCALER = "gamescopeScalingMode"

    /** Output resolution the container presents at, as "WxH", [OUTPUT_RESOLUTION_DEVICE] or [OUTPUT_RESOLUTION_OFF]. */
    const val EXTRA_OUTPUT_RESOLUTION = "gamescopeOutputResolution"

    const val EXTRA_GUEST_GL = "gamescopeGuestGl"

    /**
     * "1": gamescope keeps the pointer in relative mode for the whole session (`--force-grab-cursor`)
     * instead of switching between absolute and relative as the game hides and shows its cursor.
     */
    const val EXTRA_FORCE_GRAB_CURSOR = "gamescopeForceGrabCursor"

    /** The `--force-grab-cursor` argument when the container asks for it, else "". */
    @JvmStatic
    fun forceGrabCursorArg(container: Container?): String =
        if (container?.getExtra(EXTRA_FORCE_GRAB_CURSOR, "") == "1") " --force-grab-cursor" else ""

    /**
     * "1": gamescope draws the cursor into the composited frame instead of on the display daemon's cursor
     * layer. The cursor layer places the pointer by the nested-to-output scale, so when a game runs in a
     * smaller window that gamescope stretches (Disgaea 5 at 1280x720 in a 1920x1080 session), the visible
     * pointer stops short of the screen edges while the game already sees it at its window edge.
     */
    const val EXTRA_COMPOSITE_CURSOR = "gamescopeCompositeCursor"

    /** File name of the script [syncCompositeCursorScript] writes. */
    const val COMPOSITE_CURSOR_SCRIPT = "50-gamenative-composite-cursor.lua"

    /**
     * Turns `drm_cursor_plane` off at load and again on any frame where something switched it back on, so
     * the cursor is painted by gamescope's compositor at the game window's scale. The convar is a bool here;
     * the number branch covers a build that registers it as an integer.
     */
    val COMPOSITE_CURSOR_LUA = """
        |-- Written by GameNative when "Software Cursor (Gamescope)" is on for this container.
        |local function off(v) if type(v) == "number" then return 0 end return false end
        |local function on(v) return v == true or (type(v) == "number" and v ~= 0) end
        |-- util.lua's info() is not loaded on device (its scripts dir is not searched), so log directly.
        |local function log(text) gamescope.log(gamescope.log_priority.info, text) end
        |local cv = gamescope.convars.drm_cursor_plane
        |cv.value = off(cv.value)
        |log("GameNative: drm_cursor_plane off, the cursor is composited at the window scale")
        |gamescope.hook("OnPostPaint", function()
        |    if on(cv.value) then
        |        cv.value = off(cv.value)
        |        log("GameNative: drm_cursor_plane was switched on again, turned it off")
        |    end
        |end)
        |""".trimMargin()

    /** The app creates this file, next to the scripts folder, to have [cursorGuardLua] switch the cursor. */
    private const val CURSOR_SWITCH_FILE = ".config/gamescope/gamenative-software-cursor"

    /**
     * For containers that keep the cursor layer: turns it off once [switchFile] exists, for the rest of the
     * session. Every cursor image shown on that layer leaves files open in the app, and an animated cursor uses up
     * all that Android allows within minutes: no new picture gets through then, while the sound goes on (Axis &
     * Allies, 2026-12-27). A cursor painted into the frame has no such images.
     */
    internal fun cursorGuardLua(switchFile: File) = """
        |-- Written by GameNative at every start.
        |local function off(v) if type(v) == "number" then return 0 end return false end
        |local function on(v) return v == true or (type(v) == "number" and v ~= 0) end
        |local cv = gamescope.convars.drm_cursor_plane
        |local frames, switched = 0, false
        |gamescope.hook("OnPostPaint", function()
        |    if not switched then
        |        frames = frames + 1
        |        if frames < 60 then return end
        |        frames = 0
        |        local file = io.open("${switchFile.path}", "r")
        |        if not file then return end
        |        file:close()
        |        switched = true
        |        gamescope.log(gamescope.log_priority.info, "GameNative: too many open files, the cursor is composited from now on")
        |    end
        |    if on(cv.value) then cv.value = off(cv.value) end
        |end)
        |""".trimMargin()

    /**
     * Writes the cursor script under [home]`/.config/gamescope/scripts`, where gamescope loads user scripts from:
     * [COMPOSITE_CURSOR_LUA] for a container that asks for it, [cursorGuardLua] for any other. [home] is the
     * container's home (the `home/xuser` link). Returns true when the cursor is composited from the start.
     */
    @JvmStatic
    fun syncCompositeCursorScript(container: Container?, home: File): Boolean {
        val script = File(home, ".config/gamescope/scripts/$COMPOSITE_CURSOR_SCRIPT")
        val switchFile = File(home, CURSOR_SWITCH_FILE)
        switchFile.delete()
        val composite = container?.getExtra(EXTRA_COMPOSITE_CURSOR, "") == "1"
        val lua = if (composite) COMPOSITE_CURSOR_LUA else cursorGuardLua(switchFile)
        script.parentFile?.mkdirs()
        if (!script.isFile || script.readText() != lua) script.writeText(lua)
        return composite
    }

    /** Asks the running session to paint the cursor itself. True when that is new, false when it was asked before. */
    fun switchToCompositeCursor(home: File): Boolean {
        val switchFile = File(home, CURSOR_SWITCH_FILE)
        // Without the folder there is no gamescope session
        return switchFile.parentFile?.isDirectory == true && runCatching { switchFile.createNewFile() }.getOrDefault(false)
    }

    const val GUEST_GL_ZINK = "zink"

    const val GUEST_GL_KOPPER = "kopper"

    const val GUEST_GL_DEFAULT = GUEST_GL_ZINK

    /** `-W`/`-H` follow the container's screen size: the game presents 1:1, nothing is resampled. */
    const val OUTPUT_RESOLUTION_OFF = "off"

    /** `-W`/`-H` follow the panel's real pixel size (the pre-setting behaviour). */
    const val OUTPUT_RESOLUTION_DEVICE = "device"

    /** The default: no upscale — `-W/-H` follow the container's screen size, so the session presents 1:1. */
    const val OUTPUT_RESOLUTION_DEFAULT = OUTPUT_RESOLUTION_OFF

    // Sharpness is stored in the UI's own units: 0..SHARPNESS_STEPS, higher = sharper — the scale the
    // QuickMenu row shows.
    const val SHARPNESS_STEPS = 5
    const val SHARPNESS_DEFAULT = SHARPNESS_STEPS

    /** gamescope's raw `scaling_sharpness` (0 = maximum sharpening) for a stored UI value. */
    fun sharpnessRawValue(ui: Int): Int =
        (SHARPNESS_STEPS - ui.coerceIn(0, SHARPNESS_STEPS)) * 4

    /** The `--scaler <mode>` argument for a session's launch command, or "" for the default. */
    @JvmStatic
    fun scalerArg(container: Container?): String {
        val mode = GamescopeScalingMode.fromId(container?.getExtra(EXTRA_SCALER, ""))
            ?: GamescopeScalingMode.DEFAULT
        return if (mode == GamescopeScalingMode.DEFAULT) "" else " --scaler ${mode.id}"
    }

    /**
     * The output resolution a session presents at ("WxH"). [OUTPUT_RESOLUTION_OFF] resolves to the
     * container's screen size and [OUTPUT_RESOLUTION_DEVICE] to the panel's real pixel size; "" only
     * when the resolved size can't be read, which leaves the pair off the launch command.
     */
    @JvmStatic
    fun outputResolution(container: Container?): String {
        val stored = container?.getExtra(EXTRA_OUTPUT_RESOLUTION, "").orEmpty()
        val resolution = stored.ifEmpty { OUTPUT_RESOLUTION_DEFAULT }
        return when {
            resolution.equals(OUTPUT_RESOLUTION_OFF, ignoreCase = true) ->
                container?.screenSize.orEmpty()
            resolution.equals(OUTPUT_RESOLUTION_DEVICE, ignoreCase = true) ->
                PluviaApp.getNativeDisplaySize().orEmpty()
            else -> resolution
        }
    }

    /** The `-W <w> -H <h>` pair for [outputResolution], or "" when the resolved size is unreadable. */
    @JvmStatic
    fun outputGeometryArg(container: Container?): String {
        val size = AppUtils.parseScreenSize(outputResolution(container)) ?: return ""
        return " -W ${size[0]} -H ${size[1]}"
    }

    /** The session's scan-out size — [outputResolution] read back as `[w, h]`, or null if unreadable. */
    @JvmStatic
    fun scanoutSize(container: Container?): IntArray? =
        AppUtils.parseScreenSize(outputResolution(container))

    /**
     * The session's X socket — gamescope's own Xwayland, whose root window the live scaling-mode
     * property is set on.
     */
    @JvmStatic
    fun x11DisplayPath(imageFsRootDir: File): File =
        File(imageFsRootDir, "usr/tmp/.X11-unix/X0")

    /** Directory the bundled gamescope payload is extracted under (`filesDir/gamescope`). */
    @JvmStatic
    fun gamescopeDir(filesDir: File): File = File(filesDir, "gamescope")

    /** Absolute path of the bundled Gamma-2.2 LUT for [look] under [gamescopeDir]. */
    fun lutPath(gamescopeDir: File, look: GamescopeLook): String =
        File(gamescopeDir, "share/gamescope/looks/${look.lutFileName}").absolutePath

    /** The effects last used for [container], for seeding a session at start. */
    @JvmStatic
    fun fromContainer(container: Container?): GamescopeState {
        if (container == null) return GamescopeState()
        val filter = GamescopeScalingFilter.fromId(container.getExtra(EXTRA_FILTER, ""))
        // Sharpness is always seeded: the default is maximum sharpening, so a container that never opened
        // the tab still runs the value the tab shows as its default instead of gamescope's own built-in 2.
        val sharpness = container.getExtra(EXTRA_SHARPNESS, "").orEmpty()
            .toIntOrNull()?.coerceIn(0, SHARPNESS_STEPS) ?: SHARPNESS_DEFAULT
        val look = container.getExtra(EXTRA_LOOK, "").orEmpty()
            .takeIf { it.isNotEmpty() }?.let(GamescopeLook::fromId)
        val scaler = GamescopeScalingMode.fromId(container.getExtra(EXTRA_SCALER, ""))
        return GamescopeState(filter = filter, sharpness = sharpness, look = look, scaler = scaler)
    }
}
