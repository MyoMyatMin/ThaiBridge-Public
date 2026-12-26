package org.thaibridge.app

import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

private class Speaker(private val work: (FrameSink) -> Unit) : AudioInput {
    @Volatile var stopped = false
    override fun record(sink: FrameSink) = work(sink)
    override fun stop() { stopped = true }
}

private fun manager(store: SessionStore, decoder: (ShortArray) -> String) = ModelManager(store, mapOf(
    EDGE to { object : AsrDecoder { override fun close() {}; override fun decode(pcm: ShortArray) = decoder(pcm) } },
    BASE to { error("Wrong model") }
)) { error("Read-only test") }

fun main(args: Array<String>) {
    Class.forName("org.sqlite.JDBC")
    val directory = File(args[0])
    val dbFile = directory.resolve("meetings.db")
    val audio = PendingAudio(directory.resolve("audio"), minimumFree = 0)
    val clock = 1_000_000_000L
    TestDb(dbFile).use { db ->
        val store = SessionStore(db)
        val models = manager(store) { "ไทย API" }
        // A paused tail and a later tail cross two consecutive frame ranges.
        val input = Speaker {
            it.append(shortArrayOf(1, 2), 2)
            it.boundary()
            it.append(shortArrayOf(3, 4, 5), 3)
        }
        check(MeetingWorker(models.reserve(), store, audio, "new-meeting", input, "Build sync", true, now = { clock }).run() == null)
        val session = checkNotNull(store.find("new-meeting"))
        check(session.completion() == "Transcription complete" && session.captured == 5L && session.finalized == 5L)
        check(!session.saved && session.model == EDGE && session.captureEnded && !audio.pending(session, clock))
        check(audio.read(session.id, 1) == null)
        check(store.text(session.id, 1) == listOf("ไทย API"))
        store.rename(session.id, "Design sync")
        store.save(session.id)
        val saved = checkNotNull(store.find(session.id))
        check(saved.saved && saved.name == "Design sync" && store.meetings().size == 1)
        check(transcriptText(store.text(session.id)) == "ไทย API\nไทย API")
        for (markdown in listOf(false, true)) {
            val output = exportTranscript(saved, store.text(saved.id), markdown)
            check(output.contains("Design sync") && output.contains(EDGE.version) && output.contains(EDGE.profile))
            check(output.endsWith("ไทย API\nไทย API\n"))
            check(output.startsWith(if (markdown) "# Design sync" else "Design sync"))
        }
        audio.discard(session.id)
        store.delete(session.id)
        check(store.find(session.id) == null && store.text(session.id).isEmpty())

        val decoding = CountDownLatch(1)
        val release = CountDownLatch(1)
        val produced = CountDownLatch(1)
        val stalled = manager(store) {
            decoding.countDown()
            check(release.await(5, TimeUnit.SECONDS))
            ""
        }
        val slow = Speaker { sink ->
            val pcm = ShortArray(CHUNK_FRAMES)
            sink.append(pcm, pcm.size)
            check(decoding.await(5, TimeUnit.SECONDS))
            repeat(3) { sink.append(pcm, pcm.size) }
            produced.countDown()
        }
        val exec = Executors.newSingleThreadExecutor()
        try {
            val result = exec.submit<String?> { MeetingWorker(stalled.reserve(), store, audio, "slow",
                slow, now = { clock }).run() }
            check(produced.await(5, TimeUnit.SECONDS))
            check(runCatching { stalled.reserve(BASE.id) }.isFailure)
            release.countDown()
            check(result.get(5, TimeUnit.SECONDS) == null)
            check(store.text("slow") == List(4) { "" })
        } finally { release.countDown(); exec.shutdownNow() }

        val small = PendingAudio(directory.resolve("small"), budget = 9, minimumFree = 0)
        val disk = Speaker { it.append(shortArrayOf(1), 1) }
        check(MeetingWorker(models.reserve(), store, small, "disk", disk, now = { clock }).run()?.contains("limit reached") == true)
        check(store.find("disk")?.let { it.state == "interrupted" && it.captured == 1L && it.finalized == 0L } == true)
        check(disk.stopped)

        for ((id, consent) in listOf("recover" to true, "expire" to true, "private" to false, "retry" to true)) {
            store.begin(id, EDGE, consent = consent, now = clock)
            val one = Chunk(1, 0, shortArrayOf(1))
            audio.write(id, one)
            audio.write(id, Chunk(2, 1, shortArrayOf(2)))
            store.commit(id, EDGE, one, "already finalized")
            if (id != "retry") store.captureEnded(id, 2, null)
        }
    }
    TestDb(dbFile).use { db ->
        val store = SessionStore(db)
        audio.prune(store, clock + 1)
        val interrupted = checkNotNull(store.find("recover"))
        check(interrupted.state == "interrupted" && audio.pending(interrupted, clock + 1))
        check(audio.read("recover", 1) == null && audio.read("private", 2) == null)
        val model = manager(store) { "recovered" }
        check(MeetingWorker(model.reserve(), store, audio, interrupted.id, null, recovery = interrupted,
            now = { clock + 1 }).run() == null)
        check(store.text(interrupted.id) == listOf("already finalized", "recovered"))
        check(store.find(interrupted.id)?.state == "finished" && audio.read("recover", 2) == null)
        val retry = checkNotNull(store.find("retry"))
        val faulty = manager(store) { error("Decoder interrupted") }
        check(MeetingWorker(faulty.reserve(), store, audio, retry.id, null, recovery = retry, now = { clock + 1 }).run() == "Decoder interrupted")
        check(audio.pending(checkNotNull(store.find(retry.id)), clock + 1))
        val loss = MeetingWorker(model.reserve(), store, audio, retry.id, null,
            recovery = checkNotNull(store.find(retry.id)), now = { clock + 1 }).run()
        check(loss?.contains("Only the recovered transcript") == true && store.find(retry.id)?.captured == null)
        val expiry = checkNotNull(store.find("expire"))
        check(!audio.pending(expiry, clock + RECOVERY_MS) && !audio.pending(expiry, clock - 1))
        check(MeetingWorker(model.reserve(), store, audio, expiry.id, null,
            recovery = expiry, now = { clock + RECOVERY_MS }).run()?.contains("expired") == true)
        audio.prune(store, clock + RECOVERY_MS)
        check(audio.read("expire", 2) == null)
    }
    TestDb(directory.resolve("full-hour.db")).use { db ->
        val store = SessionStore(db)
        val fullSpool = PendingAudio(directory.resolve("full-hour"), minimumFree = 0)
        val written = CountDownLatch(1)
        val full = manager(store) { check(written.await(25, TimeUnit.SECONDS)); "" }
        val source = Speaker { sink ->
            val input = ShortArray(CHUNK_FRAMES)
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(24)
            for (sequence in 1L..360) {
                sink.append(input, input.size)
                while (!fullSpool.has("full", sequence)) {
                    check(System.nanoTime() < deadline) { "Timed out staging the synthetic hour" }
                    Thread.sleep(2)
                }
            }
            written.countDown()
        }
        check(MeetingWorker(full.reserve(), store, fullSpool, "full", source, now = { clock }).run() == null)
        check(store.find("full")?.let { it.finalized == MEETING_FRAMES && it.chunks == 360L } == true)
        check(fullSpool.read("full", 360) == null)
    }
    val importRoot = directory.resolve("import")
    val file = File(args[1])
    val incomplete = runCatching {
        ModelFiles.prepare(importRoot, BASE) { byteArrayOf(42).inputStream() }
    }
    check(incomplete.exceptionOrNull()?.message?.contains("Incomplete") == true)
    check(importRoot.listFiles().orEmpty().isEmpty())
    val stage = ModelFiles.prepare(importRoot, BASE) { file.inputStream() }
    val published = importRoot.resolve("installed")
    ModelFiles.publish(stage, published)
    ModelFiles.verify(published, BASE)
    check(!stage.exists() && published.resolve(BASE_FILENAME).length() == BASE_BYTES)

    check(MEETING_FRAMES == 57_600_000L && MEETING_FRAMES * 2 + 360 * 8 < SPOOL_BYTES)
    check(recordingPresentation("Recording", true).pause && recordingPresentation("Paused", true).resume)
    check(recordingPresentation("Draining", true).stop && recordingPresentation("Draining", true).label.contains("Transcribing"))
    check(recordingPresentation("Recovering", true).stop && !recordingPresentation("Recovering", true).pause)
    println("B4 meeting pipeline, recovery, storage limits, persistence, export, and recording state checks passed.")
}
