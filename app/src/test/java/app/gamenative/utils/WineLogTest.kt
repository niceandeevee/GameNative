package app.gamenative.utils

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class WineLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun `a long log keeps its start and its end`() {
        val file = tmp.newFile("wine_debug.log")
        WineLog(file, headBytes = 1000, tailBytes = 3000, maxBytes = 8000).use { log ->
            for (i in 0 until 10_000) log.write("line %05d".format(i))
        }
        val lines = file.readLines()
        assertTrue(file.length() <= 8000)
        assertEquals("line 00000", lines.first())
        assertEquals("line 09999", lines.last())
        val end = lines.takeLastWhile { it.startsWith("line ") }.drop(1).map { it.drop(5).toInt() }
        assertTrue(end.size > 200)
        assertEquals((end.first()..9999).toList(), end) // nothing missing at the end
        assertTrue(lines.any { it.contains("bytes left out here") })
    }

    @Test
    fun `a short log is whole, without the line that says nothing`() {
        val file = tmp.newFile("wine_debug.log")
        val noise = "0678:trace:seh:RtlGetExtendedContextLength2 context_flags 0x10040, length 00000001001FF0DC"
        WineLog(file).use { log ->
            log.write("0410:fixme:wow:wow64_NtPowerInformation unsupported level 12")
            log.write(noise)
            log.write("extensions hidden: [$noise")
        }
        assertEquals(2, file.readLines().size)
        assertFalse(file.readText().startsWith("0678"))
    }
}
