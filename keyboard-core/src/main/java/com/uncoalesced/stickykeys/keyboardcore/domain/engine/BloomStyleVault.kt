// Engineered by uncoalesced
package com.uncoalesced.stickykeys.keyboardcore.domain.engine

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Atomic, SHA-256-verified binary persistence for Bloom v2 style data
 * ([BloomSurfaceFormCache], [BloomPersonalTrigramCache], and [BloomStyleProfile]).
 */
internal object BloomStyleVault {
    private val MAGIC = "BSTY".encodeToByteArray()
    private const val VERSION = 1
    private val ioLock = Any()

    fun save(
        file: File,
        surfaceForms: BloomSurfaceFormCache,
        trigrams: BloomPersonalTrigramCache,
        styleProfile: BloomStyleProfile,
    ) {
        synchronized(ioLock) {
            val payloadOut = ByteArrayOutputStream()
            val dos = DataOutputStream(payloadOut)
            dos.write(MAGIC)
            dos.writeInt(VERSION)

            val surfaces = surfaceForms.snapshotSurface()
            dos.writeInt(surfaces.size)
            surfaces.forEach { (k, v) ->
                dos.writeUTF(k)
                dos.writeUTF(v.form)
                dos.writeInt(v.count)
                dos.writeLong(v.lastUsedMs)
            }

            val elongations = surfaceForms.snapshotElongations()
            dos.writeInt(elongations.size)
            elongations.forEach { (k, v) ->
                dos.writeUTF(k)
                dos.writeUTF(v.form)
                dos.writeInt(v.count)
                dos.writeLong(v.lastUsedMs)
            }

            val trigramList = trigrams.snapshot()
            dos.writeInt(trigramList.size)
            trigramList.forEach { t ->
                dos.writeUTF(t.w1)
                dos.writeUTF(t.w2)
                dos.writeUTF(t.w3)
                dos.writeInt(t.count)
                dos.writeLong(t.lastUsedMs)
            }

            val style = styleProfile.snapshot()
            dos.writeInt(style.sentenceLowerCount)
            dos.writeInt(style.sentenceUpperCount)
            dos.writeInt(style.contractionPreferences.size)
            style.contractionPreferences.forEach { (k, pair) ->
                dos.writeUTF(k)
                dos.writeInt(pair.first)
                dos.writeInt(pair.second)
            }
            dos.writeInt(style.wordEmojiCounts.size)
            style.wordEmojiCounts.forEach { (w, map) ->
                dos.writeUTF(w)
                dos.writeInt(map.size)
                map.forEach { (emoji, count) ->
                    dos.writeUTF(emoji)
                    dos.writeInt(count)
                }
            }
            dos.flush()

            val payload = payloadOut.toByteArray()
            val digest = MessageDigest.getInstance("SHA-256").digest(payload)
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            FileOutputStream(tmp).use { fos ->
                fos.write(payload)
                fos.write(digest)
                fos.fd.sync()
            }
            if (!tmp.renameTo(file)) {
                tmp.copyTo(file, overwrite = true)
                tmp.delete()
            }
        }
    }

    fun load(
        file: File,
        surfaceForms: BloomSurfaceFormCache,
        trigrams: BloomPersonalTrigramCache,
        styleProfile: BloomStyleProfile,
    ): Boolean {
        synchronized(ioLock) {
            if (!file.isFile || file.length() < 40L) return false
            return runCatching {
                val all = file.readBytes()
                if (all.size < 40) return false
                val payload = all.copyOfRange(0, all.size - 32)
                val storedDigest = all.copyOfRange(all.size - 32, all.size)
                val computed = MessageDigest.getInstance("SHA-256").digest(payload)
                if (!storedDigest.contentEquals(computed)) return false

                val dis = DataInputStream(ByteArrayInputStream(payload))
                val magic = ByteArray(4)
                dis.readFully(magic)
                if (!magic.contentEquals(MAGIC)) return false
                val version = dis.readInt()
                if (version != VERSION) return false

                val surfaceCount =
                    dis.readInt().coerceIn(0, BloomSurfaceFormCache.MAX_SURFACE_FORMS)
                val surfaces = HashMap<String, BloomSurfaceFormCache.SurfaceEntry>(surfaceCount)
                repeat(surfaceCount) {
                    val k = dis.readUTF()
                    val form = dis.readUTF()
                    val count = dis.readInt()
                    val ts = dis.readLong()
                    surfaces[k] = BloomSurfaceFormCache.SurfaceEntry(form, count, ts)
                }

                val elongCount = dis.readInt().coerceIn(0, BloomSurfaceFormCache.MAX_SURFACE_FORMS)
                val elongations = HashMap<String, BloomSurfaceFormCache.SurfaceEntry>(elongCount)
                repeat(elongCount) {
                    val k = dis.readUTF()
                    val form = dis.readUTF()
                    val count = dis.readInt()
                    val ts = dis.readLong()
                    elongations[k] = BloomSurfaceFormCache.SurfaceEntry(form, count, ts)
                }

                val trigramCount = dis.readInt().coerceIn(0, BloomPersonalTrigramCache.MAX_TRIGRAMS)
                val trigramList = ArrayList<BloomPersonalTrigramCache.TrigramEntry>(trigramCount)
                repeat(trigramCount) {
                    val w1 = dis.readUTF()
                    val w2 = dis.readUTF()
                    val w3 = dis.readUTF()
                    val count = dis.readInt()
                    val ts = dis.readLong()
                    trigramList.add(BloomPersonalTrigramCache.TrigramEntry(w1, w2, w3, count, ts))
                }

                val lowerCount = dis.readInt()
                val upperCount = dis.readInt()
                val contractionSize = dis.readInt().coerceIn(0, 1_000)
                val contractions = HashMap<String, Pair<Int, Int>>(contractionSize)
                repeat(contractionSize) {
                    val k = dis.readUTF()
                    val a = dis.readInt()
                    val b = dis.readInt()
                    contractions[k] = a to b
                }
                val emojiWordSize = dis.readInt().coerceIn(0, 1_000)
                val wordEmojis = HashMap<String, Map<String, Int>>(emojiWordSize)
                repeat(emojiWordSize) {
                    val w = dis.readUTF()
                    val innerCount = dis.readInt().coerceIn(0, 100)
                    val inner = HashMap<String, Int>(innerCount)
                    repeat(innerCount) {
                        val emoji = dis.readUTF()
                        val count = dis.readInt()
                        inner[emoji] = count
                    }
                    wordEmojis[w] = inner
                }

                surfaceForms.restore(surfaces, elongations)
                trigrams.restore(trigramList)
                styleProfile.restore(
                    BloomStyleProfile.StyleSnapshot(
                        contractionPreferences = contractions,
                        wordEmojiCounts = wordEmojis,
                        sentenceLowerCount = lowerCount,
                        sentenceUpperCount = upperCount,
                    ),
                )
                true
            }.getOrDefault(false)
        }
    }

    fun delete(file: File) {
        synchronized(ioLock) {
            runCatching { file.delete() }
        }
    }
}
