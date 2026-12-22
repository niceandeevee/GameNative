package com.winlator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WineInfoPatternTest {
    private fun groups(id: String): List<String?>? {
        val m = WineInfo.pattern.matcher(id)
        return if (m.find()) (1..5).map { m.group(it) } else null
    }

    @Test
    fun upstreamIdsStillMatch() {
        assertEquals(listOf("proton", "11.0", "3", "arm64ec", "2"), groups("proton-11.0-3-arm64ec-2"))
        assertEquals(listOf("proton", "11.0", "3", "arm64ec", null), groups("proton-11.0-3-arm64ec"))
        assertEquals(listOf("wine", "9.2", null, "x86_64", null), groups("wine-9.2-x86_64"))
    }

    @Test
    fun taggedVariantMatchesWithItsArch() {
        assertEquals(listOf("proton", "11.0", "3", "arm64ec", "6"), groups("proton-11.0-3-arm64ec-tuned-6"))
        assertEquals(listOf("proton", "11.0", "3", "arm64ec", null), groups("proton-11.0-3-arm64ec-tuned"))
    }

    @Test
    fun otherShapesAreRejected() {
        assertFalse(WineInfo.pattern.matcher("proton-11.0-3-arm64ec-Tuned-6").find())
        assertFalse(WineInfo.pattern.matcher("proton-11.0-3-tuned-6").find())
        assertTrue(WineInfo.pattern.matcher("proton-10.0-arm64ec-2").find())
    }
}
