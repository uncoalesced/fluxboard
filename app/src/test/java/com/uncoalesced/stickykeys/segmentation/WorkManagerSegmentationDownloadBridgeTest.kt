// Engineered by uncoalesced
package com.uncoalesced.stickykeys.segmentation

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.workDataOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.UUID

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class WorkManagerSegmentationDownloadBridgeTest {
    private fun workInfo(
        id: UUID,
        state: WorkInfo.State,
        outputData: Data = Data.EMPTY,
        progress: Data = Data.EMPTY,
    ): WorkInfo =
        WorkInfo(
            id = id,
            state = state,
            tags = emptySet(),
            outputData = outputData,
            progress = progress,
            runAttemptCount = 0,
            generation = 0,
        )

    @Test
    fun `terminal FAILED state clears activeWorkIds so stale error never replays`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val bridge = WorkManagerSegmentationDownloadBridge(ctx)
        val failedId = UUID.randomUUID()

        // Without an active in-process request, stale FAILED history is ignored.
        val stale =
            bridge.mapWorkInfosToProgress(
                modelId = "seg-studio",
                infos =
                    listOf(
                        workInfo(
                            id = failedId,
                            state = WorkInfo.State.FAILED,
                            outputData =
                                workDataOf(
                                    SegmentationModelDownloadWorker.KEY_ERROR to "Old error",
                                ),
                        ),
                    ),
            )
        assertFalse(stale.isRunning)
        assertNull(stale.errorMessage)
        assertEquals(0, stale.progressPercent)

        // Terminal SUCCEEDED reports 100% and not running.
        val done =
            bridge.mapWorkInfosToProgress(
                modelId = "seg-studio",
                infos = listOf(workInfo(id = UUID.randomUUID(), state = WorkInfo.State.SUCCEEDED)),
            )
        assertFalse(done.isRunning)
        assertEquals(100, done.progressPercent)
        assertNull(done.errorMessage)
    }
}
