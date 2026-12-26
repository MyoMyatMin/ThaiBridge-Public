package org.thaibridge.app

import java.io.File
import java.text.Normalizer

private fun testSynthetic01Migration(dir: File) {
    val dbFile = dir.resolve("legacy-0.1.db")
    val now = 1_700_000_000_000L
    // Build an exact ThaiBridge 0.1 SQLite database before opening 0.2 SessionStore.
    TestDb(dbFile).use { db ->
        db.exec("CREATE TABLE settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
        db.exec("""CREATE TABLE sessions (
            id TEXT PRIMARY KEY, model_id TEXT NOT NULL, version TEXT NOT NULL, engine TEXT NOT NULL,
            profile TEXT NOT NULL, started_ms INTEGER NOT NULL, state TEXT NOT NULL,
            captured_frames INTEGER, reason TEXT, finalized_frames INTEGER NOT NULL DEFAULT 0,
            chunks INTEGER NOT NULL DEFAULT 0, name TEXT NOT NULL DEFAULT '',
            saved INTEGER NOT NULL DEFAULT 1, recovery_until INTEGER NOT NULL DEFAULT 0,
            capture_ended INTEGER NOT NULL DEFAULT 0, capture_problem TEXT)""")
        db.exec("""CREATE TABLE transcripts (
            session_id TEXT NOT NULL REFERENCES sessions(id), sequence INTEGER NOT NULL,
            first_frame INTEGER NOT NULL, frames INTEGER NOT NULL CHECK(frames > 0), text TEXT NOT NULL,
            model_id TEXT NOT NULL, version TEXT NOT NULL, engine TEXT NOT NULL, profile TEXT NOT NULL,
            PRIMARY KEY(session_id, sequence))""")
        db.exec("""CREATE TABLE capture_segments (
            session_id TEXT NOT NULL REFERENCES sessions(id), first_frame INTEGER NOT NULL,
            end_frame INTEGER NOT NULL CHECK(end_frame >= first_frame), start_ns INTEGER NOT NULL,
            release_ns INTEGER NOT NULL CHECK(release_ns >= start_ns), PRIMARY KEY(session_id,start_ns))""")
        db.exec("""CREATE TRIGGER require_order BEFORE INSERT ON transcripts
            WHEN NOT EXISTS (SELECT 1 FROM sessions WHERE id=NEW.session_id AND state='active'
                AND chunks+1=NEW.sequence AND finalized_frames=NEW.first_frame
                AND model_id=NEW.model_id AND version=NEW.version AND engine=NEW.engine AND profile=NEW.profile)
            BEGIN SELECT RAISE(ABORT, 'Invalid transcript sequence or attribution'); END""")
        db.exec("""CREATE TRIGGER advance_cursor AFTER INSERT ON transcripts
            BEGIN UPDATE sessions SET chunks=NEW.sequence, finalized_frames=NEW.first_frame+NEW.frames
            WHERE id=NEW.session_id; END""")

        db.exec("INSERT INTO settings(key,value) VALUES ('default_model', ?)", EDGE.id)
        // Finished 0.1 session
        db.exec("""INSERT INTO sessions(id,model_id,version,engine,profile,started_ms,state,captured_frames,reason,finalized_frames,chunks,name,saved,recovery_until,capture_ended,capture_problem)
            VALUES ('s1',?,?,?,?,?,'finished',320000,NULL,0,0,'Weekly sync',1,0,1,'')""",
            EDGE.id, EDGE.version, EDGE.engine, EDGE.profile, now - 10_000L)
        db.exec("""INSERT INTO sessions(id,model_id,version,engine,profile,started_ms,state,captured_frames,reason,finalized_frames,chunks,name,saved,recovery_until,capture_ended,capture_problem)
            VALUES ('s2',?,?,?,?,?,'interrupted',NULL,'Service stopped',0,0,'',0,?,0,'')""",
            BASE.id, BASE.version, BASE.engine, BASE.profile, now - 5_000L, now + RECOVERY_MS)
        db.exec("""INSERT INTO sessions(id,model_id,version,engine,profile,started_ms,state,captured_frames,reason,finalized_frames,chunks,name,saved,recovery_until,capture_ended,capture_problem)
            VALUES ('s3-active',?,?,?,?,?,'active',NULL,NULL,0,0,'Crashed sync',0,0,0,NULL)""",
            EDGE.id, EDGE.version, EDGE.engine, EDGE.profile, now - 2_000L)

        // Commit transcripts via temporary active state, just as 0.1 did.
        db.exec("UPDATE sessions SET state='active' WHERE id='s1'")
        db.exec("INSERT INTO transcripts VALUES ('s1',1,0,160000,'สวัสดีครับ team API',?,?,?,?)",
            EDGE.id, EDGE.version, EDGE.engine, EDGE.profile)
        db.exec("INSERT INTO transcripts VALUES ('s1',2,160000,160000,'ตรวจสอบยอด 1200 บาท',?,?,?,?)",
            EDGE.id, EDGE.version, EDGE.engine, EDGE.profile)
        db.exec("UPDATE sessions SET state='finished' WHERE id='s1'")
        db.exec("INSERT INTO capture_segments VALUES ('s1',0,320000,1000,2000)")

        db.exec("UPDATE sessions SET state='active' WHERE id='s2'")
        db.exec("INSERT INTO transcripts VALUES ('s2',1,0,160000,'บันทึกบางส่วน',?,?,?,?)",
            BASE.id, BASE.version, BASE.engine, BASE.profile)
        db.exec("UPDATE sessions SET state='interrupted' WHERE id='s2'")
        check(db.scalar("PRAGMA user_version") == "0")
    }

    TestDb(dbFile).use { db ->
        val store = SessionStore(db)
        check(db.scalar("PRAGMA user_version") == "4")
        check(store.defaultId() == EDGE.id)
        check(store.themeMode() == "system")
        check(store.preferredAiApp() == "ask")

        val s1 = checkNotNull(store.find("s1"))
        check(s1.state == "finished" && s1.saved && s1.captured == 320000L && s1.finalized == 320000L)
        check(s1.model == EDGE && s1.name == "Weekly sync")
        val segs1 = store.segments("s1")
        check(segs1.size == 2 && segs1[0].timeRange() == "00:00–00:10" && segs1[1].timeRange() == "00:10–00:20")
        check(segs1[0].originalText == "สวัสดีครับ team API" && !segs1[0].isEdited && segs1[0].boostedText == null)
        check(s1.recoveryKeywords.isEmpty())

        val s2 = checkNotNull(store.find("s2"))
        check(s2.state == "interrupted" && !s2.saved && s2.captured == null && s2.model == BASE)
        val s3 = checkNotNull(store.find("s3-active"))
        check(s3.state == "interrupted" && s3.reason == "Process ended before finalization")

        // Reversible editing preserves original ASR text in transcripts table
        store.saveEdit("s1", 1, "สวัสดีครับ Team API (edited)", now)
        check(store.editCount("s1") == 1)
        check(store.text("s1")[0] == "สวัสดีครับ Team API (edited)")
        check(store.originalText("s1")[0] == "สวัสดีครับ team API")
        check(db.scalar("SELECT text FROM transcripts WHERE session_id='s1' AND sequence=1") == "สวัสดีครับ team API")
        check(store.segments("s1")[0].isEdited)

        // Saving identical text removes the edit overlay row
        store.saveEdit("s1", 1, "สวัสดีครับ team API", now + 1)
        check(store.editCount("s1") == 0 && !store.segments("s1")[0].isEdited)

        // Re-edit both and resetAllEdits
        store.saveEdit("s1", 1, "Edit 1", now + 2)
        store.saveEdit("s1", 2, "Edit 2", now + 3)
        check(store.editCount("s1") == 2)
        store.resetAllEdits("s1")
        check(store.editCount("s1") == 0 && store.text("s1") == listOf("สวัสดีครับ team API", "ตรวจสอบยอด 1200 บาท"))

        // Search and filters
        store.saveEdit("s1", 2, "ตรวจสอบยอด 1500 บาท", now + 4)
        check(store.searchMeetings(query = "1500").map { it.id } == listOf("s1"))
        check(store.searchMeetings(query = "1200").isEmpty())
        check(store.searchMeetings(filter = "completed").map { it.id } == listOf("s1"))
        check(store.searchMeetings(filter = "needs_review").map { it.id }.toSet() == setOf("s2", "s3-active"))

        // Theme & AI settings persistence
        store.saveThemeMode("dark")
        store.savePreferredAiApp("gemini")
        check(store.themeMode() == "dark" && store.preferredAiApp() == "gemini")

        // Deleting session removes edits, transcripts, capture_segments, and session
        store.delete("s1")
        check(store.find("s1") == null)
        check(db.scalar("SELECT count(*) FROM transcript_edits WHERE session_id='s1'") == "0")
        check(db.scalar("SELECT count(*) FROM transcripts WHERE session_id='s1'") == "0")
    }
}

private fun testSearchAndPrompts(dir: File) {
    // Thai & Burmese NFC search & grapheme cluster mapping
    val thai = "วันนี้ทีมปฏิบัติการจะตรวจสอบยอดเงิน"
    val hits = findMatchRanges(thai, "ปฏิบัติการ")
    check(hits.size == 1 && thai.substring(hits[0].first, hits[0].last + 1) == "ปฏิบัติการ")

    val nfdThai = Normalizer.normalize("น้ำดื่ม", Normalizer.Form.NFD)
    val nfcHits = findMatchRanges(nfdThai, "น้ำ")
    check(nfcHits.size == 1 && nfdThai.substring(nfcHits[0].first, nfcHits[0].last + 1) == Normalizer.normalize("น้ำ", Normalizer.Form.NFD))

    val burmese = "မြန်မာဘာသာဖြင့် အစည်းအဝေး"
    val burmeseHits = findMatchRanges(burmese, "အစည်းအဝေး")
    check(burmeseHits.size == 1 && burmese.substring(burmeseHits[0].first, burmeseHits[0].last + 1) == "အစည်းအဝေး")

    // Custom prompt library CRUD & AI handoff payload builder
    TestDb(dir.resolve("prompts.db")).use { db ->
        val store = SessionStore(db)
        store.saveCustomPrompt("p1", "Tech glossary", "Translate and keep terms:\n{transcript}", 100L)
        store.saveCustomPrompt("p2", "Minutes", "Summarize decisions.", 200L)
        check(store.customPrompts().map { it.id } == listOf("p2", "p1"))
        store.saveCustomPrompt("p1", "Tech glossary v2", "Keep API names:\n{transcript}", 300L)
        check(store.customPrompts().first().title == "Tech glossary v2")
        store.deleteCustomPrompt("p2")
        check(store.customPrompts().size == 1)
    }

    val sample = "00:00–00:10\nทดสอบระบบ API"
    val trEn = AiHandoff.buildPayload(AiTask.TRANSLATION, AiLanguage.ENGLISH, sample)
    val trMy = AiHandoff.buildPayload(AiTask.TRANSLATION, AiLanguage.BURMESE, sample)
    val sumMy = AiHandoff.buildPayload(AiTask.SUMMARY, AiLanguage.BURMESE, sample)
    val actEn = AiHandoff.buildPayload(AiTask.ACTIONS, AiLanguage.ENGLISH, sample)
    val customPlaceholder = AiHandoff.buildPayload(AiTask.CUSTOM, AiLanguage.ENGLISH, sample, "Review:\n{transcript}\nEnd.")
    val plain = AiHandoff.buildPayload(AiTask.PLAIN, AiLanguage.BURMESE, sample)

    check(trEn.contains("English") && trEn.contains(sample))
    check(trMy.contains("Burmese") && trMy.contains(sample))
    check(sumMy.contains("Burmese") && sumMy.contains("summary"))
    check(actEn.contains("Not stated") && actEn.contains(sample))
    check(customPlaceholder == "Review:\n$sample\nEnd.")
    check(plain == sample)

    // Long transcript is never truncated and flags safe Share limit
    val huge = "ทดสอบ ".repeat(20_000)
    val hugePayload = AiHandoff.buildPayload(AiTask.TRANSLATION, AiLanguage.ENGLISH, huge)
    check(AiHandoff.exceedsShareLimit(hugePayload))
    check(hugePayload.contains(huge.trim()))
}

private fun testAudioTelemetryAndSpool(dir: File) {
    val silence = ShortArray(320)
    val silenceLevel = measurePcmLevel(silence)
    check(silenceLevel.normalized == 0f && !silenceLevel.signalDetected)

    val quiet = ShortArray(320) { i -> if (i % 2 == 0) 400 else -400 }
    val loud = ShortArray(320) { i -> if (i % 2 == 0) 12000 else -12000 }
    val qLevel = measurePcmLevel(quiet)
    val lLevel = measurePcmLevel(loud)
    check(qLevel.signalDetected && lLevel.signalDetected)
    check(lLevel.normalized > qLevel.normalized && lLevel.normalized <= 1f)

    check(pendingSeconds(0L) == 0)
    check(pendingSeconds(1L) == 1)
    check(pendingSeconds(16_000L) == 1)
    check(pendingSeconds(160_000L) == 10)

    val spool = PendingAudio(dir.resolve("spool"), minimumFree = 0)
    spool.write("rec", Chunk(1, 0, ShortArray(160_000)))
    spool.write("rec", Chunk(2, 160_000, ShortArray(32_000)))
    check(spool.pendingFrames("rec", 0L) == 192_000L)
    check(spool.pendingFrames("rec", 1L) == 32_000L)
    check(spool.pendingFrames("rec", 2L) == 0L)

    // Timestamped export check
    val meeting = Meeting(
        id = "m-01",
        name = "Ops sync",
        started = 1_700_000_000_000L,
        model = EDGE,
        state = "finished",
        captured = 192_000L,
        finalized = 192_000L,
        chunks = 2L,
        reason = null,
        saved = true,
        recoveryUntil = 0L,
        captureEnded = true,
        captureProblem = null,
        preview = "ทดสอบ"
    )
    val segs = listOf(
        TranscriptSegment(1, 0, 160_000, "เดิม", "แก้ไขแล้ว"),
        TranscriptSegment(2, 160_000, 32_000, "ส่วนที่สอง", null)
    )
    val md = exportTimestampedTranscript(meeting, segs, markdown = true)
    check(md.startsWith("# Ops sync") && md.contains("### 00:00–00:10") && md.contains("แก้ไขแล้ว") && md.contains("1 section edited"))
}

fun main(args: Array<String>) {
    Class.forName("org.sqlite.JDBC")
    val dir = File(args.single())
    testSynthetic01Migration(dir)
    testSearchAndPrompts(dir)
    testAudioTelemetryAndSpool(dir)
    println("PASS · 0.1->0.2 synthetic SQLite migration, reversible edits, NFC Thai/Burmese search, AI handoff payloads, audio level telemetry, and timestamped export.")
}
