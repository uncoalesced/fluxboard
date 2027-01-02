// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.data.local.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.uncoalesced.stickykeys.keyboardcore.data.local.entity.PersonalWordEntity

@Dao
interface PersonalDictionaryDao {
    @Query(
        "SELECT * FROM personal_dictionary " +
            "WHERE word GLOB :prefix || '*' ORDER BY frequency DESC LIMIT :limit",
    )
    fun getSuggestionsForPrefix(
        prefix: String,
        limit: Int,
    ): List<PersonalWordEntity>

    /** The words used at least [minFrequency] times, commonest first. */
    @Query(
        "SELECT * FROM personal_dictionary WHERE frequency >= :minFrequency ORDER BY frequency DESC LIMIT :limit",
    )
    fun getFrequentWords(
        minFrequency: Int,
        limit: Int,
    ): List<PersonalWordEntity>

    @Query("SELECT * FROM personal_dictionary WHERE word = :word LIMIT 1")
    fun getWord(word: String): PersonalWordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    fun insertOrUpdate(word: PersonalWordEntity)

    @Query("SELECT * FROM personal_dictionary ORDER BY frequency DESC LIMIT :limit")
    fun getAll(limit: Int): List<PersonalWordEntity>

    @Query("DELETE FROM personal_dictionary WHERE word = :word")
    fun deleteWord(word: String): Int

    /**
     * Idle words fade rather than vanish. Only one-off words (frequency below 2) are deleted
     * here; [halveIdleEntries] halves the rest. Deleting every idle word meant a surname typed
     * 200 times was gone after 31 quiet days, and autocorrect started "fixing" it again.
     */
    @Query(
        "DELETE FROM personal_dictionary " +
            "WHERE lastUsedTimestamp < :cutoffTimestamp AND frequency < 2",
    )
    fun pruneOldEntries(cutoffTimestamp: Long): Int

    /** Halves idle words and restarts their idle clock, so the next halving is a period away. */
    @Query(
        "UPDATE personal_dictionary SET frequency = frequency / 2, lastUsedTimestamp = :now " +
            "WHERE lastUsedTimestamp < :cutoffTimestamp",
    )
    fun halveIdleEntries(
        cutoffTimestamp: Long,
        now: Long,
    ): Int

    @Query("DELETE FROM personal_dictionary")
    fun clear(): Int
}
