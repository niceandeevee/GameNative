package app.gamenative.battlenet

/**
 * One product of the Battle.net launcher.
 *
 * @param code what `Battle.net.exe --exec="launch <code>"` takes
 * @param uid what `Battle.net.exe --game=<uid>` takes, and the uid Battle.net's product.db uses
 * @param dbCodes other product codes product.db uses for it
 * @param directExes programs, relative to the install folder, that have their own sign-in and run without the launcher
 * @param blocksWine its online anti-cheat turns Wine away
 */
data class BattleNetProduct(
    val code: String,
    val uid: String,
    val name: String,
    val dbCodes: List<String> = emptyList(),
    val coverUrl: String = "",
    val iconUrl: String = "",
    val heroUrl: String = "",
    val publisher: String = "",
    val directExes: List<String> = emptyList(),
    val blocksWine: Boolean = false,
) {
    /** The number in the game's library id: Blizzard's title id, which is the code's characters. */
    val id: Int get() = BattleNetCatalog.idOf(code)

    fun matches(productCode: String, productUid: String): Boolean = listOf(productCode, productUid).any { key ->
        key.isNotEmpty() && (key.equals(uid, true) || key.equals(code, true) || dbCodes.any { it.equals(key, true) })
    }
}

object BattleNetCatalog {
    private const val BLIZZARD = "Blizzard Entertainment"
    private const val ACTIVISION = "Activision"

    /** The launcher itself, for "open Battle.net" and its first set-up. */
    const val LAUNCHER_ID = 0

    private fun cover(slug: String) = "https://lutris.net/games/cover/$slug.jpg"

    private fun steamCover(appId: Int) = "https://shared.steamstatic.com/store_item_assets/steam/apps/$appId/library_600x900.jpg"

    private fun steamHero(appId: Int) = "https://shared.steamstatic.com/store_item_assets/steam/apps/$appId/library_hero.jpg"

    val products: List<BattleNetProduct> = listOf(
        BattleNetProduct(
            code = "WoW",
            uid = "wow",
            name = "World of Warcraft",
            coverUrl = cover("world-of-warcraft"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-wow-3dd2cfe06df74407.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/fe4/e09d3a01538f92686e2d7e30dc89ee1e-prod-mobile-bg.jpg",
            publisher = BLIZZARD,
            directExes = listOf("_retail_/Wow.exe"),
        ),
        BattleNetProduct(
            code = "WoW_wow_classic",
            uid = "wow_classic",
            name = "World of Warcraft Classic",
            coverUrl = cover("world-of-warcraft-classic"),
            publisher = BLIZZARD,
            directExes = listOf("_classic_/WowClassic.exe"),
        ),
        BattleNetProduct(
            code = "WoW_wow_classic_era",
            uid = "wow_classic_era",
            name = "World of Warcraft Classic Era",
            coverUrl = cover("world-of-warcraft-classic"),
            publisher = BLIZZARD,
            directExes = listOf("_classic_era_/WowClassic.exe"),
        ),
        BattleNetProduct(
            code = "D1",
            uid = "d1",
            name = "Diablo",
            dbCodes = listOf("drtl"),
            coverUrl = cover("diablo"),
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "D3",
            uid = "diablo3",
            name = "Diablo III",
            coverUrl = cover("diablo-iii"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-d3-ab08e4045fed09ee.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/fad/6a06a79f8b1134a80d794dc24c9cd2d1-prod-mobile-bg.jpg",
            publisher = BLIZZARD,
            directExes = listOf("x64/Diablo III64.exe", "Diablo III64.exe", "Diablo III.exe"),
        ),
        BattleNetProduct(
            code = "Fen",
            uid = "fenris",
            name = "Diablo IV",
            coverUrl = cover("diablo-iv"),
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "OSI",
            uid = "osi",
            name = "Diablo II: Resurrected",
            coverUrl = cover("diablo-2-ressurected"),
            heroUrl = "https://bnetproduct-a.akamaihd.net/ff5/06eb0dec3719105deb1a8c5afe460c06-3i_Battle.netShop_CheckoutThumbnail_960x540_MB01.png",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "ANBS",
            uid = "anbs",
            name = "Diablo Immortal",
            coverUrl = cover("diablo-immortal"),
            iconUrl = "https://blz-contentstack-images.akamaized.net/v3/assets/blt77f4425de611b362/blt7b64284fbcdfaa77/60e75dd92d26525ef67ac8c5/nav-icon.png",
            heroUrl = "https://blz-contentstack-images.akamaized.net/v3/assets/blt77f4425de611b362/bltb5cac524dcb261ae/611583c8c8163c2197c3c1f6/di_masthead_desktop-2600.jpg",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "S1",
            uid = "s1",
            name = "StarCraft: Remastered",
            coverUrl = cover("starcraft"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-scr-fef4f892c20f584c.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/fb2/eb1b3feb5cc03da2d05f3e9e88aaec2a-prod-mobile-bg.jpg",
            publisher = BLIZZARD,
            directExes = listOf("x86_64/StarCraft.exe", "x86/StarCraft.exe", "StarCraft.exe"),
        ),
        BattleNetProduct(
            code = "S2",
            uid = "s2",
            name = "StarCraft II",
            coverUrl = cover("starcraft-ii"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-sc2-6e33583ba0547b6a.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/fcd/ab0419d498190f5f2ccf69414265b70b-prod-mobile-bg.jpg",
            publisher = BLIZZARD,
            directExes = listOf("Support64/SC2Switcher_x64.exe", "Support/SC2Switcher.exe"),
        ),
        BattleNetProduct(
            code = "Hero",
            uid = "heroes",
            name = "Heroes of the Storm",
            coverUrl = cover("heroes-of-the-storm"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-heroes-78cae505b7a524fb.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/f88/9eaac80f3496502843198b092eb35b84-prod-mobile-bg.jpg",
            publisher = BLIZZARD,
            directExes = listOf("Support64/HeroesSwitcher_x64.exe", "Support/HeroesSwitcher.exe"),
        ),
        BattleNetProduct(
            code = "WTCG",
            uid = "hs_beta",
            name = "Hearthstone",
            dbCodes = listOf("hsb"),
            coverUrl = cover("hearthstone"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-hs-93512467e87f82c6.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/fac/895ca992a21d9c960bd30f9738d7bfb8-prod-mobile-bg.jpg",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "Pro",
            uid = "prometheus",
            name = "Overwatch 2",
            coverUrl = cover("overwatch-2"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-ow-4be5755bc0a4cbaf.png",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "W1",
            uid = "w1",
            name = "Warcraft: Orcs & Humans",
            dbCodes = listOf("war1"),
            coverUrl = cover("warcraft-orcs-humans"),
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "W1R",
            uid = "w1r",
            name = "Warcraft I: Remastered",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "W2",
            uid = "w2",
            name = "Warcraft II: Battle.net Edition",
            dbCodes = listOf("w2bn"),
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "W2R",
            uid = "w2r",
            name = "Warcraft II: Remastered",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "W3",
            uid = "w3",
            name = "Warcraft III: Reforged",
            coverUrl = cover("warcraft-iii-reforged"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-w3r-c8a76eea272dbd55.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/faf/44004fe111706bac3ad1c9a5c7264d1f-WC3R_2020_Orc_Art_Shop_Product_Page_Assets_prod-full-bg_TS03.jpg",
            publisher = BLIZZARD,
            directExes = listOf("_retail_/x86_64/Warcraft III.exe", "x86_64/Warcraft III.exe"),
        ),
        BattleNetProduct(
            code = "GRY",
            uid = "gryphon",
            name = "Warcraft Rumble",
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "RTRO",
            uid = "rtro",
            name = "Blizzard Arcade Collection",
            coverUrl = cover("blizzard-arcade-collection"),
            publisher = BLIZZARD,
        ),
        BattleNetProduct(
            code = "VIPR",
            uid = "viper",
            name = "Call of Duty: Black Ops 4",
            coverUrl = cover("call-of-duty-black-ops-4"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-codbo4-7794ee86f3e8be3e.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/5d/411c53766cdf6155fcc952f79f304b4a-prod-mobile-bg.jpg",
            publisher = ACTIVISION,
            blocksWine = true,
        ),
        BattleNetProduct(
            code = "ODIN",
            uid = "odin",
            name = "Call of Duty: Modern Warfare",
            coverUrl = cover("call-of-duty-modern-warfare"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-codmw-d57b296321d6b444.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/59/326ed260bc958ddd26713761683a4489-_Kronos-Bnet_Game-Shop_Background_Desktop-2280x910.jpg",
            publisher = ACTIVISION,
            blocksWine = true,
        ),
        BattleNetProduct(
            code = "LAZR",
            uid = "lazarus",
            name = "Call of Duty: Modern Warfare 2 Campaign Remastered",
            coverUrl = cover("call-of-duty-modern-warfare-2-campaign-remastered"),
            iconUrl = "https://blznav.akamaized.net/img/games/logo-codmw2cr-403ff7094aa97396.png",
            heroUrl = "https://bnetproduct-a.akamaihd.net/f90/ca5641d89e0495fcd468350d298097d5-Lazarus-Bnet_Placeholder-Shop_Background_Desktop-2280x910-For_20200331.jpg",
            publisher = ACTIVISION,
        ),
        BattleNetProduct(
            code = "ZEUS",
            uid = "zeus",
            name = "Call of Duty: Black Ops Cold War",
            coverUrl = steamCover(1985810),
            heroUrl = steamHero(1985810),
            publisher = ACTIVISION,
            blocksWine = true,
        ),
        BattleNetProduct(
            code = "FORE",
            uid = "fore",
            name = "Call of Duty: Vanguard",
            coverUrl = steamCover(1985820),
            heroUrl = "https://bnetproduct-a.akamaihd.net/f94/d9d4f33efd0ed10acacf1d032479cd01-CODVG_Reveal_Standard_Keyart_Textless-Bnet-Shop_Background_Desktop-1600x680.jpg",
            publisher = ACTIVISION,
            blocksWine = true,
        ),
        BattleNetProduct(
            code = "AUKS",
            uid = "auks",
            name = "Call of Duty",
            dbCodes = listOf("codhq"),
            coverUrl = steamCover(2519060),
            heroUrl = steamHero(2519060),
            publisher = ACTIVISION,
            blocksWine = true,
        ),
        BattleNetProduct(
            code = "WLBY",
            uid = "wlby",
            name = "Crash Bandicoot 4: It's About Time",
            coverUrl = steamCover(1378990),
            heroUrl = steamHero(1378990),
            publisher = ACTIVISION,
        ),
        BattleNetProduct(
            code = "LBRA",
            uid = "libra",
            name = "Tony Hawk's Pro Skater 3 + 4",
            coverUrl = steamCover(2545710),
            heroUrl = steamHero(2545710),
            publisher = ACTIVISION,
        ),
        BattleNetProduct(
            code = "ARIS",
            uid = "aris",
            name = "DOOM: The Dark Ages",
            coverUrl = steamCover(3017860),
            heroUrl = steamHero(3017860),
            publisher = "Bethesda Softworks",
        ),
        BattleNetProduct(
            code = "SCOR",
            uid = "scorpio",
            name = "Sea of Thieves",
            coverUrl = steamCover(1172620),
            heroUrl = steamHero(1172620),
            publisher = "Xbox Game Studios",
        ),
        BattleNetProduct(
            code = "ARK",
            uid = "arkansas",
            name = "The Outer Worlds 2",
            coverUrl = steamCover(1449110),
            heroUrl = steamHero(1449110),
            publisher = "Xbox Game Studios",
        ),
        BattleNetProduct(
            code = "AQUA",
            uid = "aqua",
            name = "Avowed",
            coverUrl = steamCover(2457220),
            heroUrl = steamHero(2457220),
            publisher = "Xbox Game Studios",
        ),
    )

    private val byId: Map<Int, BattleNetProduct> = products.associateBy { it.id }

    fun find(id: Int): BattleNetProduct? = byId[id]

    fun find(productCode: String, uid: String): BattleNetProduct? = products.firstOrNull { it.matches(productCode, uid) }

    /** "WTCG" is 0x57544347, the title id the account site uses too. Longer codes get a number no title id has. */
    fun idOf(code: String): Int =
        if (code.length <= 4) {
            code.fold(0) { value, char -> (value shl 8) or (char.code and 0x7f) }
        } else {
            0x01000000 or (code.hashCode() and 0x001fffff)
        }

    /** The code a title id spells, null when it isn't one. */
    fun codeOf(titleId: Long): String? {
        if (titleId !in 1..Int.MAX_VALUE) return null
        val chars = listOf(24, 16, 8, 0).map { ((titleId shr it) and 0xff).toInt() }.dropWhile { it == 0 }
        return chars.map { it.toChar() }.joinToString("").takeIf { text -> text.all { it in '0'..'9' || it in 'A'..'Z' || it in 'a'..'z' } }
    }

    /** A title this list doesn't have yet, from what the account or product.db says about it. */
    fun unknown(code: String, name: String): BattleNetProduct =
        BattleNetProduct(code = code, uid = code.lowercase(), name = name.ifBlank { code })
}
