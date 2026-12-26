package org.thaibridge.app

import java.io.File

private fun partition(pcm: ShortArray, mode: VadMode, callback: Int): List<Chunk> {
    val chunks = mutableListOf<Chunk>()
    val sink = FrameSink(CHUNK_FRAMES, { chunks.add(it) }, mode)
    for (start in pcm.indices step callback) {
        val read = pcm.copyOfRange(start, minOf(start + callback, pcm.size))
        sink.append(read, read.size)
    }
    sink.boundary()
    sink.boundary()
    check(sink.captured == pcm.size.toLong())
    var cursor = 0L
    chunks.forEachIndexed { index, it ->
        check(it.sequence == index + 1L && it.firstFrame == cursor)
        check(it.pcm.isNotEmpty() && it.pcm.size <= CHUNK_FRAMES)
        check(it.pcm.contentEquals(pcm.copyOfRange(cursor.toInt(), cursor.toInt() + it.pcm.size)))
        cursor += it.pcm.size
    }
    check(cursor == pcm.size.toLong())
    return chunks
}

fun main(args: Array<String>) {
    val silence = partition(ShortArray(2 * CHUNK_FRAMES + 17), VadMode.BALANCED, 4093)
    check(silence.all { it.skipInference })
    val soft = ShortArray(300) { if (it % 2 == 0) 38 else -38 }
    check(partition(soft, VadMode.BALANCED, 197).single().skipInference)
    check(!partition(soft, VadMode.QUIET, 197).single().skipInference)
    check(!partition(ShortArray(10), VadMode.OFF, 10).single().skipInference)
    val continuous = partition(ShortArray(CHUNK_FRAMES + 19) { 200 }, VadMode.BALANCED, CHUNK_FRAMES + 19)
    check(continuous.map { it.pcm.size } == listOf(CHUNK_FRAMES, 19) && continuous.none { it.skipInference })

    val voiceStart = CHUNK_FRAMES + 320
    val voiceLength = RATE * 2
    val pause = RATE * 2
    val voiced = ShortArray(voiceStart + voiceLength * 2 + pause + 129)
    for (i in voiceStart until voiceStart + voiceLength) voiced[i] = 500
    for (i in voiceStart + voiceLength + pause until voiced.size) voiced[i] = -500
    val split = partition(voiced, VadMode.BALANCED, 733)
    val singleWrite = partition(voiced, VadMode.BALANCED, voiced.size)
    check(split.map { it.firstFrame to it.pcm.size } == singleWrite.map { it.firstFrame to it.pcm.size })
    check(split.count { !it.skipInference } == 2)
    val firstSpeech = split.first { !it.skipInference }
    check(firstSpeech.firstFrame <= voiceStart - 3840)
    check(firstSpeech.firstFrame + firstSpeech.pcm.size >= voiceStart + voiceLength + 6400)
    for (chunk in split.filter { it.skipInference }) check(chunk.pcm.all { it == 0.toShort() })

    val root = File(args.single())
    Class.forName("org.sqlite.JDBC")
    TestDb(root.resolve("vad.db")).use { db ->
        val store = SessionStore(db)
        val spool = PendingAudio(root.resolve("spool"), minimumFree = 0)
        var calls = 0
        val models = ModelManager(store, mapOf(EDGE to {
            object : AsrDecoder {
                override fun decode(pcm: ShortArray): String = error("Expected recognition adapter")
                override fun recognize(pcm: ShortArray): Recognition {
                    check(pcm.any { it != 0.toShort() })
                    ++calls
                    return Recognition("original", "boosted")
                }
                override fun close() {}
            }
        })) { error("Read-only test") }
        val input = object : AudioInput {
            override fun record(sink: FrameSink) = sink.append(voiced, voiced.size)
            override fun stop() {}
        }
        check(MeetingWorker(models.reserve(), store, spool, "live", input, vadMode = VadMode.BALANCED).run() == null)
        check(calls == 2)
        val records = store.segments("live")
        check(records.sumOf { it.frames } == voiced.size.toLong())
        check(records.first().originalText.isEmpty() && records.last().boostedText == "boosted")

        val now = 10_000L
        store.begin("resume", EDGE, consent = true, now = now)
        spool.write("resume", Chunk(1, 0, ShortArray(100), skipInference = true))
        spool.write("resume", Chunk(2, 100, shortArrayOf(200, 200)))
        check(spool.pendingFrames("resume", 0) == 102L)
        store.captureEnded("resume", 102, null)
        store.end("resume", 102, "Interrupted")
        val previous = checkNotNull(store.find("resume"))
        check(MeetingWorker(models.reserve(), store, spool, "resume", null, recovery = previous,
            now = { now + 1 }).run() == null)
        check(calls == 3 && store.text("resume") == listOf("", "boosted"))
        check(store.find("resume")?.finalized == 102L && spool.read("resume", 2) == null)
    }
    println("PASS: silence skip, frame parity, quiet sensitivity, pause padding, hard limit, partial flush, ASR and recovery.")
}
