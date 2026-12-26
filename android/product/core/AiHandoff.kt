package org.thaibridge.app

internal enum class AiTask(val key: String, val label: String) {
    TRANSLATION("translation", "Translate"),
    SUMMARY("summary", "Meeting summary"),
    ACTIONS("actions", "Action items"),
    CUSTOM("custom", "Custom prompt"),
    PLAIN("plain", "No prompt");

    companion object {
        fun fromKey(key: String) = entries.firstOrNull { it.key == key } ?: TRANSLATION
    }
}

internal enum class AiLanguage(val label: String) {
    ENGLISH("English"),
    BURMESE("Burmese");

    companion object {
        fun fromLabel(label: String) = entries.firstOrNull { it.label == label } ?: ENGLISH
    }
}

internal enum class AiTargetApp(
    val id: String,
    val label: String,
    val packageNames: List<String>,
    val webUrl: String
) {
    CHATGPT("chatgpt", "ChatGPT", listOf("com.openai.chatgpt"), "https://chatgpt.com"),
    GEMINI(
        "gemini",
        "Gemini",
        listOf("com.google.android.apps.bard", "com.google.android.googlequicksearchbox"),
        "https://gemini.google.com"
    )
}

internal object AiHandoff {
    const val TRANSCRIPT_PLACEHOLDER = "{transcript}"
    /** Stay safely beneath Android's ~1 MiB Binder IPC transaction limit for ACTION_SEND. */
    const val MAX_INTENT_SHARE_BYTES = 120_000

    fun instructionFor(task: AiTask, language: AiLanguage, customInstruction: String = ""): String {
        val langLabel = if (language == AiLanguage.BURMESE) "Burmese (Myanmar)" else "English"
        return when (task) {
            AiTask.TRANSLATION ->
                "Translate the Thai transcript into $langLabel. Preserve names, numbers and technical terms. Flag unclear speech."
            AiTask.SUMMARY ->
                "Write a meeting summary in $langLabel. Include decisions, discussion and open questions. Retain relevant timestamps."
            AiTask.ACTIONS ->
                "Extract action items in $langLabel. List each task, owner and deadline when stated. Mark missing fields \"Not stated\"."
            AiTask.CUSTOM -> {
                val trimmed = customInstruction.trim()
                if (trimmed.isEmpty()) "Output in $langLabel."
                else if (trimmed.contains(TRANSCRIPT_PLACEHOLDER)) trimmed
                else "$trimmed\nOutput language: $langLabel."
            }
            AiTask.PLAIN -> ""
        }
    }

    fun buildPayload(
        task: AiTask,
        language: AiLanguage,
        transcriptContent: String,
        customInstruction: String = ""
    ): String {
        val cleanTranscript = transcriptContent.trim()
        if (task == AiTask.PLAIN) return cleanTranscript
        val instruction = instructionFor(task, language, customInstruction)
        return if (task == AiTask.CUSTOM && instruction.contains(TRANSCRIPT_PLACEHOLDER)) {
            instruction.replace(TRANSCRIPT_PLACEHOLDER, cleanTranscript)
        } else if (instruction.isEmpty()) {
            cleanTranscript
        } else if (cleanTranscript.isEmpty()) {
            instruction
        } else {
            "$instruction\n\n$cleanTranscript"
        }
    }

    fun payloadUtf8Bytes(payload: String): Int = payload.toByteArray(Charsets.UTF_8).size

    fun exceedsShareLimit(payload: String): Boolean = payloadUtf8Bytes(payload) > MAX_INTENT_SHARE_BYTES
}
