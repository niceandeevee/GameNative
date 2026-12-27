package app.gamenative.utils

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import app.gamenative.PrefManager
import app.gamenative.service.DownloadService
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CustomGameRemovalTest {
    @get:Rule
    val temp = TemporaryFolder()

    private lateinit var root: File
    private lateinit var prefs: AutoCloseable

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        DownloadService.populateDownloadService(context)
        prefs = installFakePrefManager(FakeDataStore())
        root = File(context.dataDir, "CustomGames").apply { mkdirs() }
        CustomGameScanner.invalidateCache()
    }

    @After
    fun tearDown() {
        root.deleteRecursively()
        CustomGameScanner.invalidateCache()
        prefs.close()
    }

    private fun names() = CustomGameScanner.scanAsLibraryItems().map { it.name }

    @Test
    fun aGameInTheAppsStorageGoesWithItsFiles() = runBlocking {
        val folder = File(root, "Battle.net").apply { mkdirs() }
        File(folder, "Battle.net-Setup.exe").writeText("MZ")
        val other = File(root, "Other").apply { mkdirs() }
        assertEquals(setOf("Battle.net", "Other"), names().toSet())
        val appId = CustomGameScanner.scanAsLibraryItems().first { it.name == "Battle.net" }.appId

        assertTrue(CustomGameScanner.removeGame(folder.absolutePath))

        assertFalse(folder.exists())
        assertTrue(other.exists())
        assertEquals(listOf("Other"), names())
        assertEquals(null, CustomGameScanner.getFolderPathFromAppId(appId))
    }

    @Test
    fun anAddedFolderLeavesTheLibraryAndKeepsItsFiles() = runBlocking {
        val folder = temp.newFolder("Mine").apply { File(this, "game.exe").writeText("MZ") }
        PrefManager.customGameManualFolders = setOf(folder.absolutePath)
        awaitUntil { folder.absolutePath in PrefManager.customGameManualFolders }
        assertEquals(listOf("Mine"), names())

        assertTrue(CustomGameScanner.removeGame(folder.absolutePath))

        assertTrue(File(folder, "game.exe").exists())
        assertEquals(emptyList<String>(), names())
    }
}
