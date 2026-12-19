package app.gamenative.powercontrol.metrics

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class JsonlSessionLogTest {
    @get:Rule
    val tmp = TemporaryFolder()

    @Test
    fun linesReachDiskOnFlushAndClose() {
        val dir = tmp.newFolder("logs")
        val log = JsonlSessionLog("test", "metrics-")
        log.open(dir, 1L)
        val file = java.io.File(dir, "metrics-1.jsonl")

        log.append("{\"a\":1}")
        log.flush()
        assertEquals(listOf("{\"a\":1}"), file.readLines())

        log.append("{\"a\":2}")
        log.close()
        assertEquals(listOf("{\"a\":1}", "{\"a\":2}"), file.readLines())
    }
}
