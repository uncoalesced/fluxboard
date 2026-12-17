// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.di

import android.content.Context
import androidx.room.Room
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardDatabase
import com.uncoalesced.stickykeys.keyboardcore.data.local.KeyboardPreferences
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.ClipboardDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalBigramDao
import com.uncoalesced.stickykeys.keyboardcore.data.local.dao.PersonalDictionaryDao
import com.uncoalesced.stickykeys.keyboardcore.domain.engine.PersonalLearningEngine
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
object KeyboardDatabaseModule {
    @Provides
    @Singleton
    fun provideKeyboardDatabase(
        @ApplicationContext context: Context,
    ): KeyboardDatabase =
        Room
            .databaseBuilder(
                context,
                KeyboardDatabase::class.java,
                "keyboard_database",
            ).addMigrations(*KeyboardDatabase.MIGRATIONS)
            .build()

    @Provides
    fun providePersonalDictionaryDao(database: KeyboardDatabase): PersonalDictionaryDao =
        database.personalDictionaryDao()

    @Provides
    fun providePersonalBigramDao(database: KeyboardDatabase): PersonalBigramDao =
        database.personalBigramDao()

    @Provides
    fun provideClipboardDao(database: KeyboardDatabase): ClipboardDao = database.clipboardDao()

    @Provides
    @Singleton
    fun providePersonalLearningEngine(
        @ApplicationContext context: Context,
        personalDao: PersonalDictionaryDao,
        personalBigramDao: PersonalBigramDao,
        keyboardPreferences: KeyboardPreferences,
    ): PersonalLearningEngine =
        PersonalLearningEngine(
            personalDao = personalDao,
            personalBigramDao = personalBigramDao,
            keyboardPreferences = keyboardPreferences,
            stateDir = context.filesDir,
        )
}
