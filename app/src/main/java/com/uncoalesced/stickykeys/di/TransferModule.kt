// Engineered by uncoalesced
package com.uncoalesced.stickykeys.di

import androidx.room.RoomDatabase
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardDatabase
import com.uncoalesced.stickykeys.stickercore.data.local.StickyKeysDatabase
import com.uncoalesced.stickykeys.transfer.migration.DatabaseCheckpoint
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
object TransferModule {
    /**
     * Checkpoints through Room's open connection. `transfer` cannot see either database (app
     * depends on it, not the reverse), so the binding lives here.
     */
    @Provides
    fun provideDatabaseCheckpoint(
        stickers: StickyKeysDatabase,
        keyboard: KeyboardDatabase,
    ): DatabaseCheckpoint =
        DatabaseCheckpoint { name ->
            val database: RoomDatabase =
                when (name) {
                    "stickykeys_db" -> stickers
                    "keyboard_database" -> keyboard
                    else -> return@DatabaseCheckpoint false
                }
            // Returns (busy, log frames, frames checkpointed); busy 0 means every frame of the
            // log reached the main file and TRUNCATE emptied it.
            database.openHelper.writableDatabase
                .query("PRAGMA wal_checkpoint(TRUNCATE)")
                .use { it.moveToFirst() && it.getInt(0) == 0 }
        }
}
