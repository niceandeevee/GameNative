package app.gamenative.gamefixes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.container.Container
import io.mockk.mockk
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SwrcProjectorFixTest {
    @get:Rule val temporary = TemporaryFolder()

    @Test
    fun retargetsTheNullCheckInAProjectorUpdate() = retargets("GameData/System/Engine.dll")

    @Test
    fun findsTheDllWhateverTheCaseOfItsFolders() = retargets("gamedata/system/engine.dll")

    private fun retargets(onDisk: String) {
        val context: Context = ApplicationProvider.getApplicationContext()
        val container: Container = mockk(relaxed = true)
        val gameDir = temporary.newFolder()
        val engine = File(gameDir, onDisk).apply { parentFile!!.mkdirs() }
        val bytes = ByteArray(4_829_184)
        // AProjector::Update in the Steam build: test ecx,ecx / lea edi,[esi+0x38c] / je +8
        val site = byteArrayOf(0x85.toByte(), 0xC9.toByte(), 0x8D.toByte(), 0xBE.toByte(), 0x8C.toByte(), 0x03, 0x00, 0x00, 0x74, 0x08)
        site.copyInto(bytes, 0x1a14a3)
        engine.writeBytes(bytes)

        assertTrue(STEAM_Fix_6000.apply(context, "6000", gameDir.absolutePath, "A:\\", container))

        val patched = engine.readBytes()
        assertEquals(0x1A.toByte(), patched[0x1a14ac]) // je now lands past the AddItem call (0x104a14c7)
        assertEquals(0x74.toByte(), patched[0x1a14ab])
        assertEquals(1, bytes.indices.count { bytes[it] != patched[it] })
    }
}
