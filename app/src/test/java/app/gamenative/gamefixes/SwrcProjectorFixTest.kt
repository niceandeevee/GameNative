package app.gamenative.gamefixes

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.winlator.container.Container
import io.mockk.mockk
import java.io.File
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SwrcProjectorFixTest {
    @get:Rule val temporary = TemporaryFolder()

    private val context: Context get() = ApplicationProvider.getApplicationContext()

    /** The Steam build's bytes at every patched place (the .text padding is zero). */
    private fun steamEngine(): ByteArray {
        val bytes = ByteArray(4_829_184)
        fun put(offset: Int, hex: String) = hex.chunked(2).forEachIndexed { i, b -> bytes[offset + i] = b.toInt(16).toByte() }
        put(0x118, "bd07f741")
        put(0x210, "8bea3400")
        put(0x1a14a3, "85c98dbe8c0300007408")
        put(0x1dbd6c, "8b3491dd4610")
        put(0x1b1162, "dd4610dfe9")
        put(0x1470b6, "8b349aff4e047514")
        put(0x3b5140, "3ee44d10")
        put(0x3b5150, "5be44d10")
        return bytes
    }

    private fun apply(onDisk: String, bytes: ByteArray): ByteArray {
        val gameDir = temporary.newFolder()
        val engine = File(gameDir, onDisk).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        val ini = File(engine.parentFile, "System.ini").apply { writeText(
            "[D3DDrv.D3DRenderDevice]\nReduceMouseLag=True\nUseTripleBuffering=True\nDefaultTexMipBias=-0.5\nDetailTexMipBias=0.8\nSuperHighDetailActors=True\nHighDetailActors=True\n" +
                "[Engine.GameEngine]\nCacheSizeMegs=32\n[WinDrv.WindowsClient]\nShadows=True\nShadowsPerFrame=2\n" +
                "DecoLayers=True\nDecals=True\nMinDesiredFrameRate=35.000000\nCoronas=True\nProjectors=True\nFilmGrain=5\nBlurEnabled=True\nBloomQuality=1\nBloom=255\n[ALAudio.ALAudioSubsystem]\nUseEAX=True\nUse3DSound=True\nChannels=32\nLowQualitySound=False\nDisablePitch=False\nDopplerFactor=1.0\n" +
                "[Engine.LevelInfo]\nMaxRagdolls=3\nPhysicsDetailLevel=PDL_Medium\n",
        ) }
        STEAM_Fix_6000.apply(context, "6000", gameDir.absolutePath, "A:\\", mockk<Container>(relaxed = true))
        assertTrue(ini.readText().contains("ReduceMouseLag=False"))
        assertTrue(ini.readText().contains("CacheSizeMegs=128"))
        for (line in listOf(
            "Channels=16", "UseEAX=False", "Use3DSound=False", "PhysicsDetailLevel=PDL_Low", "MaxRagdolls=2",
            "Shadows=False", "ShadowsPerFrame=2", "DecoLayers=False", "SuperHighDetailActors=False",
            "\nHighDetailActors=False", "Decals=False", "MinDesiredFrameRate=55.000000",
            "LowQualitySound=True", "DisablePitch=True", "DopplerFactor=0.0", "Coronas=False", "Projectors=False",
            "FilmGrain=0", "BlurEnabled=False", "BloomQuality=0", "Bloom=255", "DefaultTexMipBias=0.0",
            "DetailTexMipBias=0.8", "UseTripleBuffering=False",
        )) assertTrue(line, ini.readText().contains(line))
        return engine.readBytes()
    }

    private fun ByteArray.at(offset: Int, length: Int) = copyOfRange(offset, offset + length)

    private fun hex(s: String) = s.chunked(2).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun guardsEveryReaderOfTheProjectorList() {
        val patched = apply("GameData/System/Engine.dll", steamEngine())
        assertEquals(0x1A.toByte(), patched[0x1a14ac])
        assertArrayEquals(hex("00f03400"), patched.at(0x210, 4))
        assertArrayEquals(hex("be07f741"), patched.at(0x118, 4)) // new FEX image id
        // both RenderLevel catch handlers point at the skip-the-frame handler
        assertArrayEquals(hex("80fb6410"), patched.at(0x3b5140, 4))
        assertArrayEquals(hex("80fb6410"), patched.at(0x3b5150, 4))

        // RenderLevel's load of the entry now jumps to its guard at 0x1064fb00
        assertArrayEquals(hex("e98f3d170090"), patched.at(0x1dbd6c, 6))
        assertArrayEquals(hex("8b349185f67408dd4610"), patched.at(0x34fb00, 10))
        assertArrayEquals(hex("e9b9e91900"), patched.at(0x1b1162, 5))
        assertArrayEquals(hex("e9858a2000909090"), patched.at(0x1470b6, 8))
    }

    @Test
    fun finishesAFileThatOnlyHasTheFirstPatch() {
        val bytes = steamEngine().also { it[0x1a14ac] = 0x1A }
        val patched = apply("GameData/System/Engine.dll", bytes)
        assertArrayEquals(hex("e98f3d170090"), patched.at(0x1dbd6c, 6))
        assertArrayEquals(apply("GameData/System/Engine.dll", steamEngine()), patched)
    }

    @Test
    fun findsTheDllWhateverTheCaseOfItsFolders() {
        val patched = apply("gamedata/system/engine.dll", steamEngine())
        assertArrayEquals(hex("e98f3d170090"), patched.at(0x1dbd6c, 6))
    }
}
