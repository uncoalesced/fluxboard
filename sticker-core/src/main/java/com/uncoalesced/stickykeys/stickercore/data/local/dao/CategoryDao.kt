// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
import com.uncoalesced.stickykeys.stickercore.data.local.entity.CategoryEntity
import kotlinx.coroutines.flow.Flow

// Kept non-suspend intentionally: Room 2.6.1 + KSP2 fails with "unexpected jvm signature V" on
// suspend DAO methods returning Unit; StickerRepositoryImpl runs every call on Dispatchers.IO.
@Dao
interface CategoryDao {
    @Query("SELECT * FROM categories ORDER BY sortOrder ASC")
    fun getAllCategories(): Flow<List<CategoryEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertCategory(category: CategoryEntity)

    @Query("UPDATE stickers SET categoryId = NULL WHERE categoryId = :categoryId")
    fun clearCategoryForStickers(categoryId: String)

    @Query("DELETE FROM categories WHERE id = :id")
    fun deleteCategoryById(id: String)

    @Transaction
    fun deleteCategoryAtomically(id: String) {
        clearCategoryForStickers(id)
        deleteCategoryById(id)
    }
}
