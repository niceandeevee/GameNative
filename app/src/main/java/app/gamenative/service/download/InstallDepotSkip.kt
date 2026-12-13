package app.gamenative.service.download

/**
 * The depots an INSTALL may skip because the app's record lists them as downloaded. The record only
 * counts while the install is complete on disk: games that share a folder (Black Ops II multiplayer
 * and zombies) each keep their own record, so uninstalling one deletes the folder under the other,
 * whose record still lists every depot. Trusting it then selected nothing and the reinstall did
 * nothing at all.
 */
internal fun depotsToSkipForInstall(
    mode: SteamDownloadMode,
    recordedDepots: Collection<Int>?,
    installCompleteOnDisk: Boolean,
): Set<Int> =
    if (mode == SteamDownloadMode.INSTALL && installCompleteOnDisk) recordedDepots.orEmpty().toSet() else emptySet()
