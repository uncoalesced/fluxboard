// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

/**
 * What a migration carries, as paths relative to the app's data directory.
 *
 * One table for both ends: the sender packs exactly these and the receiver stages nothing
 * else, so an entry a modified sender adds (another prefs file, a file the restore would then
 * move into place) is dropped at the boundary instead of trusted. The zip-slip guard in
 * [MigrationPackager.resolveWithinBase] still applies on top of this.
 */
internal object TransferPaths {
    val DATABASES = listOf("stickykeys_db", "keyboard_database")

    /** Settings. typing_stats is left behind on purpose: it describes this phone's typing. */
    val PREFS = listOf("app_preferences.xml", "keyboard_preferences.xml")

    /** Folders under filesDir sent whole. None of them has subfolders. */
    val FILE_DIRS =
        listOf("stickers", "stickers_thumbnails", "themes", "layouts", "theme_backgrounds")

    /** The learned typing profile. Must match keyboard-core's BloomStateFiles names. */
    val FILES =
        listOf(
            "bloom_profile.bin",
            "bloom_tap_profile.bin",
            "bloom_user_memory.bin",
            "bloom_style_v2.bin",
        )

    /** True when [entry] is a path this transfer may write. */
    fun isAllowed(entry: String): Boolean {
        val parts = entry.split('/')
        return when {
            parts.size == 2 && parts[0] == "databases" -> parts[1] in DATABASES
            parts.size == 2 && parts[0] == "shared_prefs" -> parts[1] in PREFS
            parts.size == 2 && parts[0] == "files" -> parts[1] in FILES
            parts.size == 3 && parts[0] == "files" ->
                parts[1] in FILE_DIRS && isPlainName(parts[2])
            else -> false
        }
    }

    /** A leftover from an interrupted atomic write is never worth sending or restoring. */
    fun isPlainName(name: String): Boolean =
        name.isNotEmpty() &&
            name != "." &&
            name != ".." &&
            '\\' !in name &&
            !name.endsWith(".tmp")
}
