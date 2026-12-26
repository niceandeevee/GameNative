package app.gamenative.ui.enums

import app.gamenative.ui.enums.LibraryTab.Companion.next
import app.gamenative.ui.enums.LibraryTab.Companion.previous
import org.junit.Assert.assertEquals
import org.junit.Test

class LibraryTabTest {
    private val supported = listOf(
        LibraryTab.ALL,
        LibraryTab.FAVORITES,
        LibraryTab.STEAM,
        LibraryTab.BATTLE_NET,
        LibraryTab.LOCAL,
    )

    @Test
    fun visibleEntries_areAllTabsInDeclarationOrder() {
        assertEquals(supported, LibraryTab.visibleEntries)
    }

    @Test
    fun normalizeVisibleTabs_defaultsToAllSupportedTabs() {
        val result = LibraryTab.normalizeVisibleTabs("", supported)

        assertEquals(supported, result)
    }

    @Test
    fun normalizeVisibleTabs_keepsFixedTabsVisibleAndDropsInvalidValues() {
        // GOG / RECOMMENDED were tabs in older builds: saved selections naming them are ignored
        val result = LibraryTab.normalizeVisibleTabs("v3:UNKNOWN,GOG,RECOMMENDED", supported)

        assertEquals(
            listOf(
                LibraryTab.ALL,
                LibraryTab.FAVORITES,
                LibraryTab.LOCAL,
            ),
            result,
        )
    }

    @Test
    fun normalizeVisibleTabs_migratesHiddenPreferenceFormat() {
        val result = LibraryTab.normalizeVisibleTabs(
            "!RECOMMENDED,!ALL,!FAVORITES,!EPIC,!STEAM,!BATTLE_NET,!LOCAL",
            supported,
        )

        assertEquals(
            listOf(
                LibraryTab.ALL,
                LibraryTab.FAVORITES,
                LibraryTab.LOCAL,
            ),
            result,
        )
    }

    @Test
    fun normalizeVisibleTabs_addsNewTabsWhenMigratingLegacyPreferences() {
        val result = LibraryTab.normalizeVisibleTabs("ALL,STEAM,GOG", supported)

        assertEquals(supported, result)
    }

    @Test
    fun serializeVisibleTabs_roundTripsSelection() {
        val visibleTabs = listOf(
            LibraryTab.ALL,
            LibraryTab.FAVORITES,
            LibraryTab.LOCAL,
        )

        val restored = LibraryTab.normalizeVisibleTabs(
            LibraryTab.serializeVisibleTabs(visibleTabs),
            supported,
        )

        assertEquals(visibleTabs, restored)
    }

    @Test
    fun configurableEntries_areTheStores() {
        assertEquals(listOf(LibraryTab.STEAM, LibraryTab.BATTLE_NET), LibraryTab.configurableEntries)
    }

    @Test
    fun normalizeVisibleTabs_addsBattleNetToSelectionsSavedBeforeIt() {
        assertEquals(supported - LibraryTab.STEAM, LibraryTab.normalizeVisibleTabs("v2:ALL,FAVORITES,LOCAL", supported))
    }

    @Test
    fun traversalUsesOnlyEffectiveVisibleTabs() {
        val visible = listOf(LibraryTab.ALL, LibraryTab.STEAM)

        assertEquals(LibraryTab.STEAM, LibraryTab.ALL.next(visible))
        assertEquals(LibraryTab.ALL, LibraryTab.STEAM.next(visible))
        assertEquals(LibraryTab.STEAM, LibraryTab.ALL.previous(visible))
    }
}
