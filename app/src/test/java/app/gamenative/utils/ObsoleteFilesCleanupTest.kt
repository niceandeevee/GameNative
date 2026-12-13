package app.gamenative.utils

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ObsoleteFilesCleanupTest {
    private val current = "steamhost-20261130.2.tzst"

    @Test
    fun removedFeatureFilesAreObsolete() {
        listOf(
            "steam.tzst", "steam-token.tzst", "steam.exe", "steam-proton11.exe", "cacert.pem",
            ".bionic_steam_version", "proton-9.0-x86_64.txz", "steamclient-dlls-20260619.tzst",
            "steam-androidarm64-20260709.tzst", "lsteamclient-arm64ec-proton10.tzst",
            "steamhost-20261101.tzst",
        ).forEach { assertTrue(it, ObsoleteFilesCleanup.isObsoleteFile(it, current)) }
    }

    @Test
    fun liveFilesAreKept() {
        listOf(
            current, "imagefs_bionic.txz", "proton-9.0-arm64ec.txz", "redirect.tzst",
            "experimental-drm-20261029.tzst", "x64-guest-runtime-20261201.tzst",
            "pulseaudio-gamenative-20260919.tzst", "steam_regions.json", "lsteamclient.dll",
            "imagefs", "contents", "steamhost-20261130.2.tzst.part",
        ).forEach { assertFalse(it, ObsoleteFilesCleanup.isObsoleteFile(it, current)) }
    }

    @Test
    fun supersededEmulatorArchiveIsObsolete() {
        val emu = "experimental-drm-20261029.tzst"
        assertTrue(ObsoleteFilesCleanup.isObsoleteFile("experimental-drm-20260116.tzst", current, emu))
        assertFalse(ObsoleteFilesCleanup.isObsoleteFile(emu, current, emu))
        assertFalse(ObsoleteFilesCleanup.isObsoleteFile("experimental-drm-20260116.tzst.part", current, emu))
    }

    @Test
    fun onlyX86WineDirsAreObsolete() {
        assertTrue(ObsoleteFilesCleanup.isObsoleteWineDir("proton-9.0-x86_64"))
        assertTrue(ObsoleteFilesCleanup.isObsoleteWineDir("proton-10.0-4-x86_64-1-1"))
        assertTrue(ObsoleteFilesCleanup.isObsoleteWineDir("wine-9.2-x86_64"))
        assertFalse(ObsoleteFilesCleanup.isObsoleteWineDir("proton-11.0-2-arm64ec-13"))
        assertFalse(ObsoleteFilesCleanup.isObsoleteWineDir("proton-9.0-arm64ec"))
        assertFalse(ObsoleteFilesCleanup.isObsoleteWineDir("x86_64-stuff"))
    }
}
