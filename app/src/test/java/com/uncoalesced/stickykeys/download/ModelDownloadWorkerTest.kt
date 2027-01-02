// Engineered by uncoalesced
package com.uncoalesced.stickykeys.download

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Data
import androidx.work.WorkInfo
import androidx.work.workDataOf
import com.uncoalesced.stickykeys.keyboardcore.voice.VoiceModelManifest
import com.uncoalesced.stickykeys.voice.VoiceDownloadPolicy
import com.uncoalesced.stickykeys.voice.VoiceModelDownloadWorker
import com.uncoalesced.stickykeys.voice.WorkManagerVoiceDownloadBridge
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.SocketException
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class ModelDownloadWorkerTest {
    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun `http 206 partial resume appends remaining bytes and verifies sha256`() =
        runBlocking {
            val payload = "fluxboard-resumed-model-payload-0123456789".toByteArray()
            val prefixLen = 10
            val expectedHash = sha256(payload)
            var seenRangeHeader: String? = null

            withLocalServer(
                handler = { req ->
                    seenRangeHeader = req.headers["range"]
                    HttpTestResponse(
                        statusCode = 206,
                        statusText = "Partial Content",
                        body = payload.copyOfRange(prefixLen, payload.size),
                    )
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("resume_stage")
                val finalFile = File(stagingDir, "model.ort")
                val partFile = File(stagingDir, "model.ort.part")
                partFile.writeBytes(payload.copyOfRange(0, prefixLen))

                ValidatedModelDownloader.downloadAndVerifyFile(
                    localName = "model.ort",
                    releaseAssetName = "model.ort",
                    expectedSizeBytes = payload.size.toLong(),
                    expectedSha256 = expectedHash,
                    initialUrl = "$baseUrl/model.ort",
                    finalFile = finalFile,
                    partFile = partFile,
                    isAllowedInitialUrl = { it.startsWith(baseUrl) },
                    isAllowedRedirectUrl = { it.startsWith(baseUrl) },
                )

                assertEquals("bytes=$prefixLen-", seenRangeHeader)
                assertTrue(finalFile.isFile)
                assertFalse(partFile.exists())
                assertArrayEquals(payload, finalFile.readBytes())
            }
        }

    @Test
    fun `disallowed redirect host throws CorruptDownloadException`() =
        runBlocking {
            withLocalServer(
                handler = {
                    HttpTestResponse(
                        statusCode = 302,
                        statusText = "Found",
                        headers = mapOf("Location" to "https://evil.example/model.ort"),
                        body = ByteArray(0),
                    )
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("redirect_stage")
                val finalFile = File(stagingDir, "model.ort")
                val partFile = File(stagingDir, "model.ort.part")

                try {
                    ValidatedModelDownloader.downloadAndVerifyFile(
                        localName = "model.ort",
                        releaseAssetName = "model.ort",
                        expectedSizeBytes = 16L,
                        expectedSha256 = "0".repeat(64),
                        initialUrl = "$baseUrl/model.ort",
                        finalFile = finalFile,
                        partFile = partFile,
                        isAllowedInitialUrl = { it.startsWith(baseUrl) },
                        isAllowedRedirectUrl = VoiceDownloadPolicy::isAllowedRedirectUrl,
                    )
                    fail("Expected CorruptDownloadException for disallowed redirect host")
                } catch (_: CorruptDownloadException) {
                    // Expected
                }
                assertFalse(finalFile.exists())
                assertFalse(partFile.exists())
            }
        }

    @Test
    fun `oversized stream aborts with CorruptDownloadException and deletes part file`() =
        runBlocking {
            val expectedPayload = "exact-12-byt".toByteArray()
            val oversizedPayload = "exact-12-byt-extra-overflow-bytes".toByteArray()

            withLocalServer(
                handler = {
                    HttpTestResponse(
                        statusCode = 200,
                        statusText = "OK",
                        body = oversizedPayload,
                    )
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("oversize_stage")
                val finalFile = File(stagingDir, "model.ort")
                val partFile = File(stagingDir, "model.ort.part")

                try {
                    ValidatedModelDownloader.downloadAndVerifyFile(
                        localName = "model.ort",
                        releaseAssetName = "model.ort",
                        expectedSizeBytes = expectedPayload.size.toLong(),
                        expectedSha256 = sha256(expectedPayload),
                        initialUrl = "$baseUrl/model.ort",
                        finalFile = finalFile,
                        partFile = partFile,
                        isAllowedInitialUrl = { it.startsWith(baseUrl) },
                        isAllowedRedirectUrl = { it.startsWith(baseUrl) },
                    )
                    fail("Expected CorruptDownloadException for oversized stream")
                } catch (_: CorruptDownloadException) {
                    // Expected
                }
                assertFalse(finalFile.exists())
                assertFalse(partFile.exists())
            }
        }

    @Test
    fun `sha256 mismatch throws CorruptDownloadException and removes part file`() =
        runBlocking {
            val servedPayload = "tampered-payload-bytes".toByteArray()
            val wrongSha = "f".repeat(64)

            withLocalServer(
                handler = {
                    HttpTestResponse(
                        statusCode = 200,
                        statusText = "OK",
                        body = servedPayload,
                    )
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("sha_stage")
                val finalFile = File(stagingDir, "model.ort")
                val partFile = File(stagingDir, "model.ort.part")

                try {
                    ValidatedModelDownloader.downloadAndVerifyFile(
                        localName = "model.ort",
                        releaseAssetName = "model.ort",
                        expectedSizeBytes = servedPayload.size.toLong(),
                        expectedSha256 = wrongSha,
                        initialUrl = "$baseUrl/model.ort",
                        finalFile = finalFile,
                        partFile = partFile,
                        isAllowedInitialUrl = { it.startsWith(baseUrl) },
                        isAllowedRedirectUrl = { it.startsWith(baseUrl) },
                    )
                    fail("Expected CorruptDownloadException for SHA-256 mismatch")
                } catch (_: CorruptDownloadException) {
                    // Expected
                }
                assertFalse(finalFile.exists())
                assertFalse(partFile.exists())
            }
        }

    @Test
    fun `http 404 falls back to validated fallbackUrl and completes download`() =
        runBlocking {
            val payload = "fallback-model-bytes-verified".toByteArray()
            var fallbackNotified = false

            withLocalServer(
                handler = { req ->
                    when (req.path) {
                        "/primary.onnx" ->
                            HttpTestResponse(
                                statusCode = 404,
                                statusText = "Not Found",
                                body = ByteArray(0),
                            )
                        "/fallback.onnx" ->
                            HttpTestResponse(
                                statusCode = 200,
                                statusText = "OK",
                                body = payload,
                            )
                        else ->
                            HttpTestResponse(
                                statusCode = 404,
                                statusText = "Not Found",
                                body = ByteArray(0),
                            )
                    }
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("fallback_stage")
                val finalFile = File(stagingDir, "u2netp.onnx")
                val partFile = File(stagingDir, "u2netp.onnx.part")

                ValidatedModelDownloader.downloadAndVerifyFile(
                    localName = "u2netp.onnx",
                    releaseAssetName = "u2netp.onnx",
                    expectedSizeBytes = payload.size.toLong(),
                    expectedSha256 = sha256(payload),
                    initialUrl = "$baseUrl/primary.onnx",
                    fallbackUrl = "$baseUrl/fallback.onnx",
                    finalFile = finalFile,
                    partFile = partFile,
                    isAllowedInitialUrl = { it.startsWith(baseUrl) },
                    isAllowedRedirectUrl = { it.startsWith(baseUrl) },
                    onFallbackUrlUsed = { fallbackNotified = true },
                )

                assertTrue(fallbackNotified)
                assertTrue(finalFile.isFile)
                assertFalse(partFile.exists())
                assertArrayEquals(payload, finalFile.readBytes())
            }
        }

    @Test
    fun `http 404 rejects disallowed fallbackUrl with CorruptDownloadException`() =
        runBlocking {
            withLocalServer(
                handler = {
                    HttpTestResponse(
                        statusCode = 404,
                        statusText = "Not Found",
                        body = ByteArray(0),
                    )
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("bad_fallback_stage")
                val finalFile = File(stagingDir, "u2netp.onnx")
                val partFile = File(stagingDir, "u2netp.onnx.part")

                try {
                    ValidatedModelDownloader.downloadAndVerifyFile(
                        localName = "u2netp.onnx",
                        releaseAssetName = "u2netp.onnx",
                        expectedSizeBytes = 16L,
                        expectedSha256 = "0".repeat(64),
                        initialUrl = "$baseUrl/primary.onnx",
                        fallbackUrl = "https://evil.example/fallback.onnx",
                        finalFile = finalFile,
                        partFile = partFile,
                        isAllowedInitialUrl = { it.startsWith(baseUrl) },
                        isAllowedRedirectUrl = VoiceDownloadPolicy::isAllowedRedirectUrl,
                    )
                    fail("Expected CorruptDownloadException for disallowed fallbackUrl")
                } catch (_: CorruptDownloadException) {
                    // Expected
                }
                assertFalse(finalFile.exists())
                assertFalse(partFile.exists())
            }
        }

    @Test
    fun `http 416 restarts from byte zero and completes download`() =
        runBlocking {
            val payload = "fresh-download-after-416-payload".toByteArray()
            val requestCount = AtomicInteger(0)

            withLocalServer(
                handler = { req ->
                    val count = requestCount.incrementAndGet()
                    if (count == 1 && req.headers["range"] != null) {
                        HttpTestResponse(
                            statusCode = 416,
                            statusText = "Range Not Satisfiable",
                            body = ByteArray(0),
                        )
                    } else {
                        HttpTestResponse(
                            statusCode = 200,
                            statusText = "OK",
                            body = payload,
                        )
                    }
                },
            ) { baseUrl ->
                val stagingDir = tempFolder.newFolder("restart_416_stage")
                val finalFile = File(stagingDir, "model.ort")
                val partFile = File(stagingDir, "model.ort.part")
                partFile.writeBytes("stale".toByteArray())

                ValidatedModelDownloader.downloadAndVerifyFile(
                    localName = "model.ort",
                    releaseAssetName = "model.ort",
                    expectedSizeBytes = payload.size.toLong(),
                    expectedSha256 = sha256(payload),
                    initialUrl = "$baseUrl/model.ort",
                    finalFile = finalFile,
                    partFile = partFile,
                    isAllowedInitialUrl = { it.startsWith(baseUrl) },
                    isAllowedRedirectUrl = { it.startsWith(baseUrl) },
                )

                assertEquals(2, requestCount.get())
                assertTrue(finalFile.isFile)
                assertArrayEquals(payload, finalFile.readBytes())
            }
        }

    @Test
    fun `voiceDownloadPolicy isAllowedRedirectUrl enforces allowlisted https hosts`() {
        assertTrue(
            VoiceDownloadPolicy.isAllowedRedirectUrl(
                "https://objects.githubusercontent.com/github-production-release-asset/123",
            ),
        )
        assertTrue(
            VoiceDownloadPolicy.isAllowedRedirectUrl(
                "https://cdn-lfs.hf.co/repos/model.ort",
            ),
        )
        assertFalse(
            VoiceDownloadPolicy.isAllowedRedirectUrl(
                "http://objects.githubusercontent.com/github-production-release-asset/123",
            ),
        )
        assertFalse(
            VoiceDownloadPolicy.isAllowedRedirectUrl(
                "https://user@github.com/uncoalesced/fluxboard/model.ort",
            ),
        )
        assertFalse(
            VoiceDownloadPolicy.isAllowedRedirectUrl(
                "https://evil.example/model.ort",
            ),
        )
    }

    @Test
    fun `workManagerVoiceDownloadBridge suppresses stale FAILED state when no active id`() {
        val ctx = ApplicationProvider.getApplicationContext<Context>()
        val bridge = WorkManagerVoiceDownloadBridge(ctx)
        val staleInfo =
            mockk<WorkInfo> {
                every { id } returns UUID.randomUUID()
                every { state } returns WorkInfo.State.FAILED
                every { outputData } returns
                    workDataOf(VoiceModelDownloadWorker.KEY_ERROR to "Stale prior error")
                every { progress } returns Data.EMPTY
            }

        val progress =
            bridge.mapWorkInfosToProgress(
                modelId = VoiceModelManifest.MODEL_ID_TINYASR_EN,
                infos = listOf(staleInfo),
            )

        assertEquals(VoiceModelManifest.MODEL_ID_TINYASR_EN, progress.modelId)
        assertFalse(progress.isRunning)
        assertEquals(0, progress.progressPercent)
        assertNull(progress.errorMessage)
    }

    private data class HttpTestRequest(
        val path: String,
        val headers: Map<String, String>,
    )

    private data class HttpTestResponse(
        val statusCode: Int,
        val statusText: String,
        val headers: Map<String, String> = emptyMap(),
        val body: ByteArray,
    )

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private inline fun withLocalServer(
        crossinline handler: (HttpTestRequest) -> HttpTestResponse,
        block: (baseUrl: String) -> Unit,
    ) {
        val server = ServerSocket(0, 50, InetAddress.getByName("127.0.0.1"))
        val worker =
            Thread {
                while (!server.isClosed) {
                    val client =
                        try {
                            server.accept()
                        } catch (_: SocketException) {
                            break
                        }
                    client.use { socket ->
                        socket.soTimeout = 5_000
                        val reader = BufferedReader(InputStreamReader(socket.getInputStream()))
                        val requestLine = reader.readLine() ?: return@use
                        val path = requestLine.split(" ").getOrNull(1).orEmpty()
                        val headers = HashMap<String, String>()
                        while (true) {
                            val line = reader.readLine() ?: break
                            if (line.isEmpty()) break
                            val sep = line.indexOf(':')
                            if (sep > 0) {
                                headers[line.substring(0, sep).trim().lowercase()] =
                                    line.substring(sep + 1).trim()
                            }
                        }
                        val resp = handler(HttpTestRequest(path, headers))
                        val out = socket.getOutputStream()
                        val headerText =
                            buildString {
                                append("HTTP/1.1 ${resp.statusCode} ${resp.statusText}\r\n")
                                append("Content-Length: ${resp.body.size}\r\n")
                                append("Connection: close\r\n")
                                resp.headers.forEach { (k, v) ->
                                    append("$k: $v\r\n")
                                }
                                append("\r\n")
                            }
                        out.write(headerText.toByteArray(Charsets.US_ASCII))
                        out.write(resp.body)
                        out.flush()
                    }
                }
            }.apply {
                isDaemon = true
                start()
            }
        try {
            block("http://127.0.0.1:${server.localPort}")
        } finally {
            runCatching { server.close() }
            worker.join(2_000)
        }
    }
}
