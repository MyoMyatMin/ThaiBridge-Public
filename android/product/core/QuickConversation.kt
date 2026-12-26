package org.thaibridge.app

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal enum class QuickDestination(
    val id: String,
    val label: String,
    val packageNames: List<String>,
    val webUrl: String
) {
    GOOGLE_TRANSLATE(
        "google_translate",
        "Google Translate",
        listOf("com.google.android.apps.translate"),
        "https://translate.google.com/?sl=th"
    ),
    CHATGPT(
        "chatgpt",
        "ChatGPT",
        listOf("com.openai.chatgpt"),
        "https://chatgpt.com"
    ),
    GEMINI(
        "gemini",
        "Gemini",
        listOf("com.google.android.apps.bard", "com.google.android.googlequicksearchbox"),
        "https://gemini.google.com"
    );

    val primaryActionLabel: String get() = "Translate in $label"

    companion object {
        fun fromId(id: String?): QuickDestination =
            entries.firstOrNull { it.id == id } ?: GOOGLE_TRANSLATE
    }
}

internal enum class QuickPhase {
    IDLE,
    LOADING,
    LISTENING,
    PROCESSING,
    ERROR;

    val isActive: Boolean get() = this == LOADING || this == LISTENING || this == PROCESSING
}

internal data class ConversationTurn(
    val id: Long,
    val generation: Long,
    val originalText: String,
    val startSample: Long,
    val endSample: Long,
    val timestampMs: Long,
    val reason: String? = null
) {
    fun clockLabel(): String = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date(timestampMs))
}

internal data class QuickPartial(
    val id: Long,
    val text: String
)

internal data class QuickSnapshot(
    val phase: QuickPhase = QuickPhase.IDLE,
    val lookaheadMs: Int = 960,
    val actualLookaheadMs: Int? = null,
    val partial: QuickPartial? = null,
    val turns: List<ConversationTurn> = emptyList(),
    val droppedTurnCount: Int = 0,
    val gapCount: Int = 0,
    val errorMessage: String? = null,
    val savedMeetingId: String? = null,
    val micLevel: Float = 0f,
    val micSignal: Boolean = false
) {
    val hasTurns: Boolean get() = turns.isNotEmpty()
    val hasText: Boolean get() = turns.isNotEmpty() || partial != null
    val isSaved: Boolean get() = savedMeetingId != null
}

/**
 * Thread-safe in-memory conversation state held on Application so switching apps
 * or rotating the screen preserves temporary turns until explicitly saved or cleared.
 */
internal class QuickConversationState(
    private val clock: () -> Long = System::currentTimeMillis
) {
    private var phase: QuickPhase = QuickPhase.IDLE
    private var requestedLookaheadMs: Int = 960
    private var actualLookaheadMs: Int? = null
    private var partial: QuickPartial? = null
    private val turns = mutableListOf<ConversationTurn>()
    private val seenFinalKeys = hashSetOf<String>()
    private var generation: Long = 0L
    private var nextTurnId: Long = 1L
    private var droppedTurnCount: Int = 0
    private var gapCount: Int = 0
    private var errorMessage: String? = null
    private var savedMeetingId: String? = null
    private var micLevel: Float = 0f
    private var micSignal: Boolean = false

    @Synchronized
    fun snapshot(): QuickSnapshot = QuickSnapshot(
        phase = phase,
        lookaheadMs = requestedLookaheadMs,
        actualLookaheadMs = actualLookaheadMs,
        partial = partial,
        turns = turns.toList(),
        droppedTurnCount = droppedTurnCount,
        gapCount = gapCount,
        errorMessage = errorMessage,
        savedMeetingId = savedMeetingId,
        micLevel = micLevel,
        micSignal = micSignal
    )

    @Synchronized
    fun beginLoading(lookaheadMs: Int = 960) {
        generation += 1L
        requestedLookaheadMs = lookaheadMs
        actualLookaheadMs = null
        phase = QuickPhase.LOADING
        partial = null
        errorMessage = null
        micLevel = 0f
        micSignal = false
    }

    @Synchronized
    fun onReady(lookaheadMs: Int) {
        actualLookaheadMs = lookaheadMs
        if (phase == QuickPhase.LOADING) {
            phase = QuickPhase.LISTENING
        }
    }

    @Synchronized
    fun onLevel(level: Float, signal: Boolean) {
        if (phase == QuickPhase.LISTENING) {
            micLevel = level
            micSignal = signal
        }
    }

    @Synchronized
    fun onPartial(id: Long, text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) {
            if (partial?.id == id) partial = null
        } else {
            // Replace the active partial snapshot in place without duplicating text.
            partial = QuickPartial(id, trimmed)
        }
    }

    @Synchronized
    fun onFinal(id: Long, text: String, startSample: Long, endSample: Long, reason: String? = null) {
        if (partial?.id == id) partial = null
        val key = "$generation-$id"
        if (!seenFinalKeys.add(key)) return
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        val turnId = nextTurnId++
        turns.add(
            ConversationTurn(
                id = turnId,
                generation = generation,
                originalText = trimmed,
                startSample = startSample,
                endSample = endSample,
                timestampMs = clock(),
                reason = reason
            )
        )
        savedMeetingId = null
        if (turns.size > MAX_TURNS) {
            turns.removeAt(0)
            droppedTurnCount += 1
        }
    }

    @Synchronized
    fun onCancelled(id: Long) {
        if (partial?.id == id) partial = null
    }

    @Synchronized
    fun onGap(startSample: Long, endSample: Long) {
        if (endSample > startSample) gapCount += 1
    }

    @Synchronized
    fun onBarrier() {
        partial = null
    }

    @Synchronized
    fun beginProcessing() {
        if (phase == QuickPhase.LOADING || phase == QuickPhase.LISTENING) {
            phase = QuickPhase.PROCESSING
            micLevel = 0f
            micSignal = false
        }
    }

    @Synchronized
    fun onStopped() {
        partial = null
        micLevel = 0f
        micSignal = false
        if (phase != QuickPhase.ERROR) {
            phase = QuickPhase.IDLE
        }
    }

    @Synchronized
    fun onError(message: String) {
        partial = null
        micLevel = 0f
        micSignal = false
        errorMessage = message
        phase = QuickPhase.ERROR
    }

    @Synchronized
    fun markSaved(meetingId: String) {
        savedMeetingId = meetingId
    }

    @Synchronized
    fun clearConversation() {
        check(!phase.isActive) { "Stop listening before clearing the conversation." }
        phase = QuickPhase.IDLE
        actualLookaheadMs = null
        partial = null
        turns.clear()
        seenFinalKeys.clear()
        generation = 0L
        nextTurnId = 1L
        droppedTurnCount = 0
        gapCount = 0
        errorMessage = null
        savedMeetingId = null
        micLevel = 0f
        micSignal = false
    }

    companion object {
        const val MAX_TURNS = 200

        fun formatTurnForCopy(turn: ConversationTurn): String = turn.originalText

        fun formatConversationForCopy(turns: List<ConversationTurn>): String =
            turns.joinToString("\n\n") { it.originalText }

        fun buildTranslatePayload(
            thaiText: String,
            destination: QuickDestination,
            language: AiLanguage
        ): String {
            val clean = thaiText.trim()
            if (clean.isEmpty()) return ""
            return when (destination) {
                QuickDestination.GOOGLE_TRANSLATE -> clean
                QuickDestination.CHATGPT, QuickDestination.GEMINI ->
                    AiHandoff.buildPayload(AiTask.TRANSLATION, language, clean)
            }
        }
    }
}
