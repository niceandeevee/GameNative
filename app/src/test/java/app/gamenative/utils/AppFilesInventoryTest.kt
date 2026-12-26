package app.gamenative.utils

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppFilesInventoryTest {
    private val K = AppFilesInventory.Kind::class.java

    @Test
    fun pathsLandInTheRightBucket() {
        val cases = mapOf(
            "Steam/steamapps/common/PAYDAY The Heist/payday_win32_release.exe" to AppFilesInventory.Kind.GAMES,
            "Steam/steamapps/staging/123" to AppFilesInventory.Kind.STEAM_STAGING,
            "files/imagefs_shared/home/xuser-STEAM_24240/.wine/system.reg" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/proton/proton-9.0-arm64ec/bin/wine" to AppFilesInventory.Kind.PROTON,
            "files/imagefs_shared/components/dxvk-2.6.1/x64/d3d9.dll" to AppFilesInventory.Kind.COMPONENTS,
            "files/imagefs/usr/lib/libc.so" to AppFilesInventory.Kind.SYSTEM_IMAGE,
            "files/imagefs" to AppFilesInventory.Kind.SYSTEM_IMAGE,
            "files/contents/Turnip/v27-1/libvulkan.so" to AppFilesInventory.Kind.CONTENTS,
            "files/assets/graphics_driver/turnip.tzst" to AppFilesInventory.Kind.DOWNLOAD_CACHE,
            "files/linuxfex-hybrid/rootfs/bin/sh" to AppFilesInventory.Kind.ANTICHEAT,
            "files/mods/24240/nexus/a.zip" to AppFilesInventory.Kind.MODS,
            "files/imagefs_bionic.txz" to AppFilesInventory.Kind.ARCHIVES,
            "files/steamhost-20261130.2.tzst" to AppFilesInventory.Kind.ARCHIVES,
            "files/gamescope/x.tzst" to AppFilesInventory.Kind.OTHER,
            "GOG/games/common/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "Epic/games/Fortnite/x.pak" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "Amazon/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/epic/ownership_tokens/a" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/amazon/creds.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/manifests/amazon/1" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/comet/home/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/gog_sync_timestamps.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/comet-tmp/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/contents/Box64/0.3.6/box64" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/contents/WOWBox64/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs/usr/bin/box64" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs/opt/wine-9.2-x86_64/bin/wine" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/proton/proton-9.0-x86_64/bin/wine" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-GOG_1207658924/.wine/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-EPIC_abc/.wine/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/steam.tzst" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/proton-9.0-x86_64.txz" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/assets/container_files/proton-9.0-x86_64_container_pattern.tzst" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/gog_auth.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/amazon_sdk/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/eossdk-win64-shipping-1.19.2.1.dll" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/epic_chunks/abc" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/gog-upload123.gz" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "shared_prefs/epic_cloud_saves.xml" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/boot_ads/a.mp4" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/posthog-disk-queue/1" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "shared_prefs/posthog-android-abc.xml" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/ea_credentials.enc" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/eahost-20260915.3.tzst" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/rgschost-20261013.tzst" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/rockstar/rgschost-1/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/sc_configs/a.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "shared_prefs/sc_tuning.xml" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_gamenative.txz" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs/usr/local/bin/box64" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/rcfiles/box86_64rc-1.rcp" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/components/wowbox64-0.3.8/wowbox64.dll" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/sb_host.log" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/support_attachments/a.png" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/exit_info/pending_offer" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "cache/gamenative-v1.2.3.apk" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.ea_cloud/state.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.rockstar_cloud/backups/1" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.gamenative/runs/1.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/applied_config.json" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.wine/drive_c/windows/system32/wowbox64.dll" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "Steam/steamapps/common/GTA IV/.gamenative-rockstar/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "Steam/steamapps/common/GTA IV/socialclub_scauth.txt" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.wine/drive_c/Program Files/Rockstar Games/Social Club/socialclub.dll" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.wine/drive_c/Program Files (x86)/Rockstar Games/Social Club/x" to AppFilesInventory.Kind.REMOVED_FEATURES,
            "files/imagefs_shared/home/xuser-STEAM_1/.wine/drive_c/users/xuser/AppData/Local/fex-emu/cache/a.bin" to AppFilesInventory.Kind.CONTAINER_FEX_CACHE,
            "files/imagefs_shared/home/xuser-STEAM_1/.cache/dxvk/game.dxvk-cache" to AppFilesInventory.Kind.CONTAINER_SHADER_CACHE,
            "files/imagefs_shared/home/xuser-STEAM_1/.cachefile" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/home/xuser-STEAM_1" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/home" to AppFilesInventory.Kind.CONTAINERS,
            // still used: must stay out of the leftovers
            "files/imagefs_shared/home/xuser-STEAM_1/.wine/drive_c/Program Files/Rockstar Games/GTA IV/x" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/home/xuser-STEAM_1/.gamenative/fex-codecache.json" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/home/xuser-STEAM_1/.wine/drive_c/windows/system32/libwow64fex.dll" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/components/fexcore-2611/x" to AppFilesInventory.Kind.COMPONENTS,
            "files/lsfg_layers/1.0/x" to AppFilesInventory.Kind.OTHER,
            "files/exit_info/last" to AppFilesInventory.Kind.OTHER,
            "cache/gamescope.log" to AppFilesInventory.Kind.APP_CACHE,
            "Steam/steamapps/common/GTA IV/GTAIV.exe" to AppFilesInventory.Kind.GAMES,
            "files/contents/Turnip/x" to AppFilesInventory.Kind.CONTENTS,
            "files/imagefs/opt/proton-9.0-arm64ec" to AppFilesInventory.Kind.SYSTEM_IMAGE,
            "files/imagefs_shared/home/xuser-STEAM_24240" to AppFilesInventory.Kind.CONTAINERS,
            "files/imagefs_shared/home/xuser-CUSTOM_GAME_1/x" to AppFilesInventory.Kind.CONTAINERS,
            "files/assets/container_files/proton-9.0-arm64ec_container_pattern.tzst" to AppFilesInventory.Kind.DOWNLOAD_CACHE,
            "cache/image_cache/1" to AppFilesInventory.Kind.APP_CACHE,
            "databases/app.db" to AppFilesInventory.Kind.OTHER,
        )
        cases.forEach { (rel, kind) -> assertEquals(rel, kind, AppFilesInventory.classify(rel)) }
    }

    @Test
    fun folderKeysGroupProtonBuildsAndGameFolders() {
        assertEquals("files/imagefs_shared/proton/proton-11.0-2", AppFilesInventory.folderKey("files/imagefs_shared/proton/proton-11.0-2/base_prefix/.wine/x"))
        assertEquals("files/imagefs_shared/proton/proton-11.0-2", AppFilesInventory.folderKey("files/imagefs_shared/proton/proton-11.0-2"))
        assertEquals("Steam/steamapps/common/PAYDAY The Heist", AppFilesInventory.folderKey("Steam/steamapps/common/PAYDAY The Heist/a/b"))
        assertEquals(null, AppFilesInventory.folderKey("files/imagefs_shared/proton"))
        assertEquals(null, AppFilesInventory.folderKey("files/imagefs_shared/home/xuser-1/x"))
    }

    @Test
    fun externalLeftoversAreFlagged() {
        assertEquals(AppFilesInventory.Kind.REMOVED_FEATURES, AppFilesInventory.classifyExternal("files/GOG/games/x"))
        assertEquals(AppFilesInventory.Kind.REMOVED_FEATURES, AppFilesInventory.classifyExternal("files/debug_reports/r.zip"))
        assertEquals(AppFilesInventory.Kind.REMOVED_FEATURES, AppFilesInventory.classifyExternal("files/wine_logs/debug_run_24240.log"))
        assertEquals(AppFilesInventory.Kind.LOGS, AppFilesInventory.classifyExternal("files/wine_logs/wine_24240.log"))
        assertEquals(AppFilesInventory.Kind.OTHER, AppFilesInventory.classifyExternal("files/Steam/common/x/dialogue.pak"))
    }

    @Test
    fun driverDownloadsNoLongerInTheManifestAreLeftovers() {
        val before = AppFilesInventory.currentDriverNames
        try {
            AppFilesInventory.currentDriverNames = setOf("turnip-24.1.0.tzst")
            assertEquals(AppFilesInventory.Kind.DOWNLOAD_CACHE, AppFilesInventory.classify("files/assets/graphics_driver/turnip-24.1.0.tzst"))
            assertEquals(AppFilesInventory.Kind.REMOVED_FEATURES, AppFilesInventory.classify("files/assets/graphics_driver/wrapper-v2.tzst"))
            assertEquals(AppFilesInventory.Kind.DOWNLOAD_CACHE, AppFilesInventory.classify("files/assets/graphics_driver"))
        } finally {
            AppFilesInventory.currentDriverNames = before
        }
    }

    @Test
    fun onlyInstalledArchivesAreCleanable() {
        val dir = Files.createTempDirectory("proton").toFile()
        try {
            File(dir, "proton-9.0-arm64ec/bin").mkdirs()
            assertTrue(AppFilesInventory.cleanableArchive("imagefs_bionic.txz", true, dir) != null)
            assertNull(AppFilesInventory.cleanableArchive("imagefs_bionic.txz", false, dir))
            assertTrue(AppFilesInventory.cleanableArchive("proton-9.0-arm64ec.txz", true, dir) != null)
            assertNull(AppFilesInventory.cleanableArchive("proton-11.0-arm64ec.txz", true, dir))
            assertNull(AppFilesInventory.cleanableArchive("steamhost-20261130.2.tzst", true, dir))
            assertNull(AppFilesInventory.cleanableArchive("experimental-drm-20261029.tzst", true, dir))
        } finally {
            dir.deleteRecursively()
        }
    }

    @Test
    fun hardlinksCountOnceAndSymlinksAreNotFollowed() {
        val root = Files.createTempDirectory("data").toFile()
        try {
            val big = ByteArray(40_000)
            val proton = File(root, "files/imagefs_shared/proton/p/lib.so").apply { parentFile!!.mkdirs(); writeBytes(big) }
            val home = File(root, "files/imagefs_shared/home/xuser-1/lib.so").apply { parentFile!!.mkdirs() }
            Files.createLink(home.toPath(), proton.toPath())
            val outside = File(Files.createTempDirectory("outside").toFile(), "huge").apply { writeBytes(ByteArray(400_000)) }
            Files.createSymbolicLink(File(root, "files/imagefs").toPath().also { it.parent.toFile().mkdirs() }, outside.parentFile!!.toPath())
            File(root, "files/imagefs_bionic.txz").writeBytes(ByteArray(8_000))

            val report = AppFilesInventory.measure(
                listOf("" to root),
                setOf(File(root, "files/imagefs_bionic.txz").path),
                AppFilesInventory.defaultStatter,
            )
            val byKind = report.items.associateBy { it.kind }
            // 40 000 bytes -> 40 960 allocated, counted once (in whichever bucket reached it first)
            val linked = (byKind[AppFilesInventory.Kind.PROTON]?.bytes ?: 0) + (byKind[AppFilesInventory.Kind.CONTAINERS]?.bytes ?: 0)
            val dirs = listOf("files/imagefs_shared/proton", "files/imagefs_shared/proton/p", "files/imagefs_shared/home", "files/imagefs_shared/home/xuser-1")
            val dirBytes = dirs.sumOf { AppFilesInventory.defaultStatter.stat(File(root, it).path)!!.allocated }
            assertEquals(40_960L + dirBytes, linked)
            // the symlink itself is tiny; the 400 KB file it points at is not counted
            assertTrue((byKind[AppFilesInventory.Kind.SYSTEM_IMAGE]?.bytes ?: 0) < 10_000)
            assertEquals(8_192L, byKind[AppFilesInventory.Kind.ARCHIVES]?.bytes)
            assertEquals(8_192L, report.cleanableBytes)
            // the build's folder gets its own size (at least its directory entry), the parent folder none
            assertTrue((report.folderBytes["files/imagefs_shared/proton/p"] ?: 0L) > 0L)
            assertEquals(null, report.folderBytes["files/imagefs_shared/proton"])
            outside.parentFile!!.deleteRecursively()
        } finally {
            root.deleteRecursively()
        }
    }

    @Test
    fun `an old Proton a game only shares files with can be left`() {
        val onPhone = setOf("tuned-6", "tuned-8")
        // set to the new build, prefix still on the old one's files
        assertEquals(setOf("tuned-8") to setOf("tuned-6"), AppFilesInventory.protonRoles("tuned-8", "tuned-8", "tuned-6") { it in onPhone })
        // its next launch moves it to the new build by itself
        assertEquals(setOf("tuned-8") to setOf("tuned-6"), AppFilesInventory.protonRoles("tuned-6", "tuned-8", "tuned-6") { it in onPhone })
        // the new build isn't downloaded yet: the game still needs the old one
        assertEquals(setOf("tuned-6") to emptySet<String>(), AppFilesInventory.protonRoles("tuned-6", "tuned-9", "tuned-6") { it in onPhone })
        assertEquals(setOf("tuned-9", "tuned-6") to emptySet<String>(), AppFilesInventory.protonRoles("tuned-9", "tuned-9", "tuned-6") { it in onPhone })
        // chosen on purpose
        assertEquals(setOf("tuned-6") to emptySet<String>(), AppFilesInventory.protonRoles("tuned-6", "tuned-6", "tuned-6") { it in onPhone })
    }
}
