// Engineered by uncoalesced
package com.uncoalesced.stickykeys

import android.app.Application
import android.content.ComponentCallbacks2
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.uncoalesced.stickykeys.stickercore.segmentation.OnnxSubjectSegmenter
import com.uncoalesced.stickykeys.transfer.migration.StagedRestore
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class StickyKeysApplication :
    Application(),
    Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

    @Inject
    lateinit var onnxSubjectSegmenter: OnnxSubjectSegmenter

    override val workManagerConfiguration: Configuration
        get() =
            Configuration
                .Builder()
                .setWorkerFactory(workerFactory)
                .build()

    /**
     * A received transfer is moved into place here: after the base context exists, before
     * onCreate builds Hilt and with it Room and the preferences the swap replaces.
     */
    override fun attachBaseContext(base: Context) {
        super.attachBaseContext(base)
        StagedRestore.apply(base.dataDir, base.filesDir)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN &&
            ::onnxSubjectSegmenter.isInitialized
        ) {
            onnxSubjectSegmenter.releaseIfIdle()
        }
    }

    override fun onLowMemory() {
        super.onLowMemory()
        if (::onnxSubjectSegmenter.isInitialized) {
            onnxSubjectSegmenter.releaseIfIdle()
        }
    }
}
