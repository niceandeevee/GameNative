package app.gamenative.utils

import app.gamenative.data.SteamApp
import app.gamenative.service.SteamService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkObject
import io.mockk.unmockkObject
import `in`.dragonbra.javasteam.types.KeyValue
import java.io.File
import kotlin.io.path.createTempDirectory
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SteamInlineInstallScriptStampTest {
    private val appId = 803600
    private lateinit var root: File
    private lateinit var prefixDir: File
    private lateinit var gameDir: File
    private val stamp get() = File(prefixDir, ".gn-inline-installscript-$appId")

    @Before
    fun setUp() {
        root = createTempDirectory(prefix = "inline-script").toFile()
        prefixDir = File(root, ".wine").apply { mkdirs() }
        File(prefixDir, "system.reg").writeText("WINE REGISTRY Version 2\n")
        gameDir = File(root, "game").apply { mkdirs() }
        mockkObject(SteamService.Companion)
        every { SteamService.getAppInfoOf(appId) } returns mockk<SteamApp> { every { lastChangeNumber } returns 123 }
    }

    @After
    fun tearDown() {
        unmockkObject(SteamService.Companion)
        root.deleteRecursively()
    }

    @Test
    fun an_app_without_an_inline_script_is_asked_once_per_change_number() {
        coEvery { SteamService.fetchInlineInstallScript(appId) } returns KeyValue.INVALID
        SteamInstallScriptRegistry.applyInlineRunProcessMarks(prefixDir, gameDir, appId)
        SteamInstallScriptRegistry.applyInlineRunProcessMarks(prefixDir, gameDir, appId)
        assertEquals("123", stamp.readText())
        coVerify(exactly = 1) { SteamService.fetchInlineInstallScript(appId) }
    }

    @Test
    fun a_failed_lookup_is_tried_again_next_launch() {
        coEvery { SteamService.fetchInlineInstallScript(appId) } returns null
        SteamInstallScriptRegistry.applyInlineRunProcessMarks(prefixDir, gameDir, appId)
        assertFalse(stamp.exists())
        SteamInstallScriptRegistry.applyInlineRunProcessMarks(prefixDir, gameDir, appId)
        coVerify(exactly = 2) { SteamService.fetchInlineInstallScript(appId) }
    }
}
