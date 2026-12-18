package app.gamenative.gamefixes

import java.io.File

/**
 * Finds [relativePath] under [root] matching each folder and file name without regard to case, as Windows does:
 * a game's files can sit on disk as GameData/System/Engine.dll or gamedata/system/engine.dll alike.
 */
internal fun resolveIgnoringCase(root: File, relativePath: String): File? {
    var current = root
    for (segment in relativePath.split('/', '\\').filter { it.isNotEmpty() }) {
        val exact = File(current, segment)
        current = if (exact.exists()) {
            exact
        } else {
            current.listFiles()?.firstOrNull { it.name.equals(segment, ignoreCase = true) } ?: return null
        }
    }
    return current.takeIf { it.isFile }
}
