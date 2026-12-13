package app.gamenative.service.download

import org.junit.Assert.assertEquals
import org.junit.Test

class InstallDepotSkipTest {
    @Test
    fun installSkipsRecordedDepotsOnlyWhileTheInstallIsOnDisk() {
        val recorded = listOf(212911, 212912)
        assertEquals(setOf(212911, 212912), depotsToSkipForInstall(SteamDownloadMode.INSTALL, recorded, installCompleteOnDisk = true))
        // the shared folder was deleted by uninstalling the other game: download everything again
        assertEquals(emptySet<Int>(), depotsToSkipForInstall(SteamDownloadMode.INSTALL, recorded, installCompleteOnDisk = false))
        assertEquals(emptySet<Int>(), depotsToSkipForInstall(SteamDownloadMode.INSTALL, null, installCompleteOnDisk = true))
    }

    @Test
    fun updateAndVerifyNeverSkip() {
        val recorded = listOf(1, 2)
        assertEquals(emptySet<Int>(), depotsToSkipForInstall(SteamDownloadMode.UPDATE, recorded, installCompleteOnDisk = true))
        assertEquals(emptySet<Int>(), depotsToSkipForInstall(SteamDownloadMode.VERIFY, recorded, installCompleteOnDisk = true))
    }
}
