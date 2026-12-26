package app.gamenative.battlenet

import com.google.protobuf.CodedInputStream
import com.google.protobuf.WireFormat
import java.io.File
import timber.log.Timber

/** Reads Battle.net's own list of installed games (ProgramData/Battle.net/Agent/product.db, a protobuf file). */
object BattleNetProductDb {
    const val PATH = "drive_c/ProgramData/Battle.net/Agent/product.db"

    /** Entries for the launcher and its updater. */
    private val NOT_GAMES = setOf("agent", "agent_beta", "bna", "battle.net", "")

    data class Entry(
        val uid: String,
        val productCode: String,
        /** Windows path. */
        val installPath: String,
        val installed: Boolean,
        val playable: Boolean,
        val version: String,
    )

    fun read(file: File): List<Entry> {
        if (!file.isFile) return emptyList()
        return try {
            parse(file.readBytes())
        } catch (e: Exception) {
            // Battle.net may be rewriting it right now
            Timber.tag("BattleNet").w(e, "Could not read product.db")
            emptyList()
        }
    }

    fun parse(bytes: ByteArray): List<Entry> {
        val entries = mutableListOf<Entry>()
        forEachField(bytes) { field, input ->
            if (field == 1) entries += parseInstall(input.readByteArray()) else return@forEachField false
            true
        }
        return entries.filter { it.productCode.lowercase() !in NOT_GAMES && it.installPath.isNotBlank() }
    }

    private fun parseInstall(bytes: ByteArray): Entry {
        var uid = ""
        var code = ""
        var path = ""
        var installed = false
        var playable = false
        var version = ""
        forEachField(bytes) { field, input ->
            when (field) {
                1 -> uid = input.readString()
                2 -> code = input.readString()
                3 -> forEachField(input.readByteArray()) { setting, settings ->
                    if (setting == 1) path = settings.readString() else return@forEachField false
                    true
                }
                4 -> forEachField(input.readByteArray()) { state, states ->
                    if (state != 1) return@forEachField false
                    forEachField(states.readByteArray()) { base, values ->
                        when (base) {
                            1 -> installed = values.readBool()
                            2 -> playable = values.readBool()
                            7 -> version = values.readString()
                            else -> return@forEachField false
                        }
                        true
                    }
                    true
                }
                else -> return@forEachField false
            }
            true
        }
        return Entry(uid, code.ifEmpty { uid }, path, installed, playable, version)
    }

    /** [read] returns false for a field it did not read. */
    private fun forEachField(bytes: ByteArray, read: (field: Int, input: CodedInputStream) -> Boolean) {
        val input = CodedInputStream.newInstance(bytes)
        while (true) {
            val tag = input.readTag()
            if (tag == 0) return
            if (!read(WireFormat.getTagFieldNumber(tag), input)) input.skipField(tag)
        }
    }
}
