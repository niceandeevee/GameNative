package app.gamenative.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.security.MessageDigest

@RunWith(RobolectricTestRunner::class)
class SteamCegTest {
    @get:Rule
    val folder = TemporaryFolder()

    private val game: File get() = folder.root
    private val sp = executable("BlackOps.exe", "shipped sp")
    private val mp = executable("BlackOpsMP.exe", "shipped mp")

    private fun executable(path: String, shipped: String) = SteamCeg.Executable(
        1,
        path,
        shipped.length.toLong(),
        MessageDigest.getInstance("SHA-1").digest(shipped.toByteArray()).joinToString("") { "%02x".format(it) },
    )

    private fun write(path: String, text: String) = File(game, path).writeText(text)

    private fun text(path: String) = File(game, path).readText()

    @Test
    fun `a record holds for the same Proton and FEX only`() {
        write("BlackOps.exe", "rewritten sp")
        assertFalse(SteamCeg.isCurrent(game, 42700, "proton-6|fex-1"))
        SteamCeg.saveRecord(game, 42700, "proton-6|fex-1", listOf(sp))
        assertTrue(SteamCeg.isCurrent(game, 42700, "proton-6|fex-1"))
        assertFalse(SteamCeg.isCurrent(game, 42700, "proton-7|fex-1"))
        assertFalse(SteamCeg.isCurrent(game, 42700, "proton-6|fex-2"))
    }

    @Test
    fun `two games in one folder have their own records`() {
        write("BlackOps.exe", "rewritten sp")
        write("BlackOpsMP.exe", "shipped mp")
        SteamCeg.saveRecord(game, 42700, "p|f", listOf(sp))
        assertFalse(SteamCeg.isCurrent(game, 42710, "p|f"))
        SteamCeg.saveRecord(game, 42710, "p|f", listOf(mp))
        SteamCeg.forget(game.path, 42710)
        assertTrue(SteamCeg.isCurrent(game, 42700, "p|f"))
        assertFalse(SteamCeg.isCurrent(game, 42710, "p|f"))
    }

    @Test
    fun `an executable replaced behind the record is noticed`() {
        write("BlackOps.exe", "rewritten sp")
        SteamCeg.saveRecord(game, 42700, "p|f", listOf(sp))
        write("BlackOps.exe", "shipped sp")
        assertFalse(SteamCeg.isCurrent(game, 42700, "p|f"))
    }

    @Test
    fun `a shipped executable needs no download and is kept for the next change`() {
        write("BlackOps.exe", "shipped sp")
        assertTrue(SteamCeg.restoreShipped(game, listOf(sp)) { error("nothing to download") })
        write("BlackOps.exe", "rewritten sp")
        assertTrue(SteamCeg.restoreShipped(game, listOf(sp)) { error("nothing to download") })
        assertEquals("shipped sp", text("BlackOps.exe"))
        assertTrue(SteamCeg.restorePrevious(game, listOf(sp)))
        assertEquals("rewritten sp", text("BlackOps.exe"))
    }

    @Test
    fun `only the executables without a copy are downloaded`() {
        write("BlackOps.exe", "rewritten sp")
        write("BlackOpsMP.exe", "shipped mp")
        val asked = mutableListOf<SteamCeg.Executable>()
        assertTrue(
            SteamCeg.restoreShipped(game, listOf(sp, mp)) { missing ->
                asked += missing
                write("BlackOps.exe", "shipped sp")
                true
            },
        )
        assertEquals(listOf(sp), asked)
        assertEquals("shipped sp", text("BlackOps.exe"))
    }

    @Test
    fun `a failed download leaves the executables as they were`() {
        write("BlackOps.exe", "rewritten sp")
        assertFalse(
            SteamCeg.restoreShipped(game, listOf(sp)) {
                write("BlackOps.exe", "ship")
                false
            },
        )
        assertEquals("rewritten sp", text("BlackOps.exe"))
        assertFalse("a download that wrote the wrong bytes", SteamCeg.restoreShipped(game, listOf(sp)) { true })
        assertEquals("rewritten sp", text("BlackOps.exe"))
    }

    @Test
    fun `there is nothing to go back to after a shipped executable`() {
        write("BlackOps.exe", "shipped sp")
        assertTrue(SteamCeg.restoreShipped(game, listOf(sp)) { false })
        assertFalse(SteamCeg.restorePrevious(game, listOf(sp)))
    }
}
