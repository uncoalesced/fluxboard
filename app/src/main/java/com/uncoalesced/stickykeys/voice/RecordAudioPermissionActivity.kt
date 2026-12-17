// Engineered by uncoalesced
package com.uncoalesced.stickykeys.voice

import android.Manifest
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts

/**
 * Minimal trampoline Activity launched from the IME only when the user taps the mic button
 * without [Manifest.permission.RECORD_AUDIO] already granted. Finishes immediately after
 * the system permission dialog resolves so no UI stays on the back stack.
 */
class RecordAudioPermissionActivity : ComponentActivity() {
    private val launcher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) {
            finish()
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) {
            launcher.launch(Manifest.permission.RECORD_AUDIO)
        }
    }
}
