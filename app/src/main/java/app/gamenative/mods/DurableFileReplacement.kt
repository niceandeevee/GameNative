package app.gamenative.mods

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal fun replaceWithPreparedFile(source: File, target: File) {
    try {
        Files.move(
            source.toPath(),
            target.toPath(),
            StandardCopyOption.ATOMIC_MOVE,
            StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (atomicFailure: Throwable) {
        try {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        } catch (replacementFailure: Throwable) {
            replacementFailure.addSuppressed(atomicFailure)
            throw replacementFailure
        }
    }
}
