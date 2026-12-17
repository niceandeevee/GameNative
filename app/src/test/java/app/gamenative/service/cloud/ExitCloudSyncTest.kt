package app.gamenative.service.cloud

import app.gamenative.data.GameSource
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExitCloudSyncTest {

    private fun ready(
        source: GameSource,
        hasInternet: Boolean = true,
        steamLoggedIn: Boolean = false,
    ) = ExitCloudSync.isReady(source, hasInternet, steamLoggedIn)

    @Test
    fun noStoreIsReadyWithoutInternet() {
        GameSource.entries.forEach { source ->
            assertFalse(ready(source, hasInternet = false, steamLoggedIn = true))
        }
    }

    @Test
    fun steamWaitsForItsLogin() {
        assertFalse(ready(GameSource.STEAM))
        assertTrue(ready(GameSource.STEAM, steamLoggedIn = true))
    }

    @Test
    fun otherSourcesNeedOnlyInternet() {
        assertTrue(ready(GameSource.CUSTOM_GAME))
    }
}
