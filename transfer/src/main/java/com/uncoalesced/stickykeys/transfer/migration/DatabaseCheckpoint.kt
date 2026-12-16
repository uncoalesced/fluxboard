// Engineered by uncoalesced
package com.uncoalesced.stickykeys.transfer.migration

/**
 * Copies a database's write-ahead log back into its main file, through the connection the app
 * already holds, so the main file alone is a complete copy.
 *
 * A second, raw connection opened for this (what the packager used to do) runs beside Room's
 * own and can neither see its locks nor stop its writes. Bound in `app`, the only module that
 * can see both databases.
 */
fun interface DatabaseCheckpoint {
    /** Returns false when the log could not be fully copied back. */
    fun checkpoint(databaseName: String): Boolean
}
