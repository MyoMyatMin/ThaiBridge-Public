package org.thaibridge.app

import java.io.File
import java.util.Base64

private object WhisperFault {
    external fun decodeInvalidContext(handle: Long, pcm: ShortArray): ByteArray
}

fun main(args: Array<String>) {
    val weights = File(args[0])
    val edge = File(args[1])
    val fixtures = File(args[2])
    val temp = File(args[3])
    val speech = fixturePcm(fixtures.resolve("speech.pcm"))
    val tail = fixturePcm(fixtures.resolve("tail.pcm"))
    val silence = fixturePcm(fixtures.resolve("silence.pcm"))

    fun fails(message: String, operation: () -> Any?) {
        val error = runCatching(operation).exceptionOrNull()
        check(error?.message?.contains(message) == true) { "Expected $message, got $error" }
    }
    fails("missing") { WhisperAdapter.open(temp.resolve("missing")) }
    val corrupt = temp.resolve("corrupt").apply { writeText("bad model") }
    fails("model size") { WhisperAdapter.open(corrupt) }
    fails("native initialization") { WhisperNative.open(corrupt.absolutePath) }
    java.io.RandomAccessFile(corrupt, "rw").use { it.setLength(BASE_BYTES) }
    fails("checksum") { WhisperAdapter.open(corrupt) }
    fails("invalid UTF-8") { WhisperAdapter.decodeText(byteArrayOf(0xc3.toByte(), 0x28)) }
    check(WhisperAdapter.decodeText("ไทย API".toByteArray()) == "ไทย API")
    check(WhisperAdapter.decodeText(byteArrayOf()).isEmpty())

    Class.forName("org.sqlite.JDBC")
    TestDb(temp.resolve("whisper.db")).use { db ->
        val store = SessionStore(db)
        val manager = ModelManager(store, mapOf(
            EDGE to { EdgeAdapter.open(edge) },
            BASE to { WhisperAdapter.open(weights) }
        )) { error("Fixture models are read-only") }
        val edgeText = manager.reserve().use { it.open(); it.decode(speech) }
        check(edgeText.isNotBlank())

        val fixturesByName = listOf("speech" to speech, "tail" to tail, "silence" to silence)
        val first = mutableListOf<String>()
        for (cycle in 1..2) {
            manager.reserve(BASE_ID).use { lease ->
                val load = System.nanoTime()
                lease.open()
                println("load\t$cycle\t${(System.nanoTime() - load) / 1e6}")
                fails("Another session") { manager.reserve(EDGE.id) }
                fails("Invalid Whisper inference input") { lease.decode(shortArrayOf()) }
                fails("Invalid Whisper inference input") { lease.decode(ShortArray(CHUNK_FRAMES + 1)) }
                for ((i, fixture) in fixturesByName.withIndex()) {
                    val (name, pcm) = fixture
                    val start = System.nanoTime()
                    val text = lease.decode(pcm).trim()
                    val ms = (System.nanoTime() - start) / 1e6
                    if (i == 0) check(text.isNotEmpty())
                    if (cycle == 1) first.add(text) else check(first[i] == text)
                    println("decode\t$cycle\t$name\t${pcm.size}\t$ms\t" +
                        Base64.getEncoder().encodeToString(text.toByteArray(Charsets.UTF_8)))
                }
                // Very short input is a valid empty output, including after a decoded speech chunk.
                check(lease.decode(ShortArray(40)).isEmpty())
            }
        }

        // Open only after the two managed leases close. This host-only entry forces a real runtime error.
        val fault = WhisperNative.open(weights.absolutePath)
        try {
            fails("Whisper inference failed") { WhisperFault.decodeInvalidContext(fault, speech) }
        } finally {
            WhisperNative.close(fault)
        }

        val source = object : AudioInput {
            override fun record(sink: FrameSink) {
                sink.append(speech, speech.size)
                sink.boundary()
                sink.append(tail, tail.size)
            }
            override fun stop() {}
        }
        val failure = MeetingWorker(manager.reserve(BASE_ID), store, PendingAudio(temp.resolve("real-audio"), minimumFree = 0), "base-integration", source).run()
        check(failure == null) { failure.orEmpty() }
        check(db.scalar("""SELECT count(*) FROM sessions WHERE id='base-integration' AND state='finished'
            AND model_id=? AND version=? AND engine=? AND profile=?""", BASE.id, BASE.version, BASE.engine, BASE.profile) == "1")
        check(db.scalar("""SELECT count(*) FROM transcripts WHERE session_id='base-integration'
            AND model_id=? AND version=? AND engine=? AND profile=?""", BASE.id, BASE.version, BASE.engine, BASE.profile) == "2")
        check(db.scalar("SELECT first_frame FROM transcripts WHERE sequence=2") == speech.size.toString())
        check(db.scalar("SELECT frames FROM transcripts WHERE sequence=2") == tail.size.toString())
        check(store.defaultId() == EDGE.id)
        val edgeAgain = manager.reserve().use { it.open(); it.decode(speech) }
        check(edgeText == edgeAgain)
    }
}
