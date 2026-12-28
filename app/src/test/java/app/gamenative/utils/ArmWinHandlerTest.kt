package app.gamenative.utils

import com.winlator.container.Container
import io.mockk.every
import io.mockk.mockk
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class ArmWinHandlerTest {
    @get:Rule
    val tmp = TemporaryFolder()

    private fun pe(name: String, machine: Int, marker: String = "This program cannot be run in DOS mode"): File {
        val bytes = ByteArray(512)
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        bytes[0] = 'M'.code.toByte()
        bytes[1] = 'Z'.code.toByte()
        buffer.putInt(0x3C, 0x80)
        marker.toByteArray().copyInto(bytes, 0x40)
        buffer.putInt(0x80, 0x4550)
        buffer.putShort(0x84, machine.toShort())
        return tmp.newFile(name).apply { writeBytes(bytes) }
    }

    @Test
    fun onlyPlainX86AndX64ProgramsQualify() {
        assertTrue(ArmWinHandler.isPlainX86(pe("x86.exe", 0x14c)))
        assertTrue(ArmWinHandler.isPlainX86(pe("x64.exe", 0x8664)))
        assertFalse(ArmWinHandler.isPlainX86(pe("arm.exe", 0xAA64)))
        assertFalse(ArmWinHandler.isPlainX86(pe("cmd.exe", 0x8664, "Wine builtin DLL")))
        assertFalse(ArmWinHandler.isPlainX86(File(tmp.root, "missing.exe")))
        assertFalse(ArmWinHandler.isPlainX86(null))
    }

    @Test
    fun targetIsTheFirstProgramWithItsFullPath() {
        assertEquals("A:\\Game Files\\AA.exe", ArmWinHandler.target("winhandler.exe \"A:\\Game Files\\AA.exe\" -x \"b.exe\""))
        assertEquals("Z:/opt/apps/TestD3D.exe", ArmWinHandler.target("winhandler.exe \"Z:/opt/apps/TestD3D.exe\""))
        assertNull(ArmWinHandler.target("winhandler.exe \"wfm.exe\""))
        assertNull(ArmWinHandler.target("winhandler.exe \"A:/game/start.bat\""))
        assertNull(ArmWinHandler.target("winhandler.exe cmd /c \"A:\\setup.exe\""))
    }

    @Test
    fun windowsPathsAreFoundOnTheirDrives() {
        val container = mockk<Container>()
        every { container.drives } returns "A:/games/aaD:/sdcard/Download"
        val root = File("/imagefs")
        assertEquals(File("/games/aa/Game Files/AA.exe"), ArmWinHandler.toFile(container, root, "A:\\Game Files\\AA.exe"))
        assertEquals(File("/sdcard/Download/x.exe"), ArmWinHandler.toFile(container, root, "d:/x.exe"))
        assertEquals(File("/imagefs/opt/apps/TestD3D.exe"), ArmWinHandler.toFile(container, root, "Z:/opt/apps/TestD3D.exe"))
        assertNull(ArmWinHandler.toFile(container, root, "E:\\x.exe"))
    }
}
