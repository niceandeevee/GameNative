package app.gamenative.gamefixes

import android.content.Context
import com.winlator.container.Container
import com.winlator.core.WineRegistryEditor
import java.io.File
import timber.log.Timber

/**
 * Turns off WPF's hardware rendering in the container (HKCU\Software\Microsoft\Avalon.Graphics
 * DisableHWAcceleration=1), the usual Wine fix for WPF programs that crash on start. Wine Mono's WPF
 * renders through d3d9 (wpfgfx_cor3 loading d3dx9_43); Plutonium's plutonium.exe for Black Ops II
 * crashed right after that ("page fault on execute access to 0xfede4380" in wow64 32-bit code, from
 * JIT-compiled WPF code) before showing its window. Software rendering is plenty for a launcher.
 */
class WpfSoftwareRenderingFix : GameFix {
    override fun apply(
        context: Context,
        gameId: String,
        installPath: String,
        installPathWindows: String,
        container: Container,
    ): Boolean = try {
        val userRegFile = File(container.rootDir, ".wine/user.reg")
        if (!userRegFile.isFile) {
            userRegFile.parentFile?.mkdirs()
            userRegFile.writeText("WINE REGISTRY Version 2\n\n")
        }
        WineRegistryEditor(userRegFile).use { editor ->
            editor.setCreateKeyIfNotExist(true)
            if (editor.getDwordValue(KEY, VALUE, null) != 1) {
                editor.setDwordValue(KEY, VALUE, 1)
                Timber.tag("GameFixes").i("Set $KEY $VALUE=1 for game $gameId")
            }
        }
        true
    } catch (e: Exception) {
        Timber.tag("GameFixes").e(e, "Failed to disable WPF hardware rendering for game $gameId")
        false
    }

    private companion object {
        const val KEY = "Software\\Microsoft\\Avalon.Graphics"
        const val VALUE = "DisableHWAcceleration"
    }
}
