package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * Disgaea 5 Complete (Steam)
 *
 * - The game opens a 1280x720 window that gamescope stretches to the screen, and reads the mouse through
 *   DirectInput. The daemon cursor layer placed the pointer by the 1920x1080 session scale instead of the
 *   window's, so the visible pointer stopped about two thirds of the way across and down while the game
 *   already had it at its bottom-right corner, and menu items below that point (Settings) couldn't be
 *   reached. The composite cursor is drawn by gamescope at the window's scale.
 * - Movies play through DirectShow, whose video renderer draws with Wine's ddraw/wined3d (DXVK only
 *   replaces the game's d3d11). On wined3d's default OpenGL renderer the first movie spent about half
 *   a second on the game's main thread creating zink GL contexts; wined3d's Vulkan renderer goes to
 *   the driver directly.
 * - That Vulkan swapchain needs VK_FORMAT_B8G8R8A8_UNORM (ddraw's 32-bit B8G8R8X8 back buffer). On
 *   devices whose gndrm scan-out layout is RGBA (Android 16 with a GLES render engine) gn-vkshim offers
 *   the guest only R8G8B8A8_UNORM unless GN_VKSHIM_ALLOW_BGRA=1, so wined3d failed with "Failed to find
 *   Vulkan swapchain format for WINED3DFMT_B8G8R8X8_UNORM", and its wined3d_cs thread then page-faulted
 *   at 0x48 when the first movie started. With the switch the shim also offers B8G8R8A8_UNORM and
 *   declares those swapchains to gamescope as AR24, which gamescope samples.
 */
val STEAM_Fix_803600: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "803600",
    fixes = listOf(
        ContainerSettingDefaultFix.gamescopeCompositeCursor(true),
        WineAppDefaultsFix("disgaea5.exe", "Direct3D", mapOf("renderer" to "vulkan")),
        WineEnvVarFix(mapOf("GN_VKSHIM_ALLOW_BGRA" to "1")),
    ),
)
