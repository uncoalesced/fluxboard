// Engineered by uncoalesced
package com.uncoalesced.stickykeys.app

import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.uncoalesced.stickykeys.R
import com.uncoalesced.stickykeys.stickercore.domain.model.Sticker
import com.uncoalesced.stickykeys.stickercore.domain.repository.StickerRepository
import com.uncoalesced.stickykeys.transfer.migration.StickerTransferService
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID
import javax.inject.Inject

@AndroidEntryPoint
class LinkReceiverActivity : ComponentActivity() {
    @Inject lateinit var transferService: StickerTransferService

    @Inject lateinit var repository: StickerRepository

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        val uri = intent.data
        if (uri == null || uri.host != "stickykeys.app") {
            finish()
            return
        }

        val linkUrl = uri.toString()

        setContent {
            var progressText by remember { mutableStateOf("Connecting to sender...") }
            var isError by remember { mutableStateOf(false) }

            LaunchedEffect(Unit) {
                try {
                    val stickerId = UUID.randomUUID().toString()
                    val tempFile = File(cacheDir, "$stickerId.tmp")

                    progressText = "Downloading sticker..."
                    transferService.receiveSticker(linkUrl, tempFile)

                    progressText = "Importing sticker..."
                    importSticker(stickerId, tempFile)

                    Toast
                        .makeText(
                            this@LinkReceiverActivity,
                            "Sticker imported successfully!",
                            Toast.LENGTH_LONG,
                        ).show()
                    finish()
                } catch (e: Exception) {
                    isError = true
                    progressText = "Failed to download sticker: ${e.message}"
                }
            }

            MaterialTheme {
                Surface(modifier = Modifier.fillMaxSize()) {
                    Column(
                        modifier = Modifier.fillMaxSize().padding(32.dp),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        if (!isError) {
                            CircularProgressIndicator()
                            Spacer(modifier = Modifier.height(16.dp))
                        }
                        Text(progressText)
                        if (isError) {
                            Spacer(modifier = Modifier.height(16.dp))
                            Button(onClick = { finish() }) {
                                Text(stringResource(R.string.text_close))
                            }
                        }
                    }
                }
            }
        }
    }

    private suspend fun importSticker(
        id: String,
        tempFile: File,
    ) = withContext(Dispatchers.IO) {
        try {
            val bytes = tempFile.readBytes()
            val detectedMime = sniffImageMimeType(bytes)
            // The received payload is a single image; reuse it as its own thumbnail
            // until a dedicated thumbnail is generated for received stickers.
            val sticker =
                Sticker(
                    id = id,
                    packId = null,
                    // Uncategorized on arrival; the user can file it from the library.
                    categoryId = null,
                    isFavourite = false,
                    createdAt = System.currentTimeMillis(),
                    mimeType = detectedMime,
                    file = File(""),
                    thumbnailFile = File(""),
                )
            // The repository owns both the on-disk write and the DB row -- nothing
            // above it touches StickerFileManager or the DAOs directly.
            repository.saveSticker(sticker, bytes, bytes)
        } finally {
            tempFile.delete()
        }
    }

    private fun sniffImageMimeType(bytes: ByteArray): String =
        when {
            bytes.size >= 6 &&
                bytes[0] == 'G'.code.toByte() &&
                bytes[1] == 'I'.code.toByte() &&
                bytes[2] == 'F'.code.toByte() -> "image/gif"
            bytes.size >= 8 &&
                bytes[0] == 0x89.toByte() &&
                bytes[1] == 'P'.code.toByte() &&
                bytes[2] == 'N'.code.toByte() &&
                bytes[3] == 'G'.code.toByte() -> "image/png"
            bytes.size >= 3 &&
                bytes[0] == 0xFF.toByte() &&
                bytes[1] == 0xD8.toByte() &&
                bytes[2] == 0xFF.toByte() -> "image/jpeg"
            else -> "image/webp"
        }
}
