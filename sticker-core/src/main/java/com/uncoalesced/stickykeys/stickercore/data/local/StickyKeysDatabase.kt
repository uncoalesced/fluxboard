// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.local

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.uncoalesced.stickykeys.stickercore.data.local.dao.CategoryDao
import com.uncoalesced.stickykeys.stickercore.data.local.dao.StickerDao
import com.uncoalesced.stickykeys.stickercore.data.local.entity.CategoryEntity
import com.uncoalesced.stickykeys.stickercore.data.local.entity.PackEntity
import com.uncoalesced.stickykeys.stickercore.data.local.entity.StickerEntity

// PackEntity has no DAO and nothing reads it: packs were replaced by categories.
// It stays in the entity list so schema v2 stays an additive index migration.
// StickerEntity.packId is likewise always null.
@Database(
    entities = [StickerEntity::class, PackEntity::class, CategoryEntity::class],
    version = 2,
    exportSchema = true,
)
abstract class StickyKeysDatabase : RoomDatabase() {
    abstract fun stickerDao(): StickerDao

    abstract fun categoryDao(): CategoryDao

    companion object {
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override fun migrate(db: SupportSQLiteDatabase) {
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_stickers_categoryId_createdAt` " +
                            "ON `stickers` (`categoryId`, `createdAt`)",
                    )
                    db.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_stickers_isFavourite_createdAt` " +
                            "ON `stickers` (`isFavourite`, `createdAt`)",
                    )
                }
            }
    }
}
