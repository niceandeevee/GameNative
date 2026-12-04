package app.gamenative.store

import app.gamenative.data.GameSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StorePageResolverTest {
    @Test
    fun `steam target contains native candidates and canonical fallback`() {
        val target = StorePageResolver.steam(400) as StorePageTarget.NativeWithWebFallback

        assertEquals(GameSource.STEAM, target.source)
        assertEquals("https://store.steampowered.com/app/400/", target.canonicalWebUrl)
        assertEquals("steam://store/400", target.nativeCandidates.first().uri)
        assertTrue(target.nativeCandidates.all { it.packageName == "com.valvesoftware.android.steam.community" })
    }

    @Test
    fun `steam rejects invalid app id`() {
        assertNull(StorePageResolver.steam(0))
        assertNull(StorePageResolver.steam(-1))
    }
}
