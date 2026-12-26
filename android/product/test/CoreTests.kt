package org.thaibridge.app

import java.io.Closeable
import java.io.File
import java.sql.DriverManager
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

internal class TestDb(file: File) : Database, Closeable {
    private val connection = DriverManager.getConnection("jdbc:sqlite:" + file.absolutePath)
    init { exec("PRAGMA foreign_keys=ON") }

    override fun exec(sql: String, vararg args: Any) {
        connection.prepareStatement(sql).use { query ->
            args.forEachIndexed { i, value -> query.setObject(i + 1, value) }
            query.execute()
        }
    }
    override fun rows(sql: String, vararg args: String): List<List<String?>> =
        connection.prepareStatement(sql).use { query ->
            args.forEachIndexed { i, value -> query.setString(i + 1, value) }
            query.executeQuery().use { cursor ->
                buildList { while (cursor.next()) add(List(cursor.metaData.columnCount) { cursor.getString(it + 1) }) }
            }
        }
    override fun transaction(operation: () -> Unit) {
        connection.autoCommit = false
        try { operation(); connection.commit() } catch (error: Exception) {
            connection.rollback()
            throw error
        } finally { connection.autoCommit = true }
    }
    override fun close() = connection.close()
}

private val other = Model("test", "revision-2", "fake-runtime", "test-profile")
private class Fake(val decodePcm: (ShortArray) -> String = { "" }) : AsrDecoder {
    var closes = 0
    override fun decode(pcm: ShortArray) = decodePcm(pcm)
    override fun close() { check(++closes == 1) }
}
private class Source(val feed: (FrameSink) -> Unit) : AudioInput {
    val stops = AtomicInteger()
    override fun record(sink: FrameSink) = feed(sink)
    override fun stop() { stops.incrementAndGet() }
}
private fun rejects(message: String, action: () -> Unit) {
    val error = runCatching(action).exceptionOrNull() ?: error("Expected failure: $message")
    check(error.message.orEmpty().contains(message, ignoreCase = true)) { "Unexpected failure: $error" }
}
private fun CountDownLatch.expect() = check(await(5, TimeUnit.SECONDS)) { "Timed out in fake capture" }

private fun exclusivity(store: SessionStore) {
    val fake = Fake()
    var removed = false
    val manager = ModelManager(store, mapOf(EDGE to { Fake() }, other to { fake })) { removed = true }
    check(store.defaultId() == EDGE.id)
    manager.setDefault(other.id)
    val competitors = Executors.newFixedThreadPool(8)
    val go = CountDownLatch(1)
    try {
        val attempts = (0 until 8).map {
            competitors.submit<ModelManager.Lease?> {
                go.expect()
                runCatching { manager.reserve(EDGE.id) }.getOrNull()
            }
        }
        go.countDown()
        val only = attempts.mapNotNull { it.get(5, TimeUnit.SECONDS) }.single()
        only.use {
            check(it.model == EDGE && store.defaultId() == other.id)
            rejects("another session") { manager.reserveStreaming() }
            rejects("locked") { manager.setDefault(other.id) }
            rejects("in use") { manager.remove(EDGE.id) }
            it.open()
            rejects("already") { it.open() }
        }
        rejects("closed") { only.open() }
        rejects("not open") { only.decode(shortArrayOf(1)) }
        val streaming = manager.reserveStreaming()
        streaming.use {
            rejects("another session") { manager.reserve() }
            rejects("another session") { manager.reserveStreaming() }
            rejects("locked") { manager.setDefault(EDGE.id) }
        }
        manager.reserveStreaming().use {
            streaming.close()
            rejects("another session") { manager.reserve() }
        }
        manager.reserve().use { check(it.model == other); it.open() }
        check(fake.closes == 1)
        check(!removed)
        manager.remove(other.id)
        check(removed)
        rejects("unavailable") { manager.reserve(BASE_ID) }
        rejects("incompatible") { manager.reserve("unknown") }
    } finally {
        competitors.shutdownNow()
    }
}

private fun ordered(store: SessionStore, db: TestDb) {
    val values = mutableListOf<List<Short>>()
    val fake = Fake {
        values.add(it.toList())
        if (values.size == 1) "" else "ไทย"
    }
    val manager = ModelManager(store, mapOf(other to { fake })) { error("Unexpected deletion") }
    val source = Source {
        it.append(shortArrayOf(1, 2), 2)
        store.segment("ordered", CaptureSegment(0, 2, 100, 200))
        it.boundary() // Pause releases the current segment. Resume continues the frame cursor.
        it.append(shortArrayOf(3, 4, 5, 6, 7), 5)
        store.segment("ordered", CaptureSegment(2, 7, 300, 550))
    }
    check(Transcription(manager.reserve(), source, store, "ordered", chunkFrames = 3).run() == null)
    check(values == listOf(listOf<Short>(1, 2), listOf<Short>(3, 4, 5), listOf<Short>(6, 7)))
    check(fake.closes == 1)
    check(db.scalar("SELECT group_concat(first_frame, ',') FROM (SELECT first_frame FROM transcripts ORDER BY sequence)") == "0,2,5")
    check(db.scalar("SELECT text FROM transcripts WHERE sequence=1") == "")
    check(db.scalar("SELECT text FROM transcripts WHERE sequence=3") == "ไทย")
    check(db.scalar("SELECT count(*) FROM transcripts WHERE model_id=? AND version=? AND engine=? AND profile=?",
        other.id, other.version, other.engine, other.profile) == "3")
    check(db.scalar("SELECT state||':'||finalized_frames||':'||captured_frames FROM sessions WHERE id='ordered'") == "finished:7:7")
}

private fun backlog(store: SessionStore, db: TestDb, overflow: Boolean) {
    val entered = CountDownLatch(1)
    val produced = CountDownLatch(1)
    val unblock = CountDownLatch(1)
    val fake = Fake { entered.countDown(); unblock.expect(); "ก" }
    val manager = ModelManager(store, mapOf(other to { fake })) { error("Unexpected deletion") }
    val id = if (overflow) "overflow" else "slow"
    val source = Source {
        it.append(shortArrayOf(1), 1)
        entered.expect()
        try {
            it.append(shortArrayOf(2, 3), 2)
            if (overflow) it.append(shortArrayOf(4, 5), 2)
        } finally { produced.countDown() }
    }
    val runner = Transcription(manager.reserve(), source, store, id, capacity = 2, chunkFrames = 1)
    val thread = Executors.newSingleThreadExecutor()
    try {
        val result = thread.submit<String?> { runner.run() }
        produced.expect() // The mic producer returned while the decoder remained blocked.
        rejects("another session") { manager.reserve() }
        rejects("in use") { manager.remove(other.id) }
        unblock.countDown()
        val error = result.get(5, TimeUnit.SECONDS)
        if (overflow) check(error?.contains("queue full") == true) else check(error == null)
        val expected = if (overflow) "interrupted:5:3" else "finished:3:3"
        check(db.scalar("SELECT state||':'||captured_frames||':'||finalized_frames FROM sessions WHERE id=?", id) == expected)
        check(fake.closes == 1)
    } finally { unblock.countDown(); thread.shutdownNow() }
}

private fun failures(store: SessionStore, db: TestDb) {
    val fake = Fake { pcm -> if (pcm[0].toInt() == 2) error("Decoder failure") else "first" }
    val manager = ModelManager(store, mapOf(other to { fake })) { error("Unexpected deletion") }
    val source = Source { it.append(shortArrayOf(1, 2, 3), 3) }
    check(Transcription(manager.reserve(), source, store, "fail", chunkFrames = 1).run() == "Decoder failure")
    check(fake.closes == 1 && source.stops.get() > 0)
    check(db.scalar("SELECT state||':'||finalized_frames||':'||captured_frames FROM sessions WHERE id='fail'") == "interrupted:1:3")
    manager.reserve().close()
    val missing = ModelManager(store, mapOf(other to { error("Model missing") })) { error("Unexpected deletion") }
    val unused = Source { error("Microphone opened on failed start") }
    check(Transcription(missing.reserve(), unused, store, "missing").run() == "Model missing")
    missing.reserve().close()

    val failedMic = Fake()
    val micManager = ModelManager(store, mapOf(other to { failedMic })) { error("Unexpected deletion") }
    check(Transcription(micManager.reserve(), Source { error("Permission revoked") }, store, "mic").run() == "Permission revoked")
    check(failedMic.closes == 1)
    val offline = ModelManager(store, mapOf(other to { throw UnsatisfiedLinkError() })) { error("Unexpected deletion") }
    check(Transcription(offline.reserve(), unused, store, "abi").run() == "Incompatible native ASR library.")
    offline.reserve().close()
}

private fun stopDuringLoad(store: SessionStore, db: TestDb) {
    val opening = CountDownLatch(1)
    val finishOpen = CountDownLatch(1)
    val fake = Fake()
    val manager = ModelManager(store, mapOf(other to {
        opening.countDown()
        finishOpen.expect()
        fake
    })) { error("Unexpected deletion") }
    val input = Source { error("Microphone opened after Stop") }
    val session = Transcription(manager.reserve(), input, store, "cancel-load")
    val worker = Executors.newSingleThreadExecutor()
    try {
        val result = worker.submit<String?> { session.run() }
        opening.expect()
        session.stop()
        rejects("another session") { manager.reserve() }
        finishOpen.countDown()
        check(result.get(5, TimeUnit.SECONDS) == null && fake.closes == 1)
        check(db.scalar("SELECT state||':'||captured_frames FROM sessions WHERE id='cancel-load'") == "finished:0")
        manager.reserve().close()
    } finally { finishOpen.countDown(); worker.shutdownNow() }
}

private fun interruptedDrain(store: SessionStore, db: TestDb) {
    val draining = CountDownLatch(1)
    val release = CountDownLatch(1)
    val fake = Fake { draining.countDown(); release.expect(); "" }
    val manager = ModelManager(store, mapOf(other to { fake })) { error("Unexpected deletion") }
    val session = Transcription(manager.reserve(), Source { it.append(shortArrayOf(42), 1) },
        store, "interrupted-drain")
    val worker = Executors.newSingleThreadExecutor()
    try {
        val result = worker.submit<String?> { session.run() }
        draining.expect()
        session.interrupt("Service destroyed")
        rejects("another session") { manager.reserve() }
        release.countDown()
        check(result.get(5, TimeUnit.SECONDS) == "Service destroyed")
        check(fake.closes == 1)
        check(db.scalar("SELECT state||':'||finalized_frames FROM sessions WHERE id='interrupted-drain'") == "interrupted:1")
        manager.reserve().close()
    } finally { release.countDown(); worker.shutdownNow() }
}

private fun persistenceFailure(store: SessionStore, db: TestDb) {
    db.exec("""CREATE TEMP TRIGGER test_full BEFORE INSERT ON transcripts WHEN NEW.session_id='disk'
        BEGIN SELECT RAISE(ABORT, 'Simulated database full'); END""")
    val fake = Fake()
    val manager = ModelManager(store, mapOf(other to { fake })) { error("Unexpected deletion") }
    val result = Transcription(manager.reserve(), Source { it.append(shortArrayOf(1), 1) }, store, "disk").run()
    check(result != null && fake.closes == 1)
    check(db.scalar("SELECT state||':'||finalized_frames||':'||captured_frames FROM sessions WHERE id='disk'") == "interrupted:0:1")
    manager.reserve().close()
}

private fun releaseFailure(store: SessionStore, db: TestDb) {
    var attempts = 0
    val fake = object : AsrDecoder {
        override fun decode(pcm: ShortArray) = ""
        override fun close() { attempts++; error("Uncertain native release") }
    }
    val manager = ModelManager(store, mapOf(other to { fake })) { error("Deletion after failed close") }
    val lease = manager.reserve()
    val result = Transcription(lease, Source { }, store, "close-failed").run()
    check(result?.contains("release failed") == true)
    lease.close()
    check(attempts == 1)
    rejects("another session") { manager.reserve() }
    rejects("in use") { manager.remove(other.id) }
    check(db.scalar("SELECT state FROM sessions WHERE id='close-failed'") == "interrupted")
}

private fun keywordPersistence(store: SessionStore) {
    val list = "ThaiBridge = ไทยบริดจ์ | ไทบริดจ์"
    check(keywordListValid(list) && !keywordListValid("keyword = "))
    check(!keywordListValid(List(65) { "term $it" }.joinToString("\n")))
    store.saveKeywordSettings(true, list)
    val model = EDGE.withKeywords(store.activeKeywordList())
    check(model.profile.endsWith("boost=verified-v1") && BASE.withKeywords(list) == BASE)
    store.begin("keyword-recovery", model, consent = true, now = 10, keywords = list)
    store.commit("keyword-recovery", model, Chunk(1, 0, shortArrayOf(1)), Recognition("plain", "boosted"))
    check(store.segments("keyword-recovery").single().effectiveText == "boosted")
    check(store.originalText("keyword-recovery") == listOf("plain"))
    store.saveEdit("keyword-recovery", 1, "plain")
    check(store.segments("keyword-recovery").single().effectiveText == "plain")
    store.resetEdit("keyword-recovery", 1)
    check(store.segments("keyword-recovery").single().effectiveText == "boosted")
    store.saveKeywordSettings(false, list)
    check(store.activeKeywordList().isEmpty() && store.find("keyword-recovery")?.recoveryKeywords == list)
    store.end("keyword-recovery", 1, "Interrupted")
    store.expireRecoveryKeywords(10 + RECOVERY_MS)
    check(store.find("keyword-recovery")?.recoveryKeywords == "")
    store.begin("keyword-no-consent", model, keywords = list)
    check(store.find("keyword-no-consent")?.recoveryKeywords == "")
    store.end("keyword-no-consent", 0, null)
}

fun main(args: Array<String>) {
    Class.forName("org.sqlite.JDBC")
    val file = File(args.single(), "test.db")
    TestDb(file).use { db ->
        val store = SessionStore(db)
        exclusivity(store)
        ordered(store, db)
        backlog(store, db, false)
        backlog(store, db, true)
        failures(store, db)
        stopDuringLoad(store, db)
        interruptedDrain(store, db)
        persistenceFailure(store, db)
        releaseFailure(store, db)
        keywordPersistence(store)
        store.begin("killed", other)
        store.commit("killed", other, Chunk(1, 0, shortArrayOf(42)), "")
        rejects("Invalid transcript") { store.commit("killed", other, Chunk(1, 0, shortArrayOf(42)), "") }
        rejects("Invalid transcript") { store.commit("killed", other, Chunk(2, 8, shortArrayOf(1)), "bad order") }
        rejects("Invalid transcript") { store.commit("killed", EDGE, Chunk(2, 1, shortArrayOf(1)), "wrong model") }
    }
    TestDb(file).use { db ->
        val reopened = SessionStore(db)
        check(reopened.defaultId() == other.id)
        check(db.scalar("SELECT count(*) FROM capture_segments WHERE session_id='ordered'") == "2")
        check(db.scalar("SELECT end_frame FROM capture_segments WHERE session_id='ordered' AND start_ns=300") == "7")
        check(db.scalar("SELECT state FROM sessions WHERE id='ordered'") == "finished")
        check(db.scalar("SELECT state||':'||finalized_frames FROM sessions WHERE id='killed'") == "interrupted:1")
        check(db.scalar("SELECT captured_frames FROM sessions WHERE id='killed'") == null)
        check(db.scalar("SELECT count(*) FROM transcripts WHERE session_id='killed'") == "1")
    }
    val missing = File(args.single(), "missing")
    rejects("missing") { EdgeAdapter.open(missing) }
    check(missing.mkdir())
    for (name in listOf("model.safetensors", "config.json", "tokenizer.json", "vocab.json")) missing.resolve(name).writeText("bad")
    rejects("Corrupt") { EdgeAdapter.open(missing) }
    println("PASS · exclusive Start, immutable model selection, default persistence, ownership during drain, ordered partial and empty chunks, bounded overflow, failed loads/decodes, close and SQLite restart.")
}
