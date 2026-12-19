package app.gamenative.data

import androidx.room.ColumnInfo

/** The few steam_app columns PICS sync needs to decide whether a row must be rewritten. */
data class SteamAppPicsState(
    @ColumnInfo("id")
    val id: Int,
    @ColumnInfo("package_id")
    val packageId: Int,
    @ColumnInfo("last_change_number")
    val lastChangeNumber: Int,
    @ColumnInfo("ufs_parse_version")
    val ufsParseVersion: Int,
)
