// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.di

import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadBridge
import dagger.BindsOptionalOf
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceModule {
    @BindsOptionalOf
    abstract fun bindVoiceDownloadBridge(): VoiceDownloadBridge
}
