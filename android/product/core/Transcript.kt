package org.thaibridge.app

import java.text.BreakIterator
import java.text.Normalizer
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

internal fun Meeting.label() = name.ifBlank { "Untitled recording" }
internal fun Meeting.date() = SimpleDateFormat("d MMM yyyy · HH:mm", Locale.ENGLISH).format(Date(started))

internal fun Meeting.shortDate(nowMs: Long = System.currentTimeMillis()): String {
    val calNow = Calendar.getInstance().apply { timeInMillis = nowMs }
    val calThen = Calendar.getInstance().apply { timeInMillis = started }
    val time = SimpleDateFormat("HH:mm", Locale.ENGLISH).format(Date(started))
    val sameYear = calNow.get(Calendar.YEAR) == calThen.get(Calendar.YEAR)
    val dayDiff = calNow.get(Calendar.DAY_OF_YEAR) - calThen.get(Calendar.DAY_OF_YEAR)
    return when {
        sameYear && dayDiff == 0 -> "Today, $time"
        sameYear && dayDiff == 1 -> "Yesterday, $time"
        sameYear && dayDiff in 2..6 -> SimpleDateFormat("EEEE, HH:mm", Locale.ENGLISH).format(Date(started))
        else -> SimpleDateFormat("d MMM, HH:mm", Locale.ENGLISH).format(Date(started))
    }
}

internal fun duration(frames: Long): String {
    val seconds = (frames / RATE).coerceAtLeast(0L)
    return "%02d:%02d:%02d".format(Locale.ROOT, seconds / 3600, seconds / 60 % 60, seconds % 60)
}

internal fun formatTimestamp(frames: Long): String {
    val seconds = (frames / RATE).coerceAtLeast(0L)
    val h = seconds / 3600
    val m = seconds / 60 % 60
    val s = seconds % 60
    return if (h > 0) "%d:%02d:%02d".format(Locale.ROOT, h, m, s)
    else "%02d:%02d".format(Locale.ROOT, m, s)
}

internal fun TranscriptSegment.timeRange(): String =
    "${formatTimestamp(firstFrame)}–${formatTimestamp(firstFrame + frames)}"

internal fun shortDurationMinutes(frames: Long): String {
    val seconds = (frames / RATE).coerceAtLeast(0L)
    val minutes = seconds / 60
    return when {
        seconds < 60 -> "$seconds s"
        minutes < 60 -> "$minutes min"
        else -> {
            val h = minutes / 60
            val m = minutes % 60
            if (m == 0L) "$h hr" else "$h hr $m min"
        }
    }
}

internal fun Meeting.completion() = when (state) {
    "finished" -> "Transcription complete"
    "interrupted" -> "Interrupted · transcript may be incomplete"
    else -> "In progress"
}

internal fun Meeting.shortState(): String = when {
    state == "active" -> "In progress"
    state == "interrupted" -> "Interrupted"
    !saved -> "Needs review"
    else -> "Complete"
}

internal fun transcriptText(segments: List<String>) = segments.filter { it.isNotEmpty() }.joinToString("\n")

internal fun formatTimestampedExcerpt(segments: List<TranscriptSegment>): String =
    segments.filter { it.effectiveText.isNotBlank() }.joinToString("\n\n") { segment ->
        "${segment.timeRange()}\n${segment.effectiveText}"
    }

internal fun exportTranscript(meeting: Meeting, segments: List<String>, markdown: Boolean): String {
    val title = meeting.label().replace("\n", " ").replace("\r", " ")
    val fields = listOf(
        "Date" to meeting.date(),
        "Recorded" to (if (meeting.captured == null) "Unknown · ${duration(meeting.finalized)} transcribed" else duration(meeting.captured)),
        "Status" to meeting.completion(),
        "Session ID" to meeting.id,
        "Model" to meeting.model.displayName(),
        "Model ID" to meeting.model.id,
        "Weights revision" to meeting.model.version,
        "Engine" to meeting.model.engine,
        "Decoder profile" to meeting.model.profile
    )
    return buildString {
        if (markdown) append("# ")
        appendLine(title)
        appendLine()
        for ((label, value) in fields) {
            if (markdown) append("- ")
            appendLine("$label: $value")
        }
        if (meeting.reason != null) appendLine("Detail: ${meeting.reason}")
        appendLine()
        if (markdown) appendLine("## Transcript\n")
        append(transcriptText(segments))
        appendLine()
    }
}

internal fun exportTimestampedTranscript(meeting: Meeting, segments: List<TranscriptSegment>, markdown: Boolean): String {
    val title = meeting.label().replace("\n", " ").replace("\r", " ")
    val editedCount = segments.count { it.isEdited }
    val fields = buildList {
        add("Date" to meeting.date())
        add("Recorded" to (if (meeting.captured == null) "Unknown · ${duration(meeting.finalized)} transcribed" else duration(meeting.captured)))
        add("Status" to meeting.completion())
        if (editedCount > 0) add("Edits" to "$editedCount section${if (editedCount == 1) "" else "s"} edited (original ASR preserved)")
        add("Session ID" to meeting.id)
        add("Model" to meeting.model.displayName())
        add("Model ID" to meeting.model.id)
        add("Weights revision" to meeting.model.version)
        add("Engine" to meeting.model.engine)
        add("Decoder profile" to meeting.model.profile)
        if (segments.any { it.origin != null }) {
            segments.mapNotNull { it.model }.distinct().forEach {
                add("Contributing model" to "${it.id} · ${it.version} · ${it.engine} · ${it.profile}")
            }
        }
    }
    return buildString {
        if (markdown) append("# ")
        appendLine(title)
        appendLine()
        for ((label, value) in fields) {
            if (markdown) append("- ")
            appendLine("$label: $value")
        }
        if (meeting.reason != null) appendLine("Detail: ${meeting.reason}")
        appendLine()
        if (markdown) appendLine("## Transcript\n")
        val nonEmpty = segments.filter { it.effectiveText.isNotEmpty() }
        if (nonEmpty.isNotEmpty()) {
            nonEmpty.forEachIndexed { idx, seg ->
                if (idx > 0) appendLine()
                if (markdown) appendLine("### ${seg.timeRange()}") else appendLine("[${seg.timeRange()}]")
                seg.origin?.let {
                    appendLine("Source: ${it.sessionId} · section ${it.sequence} · ${formatTimestamp(it.firstFrame)} · ${seg.model?.id.orEmpty()}")
                }
                appendLine(seg.effectiveText)
            }
        }
    }
}

internal fun normalizeForSearch(input: String): String =
    Normalizer.normalize(input, Normalizer.Form.NFC).lowercase(Locale.ROOT)

/** Finds matches using NFC normalization and maps spans back to whole Thai/Burmese grapheme clusters. */
internal fun findMatchRanges(text: String, query: String): List<IntRange> {
    val needle = normalizeForSearch(query.trim())
    if (needle.isEmpty() || text.isEmpty()) return emptyList()
    val breaker = BreakIterator.getCharacterInstance(Locale.ROOT).apply { setText(text) }
    val normalized = StringBuilder(text.length)
    val startOffsets = ArrayList<Int>(text.length)
    val endOffsets = ArrayList<Int>(text.length)
    var start = breaker.first()
    var end = breaker.next()
    while (end != BreakIterator.DONE) {
        val cluster = text.substring(start, end)
        val normCluster = normalizeForSearch(cluster)
        for (i in normCluster.indices) {
            normalized.append(normCluster[i])
            startOffsets.add(start)
            endOffsets.add(end)
        }
        start = end
        end = breaker.next()
    }
    val normText = normalized.toString()
    val results = mutableListOf<IntRange>()
    var searchFrom = 0
    while (searchFrom <= normText.length - needle.length) {
        val hit = normText.indexOf(needle, searchFrom)
        if (hit < 0) break
        val origStart = startOffsets[hit]
        val origEnd = endOffsets[hit + needle.length - 1]
        results.add(origStart until origEnd)
        searchFrom = hit + needle.length.coerceAtLeast(1)
    }
    return results
}

internal data class RecordingPresentation(
    val label: String,
    val pause: Boolean,
    val resume: Boolean,
    val stop: Boolean,
    val isLive: Boolean = false,
    val isPaused: Boolean = false,
    val isDraining: Boolean = false
)

internal fun recordingPresentation(state: String, busy: Boolean): RecordingPresentation {
    val label = when (state) {
        "Draining" -> "Recording stopped · Transcribing"
        "Recovering" -> "Recovering pending transcript"
        else -> if (busy) state else "Starting…"
    }
    return RecordingPresentation(
        label = label,
        pause = busy && state == "Recording",
        resume = busy && state == "Paused",
        stop = busy && state != "Stopping",
        isLive = busy && state == "Recording",
        isPaused = busy && state == "Paused",
        isDraining = busy && (state == "Draining" || state == "Recovering" || state == "Stopping")
    )
}

internal fun pendingSeconds(pendingFrames: Long): Int =
    if (pendingFrames <= 0L) 0 else ((pendingFrames + RATE - 1L) / RATE).toInt()

