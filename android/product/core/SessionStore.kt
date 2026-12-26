package org.thaibridge.app

import java.text.Normalizer
import java.util.Locale

/** Android uses bound SQLite statements. The host tests exercise the same schema and statements. */
internal interface Database {
    fun exec(sql: String, vararg args: Any)
    fun rows(sql: String, vararg args: String): List<List<String?>>
    fun scalar(sql: String, vararg args: String): String? = rows(sql, *args).firstOrNull()?.firstOrNull()
    fun transaction(operation: () -> Unit)
}

internal data class CaptureSegment(val firstFrame: Long, val endFrame: Long, val startNs: Long, val releaseNs: Long)

internal data class Meeting(val id: String, val name: String, val started: Long, val model: Model,
    val state: String, val captured: Long?, val finalized: Long, val chunks: Long, val reason: String?,
    val saved: Boolean, val recoveryUntil: Long, val captureEnded: Boolean, val captureProblem: String?, val preview: String)

internal data class TranscriptSegment(
    val sequence: Long,
    val firstFrame: Long,
    val frames: Long,
    val originalText: String,
    val editedText: String? = null
) {
    val effectiveText: String get() = editedText ?: originalText
    val isEdited: Boolean get() = editedText != null && editedText != originalText
}

internal data class CustomPrompt(
    val id: String,
    val title: String,
    val body: String,
    val updatedMs: Long
)

internal class SessionStore(private val db: Database) : ModelSettings {
    init {
        db.transaction {
            db.exec("CREATE TABLE IF NOT EXISTS settings (key TEXT PRIMARY KEY, value TEXT NOT NULL)")
            db.exec("""CREATE TABLE IF NOT EXISTS sessions (
                id TEXT PRIMARY KEY, model_id TEXT NOT NULL, version TEXT NOT NULL, engine TEXT NOT NULL,
                profile TEXT NOT NULL, started_ms INTEGER NOT NULL, state TEXT NOT NULL,
                captured_frames INTEGER, reason TEXT, finalized_frames INTEGER NOT NULL DEFAULT 0,
                chunks INTEGER NOT NULL DEFAULT 0)""")
            db.exec("""CREATE TABLE IF NOT EXISTS transcripts (
                session_id TEXT NOT NULL REFERENCES sessions(id), sequence INTEGER NOT NULL,
                first_frame INTEGER NOT NULL, frames INTEGER NOT NULL CHECK(frames > 0), text TEXT NOT NULL,
                model_id TEXT NOT NULL, version TEXT NOT NULL, engine TEXT NOT NULL, profile TEXT NOT NULL,
                PRIMARY KEY(session_id, sequence))""")
            db.exec("""CREATE TABLE IF NOT EXISTS capture_segments (
                session_id TEXT NOT NULL REFERENCES sessions(id), first_frame INTEGER NOT NULL,
                end_frame INTEGER NOT NULL CHECK(end_frame >= first_frame), start_ns INTEGER NOT NULL,
                release_ns INTEGER NOT NULL CHECK(release_ns >= start_ns), PRIMARY KEY(session_id,start_ns))""")
            db.exec("""CREATE TRIGGER IF NOT EXISTS require_order BEFORE INSERT ON transcripts
                WHEN NOT EXISTS (SELECT 1 FROM sessions WHERE id=NEW.session_id AND state='active'
                    AND chunks+1=NEW.sequence AND finalized_frames=NEW.first_frame
                    AND model_id=NEW.model_id AND version=NEW.version AND engine=NEW.engine AND profile=NEW.profile)
                BEGIN SELECT RAISE(ABORT, 'Invalid transcript sequence or attribution'); END""")
            db.exec("""CREATE TRIGGER IF NOT EXISTS advance_cursor AFTER INSERT ON transcripts
                BEGIN UPDATE sessions SET chunks=NEW.sequence, finalized_frames=NEW.first_frame+NEW.frames
                WHERE id=NEW.session_id; END""")
            val columns = db.rows("PRAGMA table_info(sessions)").map { it[1] }.toSet()
            for ((name, type) in mapOf("name" to "TEXT NOT NULL DEFAULT ''", "saved" to "INTEGER NOT NULL DEFAULT 1",
                "recovery_until" to "INTEGER NOT NULL DEFAULT 0", "capture_ended" to "INTEGER NOT NULL DEFAULT 0", "capture_problem" to "TEXT")) {
                if (name !in columns) db.exec("ALTER TABLE sessions ADD COLUMN $name $type")
            }
            val version = db.scalar("PRAGMA user_version")?.toIntOrNull() ?: 0
            if (version < 2) {
                db.exec("""CREATE TABLE IF NOT EXISTS transcript_edits (
                    session_id TEXT NOT NULL REFERENCES sessions(id), sequence INTEGER NOT NULL,
                    edited_text TEXT NOT NULL, updated_ms INTEGER NOT NULL,
                    PRIMARY KEY(session_id, sequence))""")
                db.exec("""CREATE TABLE IF NOT EXISTS custom_prompts (
                    id TEXT PRIMARY KEY, title TEXT NOT NULL, body TEXT NOT NULL, updated_ms INTEGER NOT NULL)""")
                db.exec("PRAGMA user_version = 2")
            }
        }
        // Construct once per process, before any reservation. The lost RAM tail has unknown length.
        db.exec("""UPDATE sessions SET state='interrupted', reason='Process ended before finalization'
            WHERE state='active'""")
    }

    fun setting(key: String): String? = db.scalar("SELECT value FROM settings WHERE key=?", key)
    fun saveSetting(key: String, value: String) =
        db.exec("INSERT OR REPLACE INTO settings(key,value) VALUES (?,?)", key, value)

    override fun defaultId() = setting("default_model") ?: EDGE.id
    override fun saveDefault(id: String) = saveSetting("default_model", id)

    fun themeMode(): String = setting("theme_mode")?.takeIf { it in setOf("system", "light", "dark") } ?: "system"
    fun saveThemeMode(mode: String) {
        require(mode in setOf("system", "light", "dark")) { "Unsupported theme mode: $mode" }
        saveSetting("theme_mode", mode)
    }

    fun preferredAiApp(): String = setting("preferred_ai_app")?.takeIf { it in setOf("ask", "chatgpt", "gemini") } ?: "ask"
    fun savePreferredAiApp(app: String) {
        require(app in setOf("ask", "chatgpt", "gemini")) { "Unsupported AI app preference: $app" }
        saveSetting("preferred_ai_app", app)
    }

    fun defaultAiTask(): String = setting("default_ai_task") ?: "translation"
    fun saveDefaultAiTask(task: String) = saveSetting("default_ai_task", task)

    fun defaultAiLanguage(): String = setting("default_ai_lang")?.takeIf { it in setOf("English", "Burmese") } ?: "English"
    fun saveDefaultAiLanguage(lang: String) {
        require(lang in setOf("English", "Burmese")) { "Unsupported output language: $lang" }
        saveSetting("default_ai_lang", lang)
    }

    fun begin(id: String, model: Model, name: String = "", consent: Boolean = false, now: Long = System.currentTimeMillis()) {
        db.exec("""INSERT INTO sessions(id,model_id,version,engine,profile,started_ms,state,name,saved,recovery_until)
            VALUES (?,?,?,?,?,?,'active',?,0,?)""", id, model.id, model.version, model.engine, model.profile,
            now, name.trim().take(100), if (consent) now + RECOVERY_MS else 0L)
    }

    fun commit(id: String, model: Model, chunk: Chunk, text: String) {
        db.exec("""INSERT INTO transcripts(session_id,sequence,first_frame,frames,text,model_id,version,engine,profile)
            VALUES (?,?,?,?,?,?,?,?,?)""", id, chunk.sequence, chunk.firstFrame, chunk.pcm.size, text,
            model.id, model.version, model.engine, model.profile)
    }

    fun segment(id: String, span: CaptureSegment) =
        db.exec("INSERT INTO capture_segments(session_id,first_frame,end_frame,start_ns,release_ns) VALUES (?,?,?,?,?)",
            id, span.firstFrame, span.endFrame, span.startNs, span.releaseNs)

    fun end(id: String, captured: Long, problem: String?) {
        if (problem == null) {
            check(db.scalar("SELECT finalized_frames FROM sessions WHERE id=? AND state='active'", id)?.toLong() == captured) {
                "Captured and finalized frame counts differ."
            }
            db.exec("UPDATE sessions SET state='finished', captured_frames=?, reason=NULL WHERE id=?", captured, id)
        } else {
            db.exec("UPDATE sessions SET state='interrupted', reason=?, captured_frames=? WHERE id=?", problem, captured, id)
        }
    }

    fun captureEnded(id: String, captured: Long, problem: String?) =
        db.exec("UPDATE sessions SET captured_frames=?, capture_ended=1, capture_problem=? WHERE id=?",
            captured, problem ?: "", id)

    fun resume(id: String) = db.exec("UPDATE sessions SET state='active' WHERE id=? AND state='interrupted'", id)

    fun endRecovery(meeting: Meeting, reason: String?) {
        val captured = meeting.captured
        if (captured != null) end(meeting.id, captured, reason)
        else db.exec("UPDATE sessions SET state='interrupted', reason=? WHERE id=?", reason ?: "Recording interrupted.", meeting.id)
    }

    private val meetingColumns = """id,name,started_ms,model_id,version,engine,profile,state,captured_frames,
        finalized_frames,chunks,reason,saved,recovery_until,capture_ended,capture_problem,coalesce((SELECT substr(coalesce(e.edited_text, t.text),1,140)
        FROM transcripts t LEFT JOIN transcript_edits e ON e.session_id=t.session_id AND e.sequence=t.sequence
        WHERE t.session_id=sessions.id AND coalesce(e.edited_text, t.text)<>'' ORDER BY t.sequence LIMIT 1),'')"""

    private fun meeting(row: List<String?>): Meeting {
        fun required(i: Int) = checkNotNull(row[i])
        return Meeting(required(0), required(1), required(2).toLong(), Model(required(3), required(4), required(5), required(6)),
            required(7), row[8]?.toLong(), required(9).toLong(), required(10).toLong(), row[11]?.ifBlank { null },
            required(12) == "1", required(13).toLong(), required(14) == "1", row[15]?.ifBlank { null }, required(16))
    }

    fun meetings(limit: Int = 100, offset: Int = 0) = db.rows(
        "SELECT $meetingColumns FROM sessions ORDER BY started_ms DESC, rowid DESC LIMIT ? OFFSET ?",
        limit.toString(), offset.toString()
    ).map(::meeting)

    fun searchMeetings(query: String = "", filter: String = "all", limit: Int = 200): List<Meeting> {
        val all = meetings(limit, 0).filter { meeting ->
            when (filter) {
                "completed" -> meeting.state == "finished" && meeting.saved
                "needs_review" -> meeting.state == "interrupted" || !meeting.saved
                else -> true
            }
        }
        val needle = Normalizer.normalize(query.trim(), Normalizer.Form.NFC).lowercase(Locale.ROOT)
        if (needle.isEmpty()) return all
        return all.filter { meeting ->
            val header = Normalizer.normalize("${meeting.label()} ${meeting.model.displayName()}", Normalizer.Form.NFC)
                .lowercase(Locale.ROOT)
            if (header.contains(needle)) return@filter true
            val body = Normalizer.normalize(transcriptText(text(meeting.id)), Normalizer.Form.NFC)
                .lowercase(Locale.ROOT)
            body.contains(needle)
        }
    }

    fun find(id: String) = db.rows("SELECT $meetingColumns FROM sessions WHERE id=?", id).firstOrNull()?.let(::meeting)

    fun segments(id: String, after: Long = 0): List<TranscriptSegment> = db.rows(
        """SELECT t.sequence, t.first_frame, t.frames, t.text, e.edited_text
           FROM transcripts t
           LEFT JOIN transcript_edits e ON e.session_id = t.session_id AND e.sequence = t.sequence
           WHERE t.session_id=? AND t.sequence>?
           ORDER BY t.sequence""",
        id, after.toString()
    ).map { row ->
        TranscriptSegment(
            sequence = checkNotNull(row[0]).toLong(),
            firstFrame = checkNotNull(row[1]).toLong(),
            frames = checkNotNull(row[2]).toLong(),
            originalText = checkNotNull(row[3]),
            editedText = row[4]
        )
    }

    fun text(id: String, after: Long = 0): List<String> = segments(id, after).map { it.effectiveText }

    fun originalText(id: String): List<String> = db.rows(
        "SELECT text FROM transcripts WHERE session_id=? ORDER BY sequence", id
    ).map { checkNotNull(it[0]) }

    fun saveEdit(id: String, sequence: Long, editedText: String, now: Long = System.currentTimeMillis()) {
        db.transaction {
            val original = db.scalar(
                "SELECT text FROM transcripts WHERE session_id=? AND sequence=?", id, sequence.toString()
            ) ?: error("Transcript segment not found.")
            if (editedText == original) {
                db.exec("DELETE FROM transcript_edits WHERE session_id=? AND sequence=?", id, sequence)
            } else {
                db.exec(
                    "INSERT OR REPLACE INTO transcript_edits(session_id,sequence,edited_text,updated_ms) VALUES (?,?,?,?)",
                    id, sequence, editedText, now
                )
            }
        }
    }

    fun resetEdit(id: String, sequence: Long) =
        db.exec("DELETE FROM transcript_edits WHERE session_id=? AND sequence=?", id, sequence)

    fun resetAllEdits(id: String) =
        db.exec("DELETE FROM transcript_edits WHERE session_id=?", id)

    fun editCount(id: String): Int =
        db.scalar("SELECT count(*) FROM transcript_edits WHERE session_id=?", id)?.toIntOrNull() ?: 0

    fun customPrompts(): List<CustomPrompt> = db.rows(
        "SELECT id, title, body, updated_ms FROM custom_prompts ORDER BY updated_ms DESC, title ASC"
    ).map { row ->
        CustomPrompt(checkNotNull(row[0]), checkNotNull(row[1]), checkNotNull(row[2]), checkNotNull(row[3]).toLong())
    }

    fun saveCustomPrompt(id: String, title: String, body: String, now: Long = System.currentTimeMillis()) {
        val cleanTitle = title.trim().take(80)
        val cleanBody = body.trim()
        require(cleanTitle.isNotEmpty()) { "Prompt name cannot be empty." }
        require(cleanBody.isNotEmpty()) { "Prompt instruction cannot be empty." }
        db.exec(
            "INSERT OR REPLACE INTO custom_prompts(id,title,body,updated_ms) VALUES (?,?,?,?)",
            id, cleanTitle, cleanBody, now
        )
    }

    fun deleteCustomPrompt(id: String) = db.exec("DELETE FROM custom_prompts WHERE id=?", id)

    fun rename(id: String, name: String) = db.exec("UPDATE sessions SET name=? WHERE id=? AND state<>'active'", name.trim().take(100), id)
    fun revokeRecovery(id: String) = db.exec("UPDATE sessions SET recovery_until=0 WHERE id=? AND state<>'active'", id)
    fun save(id: String) = db.exec("UPDATE sessions SET saved=1 WHERE id=? AND state<>'active'", id)
    fun delete(id: String) = db.transaction {
        db.exec("DELETE FROM transcript_edits WHERE session_id IN (SELECT id FROM sessions WHERE id=? AND state<>'active')", id)
        db.exec("DELETE FROM transcripts WHERE session_id IN (SELECT id FROM sessions WHERE id=? AND state<>'active')", id)
        db.exec("DELETE FROM capture_segments WHERE session_id IN (SELECT id FROM sessions WHERE id=? AND state<>'active')", id)
        db.exec("DELETE FROM sessions WHERE id=? AND state<>'active'", id)
    }

    fun latestInterruption() = db.scalar("SELECT reason FROM sessions ORDER BY started_ms DESC, rowid DESC LIMIT 1")
}
