// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.data.local.entity

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "personal_dictionary",
    indices = [
        Index(value = ["frequency"]),
        Index(value = ["lastUsedTimestamp"]),
    ],
)
data class PersonalWordEntity(
    @PrimaryKey
    val word: String,
    val frequency: Int,
    val lastUsedTimestamp: Long,
)
