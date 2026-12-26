package org.thaibridge.app

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption

internal const val RECOVERY_MS = 24 * 60 * 60 * 1000L
internal const val MIN_FREE_BYTES = 512L * 1024 * 1024
internal const val SPOOL_BYTES = 120L * 1024 * 1024
internal const val MEETING_FRAMES = 60L * 60 * RATE

/** Private, bounded queue. Only the writer publishes files. The decoder consumes by sequence. */
internal class PendingAudio(
    private val root: File,
    private val budget: Long = SPOOL_BYTES,
    private val minimumFree: Long = MIN_FREE_BYTES
) {
    init { check(root.isDirectory || root.mkdirs()) { "Pending audio storage unavailable." } }

    private fun folder(id: String): File {
        require(id.matches(Regex("[a-zA-Z0-9-]{1,80}")))
        return root.resolve(id)
    }
    private fun item(id: String, sequence: Long) = folder(id).resolve("$sequence.pcm")
    @Synchronized fun write(id: String, chunk: Chunk) {
        val dir = folder(id)
        check(dir.isDirectory || dir.mkdir()) { "Pending audio storage unavailable." }
        val destination = item(id, chunk.sequence)
        val payload = ByteBuffer.allocate(8 + chunk.pcm.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        // A negative encoded position records the VAD decision across recovery.
        // Legacy positive offsets retain their original interpretation and size.
        payload.putLong(if (chunk.skipInference) chunk.firstFrame.inv() else chunk.firstFrame)
        payload.asShortBuffer().put(chunk.pcm)
        val bytes = payload.array()
        check(root.usableSpace >= minimumFree + bytes.size) { "Storage is low. Pending audio could not be saved." }
        check(root.walkTopDown().filter { it.isFile }.sumOf { it.length() } + bytes.size <= budget) {
            "Pending audio limit reached. Save, recover, or discard an interrupted recording."
        }
        check(!destination.exists()) { "Duplicate pending chunk." }
        val partial = dir.resolve("${chunk.sequence}.partial")
        try {
            RandomAccessFile(partial, "rw").use {
                it.setLength(0)
                it.write(bytes)
                it.fd.sync()
            }
            Files.move(partial.toPath(), destination.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } finally { partial.delete() }
    }

    fun read(id: String, sequence: Long): Chunk? {
        val file = item(id, sequence)
        if (!file.exists()) return null
        val length = file.length()
        check(length in 10L..(8L + CHUNK_FRAMES * 2) && length % 2L == 0L) { "Pending audio chunk is corrupt." }
        val input = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        val encoded = input.long
        val silent = encoded < 0L
        val firstFrame = if (silent) encoded.inv() else encoded
        val pcm = ShortArray((length.toInt() - 8) / 2)
        input.asShortBuffer().get(pcm)
        return Chunk(sequence, firstFrame, pcm, silent)
    }

    fun consumed(id: String, sequence: Long) {
        val file = item(id, sequence)
        check(file.delete() || !file.exists()) { "Processed audio cleanup failed." }
    }

    @Synchronized fun discard(id: String) {
        check(folder(id).deleteRecursively()) { "Pending audio cleanup failed." }
    }

    fun has(id: String, sequence: Long) = item(id, sequence).isFile

    fun pending(meeting: Meeting, now: Long = System.currentTimeMillis()): Boolean =
        eligible(meeting, now) && has(meeting.id, meeting.chunks + 1)

    fun pendingFrames(id: String, afterSequence: Long): Long {
        var total = 0L
        var seq = afterSequence + 1L
        while (true) {
            val file = item(id, seq)
            if (!file.isFile) break
            val length = file.length()
            if (length < 10L || length > 8L + CHUNK_FRAMES * 2L || length % 2L != 0L) break
            total += (length - 8L) / 2L
            seq++
        }
        return total
    }

    fun eligible(meeting: Meeting, now: Long): Boolean =
        meeting.recoveryUntil > now && now >= meeting.started && meeting.state == "interrupted"

    @Synchronized fun prune(store: SessionStore, now: Long = System.currentTimeMillis()) {
        store.expireRecoveryKeywords(now)
        root.listFiles()?.filter { it.isDirectory }?.forEach { dir ->
            val meeting = store.find(dir.name)
            if (meeting?.state == "active") return@forEach
            if (meeting == null || !eligible(meeting, now)) {
                discard(dir.name)
            } else {
                dir.listFiles()?.forEach { file ->
                    val sequence = file.name.removeSuffix(".pcm").toLongOrNull()
                    if (sequence == null || sequence <= meeting.chunks) {
                        check(file.delete() || !file.exists()) { "Pending audio cleanup failed." }
                    }
                }
            }
        }
    }
}
