package app.gamenative.utils

import com.winlator.core.WineRegistryEditor
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import timber.log.Timber

/**
 * Puts Wine's own fonts in a prefix's C:\windows\Fonts and registers them there.
 *
 * Wine loads these fonts from its data directory and registers that path, but wine.inf then registers the
 * bare file name ("tahoma.ttf", so a file in C:\windows\Fonts) and Wine never looks at the entry again.
 * GDI still has the font, DirectWrite does not. Tahoma is both the default UI font and DirectWrite's only
 * fallback for Latin text, so without it a program can't draw text; Chromium (Battle.net's launcher) asks
 * for the default font inside its request for the default font until its stack runs out.
 *
 * The files alone are not enough: when a font recorded under "External Fonts" turns up in C:\windows\Fonts,
 * Wine deletes the registered name, so those records go first.
 */
object WineFonts {
    private const val TAG = "WineFonts"
    private const val FONTS_KEY = "Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts"
    private const val EXTERNAL_FONTS_KEY = "Software\\Wine\\Fonts\\External Fonts"
    private const val TMP_SUFFIX = ".gnnew"

    /** [source] in Wine's font directory; [file] is the name wine.inf registers for it. */
    private class Font(val name: String, val source: String, val file: String = source) {
        val valueName get() = "$name (TrueType)"
    }

    private val TAHOMA = Font("Tahoma", "tahoma.ttf")

    private val FONTS = listOf(
        Font("Marlett", "marlett.ttf"),
        Font("Symbol", "symbol.ttf"),
        TAHOMA,
        Font("Tahoma Bold", "tahomabd.ttf"),
        Font("Webdings", "webdings.ttf"),
        Font("Wingdings", "wingding.ttf", "wingdings.ttf"),
    )

    /**
     * Call before Wine starts. A file that is already in C:\windows\Fonts is kept, whatever put it there.
     *
     * @param wineFontsDir the Wine build's share/wine/fonts
     * @param systemReg the prefix's system.reg, closed by the caller
     * @return whether anything was changed
     */
    fun ensureInstalled(wineFontsDir: File, prefixDir: File, systemReg: WineRegistryEditor): Boolean {
        val fontsDir = File(prefixDir, "drive_c/windows/Fonts")
        var changed = false
        if (!File(wineFontsDir, TAHOMA.source).isFile) return false
        val installed = FONTS.filter { font ->
            val destination = File(fontsDir, font.file)
            if (destination.isFile) return@filter true
            val source = File(wineFontsDir, font.source)
            if (!source.isFile) return@filter false
            try {
                copy(source, destination)
                changed = true
                true
            } catch (e: Exception) {
                Timber.tag(TAG).w(e, "Could not copy ${font.source}")
                false
            }
        }
        if (installed.isEmpty()) return false

        // The registry entries are always written together, so on a normal launch only Tahoma's are read.
        val userReg = File(prefixDir, "user.reg")
        if (userReg.isFile) {
            WineRegistryEditor(userReg).use { editor ->
                if (changed || editor.getStringValue(EXTERNAL_FONTS_KEY, TAHOMA.valueName) != null) {
                    for (font in installed) editor.removeValue(EXTERNAL_FONTS_KEY, font.valueName)
                    changed = true
                }
            }
        }
        if (changed || !TAHOMA.file.equals(systemReg.getStringValue(FONTS_KEY, TAHOMA.valueName), ignoreCase = true)) {
            for (font in installed) systemReg.setStringValue(FONTS_KEY, font.valueName, font.file)
            changed = true
        }
        if (changed) Timber.tag(TAG).i("Registered ${installed.size} Wine fonts in $fontsDir")
        return changed
    }

    private fun copy(source: File, destination: File) {
        Files.createDirectories(destination.parentFile!!.toPath())
        val tmp = File(destination.path + TMP_SUFFIX)
        try {
            Files.copy(source.toPath(), tmp.toPath(), StandardCopyOption.REPLACE_EXISTING)
            Files.move(tmp.toPath(), destination.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } finally {
            tmp.delete()
        }
    }
}
