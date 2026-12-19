package com.winlator.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TarCompressorUtilsPathTest {
    @Test
    fun normalizesEntryNames() {
        assertEquals("usr/lib/x", TarCompressorUtils.normalizeEntryPath("./usr/lib/x"))
        assertEquals("usr/lib", TarCompressorUtils.normalizeEntryPath("usr/lib/"))
        assertEquals("a/c", TarCompressorUtils.normalizeEntryPath("a/b/../c"))
        assertEquals("", TarCompressorUtils.normalizeEntryPath("./"))
        assertNull(TarCompressorUtils.normalizeEntryPath("../x"))
        assertNull(TarCompressorUtils.normalizeEntryPath("a/../../x"))
    }

    @Test
    fun rejectsClimbingOutAndWritingThroughArchiveLinks() {
        val links = HashSet<String>()
        assertTrue(TarCompressorUtils.isSafeEntryPath("usr/lib/x", links))
        assertFalse(TarCompressorUtils.isSafeEntryPath("../etc/passwd", links))
        links.add(".wine/dosdevices/z:")
        assertTrue(TarCompressorUtils.isSafeEntryPath(".wine/dosdevices/c:", links))
        assertTrue(TarCompressorUtils.isSafeEntryPath(".wine/dosdevices/z:", links))
        assertFalse(TarCompressorUtils.isSafeEntryPath(".wine/dosdevices/z:/etc/x", links))
        assertFalse(TarCompressorUtils.isSafeEntryPath("./.wine/dosdevices/z:/etc/x", links))
        // "link/.." resolves through the link's target, so it is refused too.
        assertFalse(TarCompressorUtils.isSafeEntryPath(".wine/dosdevices/z:/../x", links))
        assertTrue(TarCompressorUtils.isSafeEntryPath(".wine/drive_c/a/../b", links))
        assertFalse(TarCompressorUtils.isSafeEntryPath(".wine/../../x", links))
    }
}
