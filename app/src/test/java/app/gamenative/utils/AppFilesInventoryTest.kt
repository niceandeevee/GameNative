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
            "GOG/games/common/x" to AppFilesInventory.Kind.OLD_STORES,
            "cache/image_cache/1" to AppFilesInventory.Kind.APP_CACHE,
            "databases/app.db" to AppFilesInventory.Kind.OTHER,
        )
        cases.forEach { (rel, kind) -> assertEquals(rel, kind, AppFilesInventory.classify(rel)) }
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
            val proton = File(root, "files/imagefs_shared/proton/p/lib.so").apply { parentFile.mkdirs(); writeBytes(big) }
            val home = File(root, "files/imagefs_shared/home/xuser-1/lib.so").apply { parentFile.mkdirs() }
            Files.createLink(home.toPath(), proton.toPath())
            val outside = File(Files.createTempDirectory("outside").toFile(), "huge").apply { writeBytes(ByteArray(400_000)) }
            Files.createSymbolicLink(File(root, "files/imagefs").toPath().also { it.parent.toFile().mkdirs() }, outside.parentFile.toPath())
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
            outside.parentFile.deleteRecursively()
        } finally {
            root.deleteRecursively()
        }
    }
}
