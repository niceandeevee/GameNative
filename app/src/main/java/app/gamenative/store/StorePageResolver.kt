package app.gamenative.store

import app.gamenative.data.GameSource

object StorePageResolver {
    private const val STEAM_PACKAGE = "com.valvesoftware.android.steam.community"

    fun steam(appId: Int): StorePageTarget? {
        if (appId <= 0) return null

        val webUrl = "https://store.steampowered.com/app/$appId/"
        return StorePageTarget.NativeWithWebFallback(
            source = GameSource.STEAM,
            canonicalWebUrl = webUrl,
            nativeCandidates = listOf(
                NativeStoreTarget(
                    uri = "steam://store/$appId",
                    packageName = STEAM_PACKAGE,
                ),
                NativeStoreTarget(
                    uri = "steam://openurl/$webUrl",
                    packageName = STEAM_PACKAGE,
                ),
            ),
        )
    }
}
