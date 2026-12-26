package org.thaibridge.app

import java.io.File

fun main(args: Array<String>) {
    val path = File(args[0], "merge.sqlite")
    TestDb(path).use { db ->
        val store = SessionStore(db)
        val whisper = Model("whisper-test", "v2", "whisper", "profile")
        store.begin("edge", EDGE, "First")
        store.commit("edge", EDGE, Chunk(1, 0, ShortArray(16_000)), Recognition("original", "boosted"))
        store.commit("edge", EDGE, Chunk(2, 16_000, ShortArray(8_000)), "")
        store.saveEdit("edge", 1, "edited")
        store.end("edge", 24_000, null)
        store.save("edge")
        store.begin("other", whisper, "Second")
        store.commit("other", whisper, Chunk(1, 0, ShortArray(16_000)), "second")
        store.end("other", 19_200, "Interrupted")
        store.save("other")
        store.saveKeywordSettings(true, "ThaiBridge")
        store.saveSetting("theme_mode", "dark")
        // Restore the v3 schema shape on this synthetic fixture, retaining its data.
        db.exec("DROP TRIGGER require_order")
        db.exec("DROP TRIGGER advance_cursor")
        db.exec("ALTER TABLE transcripts RENAME TO transcripts_v4")
        db.exec("""CREATE TABLE transcripts (session_id TEXT NOT NULL REFERENCES sessions(id),
            sequence INTEGER NOT NULL, first_frame INTEGER NOT NULL, frames INTEGER NOT NULL CHECK(frames > 0),
            text TEXT NOT NULL, model_id TEXT NOT NULL, version TEXT NOT NULL, engine TEXT NOT NULL,
            profile TEXT NOT NULL, boosted_text TEXT, PRIMARY KEY(session_id,sequence))""")
        db.exec("""INSERT INTO transcripts SELECT session_id,sequence,first_frame,frames,text,model_id,version,engine,
            profile,boosted_text FROM transcripts_v4""")
        db.exec("DROP TABLE transcripts_v4")
        db.exec("PRAGMA user_version = 3")
    }
    TestDb(path).use { db ->
        val store = SessionStore(db)
        check(db.scalar("PRAGMA user_version") == "4")
        check(store.activeKeywordList() == "ThaiBridge" && store.themeMode() == "dark")
        val originals = listOf("edge", "other").associateWith(store::segments)
        val merged = store.mergeSessions(listOf("edge", "other"), "Merged", true, 1)
        val meeting = checkNotNull(store.find(merged))
        val segments = store.segments(merged)
        check(meeting.model.id == "mixed" && meeting.state == "interrupted" && meeting.saved)
        check(meeting.captured == 43_200L && meeting.finalized == 40_000L && meeting.recoveryUntil == 0L)
        check(segments.map { it.firstFrame } == listOf(0L, 16_000L, 24_000L))
        check(segments.map { it.origin?.firstFrame } == listOf(0L, 16_000L, 0L))
        check(segments.map { it.origin?.sessionId } == listOf("edge", "edge", "other"))
        check(segments.map { it.model?.id } == listOf(EDGE.id, EDGE.id, "whisper-test"))
        check(store.originalText(merged) == listOf("original", "", "second"))
        check(store.text(merged) == listOf("edited", "", "second") && segments.first().boostedText == "boosted")
        check(exportTimestampedTranscript(meeting, segments, true).contains("Contributing model: whisper-test"))
        check(exportTimestampedTranscript(meeting, segments, false).contains("Source: other"))
        val nested = store.mergeSessions(listOf("other", merged), "Nested", false, 2)
        check(store.segments(nested).map { it.firstFrame } == listOf(0L, 0L, 16_000L, 24_000L))
        check(store.segments(nested).map { it.origin?.sessionId } == listOf("other", "edge", "edge", "other"))
        store.resetEdit(merged, 1)
        check(store.text(merged).first() == "boosted")
        check(originals.all { (id, rows) -> store.segments(id) == rows })
        check(runCatching { store.mergeSessions(listOf("edge", "absent"), "Invalid", true, 3) }.isFailure)
        check(store.meetings().size == 4)
        store.delete("edge")
        check(store.segments(merged).first().origin?.sessionId == "edge")
    }
    println("PASS · v3 migration, mixed and nested merges, layer fidelity, ordering, provenance, export, and source isolation.")
}
