// Engineered by uncoalesced
package com.uncoalesced.stickykeys.stickercore.animation

import com.uncoalesced.stickykeys.nativecore.GifEncoderNative
import java.io.ByteArrayOutputStream
import java.io.OutputStream

/**
 * Streaming GIF89a animated encoder that uses the Rust `gif_encoder` native
 * bridge when loaded and falls back transparently to [KotlinGifFrameCoder].
 *
 * Adapted from AbsentMotion's `GifWriter.kt` (Apache-2.0).
 */
class Gif89aWriter(
    private val out: OutputStream,
    private val width: Int,
    private val height: Int,
    private val loopForever: Boolean = true,
) : AutoCloseable {
    var frameCount: Int = 0
        private set

    private var finished: Boolean = false
    private val fallbackCoder by lazy { KotlinGifFrameCoder(width, height) }

    init {
        require(width in 1..MAX_GIF_DIM) { "GIF width out of range: $width" }
        require(height in 1..MAX_GIF_DIM) { "GIF height out of range: $height" }
        out.write(GIF89A_MAGIC)
        writeShortLe(out, width)
        writeShortLe(out, height)
        out.write(0x70)
        out.write(0x00)
        out.write(0x00)
        if (loopForever) {
            out.write(NETSCAPE_LOOP_EXT)
        }
    }

    fun writeFrame(
        argbPixels: IntArray,
        delayMs: Int,
    ) {
        check(!finished) { "Gif89aWriter is already finished" }
        val expected = width.toLong() * height.toLong()
        require(argbPixels.size.toLong() == expected) {
            "argbPixels length ${argbPixels.size} != ${width}x$height"
        }
        val delayCs = ((delayMs + 5) / 10).coerceIn(2, MAX_GIF_DIM)
        val encoded =
            GifEncoderNative.encodeFrame(argbPixels, width, height, delayCs)
                ?: fallbackCoder.encode(argbPixels, delayCs)
        out.write(encoded)
        frameCount++
    }

    fun writeFramesBatch(frames: List<Pair<IntArray, Int>>) {
        check(!finished) { "Gif89aWriter is already finished" }
        if (frames.isEmpty()) return
        val expected = width.toLong() * height.toLong()
        for ((idx, frame) in frames.withIndex()) {
            require(frame.first.size.toLong() == expected) {
                "frame $idx argbPixels length ${frame.first.size} != ${width}x$height"
            }
        }
        if (frames.size == 1) {
            val (pixels, delayMs) = frames[0]
            writeFrame(pixels, delayMs)
            return
        }

        val framePixels = expected.toInt()
        val delaysCs =
            IntArray(frames.size) { ((frames[it].second + 5) / 10).coerceIn(2, MAX_GIF_DIM) }

        val nativeChunks =
            if (expected <= Int.MAX_VALUE.toLong() / frames.size.toLong()) {
                val packed = IntArray(framePixels * frames.size)
                var offset = 0
                for ((pixels, _) in frames) {
                    System.arraycopy(pixels, 0, packed, offset, framePixels)
                    offset += framePixels
                }
                GifEncoderNative.encodeFramesBatch(
                    packedArgb = packed,
                    frameCount = frames.size,
                    width = width,
                    height = height,
                    delaysCs = delaysCs,
                )
            } else {
                null
            }

        if (nativeChunks != null && nativeChunks.size == frames.size) {
            for (chunk in nativeChunks) {
                out.write(chunk)
                frameCount++
            }
        } else {
            for (i in frames.indices) {
                val pixels = frames[i].first
                val delayCs = delaysCs[i]
                val encoded =
                    GifEncoderNative.encodeFrame(pixels, width, height, delayCs)
                        ?: fallbackCoder.encode(pixels, delayCs)
                out.write(encoded)
                frameCount++
            }
        }
    }

    fun finish() {
        if (finished) return
        finished = true
        out.write(GIF_TRAILER)
        out.flush()
    }

    override fun close() {
        finish()
    }

    private companion object {
        const val MAX_GIF_DIM = 65_535
        const val GIF_TRAILER = 0x3B
        val GIF89A_MAGIC = "GIF89a".toByteArray(Charsets.US_ASCII)
        val NETSCAPE_LOOP_EXT =
            byteArrayOf(0x21, 0xFF.toByte(), 11) +
                "NETSCAPE2.0".toByteArray(Charsets.US_ASCII) +
                byteArrayOf(3, 1, 0, 0, 0)
    }
}

/**
 * Pure-Kotlin Median-Cut (5-bit RGB) + Floyd-Steinberg + 12-bit LZW GIF89a
 * frame encoder used when `libfluxboard_core.so` is unavailable.
 */
internal class KotlinGifFrameCoder(
    private val width: Int,
    private val height: Int,
) {
    init {
        require(width > 0 && height > 0) {
            "Frame dimensions must be positive: ${width}x$height"
        }
        require(width.toLong() * height.toLong() <= Int.MAX_VALUE) {
            "Frame pixel count overflows Int: ${width}x$height"
        }
    }

    private val pixelCount = width * height
    private val indices = ByteArray(pixelCount)
    private val keyToIndex = IntArray(KEYS)
    private val count = IntArray(KEYS)
    private val sumR = LongArray(KEYS)
    private val sumG = LongArray(KEYS)
    private val sumB = LongArray(KEYS)
    private var errNow = IntArray((width + 2) * 3)
    private var errNext = IntArray((width + 2) * 3)

    fun encode(
        argbPixels: IntArray,
        delayCs: Int,
    ): ByteArray {
        val out = ByteArrayOutputStream(pixelCount / 2 + 1024)
        count.fill(0)
        sumR.fill(0L)
        sumG.fill(0L)
        sumB.fill(0L)

        for (i in 0 until pixelCount) {
            val px = argbPixels[i]
            val a = (px ushr 24) and 0xFF
            val r = ((px ushr 16) and 0xFF) * a / 255
            val g = ((px ushr 8) and 0xFF) * a / 255
            val b = (px and 0xFF) * a / 255
            val key = ((r shr 3) shl 10) or ((g shr 3) shl 5) or (b shr 3)
            count[key]++
            sumR[key] += r.toLong()
            sumG[key] += g.toLong()
            sumB[key] += b.toLong()
        }

        val (palette, paletteLen) = medianCut()
        keyToIndex.fill(-1)
        errNow.fill(0)
        errNext.fill(0)

        for (y in 0 until height) {
            val rowOffset = y * width
            for (x in 0 until width) {
                val i = rowOffset + x
                val px = argbPixels[i]
                val a = (px ushr 24) and 0xFF
                val e = (x + 1) * 3
                val wr = (((px ushr 16) and 0xFF) * a / 255 + errNow[e] / 16).coerceIn(0, 255)
                val wg = (((px ushr 8) and 0xFF) * a / 255 + errNow[e + 1] / 16).coerceIn(0, 255)
                val wb = ((px and 0xFF) * a / 255 + errNow[e + 2] / 16).coerceIn(0, 255)

                val key = ((wr shr 3) shl 10) or ((wg shr 3) shl 5) or (wb shr 3)
                var index = keyToIndex[key]
                if (index < 0) {
                    index = nearestPaletteIndex(palette, paletteLen, key)
                    keyToIndex[key] = index
                }
                indices[i] = index.toByte()

                val color = palette[index]
                val er = wr - ((color ushr 16) and 0xFF)
                val eg = wg - ((color ushr 8) and 0xFF)
                val eb = wb - (color and 0xFF)

                errNow[e + 3] += er * 7
                errNow[e + 4] += eg * 7
                errNow[e + 5] += eb * 7

                errNext[e - 3] += er * 3
                errNext[e - 2] += eg * 3
                errNext[e - 1] += eb * 3

                errNext[e] += er * 5
                errNext[e + 1] += eg * 5
                errNext[e + 2] += eb * 5

                errNext[e + 3] += er
                errNext[e + 4] += eg
                errNext[e + 5] += eb
            }
            errNow.fill(0)
            val tmp = errNow
            errNow = errNext
            errNext = tmp
        }

        // Graphic Control Extension (disposal method 1: do not dispose).
        out.write(0x21)
        out.write(0xF9)
        out.write(0x04)
        out.write(0x04)
        writeShortLe(out, delayCs)
        out.write(0x00)
        out.write(0x00)

        // Image Descriptor with 256-entry local color table (packed = 0x87).
        out.write(0x2C)
        writeShortLe(out, 0)
        writeShortLe(out, 0)
        writeShortLe(out, width)
        writeShortLe(out, height)
        out.write(0x87)

        for (c in palette) {
            out.write((c ushr 16) and 0xFF)
            out.write((c ushr 8) and 0xFF)
            out.write(c and 0xFF)
        }

        LzwCoder(out).encode(indices)
        return out.toByteArray()
    }

    private fun nearestPaletteIndex(
        palette: IntArray,
        paletteLen: Int,
        key: Int,
    ): Int {
        val c = count[key]
        val r: Int
        val g: Int
        val b: Int
        if (c > 0) {
            r = (sumR[key] / c).toInt()
            g = (sumG[key] / c).toInt()
            b = (sumB[key] / c).toInt()
        } else {
            r = ((key ushr 10) and 31) * 8 + 4
            g = ((key ushr 5) and 31) * 8 + 4
            b = (key and 31) * 8 + 4
        }

        var best = 0
        var bestDist = Int.MAX_VALUE
        for (i in 0 until paletteLen) {
            val col = palette[i]
            val dr = ((col ushr 16) and 0xFF) - r
            val dg = ((col ushr 8) and 0xFF) - g
            val db = (col and 0xFF) - b
            val dist = dr * dr * 3 + dg * dg * 4 + db * db * 2
            if (dist < bestDist) {
                bestDist = dist
                best = i
            }
        }
        return best
    }

    private class ColorBox(
        val keys: IntArray,
        val pixels: Long,
    )

    private fun medianCut(): Pair<IntArray, Int> {
        var usedCount = 0
        var totalPixels = 0L
        for (k in 0 until KEYS) {
            if (count[k] > 0) {
                usedCount++
                totalPixels += count[k].toLong()
            }
        }
        if (usedCount == 0) {
            return IntArray(MAX_PALETTE) to 1
        }
        val used = IntArray(usedCount)
        var pos = 0
        for (k in 0 until KEYS) {
            if (count[k] > 0) {
                used[pos++] = k
            }
        }

        val boxes = ArrayList<ColorBox>(MAX_PALETTE)
        boxes.add(ColorBox(used, totalPixels))

        while (boxes.size < MAX_PALETTE) {
            var splitIdx = -1
            var maxPixels = -1L
            for (i in boxes.indices) {
                val box = boxes[i]
                if (box.keys.size > 1 && box.pixels > maxPixels) {
                    maxPixels = box.pixels
                    splitIdx = i
                }
            }
            if (splitIdx < 0) break

            val box = boxes.removeAt(splitIdx)
            val keys = box.keys
            var minR = 31
            var maxR = 0
            var minG = 31
            var maxG = 0
            var minB = 31
            var maxB = 0
            for (k in keys) {
                val r = (k ushr 10) and 31
                val g = (k ushr 5) and 31
                val b = k and 31
                if (r < minR) minR = r
                if (r > maxR) maxR = r
                if (g < minG) minG = g
                if (g > maxG) maxG = g
                if (b < minB) minB = b
                if (b > maxB) maxB = b
            }
            val spanR = maxR - minR
            val spanG = maxG - minG
            val spanB = maxB - minB
            val shift =
                when {
                    spanR >= spanG && spanR >= spanB -> 10
                    spanG >= spanB -> 5
                    else -> 0
                }
            val sorted = keys.sortedBy { (it ushr shift) and 31 }
            val half = box.pixels / 2L
            var seen = 0L
            var cut = sorted.size - 1
            for (i in sorted.indices) {
                seen += count[sorted[i]].toLong()
                if (seen >= half) {
                    cut = i + 1
                    break
                }
            }
            cut = cut.coerceIn(1, sorted.size - 1)

            val left = IntArray(cut)
            var leftPixels = 0L
            for (i in 0 until cut) {
                val k = sorted[i]
                left[i] = k
                leftPixels += count[k].toLong()
            }
            val rightSize = sorted.size - cut
            val right = IntArray(rightSize)
            for (i in 0 until rightSize) {
                right[i] = sorted[cut + i]
            }
            boxes.add(ColorBox(left, leftPixels))
            boxes.add(ColorBox(right, box.pixels - leftPixels))
        }

        val palette = IntArray(MAX_PALETTE)
        for (i in boxes.indices) {
            val box = boxes[i]
            val denom = box.pixels.coerceAtLeast(1L)
            var sr = 0L
            var sg = 0L
            var sb = 0L
            for (k in box.keys) {
                sr += sumR[k]
                sg += sumG[k]
                sb += sumB[k]
            }
            val mr = (sr / denom).toInt()
            val mg = (sg / denom).toInt()
            val mb = (sb / denom).toInt()
            palette[i] = (mr shl 16) or (mg shl 8) or mb
        }
        return palette to boxes.size
    }

    private class LzwCoder(
        private val out: OutputStream,
    ) {
        private val block = ByteArray(255)
        private var blockSize = 0
        private var acc = 0
        private var accBits = 0
        private var bits = 9
        private var maxCode = 511
        private var free = 258
        private var clearing = false

        fun encode(data: ByteArray) {
            if (data.isEmpty()) return
            out.write(8)
            val keys = IntArray(HASH_SIZE) { -1 }
            val codes = IntArray(HASH_SIZE)
            put(256)
            var prefix = data[0].toInt() and 0xFF
            for (i in 1 until data.size) {
                val c = data[i].toInt() and 0xFF
                val key = (prefix shl 8) or c
                var h = (key * -1640531535) ushr 18
                while (keys[h] != -1 && keys[h] != key) {
                    h = (h + 1) and (HASH_SIZE - 1)
                }
                if (keys[h] == key) {
                    prefix = codes[h]
                    continue
                }
                put(prefix)
                prefix = c
                if (free < 4096) {
                    keys[h] = key
                    codes[h] = free++
                } else {
                    keys.fill(-1)
                    free = 258
                    clearing = true
                    put(256)
                }
            }
            put(prefix)
            put(257)
            if (accBits > 0) emitByte(acc and 0xFF)
            if (blockSize > 0) flushBlock()
            out.write(0)
        }

        private fun put(code: Int) {
            acc = acc or (code shl accBits)
            accBits += bits
            while (accBits >= 8) {
                emitByte(acc and 0xFF)
                acc = acc ushr 8
                accBits -= 8
            }
            if (free > maxCode || clearing) {
                if (clearing) {
                    bits = 9
                    maxCode = 511
                    clearing = false
                } else {
                    bits++
                    maxCode = if (bits == 12) 4096 else (1 shl bits) - 1
                }
            }
        }

        private fun emitByte(value: Int) {
            block[blockSize++] = value.toByte()
            if (blockSize == 255) flushBlock()
        }

        private fun flushBlock() {
            out.write(blockSize)
            out.write(block, 0, blockSize)
            blockSize = 0
        }
    }

    private companion object {
        const val KEYS = 32_768
        const val MAX_PALETTE = 256
        const val HASH_SIZE = 16_384
    }
}

data class Gif89aInspection(
    val isGif89a: Boolean,
    val width: Int,
    val height: Int,
    val frameCount: Int,
    val hasLoopExtension: Boolean,
    val hasTrailer: Boolean,
) {
    val isValidAnimatedGif: Boolean
        get() = isGif89a && width > 0 && height > 0 && frameCount >= 2 && hasTrailer
}

object Gif89aInspector {
    private val GIF89A_MAGIC = "GIF89a".toByteArray(Charsets.US_ASCII)
    private val NETSCAPE_ID = "NETSCAPE2.0".toByteArray(Charsets.US_ASCII)

    fun inspect(bytes: ByteArray): Gif89aInspection {
        if (bytes.size < 14) {
            return invalid()
        }
        for (i in GIF89A_MAGIC.indices) {
            if (bytes[i] != GIF89A_MAGIC[i]) {
                return invalid()
            }
        }
        val width = readU16Le(bytes, 6)
        val height = readU16Le(bytes, 8)
        val packed = bytes[10].toInt() and 0xFF
        var pos = 13
        if ((packed and 0x80) != 0) {
            val gctBytes = 3 * (1 shl ((packed and 0x07) + 1))
            if (pos + gctBytes > bytes.size) {
                return Gif89aInspection(true, width, height, 0, false, false)
            }
            pos += gctBytes
        }

        var frames = 0
        var hasLoop = false
        var hasTrailer = false

        while (pos < bytes.size) {
            when (bytes[pos].toInt() and 0xFF) {
                0x21 -> {
                    pos++
                    if (pos >= bytes.size) break
                    val label = bytes[pos].toInt() and 0xFF
                    pos++
                    var firstSubBlock = true
                    var terminated = false
                    while (pos < bytes.size) {
                        val len = bytes[pos].toInt() and 0xFF
                        pos++
                        if (len == 0) {
                            terminated = true
                            break
                        }
                        if (pos + len > bytes.size) break
                        if (label == 0xFF && firstSubBlock && len == NETSCAPE_ID.size) {
                            if (matchesSlice(bytes, pos, NETSCAPE_ID)) {
                                hasLoop = true
                            }
                        }
                        firstSubBlock = false
                        pos += len
                    }
                    if (!terminated) break
                }

                0x2C -> {
                    if (pos + 10 > bytes.size) break
                    val imgPacked = bytes[pos + 9].toInt() and 0xFF
                    pos += 10
                    if ((imgPacked and 0x80) != 0) {
                        val lctBytes = 3 * (1 shl ((imgPacked and 0x07) + 1))
                        if (pos + lctBytes > bytes.size) break
                        pos += lctBytes
                    }
                    if (pos >= bytes.size) break
                    pos++ // LZW minimum code size
                    val nextPos = skipSubBlocks(bytes, pos) ?: break
                    pos = nextPos
                    frames++
                }

                0x3B -> {
                    hasTrailer = true
                    break
                }

                else -> break
            }
        }

        return Gif89aInspection(
            isGif89a = true,
            width = width,
            height = height,
            frameCount = frames,
            hasLoopExtension = hasLoop,
            hasTrailer = hasTrailer,
        )
    }

    private fun skipSubBlocks(
        bytes: ByteArray,
        start: Int,
    ): Int? {
        var pos = start
        while (pos < bytes.size) {
            val len = bytes[pos].toInt() and 0xFF
            pos++
            if (len == 0) return pos
            if (pos + len > bytes.size) return null
            pos += len
        }
        return null
    }

    private fun matchesSlice(
        bytes: ByteArray,
        offset: Int,
        expected: ByteArray,
    ): Boolean {
        for (i in expected.indices) {
            if (bytes[offset + i] != expected[i]) return false
        }
        return true
    }

    private fun readU16Le(
        bytes: ByteArray,
        offset: Int,
    ): Int = (bytes[offset].toInt() and 0xFF) or ((bytes[offset + 1].toInt() and 0xFF) shl 8)

    private fun invalid(): Gif89aInspection =
        Gif89aInspection(
            isGif89a = false,
            width = 0,
            height = 0,
            frameCount = 0,
            hasLoopExtension = false,
            hasTrailer = false,
        )
}

/**
 * Output dimension clamping and rough GIF byte-size estimator (pattern adapted
 * from gifq, MIT License).
 */
object GifSizeEstimator {
    private const val HEADER_OVERHEAD_BYTES = 32L
    private const val PER_FRAME_OVERHEAD_BYTES = 782L
    private const val BYTES_PER_PIXEL_PERCENT = 45L

    fun estimateBytes(
        width: Int,
        height: Int,
        fps: Int,
        durationMs: Long,
    ): Long {
        if (width <= 0 || height <= 0 || fps <= 0 || durationMs <= 0L) return 0L
        val frameCount = ((durationMs * fps.toLong() + 999L) / 1000L).coerceAtLeast(2L)
        val pixelBytes = (width.toLong() * height.toLong() * BYTES_PER_PIXEL_PERCENT) / 100L
        return HEADER_OVERHEAD_BYTES + frameCount * (PER_FRAME_OVERHEAD_BYTES + pixelBytes)
    }

    fun computeOutputDimensions(
        srcWidth: Int,
        srcHeight: Int,
        rotationDegrees: Int,
        maxSidePx: Int,
    ): Pair<Int, Int> {
        val safeMax = maxSidePx.coerceAtLeast(2)
        val normalizedRot = ((rotationDegrees % 360) + 360) % 360
        val swap = normalizedRot == 90 || normalizedRot == 270
        val effectiveW = if (swap) srcHeight else srcWidth
        val effectiveH = if (swap) srcWidth else srcHeight
        if (effectiveW <= 0 || effectiveH <= 0) return 2 to 2

        val maxSide = maxOf(effectiveW, effectiveH).toDouble()
        val scale = minOf(1.0, safeMax.toDouble() / maxSide)
        val rawW = (effectiveW * scale).toInt()
        val rawH = (effectiveH * scale).toInt()
        val evenW = (rawW and 1.inv()).coerceIn(2, safeMax)
        val evenH = (rawH and 1.inv()).coerceIn(2, safeMax)
        return evenW to evenH
    }
}

private fun writeShortLe(
    out: OutputStream,
    value: Int,
) {
    out.write(value and 0xFF)
    out.write((value ushr 8) and 0xFF)
}
