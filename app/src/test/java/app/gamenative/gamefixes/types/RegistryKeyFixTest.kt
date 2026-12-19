package app.gamenative.gamefixes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.container.Container
import com.winlator.core.WineRegistryEditor
import io.mockk.every
import io.mockk.mockk
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class RegistryKeyFixTest {
    private lateinit var context: Context
    private lateinit var container: Container
    private lateinit var containerDir: File
    private lateinit var systemRegFile: File

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        // The fix edits the container's own prefix (rootDir/.wine), not the active-container symlink.
        containerDir = Files.createTempDirectory("container").toFile()
        container = mockk(relaxed = true)
        every { container.rootDir } returns containerDir
        val winePrefixDir = File(containerDir, ".wine")
        winePrefixDir.mkdirs()
        systemRegFile = File(winePrefixDir, "system.reg")
    }

    @After
    fun tearDown() {
        containerDir.deleteRecursively()
    }

    @Test
    fun apply_returnsFalse_whenSystemRegDoesNotExist() {
        if (systemRegFile.exists()) {
            systemRegFile.delete()
        }

        val fix = RegistryKeyFix(
            registryKey = "Software\\Wow6432Node\\Bethesda Softworks\\Oblivion",
            defaultValues = mapOf("Installed Path" to INSTALL_PATH_PLACEHOLDER),
        )

        val result = fix.apply(context, "22330", "/tmp/game", "A:\\", container)

        assertFalse(result)
    }

    @Test
    fun apply_writesMissingValues_andResolvesInstallPathPlaceholder() {
        if (!systemRegFile.exists()) {
            systemRegFile.writeText("REGEDIT4\n")
        }

        val key = "Software\\Wow6432Node\\Bethesda Softworks\\Oblivion"
        val fix = RegistryKeyFix(
            registryKey = key,
            defaultValues = mapOf(
                "Installed Path" to INSTALL_PATH_PLACEHOLDER,
                "Language" to "EN",
            ),
        )

        val result = fix.apply(context, "22330", "/tmp/game", "A:\\Games\\Oblivion", container)

        assertTrue(result)
        WineRegistryEditor(systemRegFile).use { editor ->
            assertEquals("A:\\Games\\Oblivion", editor.getStringValue(key, "Installed Path", null))
            assertEquals("EN", editor.getStringValue(key, "Language", null))
        }
    }

    @Test
    fun apply_keepsExistingRegistryValue_andDoesNotOverwrite() {
        if (!systemRegFile.exists()) {
            systemRegFile.writeText("REGEDIT4\n")
        }

        val key = "Software\\Wow6432Node\\Bethesda Softworks\\Fallout3"
        WineRegistryEditor(systemRegFile).use { editor ->
            editor.setCreateKeyIfNotExist(true)
            editor.setStringValue(key, "Installed Path", "A:\\Existing\\Path")
        }

        val fix = RegistryKeyFix(
            registryKey = key,
            defaultValues = mapOf("Installed Path" to INSTALL_PATH_PLACEHOLDER),
        )

        val result = fix.apply(context, "22300", "/tmp/game", "A:\\New\\Path", container)

        assertTrue(result)
        WineRegistryEditor(systemRegFile).use { editor ->
            assertEquals("A:\\Existing\\Path", editor.getStringValue(key, "Installed Path", null))
        }
    }
}
