package org.thaibridge.app

import java.io.File
import java.sql.DriverManager
import java.util.UUID

fun main(args: Array<String>) {
    val root = File(args[0])
    testQuickConversationLifecycle()
    testExternalHandoffPayloads()
    testSaveToHistoryAndPreferences(root)
    testStreamingModelPackVerification()
    println("PASS · Quick Conversation 480 ms lifecycle, partial replacement, multi-turn dedup, error preservation, copy/translate payloads, History save, and streaming pack metadata.")
}

private fun testQuickConversationLifecycle() {
    var now = 1_700_000_000_000L
    val state = QuickConversationState { now.also { now += 1000L } }

    check(state.snapshot().phase == QuickPhase.IDLE)
    check(state.snapshot().lookaheadMs == 960)

    // Turn 1: loading -> listening -> replaceable partials -> final
    state.beginLoading(960)
    check(state.snapshot().phase == QuickPhase.LOADING)
    state.onReady(960)
    check(state.snapshot().phase == QuickPhase.LISTENING)
    check(state.snapshot().actualLookaheadMs == 960)

    state.onPartial(1, "สวัสดี")
    check(state.snapshot().partial == QuickPartial(1, "สวัสดี"))
    state.onPartial(1, "สวัสดีครับ")
    check(state.snapshot().partial == QuickPartial(1, "สวัสดีครับ"))
    check(state.snapshot().turns.isEmpty())

    state.onFinal(1, "สวัสดีครับ", 0, 16_000, "silence")
    check(state.snapshot().partial == null)
    check(state.snapshot().turns.size == 1)
    check(state.snapshot().turns[0].originalText == "สวัสดีครับ")

    // Duplicate final in same generation ignored
    state.onFinal(1, "สวัสดีครับ", 0, 16_000, "silence")
    check(state.snapshot().turns.size == 1)

    // Cancelled utterance clears partial without adding a turn
    state.onPartial(2, "ค้าง")
    state.onCancelled(2)
    check(state.snapshot().partial == null)
    check(state.snapshot().turns.size == 1)

    // Stop -> processing -> idle preserves turns
    state.beginProcessing()
    check(state.snapshot().phase == QuickPhase.PROCESSING)
    state.onStopped()
    check(state.snapshot().phase == QuickPhase.IDLE)
    check(state.snapshot().turns.size == 1)

    // Start again (new generation): utterance ID 1 from new worker appends cleanly as turn 2
    state.beginLoading(480)
    state.onReady(480)
    state.onFinal(1, "ขอบคุณมากครับ", 0, 24_000, "explicit")
    check(state.snapshot().turns.size == 2)
    check(state.snapshot().turns.map { it.originalText } == listOf("สวัสดีครับ", "ขอบคุณมากครับ"))

    // Error preserves finalized turns and clears partial
    state.onPartial(2, "ไม่เสร็จ")
    state.onError("Microphone interrupted.")
    val errSnap = state.snapshot()
    check(errSnap.phase == QuickPhase.ERROR)
    check(errSnap.partial == null)
    check(errSnap.turns.size == 2)
    check(errSnap.errorMessage == "Microphone interrupted.")

    // Copy helpers
    check(QuickConversationState.formatTurnForCopy(errSnap.turns[0]) == "สวัสดีครับ")
    check(QuickConversationState.formatConversationForCopy(errSnap.turns) == "สวัสดีครับ\n\nขอบคุณมากครับ")

    // Clear removes all temporary turns
    state.clearConversation()
    check(!state.snapshot().hasTurns)
    check(state.snapshot().phase == QuickPhase.IDLE)
}

private fun testExternalHandoffPayloads() {
    val thai = "ช่วยตรวจสอบเอกสารนี้หน่อยครับ"
    // Google Translate receives plain Thai text directly
    val gTrans = QuickConversationState.buildTranslatePayload(thai, QuickDestination.GOOGLE_TRANSLATE, AiLanguage.ENGLISH)
    check(gTrans == thai)
    check(QuickDestination.GOOGLE_TRANSLATE.primaryActionLabel == "Translate in Google Translate")

    // ChatGPT and Gemini receive structured translation prompt + original Thai text
    val gpt = QuickConversationState.buildTranslatePayload(thai, QuickDestination.CHATGPT, AiLanguage.ENGLISH)
    check(gpt.contains("Translate the Thai transcript into English") && gpt.contains(thai))
    check(QuickDestination.CHATGPT.primaryActionLabel == "Translate in ChatGPT")

    val gem = QuickConversationState.buildTranslatePayload(thai, QuickDestination.GEMINI, AiLanguage.BURMESE)
    check(gem.contains("Burmese (Myanmar)") && gem.contains(thai))
    check(QuickDestination.GEMINI.primaryActionLabel == "Translate in Gemini")
}

private fun testSaveToHistoryAndPreferences(root: File) {
    val dbFile = File(root, "quick-conv-test.sqlite").apply { delete() }
    val conn = DriverManager.getConnection("jdbc:sqlite:${dbFile.absolutePath}")
    val db = object : Database {
        override fun exec(sql: String, vararg args: Any) {
            conn.prepareStatement(sql).use { st ->
                args.forEachIndexed { idx, value -> st.setObject(idx + 1, value) }
                st.executeUpdate()
            }
        }
        override fun rows(sql: String, vararg args: String): List<List<String?>> =
            conn.prepareStatement(sql).use { st ->
                args.forEachIndexed { idx, value -> st.setString(idx + 1, value) }
                st.executeQuery().use { rs ->
                    val cols = rs.metaData.columnCount
                    buildList { while (rs.next()) add(List(cols) { rs.getString(it + 1) }) }
                }
            }
        override fun transaction(operation: () -> Unit) {
            conn.autoCommit = false
            try { operation(); conn.commit() }
            catch (e: Throwable) { conn.rollback(); throw e }
            finally { conn.autoCommit = true }
        }
    }
    try {
        val store = SessionStore(db)
        // Default destination is Google Translate; preference persists
        check(store.quickDestination() == QuickDestination.GOOGLE_TRANSLATE)
        store.saveQuickDestination(QuickDestination.CHATGPT)
        check(store.quickDestination() == QuickDestination.CHATGPT)
        store.saveQuickDestination(QuickDestination.GEMINI)
        check(store.quickDestination() == QuickDestination.GEMINI)

        // Default Quick Conversation look-ahead is 960 ms (sustains real time on mid-range ARM64)
        check(store.quickLookaheadMs() == 960)
        store.saveQuickLookaheadMs(480)
        check(store.quickLookaheadMs() == 480)
        store.saveQuickLookaheadMs(960)
        check(store.quickLookaheadMs() == 960)

        // Default meeting model stays EDGE
        check(store.defaultId() == EDGE.id)

        // Save finalized turns to History
        val turns = listOf(
            ConversationTurn(1, 1, "สวัสดีครับ", 0, 16_000, 1_700_000_000_000L, "silence"),
            ConversationTurn(2, 2, "ยินดีที่ได้รู้จัก", 0, 24_000, 1_700_000_005_000L, "explicit")
        )
        val id = UUID.randomUUID().toString()
        val meeting = store.saveQuickConversation(id, turns, lookaheadMs = 480, title = "Cafe chat")
        check(meeting.id == id)
        check(meeting.saved)
        check(meeting.state == "finished")
        check(meeting.model.id == STREAMING.id)
        check(meeting.model.profile == "streaming-480ms")
        check(meeting.captured == 40_000L)
        check(meeting.finalized == 40_000L)
        check(store.originalText(id) == listOf("สวัสดีครับ", "ยินดีที่ได้รู้จัก"))

        // Save after an interruption preserves explicit incomplete/interrupted status.
        val interruptedId = UUID.randomUUID().toString()
        val interrupted = store.saveQuickConversation(
            id = interruptedId,
            turns = turns,
            lookaheadMs = 480,
            title = "Interrupted chat",
            interrupted = true,
            issue = "Microphone read failed."
        )
        check(interrupted.saved)
        check(interrupted.state == "interrupted")
        check(interrupted.reason == "Microphone read failed.")
        check(store.originalText(interruptedId) == listOf("สวัสดีครับ", "ยินดีที่ได้รู้จัก"))
    } finally {
        conn.close()
        dbFile.delete()
    }
}

private fun testStreamingModelPackVerification() {
    val assets = ModelFiles.assets(STREAMING)
    check(assets.size == 4)
    check(assets.map { it.name }.toSet() == setOf("config.json", "model.safetensors", "tokenizer.json", "vocab.json"))
    check(STREAMING.displayName() == "Typhoon Edge Streaming")
}
