package app.gamenative.ui.screen.xserver

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HungExitDetectorTest {
    private val detector = HungExitDetector("blackops")
    private val game = mapOf(344 to "blackops")

    private fun check(now: Long, remaining: Map<Int, String> = game, visible: Boolean = false, paused: Boolean = false) =
        detector.update(now, remaining, visible, paused)

    @Test
    fun endsTheSessionEightSecondsAfterTheWindowClosed() {
        assertFalse(check(1_000))
        assertFalse(check(8_999))
        assertTrue(check(9_000))
    }

    @Test
    fun aWindowThatComesBackRestartsTheWait() {
        assertFalse(check(0))
        assertFalse(check(7_000, visible = true))
        assertFalse(check(8_000))
        assertFalse(check(15_999))
        assertTrue(check(16_000))
    }

    @Test
    fun timeWhilePausedDoesNotCount() {
        assertFalse(check(0))
        assertFalse(check(20_000, paused = true))
        assertFalse(check(21_000))
        assertTrue(check(29_000))
    }

    @Test
    fun aGameThatRestartsItselfIsLeftAlone() {
        assertFalse(check(0))
        assertFalse(check(1_000, mapOf(344 to "blackops", 400 to "blackops")))
        assertFalse(check(2_000, mapOf(400 to "blackops")))
        assertFalse(check(60_000, mapOf(400 to "blackops")))
    }

    @Test
    fun aGameStartedByTheClosedLauncherIsLeftAlone() {
        val launcher = HungExitDetector("launcher")
        assertFalse(launcher.update(0, mapOf(10 to "launcher", 11 to "game"), false, false))
        assertFalse(launcher.update(60_000, mapOf(11 to "game"), false, false))
    }

    @Test
    fun anUnnamedWindowNeverEndsTheSession() {
        val unnamed = HungExitDetector("")
        assertFalse(unnamed.update(0, mapOf(1 to ""), false, false))
        assertFalse(unnamed.update(60_000, mapOf(1 to ""), false, false))
    }
}
