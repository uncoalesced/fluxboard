// Engineered by uncoalesced
package com.uncoalesced.stickykeys.di

import com.uncoalesced.stickykeys.segmentation.WorkManagerSegmentationDownloadBridge
import com.uncoalesced.stickykeys.stickercore.segmentation.SegmentationDownloadBridge
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import javax.inject.Singleton

@Module
@InstallIn(SingletonComponent::class)
abstract class SegmentationAppModule {
    @Binds
    @Singleton
    abstract fun bindSegmentationDownloadBridge(
        impl: WorkManagerSegmentationDownloadBridge,
    ): SegmentationDownloadBridge
}
