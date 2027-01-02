// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.data.local

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalBigramEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Upgrades a real version-1 database file through [KeyboardDatabase.MIGRATIONS].
 *
 * Opening it makes Room run every migration and then compare each table against the entities,
 * throwing on any difference. Schemas 1 and 2 were never exported, so MigrationTestHelper cannot
 * build the old file; version 1 held only `personal_dictionary`, which is written here by hand.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], manifest = Config.NONE)
class KeyboardDatabaseMigrationTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val name = "migration-test.db"

    @After
    fun tearDown() {
        context.deleteDatabase(name)
    }

    @Test
    fun `a version 1 database upgrades to the current schema and keeps its words`() {
        context.deleteDatabase(name)
        val file = context.getDatabasePath(name)
        file.parentFile?.mkdirs()
        SQLiteDatabase.openOrCreateDatabase(file, null).use { db ->
            db.execSQL(
                "CREATE TABLE `personal_dictionary` (`word` TEXT NOT NULL, " +
                    "`frequency` INTEGER NOT NULL, `lastUsedTimestamp` INTEGER NOT NULL, " +
                    "PRIMARY KEY(`word`))",
            )
            db.execSQL("INSERT INTO personal_dictionary VALUES ('fluxboard', 7, 1)")
            db.version = 1
        }

        val room =
            Room
                .databaseBuilder(context, KeyboardDatabase::class.java, name)
                .addMigrations(*KeyboardDatabase.MIGRATIONS)
                .allowMainThreadQueries()
                .build()
        try {
            assertEquals(7, room.personalDictionaryDao().getWord("fluxboard")?.frequency)
            room.personalBigramDao().upsertBigram(PersonalBigramEntity("open", "fluxboard", 1, 1))
            assertEquals(1, room.personalBigramDao().getAllRecent(10).size)

            val indexNames = mutableSetOf<String>()
            room.openHelper.readableDatabase
                .query("SELECT name FROM sqlite_master WHERE type = 'index'")
                .use { cursor ->
                    while (cursor.moveToNext()) {
                        indexNames.add(cursor.getString(0))
                    }
                }
            assertTrue("index_clipboard_entries_timestamp" in indexNames)
            assertTrue("index_personal_dictionary_frequency" in indexNames)
            assertTrue("index_personal_dictionary_lastUsedTimestamp" in indexNames)
        } finally {
            room.close()
        }
    }
}
