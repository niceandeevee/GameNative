package app.gamenative.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AppExitRecorderTest {
    @Test
    fun memoryLimiterIsRecognisedByCodeOrDescription() {
        assertTrue(AppExitRecorder.isMemoryLimiterKill(17, null))
        assertTrue(AppExitRecorder.isMemoryLimiterKill(13, "MemoryLimiter:AnonSwap"))
        assertFalse(AppExitRecorder.isMemoryLimiterKill(13, "excessive cpu"))
        assertFalse(AppExitRecorder.isMemoryLimiterKill(3, null))
    }
}
