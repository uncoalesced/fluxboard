// Engineered by uncoalesced
package com.uncoalesced.stickykeys.di

import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceDownloadBridge
import com.uncoalesced.stickykeys.voice.WorkManagerVoiceDownloadBridge
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class VoiceAppModule {
    @Binds
    @Singleton
    abstract fun bindVoiceDownloadBridge(impl: WorkManagerVoiceDownloadBridge): VoiceDownloadBridge
}
