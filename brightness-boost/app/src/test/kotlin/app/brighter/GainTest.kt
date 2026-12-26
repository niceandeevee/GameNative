package app.brighter

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GainTest {
    @Test fun blendReachesRequestedBrightness() {
        val gain = Gain.forOverlay(wanted = 2f, opacity = 0.8f, headroom = 10f)
        assertEquals(2f, 0.8f * gain + 0.2f, 1e-4f)
    }

    @Test fun neverExceedsHeadroom() =
        assertEquals(1.5f, Gain.forOverlay(4f, 0.8f, 1.5f), 0f)

    @Test fun noHeadroomLeavesPictureAlone() {
        assertEquals(1f, Gain.forOverlay(4f, 0.8f, 1f), 0f)
        assertEquals(1f, Gain.forOverlay(4f, 0.8f, 0f), 0f)
    }

    @Test fun twoStackedLayersStayUnderTheTouchLimit() {
        val opacity = Gain.touchSafeOpacity(0.8f)
        val combined = 1 - (1 - opacity) * (1 - opacity)
        assertTrue("$combined", combined < 0.8f && combined > 0.75f)
    }

    @Test fun neverDarkens() = assertEquals(1f, Gain.forOverlay(0.5f, 0.8f, 5f), 0f)
}
