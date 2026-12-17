// Engineered by uncoalesced
package com.uncoalesced.stickykeys

import android.app.Application
import android.content.Context
import androidx.hilt.work.HiltWorkerFactory
import androidx.work.Configuration
import com.uncoalesced.stickykeys.transfer.migration.StagedRestore
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject

@HiltAndroidApp
class StickyKeysApplication :
    Application(),
    Configuration.Provider {
    @Inject
    lateinit var workerFactory: HiltWorkerFactory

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
}
