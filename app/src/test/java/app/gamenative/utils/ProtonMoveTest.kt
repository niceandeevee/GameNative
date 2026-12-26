package app.gamenative.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.container.Container
import com.winlator.container.ContainerManager
import com.winlator.contents.ContentsManager
import com.winlator.xenvironment.ImageFs
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Containers moving off a Proton build that is about to be removed, on real folders. */
@RunWith(RobolectricTestRunner::class)
class ProtonMoveTest {
    private val context: Context = ApplicationProvider.getApplicationContext()

    private class Build(val dir: File, val version: String) {
        val base = File(dir, "base_prefix/.wine")
    }

    private fun build(code: Int): Build {
        val dir = File(ImageFs.getSharedProtonDir(context), "11.0-3-arm64ec-tuned-$code")
        File(dir, "bin").mkdirs()
        File(dir, "profile.json").writeText(
            """{"type":"Proton","versionName":"11.0-3-arm64ec-tuned-$code","versionCode":0,"description":"","files":[],
               "proton":{"binPath":"bin","libPath":"lib","prefixPack":"p.txz"}}""",
        )
        val contents = ContentsManager(context)
        val profile = contents.readProfile(File(dir, "profile.json"))
        val build = Build(ContentsManager.getInstallDir(context, profile), profile.verName)
        if (build.dir != dir) {
            build.dir.parentFile?.mkdirs()
            assertTrue(dir.renameTo(build.dir))
        }
        File(build.base, "dosdevices").mkdirs()
        File(build.base, "system.reg").writeText("system $code")
        File(build.base, "user.reg").writeText("user $code")
        File(build.base.parentFile, ".complete").writeText("3:${build.version}:${ImageFs.find(context).version}")
        return build
    }

    private fun container(id: String, version: String, base: Build?): Container = Container(id).apply {
        rootDir = File(ImageFs.find(context).rootDir, "home/${ImageFs.USER}-$id")
        File(rootDir, ".wine/dosdevices").mkdirs()
        File(rootDir, ".wine/system.reg").writeText("own system")
        File(rootDir, ".wine/user.reg").writeText("own user")
        containerVariant = Container.BIONIC
        wineVersion = version
        basePrefix = base?.base?.canonicalPath.orEmpty()
        saveData()
    }

    private fun stored(id: String) = ContainerManager(context).getContainerById(id)

    @Test
    fun `a container that only shares the old build's files moves to its own`() {
        val old = build(3)
        val new = build(4)
        val game = container("STEAM_1", new.version, old)
        assertTrue(AppFilesInventory.moveContainersOff(context, old.dir))
        assertEquals(new.base.canonicalPath, stored("STEAM_1").basePrefix)
        assertEquals("own user", File(game.rootDir, ".wine/user.reg").readText())
        assertEquals("system 4", File(game.rootDir, ".wine/system.reg").readText())
        assertEquals("own system", File(game.rootDir, ".wine/system.reg.prev").readText())
    }

    @Test
    fun `a container set to a build that isn't here keeps the old one`() {
        val old = build(3)
        container("STEAM_1", old.version.dropLast(1) + "5", old)
        assertFalse(AppFilesInventory.moveContainersOff(context, old.dir))
        assertEquals(old.base.canonicalPath, stored("STEAM_1").basePrefix)
    }

    @Test
    fun `a full prefix is left for its next launch`() {
        val old = build(ContainerUtils.PROTON_TUNED_PREVIOUS.substringAfterLast('-').toInt())
        val new = build(ContainerUtils.PROTON_TUNED.substringAfterLast('-').toInt())
        val game = container("STEAM_1", ContainerUtils.PROTON_TUNED_PREVIOUS, null)
        assertTrue(AppFilesInventory.moveContainersOff(context, old.dir))
        assertEquals("", stored("STEAM_1").basePrefix)
        assertEquals("own system", File(game.rootDir, ".wine/system.reg").readText())
        assertTrue(new.dir.isDirectory)
    }
}
