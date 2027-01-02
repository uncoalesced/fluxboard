// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalBigramDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalDictionaryDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.ClipboardEntryEntity
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalBigramEntity
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalWordEntity

@Database(
    entities = [
        PersonalWordEntity::class,
        ClipboardEntryEntity::class,
        PersonalBigramEntity::class,
    ],
    version = 4,
    exportSchema = true,
)
abstract class KeyboardDatabase : RoomDatabase() {
    abstract fun personalDictionaryDao(): PersonalDictionaryDao

    abstract fun personalBigramDao(): PersonalBigramDao

    abstract fun clipboardDao(): ClipboardDao

    companion object {
        /**
         * Every upgrade path, in order. Kept here rather than in the DI module so a test can run
         * them against a real old database: there is deliberately no destructive fallback, since
         * that would wipe learned words, so a broken migration crashes every upgrading user.
         */
        val MIGRATIONS: Array<Migration> =
            arrayOf(
                object : Migration(1, 2) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE TABLE IF NOT EXISTS `clipboard_entries` " +
                                "(`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                                "`text` TEXT NOT NULL, `timestamp` INTEGER NOT NULL)",
                        )
                    }
                },
                object : Migration(2, 3) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS `personal_bigrams` (
                                `previousWord` TEXT NOT NULL,
                                `nextWord` TEXT NOT NULL,
                                `count` INTEGER NOT NULL,
                                `lastUsedTimestamp` INTEGER NOT NULL,
                                PRIMARY KEY(`previousWord`, `nextWord`)
                            )
                            """.trimIndent(),
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_personal_bigrams_previousWord` " +
                                "ON `personal_bigrams` (`previousWord`)",
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS " +
                                "`index_personal_bigrams_lastUsedTimestamp` " +
                                "ON `personal_bigrams` (`lastUsedTimestamp`)",
                        )
                    }
                },
                object : Migration(3, 4) {
                    override fun migrate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_clipboard_entries_timestamp` " +
                                "ON `clipboard_entries` (`timestamp`)",
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS `index_personal_dictionary_frequency` " +
                                "ON `personal_dictionary` (`frequency`)",
                        )
                        db.execSQL(
                            "CREATE INDEX IF NOT EXISTS " +
                                "`index_personal_dictionary_lastUsedTimestamp` " +
                                "ON `personal_dictionary` (`lastUsedTimestamp`)",
                        )
                    }
                },
            )
    }
}
