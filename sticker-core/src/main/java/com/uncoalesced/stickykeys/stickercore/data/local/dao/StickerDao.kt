// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.uncoalesced.stickykeys.stickercore.data.local.entity.StickerEntity
import kotlinx.coroutines.flow.Flow

// Kept non-suspend intentionally: Room 2.6.1 + KSP2 fails with "unexpected jvm signature V" on
// suspend DAO methods returning Unit; StickerRepositoryImpl runs every call on Dispatchers.IO.
@Dao
interface StickerDao {
    @Query("SELECT * FROM stickers ORDER BY createdAt DESC")
    fun getAllStickers(): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers WHERE id = :id")
    fun getStickerById(id: String): StickerEntity?

    @Query("SELECT * FROM stickers WHERE categoryId = :categoryId ORDER BY createdAt DESC")
    fun getStickersByCategory(categoryId: String): Flow<List<StickerEntity>>

    @Query("SELECT * FROM stickers WHERE isFavourite = 1 ORDER BY createdAt DESC")
    fun getFavouriteStickers(): Flow<List<StickerEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertSticker(sticker: StickerEntity)

    @Update
    fun updateSticker(sticker: StickerEntity)

    @Query("UPDATE stickers SET categoryId = NULL WHERE categoryId = :categoryId")
    fun clearCategoryForStickers(categoryId: String)

    @Query("DELETE FROM stickers WHERE id = :id")
    fun deleteStickerById(id: String)
}
