package app.gamenative.utils

import com.winlator.core.WineRegistryEditor
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WineFontsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val fontsKey = "Software\\Microsoft\\Windows NT\\CurrentVersion\\Fonts"
    private val externalKey = "Software\\Wine\\Fonts\\External Fonts"
    private lateinit var wineFonts: File
    private lateinit var prefix: File
    private lateinit var systemReg: File
    private lateinit var userReg: File

    @Before
    fun setUp() {
        wineFonts = temporary.newFolder("wine", "share", "wine", "fonts")
        for (name in listOf("marlett", "symbol", "tahoma", "tahomabd", "webdings", "wingding")) {
            File(wineFonts, "$name.ttf").writeText(name)
        }
        prefix = temporary.newFolder(".wine")
        systemReg = File(prefix, "system.reg")
        userReg = File(prefix, "user.reg")
        systemReg.writeText(
            "WINE REGISTRY Version 2\n\n[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\Fonts] 1\n#time=1\n" +
                "\"Arial (TrueType)\"=\"arial.ttf\"\n\"Tahoma (TrueType)\"=\"tahoma.ttf\"\n\n[Software\\\\Zzz] 1\n\"a\"=\"b\"\n",
        )
        userReg.writeText(
            "WINE REGISTRY Version 2\n\n[Software\\\\Wine\\\\Fonts\\\\External Fonts] 1\n#time=1\n" +
                "\"Noto Sans (TrueType)\"=\"Y:\\\\noto.ttf\"\n\"Tahoma (TrueType)\"=\"X:\\\\tahoma.ttf\"\n" +
                "\"Tahoma Bold (TrueType)\"=\"X:\\\\tahomabd.ttf\"\n\n[Software\\\\Zzz] 1\n\"a\"=\"b\"\n",
        )
    }

    private fun run() = WineRegistryEditor(systemReg).use { WineFonts.ensureInstalled(wineFonts, prefix, it) }

    private fun value(file: File, key: String, name: String) =
        WineRegistryEditor(file).use { it.getStringValue(key, name) }

    private fun font(name: String) = File(prefix, "drive_c/windows/Fonts/$name")

    @Test
    fun copiesTheFontsAndRegistersThem() {
        assertTrue(run())

        assertEquals("tahoma", font("tahoma.ttf").readText())
        assertEquals("wingding", font("wingdings.ttf").readText())
        assertEquals(6, font("").listFiles()!!.size)
        assertEquals("tahoma.ttf", value(systemReg, fontsKey, "Tahoma (TrueType)"))
        assertEquals("tahomabd.ttf", value(systemReg, fontsKey, "Tahoma Bold (TrueType)"))
        assertEquals("arial.ttf", value(systemReg, fontsKey, "Arial (TrueType)"))
        assertNull(value(userReg, externalKey, "Tahoma (TrueType)"))
        assertNull(value(userReg, externalKey, "Tahoma Bold (TrueType)"))
        assertEquals("Y:\\noto.ttf", value(userReg, externalKey, "Noto Sans (TrueType)"))
        assertEquals("b", value(userReg, "Software\\Zzz", "a"))
        assertEquals("b", value(systemReg, "Software\\Zzz", "a"))
    }

    @Test
    fun aSecondLaunchWritesNothing() {
        run()
        systemReg.setLastModified(1000)
        userReg.setLastModified(1000)

        assertFalse(run())
        assertEquals(1000, systemReg.lastModified())
        assertEquals(1000, userReg.lastModified())
    }

    @Test
    fun repairsARegistryThatWasReplaced() {
        run()
        userReg.writeText("\n[Software\\\\Wine\\\\Fonts\\\\External Fonts] 1\n\"Tahoma (TrueType)\"=\"X:\\\\tahoma.ttf\"\n")
        systemReg.writeText("\n[Software\\\\Microsoft\\\\Windows NT\\\\CurrentVersion\\\\Fonts] 1\n\"Arial (TrueType)\"=\"arial.ttf\"\n")

        assertTrue(run())
        assertNull(value(userReg, externalKey, "Tahoma (TrueType)"))
        assertEquals("tahoma.ttf", value(systemReg, fontsKey, "Tahoma (TrueType)"))
    }

    @Test
    fun keepsAFontThatIsAlreadyThere() {
        font("").mkdirs()
        font("tahoma.ttf").writeText("microsoft")

        run()
        assertEquals("microsoft", font("tahoma.ttf").readText())
    }

    @Test
    fun leavesThePrefixAloneWithoutWineFonts() {
        wineFonts.deleteRecursively()
        val before = userReg.readText()

        assertFalse(run())
        assertFalse(font("").exists())
        assertEquals(before, userReg.readText())
    }
}
