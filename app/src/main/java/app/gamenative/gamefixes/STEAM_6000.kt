package app.gamenative.gamefixes

import app.gamenative.data.GameSource

/**
 * STAR WARS Republic Commando (Steam)
 *
 * The first level crashed on its first frame with "General protection fault" in RenderLevel: a read
 * of address 0x10 at Engine.dll+0x1DBD6F, where RenderLevel walks ULevel's dynamic projector list
 * (ULevel+0x1108) and reads each entry's expiry time (FProjectorRenderInfo+0x10).
 * AProjector::Update adds the projector's RenderInfo to that list even when it is null, which it is
 * whenever AProjector::Attach returned early without creating one. The null entry then crashes the
 * renderer. Retargeting Update's existing null check (`test ecx,ecx / je`) past the AddItem call
 * keeps null entries out of the list. A projector with no render info has nothing to draw.
 */
val STEAM_Fix_6000: KeyedGameFix = KeyedCompositeGameFix(
    gameSource = GameSource.STEAM,
    gameId = "6000",
    fixes = listOf(
        BinaryPatchFix(
            targetRelativePath = "GameData/System/Engine.dll",
            expectedFileLength = 4_829_184L,
            patches = listOf(
                BinaryPatch(
                    offset = 0x1a14a3L,
                    original = byteArrayOf(0x85.toByte(), 0xC9.toByte(), 0x8D.toByte(), 0xBE.toByte(), 0x8C.toByte(), 0x03, 0x00, 0x00, 0x74, 0x08),
                    replacement = byteArrayOf(0x85.toByte(), 0xC9.toByte(), 0x8D.toByte(), 0xBE.toByte(), 0x8C.toByte(), 0x03, 0x00, 0x00, 0x74, 0x1A),
                ),
            ),
        ),
    ),
)
