package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * Call of Duty: Black Ops - Mod Tools (Steam tool, installed into the Black Ops folder)
 *
 * - bin\Launcher.exe (the mod builder front end) is an AnyCPU .NET program. Wine started it as a 64-bit
 *   process, whose ARM64EC mscoree can't load Wine Mono ("err:mscoree:load_mono Could not load Mono into
 *   this process") and it closed without a window. Marked 32-bit only, it runs under WoW64 with Wine Mono's
 *   x86 runtime.
 * - Mono's JIT writes code on one thread that others run, which needs x86 memory ordering under FEX (the
 *   fast presets turn TSO off; Plutonium's .NET launcher crashed jumping into unwritten JIT memory that way),
 *   plus FEX's Mono handling. Set for this container only, which runs nothing but the tools.
 */
val STEAM_Fix_42740: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "42740",
    fixes = listOf(
        DotNet32BitFix(listOf("bin/Launcher.exe")),
        WineEnvVarFix(
            mapOf(
                "FEX_TSOENABLED" to "1",
                "FEX_VECTORTSOENABLED" to "1",
                "FEX_MEMCPYSETTSOENABLED" to "1",
                "FEX_HALFBARRIERTSOENABLED" to "1",
                "FEX_MULTIBLOCK" to "0",
                "FEX_MONOHACKS" to "1",
            ),
        ),
    ),
)
