package org.thaibridge.app

import android.content.Intent
import android.graphics.Color
import android.text.InputFilter
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.Locale
import java.util.UUID

internal class RecordingViewRefs(
    val statusTagContainer: LinearLayout,
    val timerText: TextView,
    val timerSub: TextView,
    val micStatusText: TextView,
    val micMeter: MicMeterView,
    val pendingTagContainer: LinearLayout,
    val progressBar: PillProgressBar,
    val progressSub: TextView,
    val segmentsContainer: LinearLayout,
    val waitingNotice: TextView,
    val dock: LinearLayout,
    val scrollView: ScrollView
)

internal fun MainActivity.renderRecording(
    content: LinearLayout,
    dock: LinearLayout,
    scrollView: ScrollView,
    palette: Palette
): RecordingViewRefs {
    val s = product.status
    val title = s.title.ifBlank { "Untitled recording" }
    val modelName = s.model?.displayName().orEmpty()

    content.addView(Ui.text(this, title, 24f, palette.ink, bold = true))
    if (modelName.isNotEmpty()) {
        content.addView(Ui.text(this, modelName, 14f, palette.muted).apply {
            setPadding(0, Ui.dp(this@renderRecording, 4), 0, 0)
        })
    }

    val statusTagContainer = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, Ui.dp(this@renderRecording, 14), 0, Ui.dp(this@renderRecording, 4))
    }
    content.addView(statusTagContainer)

    val timerText = Ui.text(this, "00:00:00", 44f, palette.ink, bold = true, tabular = true)
    content.addView(timerText)
    val timerSub = Ui.text(this, "Captured audio", 13f, palette.muted).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderRecording, 12))
    }
    content.addView(timerSub)

    // Mic input box
    val micBox = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.layer, radiusPx = Ui.dpF(this@renderRecording, 17f))
        setPadding(Ui.dp(this@renderRecording, 14), Ui.dp(this@renderRecording, 12), Ui.dp(this@renderRecording, 14), Ui.dp(this@renderRecording, 12))
    }
    val micHeader = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    micHeader.addView(Ui.text(this, "Mic input", 14f, palette.ink, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    val micStatusText = Ui.text(this, "Preparing mic…", 13f, palette.muted)
    micHeader.addView(micStatusText)
    micBox.addView(micHeader)

    val micMeter = MicMeterView(this, palette)
    micBox.addView(micMeter, LinearLayout.LayoutParams(-1, Ui.dp(this, 44)).apply {
        topMargin = Ui.dp(this@renderRecording, 6)
    })
    content.addView(micBox, LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = Ui.dp(this@renderRecording, 12)
    })

    // Processing progress box
    val progressBox = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.paper, palette.line, Ui.dp(this@renderRecording, 1), Ui.dpF(this@renderRecording, 16f))
        setPadding(Ui.dp(this@renderRecording, 14), Ui.dp(this@renderRecording, 12), Ui.dp(this@renderRecording, 14), Ui.dp(this@renderRecording, 12))
    }
    val progressHeader = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    progressHeader.addView(Ui.text(this, "Processing audio", 14f, palette.ink, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    val pendingTagContainer = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    progressHeader.addView(pendingTagContainer)
    progressBox.addView(progressHeader)

    val progressBar = PillProgressBar(this, palette)
    progressBox.addView(progressBar, LinearLayout.LayoutParams(-1, Ui.dp(this, 6)).apply {
        topMargin = Ui.dp(this@renderRecording, 10)
        bottomMargin = Ui.dp(this@renderRecording, 8)
    })
    val progressSub = Ui.text(this, "Waiting for first 10 s chunk to finish…", 13f, palette.muted)
    progressBox.addView(progressSub)
    content.addView(progressBox, LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = Ui.dp(this@renderRecording, 16)
    })

    content.addView(Ui.text(this, "Finalized transcript", 16f, palette.ink, bold = true).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderRecording, 6))
    })
    val waitingNotice = Ui.text(this, "Text will appear here after the first 10 s chunk finishes.", 14f, palette.muted).apply {
        setPadding(0, Ui.dp(this@renderRecording, 4), 0, Ui.dp(this@renderRecording, 8))
    }
    content.addView(waitingNotice)

    val segmentsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    content.addView(segmentsContainer)

    val refs = RecordingViewRefs(
        statusTagContainer = statusTagContainer,
        timerText = timerText,
        timerSub = timerSub,
        micStatusText = micStatusText,
        micMeter = micMeter,
        pendingTagContainer = pendingTagContainer,
        progressBar = progressBar,
        progressSub = progressSub,
        segmentsContainer = segmentsContainer,
        waitingNotice = waitingNotice,
        dock = dock,
        scrollView = scrollView
    )
    seenChunks = -1L
    lastRecordingDockMode = ""
    updateRecordingView(refs, palette)
    return refs
}

internal fun MainActivity.updateRecordingView(refs: RecordingViewRefs, palette: Palette) {
    val s = product.status
    val pres = recordingPresentation(s.state, s.busy)

    // Status tag
    refs.statusTagContainer.removeAllViews()
    val tagStyle = when {
        pres.isLive -> TagStyle.LIVE
        pres.isPaused -> TagStyle.NEUTRAL
        else -> TagStyle.NEUTRAL
    }
    val tagLabel = when (s.state) {
        "Recording" -> "Recording"
        "Paused" -> "Paused"
        "Draining" -> "Recording stopped"
        "Recovering" -> "Recovering"
        "Stopping" -> "Stopping…"
        "Loading" -> "Loading model…"
        else -> pres.label
    }
    refs.statusTagContainer.addView(Ui.tag(this, palette, tagLabel, tagStyle, leadingDot = pres.isLive))

    // Timer
    if (s.capturedUnknown) {
        refs.timerText.text = duration(s.finalizedFrames)
        refs.timerSub.text = "Finalized audio · total captured duration unknown"
    } else {
        refs.timerText.text = duration(s.frames)
        refs.timerSub.text = "Captured audio"
    }

    // Mic meter
    val liveMic = s.busy && s.state == "Recording"
    refs.micMeter.pushSample(s.micLevel, liveMic)
    refs.micStatusText.text = when {
        !s.busy -> "Mic off"
        s.state == "Loading" -> "Preparing mic…"
        s.state == "Recording" && s.micSignal -> "Signal detected"
        s.state == "Recording" -> "Listening · quiet"
        else -> "Mic off"
    }

    // Pending audio & truthful progress
    val pendingSec = pendingSeconds(s.pendingFrames)
    refs.pendingTagContainer.removeAllViews()
    refs.pendingTagContainer.addView(Ui.tag(this, palette, "$pendingSec s pending", TagStyle.NEUTRAL))

    val totalForBar = when {
        s.state == "Recovering" && s.capturedUnknown -> (s.finalizedFrames + s.pendingFrames).coerceAtLeast(1L)
        else -> s.frames.coerceAtLeast(1L)
    }
    refs.progressBar.setProgress(s.finalizedFrames, totalForBar)

    refs.progressSub.text = when {
        s.state == "Loading" -> "Loading ${s.model?.displayName() ?: "model"}…"
        s.state == "Recording" && s.finalizedFrames == 0L -> "Waiting for first 10 s chunk to finish…"
        s.state == "Recording" -> "${formatTimestamp(s.finalizedFrames)} finalized · mic capturing"
        s.state == "Paused" && s.pendingFrames > 0L -> "${formatTimestamp(s.finalizedFrames)} finalized · earlier audio still processing"
        s.state == "Paused" -> "${formatTimestamp(s.finalizedFrames)} finalized · paused"
        s.state == "Draining" -> "${formatTimestamp(s.finalizedFrames)} of ${formatTimestamp(s.frames)} finalized"
        s.state == "Recovering" && !s.capturedUnknown -> "${formatTimestamp(s.finalizedFrames)} of ${formatTimestamp(s.frames)} finalized"
        s.state == "Recovering" -> "${formatTimestamp(s.finalizedFrames)} finalized · $pendingSec s recoverable"
        else -> "${formatTimestamp(s.finalizedFrames)} finalized"
    }

    // Progressive timestamped transcript without jumping scroll if user scrolled back
    val id = s.id
    if (id != null && seenChunks != s.chunks) {
        val previous = seenChunks
        val newSegments = product.store.segments(id, previous.coerceAtLeast(0L))
        if (previous < 0L) {
            refs.segmentsContainer.removeAllViews()
            val all = product.store.segments(id, 0L)
            for (seg in all) addLiveSegmentRow(refs.segmentsContainer, seg, palette)
            refs.waitingNotice.visibility = if (all.any { it.effectiveText.isNotBlank() }) View.GONE else View.VISIBLE
        } else if (newSegments.isNotEmpty()) {
            val child = refs.scrollView.getChildAt(0)
            val nearBottom = child == null || (child.bottom - (refs.scrollView.height + refs.scrollView.scrollY)) <= Ui.dp(this, 80)
            for (seg in newSegments) addLiveSegmentRow(refs.segmentsContainer, seg, palette)
            if (newSegments.any { it.effectiveText.isNotBlank() }) refs.waitingNotice.visibility = View.GONE
            if (nearBottom) {
                refs.scrollView.post {
                    if (!isDestroyed) refs.scrollView.fullScroll(View.FOCUS_DOWN)
                }
            }
        }
        seenChunks = s.chunks
    }

    // Sticky dock controls (rebuild only when mode changes so clicks aren't interrupted)
    val dockMode = when {
        !s.busy -> "idle"
        s.state in listOf("Draining", "Recovering", "Stopping") -> "draining:${s.state}:${s.pendingFrames > 0 || s.pending > 0}"
        s.state == "Paused" -> "paused"
        else -> "recording:${pres.pause}"
    }
    if (dockMode != lastRecordingDockMode) {
        lastRecordingDockMode = dockMode
        refs.dock.removeAllViews()
        fun sendCommand(cmd: String) {
            startService(Intent(this, CaptureService::class.java).setAction(cmd))
        }
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        if (s.state in listOf("Draining", "Recovering", "Stopping")) {
            row.addView(Ui.pillButton(this, palette, "Back to Home", ButtonStyle.TONAL) {
                openTab(MainTab.HOME)
            }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@updateRecordingView, 8) })
            row.addView(Ui.pillButton(this, palette, "Stop processing", ButtonStyle.OUTLINE, enabled = pres.stop) {
                if (s.pendingFrames > 0L || s.pending > 0) {
                    confirm("Stop processing?", "Finalized text will stay. Unprocessed audio is available for recovery only if you opted in.") {
                        sendCommand("cancel_processing")
                    }
                } else {
                    sendCommand("cancel_processing")
                }
            }, LinearLayout.LayoutParams(0, -2, 1f))
        } else {
            val primaryBtn = if (s.state == "Paused") {
                Ui.pillButton(this, palette, "Resume", ButtonStyle.PRIMARY, UiIcon.PLAY, enabled = pres.resume) {
                    sendCommand("resume")
                }
            } else {
                Ui.pillButton(this, palette, "Pause", ButtonStyle.TONAL, UiIcon.PAUSE, enabled = pres.pause) {
                    sendCommand("pause")
                }
            }
            row.addView(primaryBtn, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@updateRecordingView, 8) })
            row.addView(Ui.pillButton(this, palette, "Stop", ButtonStyle.STOP, UiIcon.STOP, enabled = pres.stop) {
                sendCommand("stop")
            }, LinearLayout.LayoutParams(0, -2, 1f))
        }
        refs.dock.addView(row)
    }
}

private fun MainActivity.addLiveSegmentRow(container: LinearLayout, seg: TranscriptSegment, palette: Palette) {
    if (seg.effectiveText.isBlank()) return
    val block = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, Ui.dp(this@addLiveSegmentRow, 10), 0, Ui.dp(this@addLiveSegmentRow, 10))
    }
    // Flexible segment header row: timestamp first, room for optional future label.
    block.addView(Ui.text(this, seg.timeRange(), 12f, palette.primary, bold = true, tabular = true))
    block.addView(Ui.text(this, seg.effectiveText, 15.5f, palette.ink).apply {
        setLineSpacing(Ui.dpF(this@addLiveSegmentRow, 4f), 1.2f)
        setTextIsSelectable(true)
        Ui.applySelectionTheme(this, palette)
        setPadding(0, Ui.dp(this@addLiveSegmentRow, 4), 0, 0)
    })
    container.addView(block)
    container.addView(Ui.divider(this, palette))
}

internal fun MainActivity.renderTranscript(
    content: LinearLayout,
    dock: LinearLayout,
    palette: Palette,
    id: String
) {
    val meeting = product.store.find(id) ?: run { openTab(MainTab.HISTORY); return }
    if (meeting.state == "active") { openRecording(); return }
    session = id
    selectedSequences.retainAll(product.store.segments(id).map { it.sequence }.toSet())

    val segments = product.store.segments(id)
    val nonEmptySegments = segments.filter { it.effectiveText.isNotBlank() }
    val editCount = segments.count { it.isEdited }
    val durationLabel = if (meeting.captured == null) "${duration(meeting.finalized)} finalized" else duration(meeting.captured)

    content.addView(Ui.text(this, meeting.label(), 24f, palette.ink, bold = true))
    content.addView(Ui.text(this, "${meeting.shortDate()} · $durationLabel · ${meeting.model.displayName()}", 13f, palette.muted).apply {
        setPadding(0, Ui.dp(this@renderTranscript, 4), 0, Ui.dp(this@renderTranscript, 10))
    })

    // Status or interrupted banner
    val canRecover = product.spool.pending(meeting)
    if (meeting.state == "interrupted") {
        val warnBox = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.roundedBox(palette.warnBg, radiusPx = Ui.dpF(this@renderTranscript, 14f))
            setPadding(Ui.dp(this@renderTranscript, 14), Ui.dp(this@renderTranscript, 12), Ui.dp(this@renderTranscript, 14), Ui.dp(this@renderTranscript, 12))
        }
        val titleRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        titleRow.addView(ImageView(this).apply {
            setImageDrawable(VectorIconDrawable(UiIcon.WARNING, palette.warn, Ui.dp(this@renderTranscript, 17)))
        }, LinearLayout.LayoutParams(Ui.dp(this, 17), Ui.dp(this, 17)).apply { marginEnd = Ui.dp(this@renderTranscript, 6) })
        titleRow.addView(Ui.text(this, "Interrupted", 14f, palette.warn, bold = true))
        warnBox.addView(titleRow)
        val detail = buildString {
            append(meeting.reason ?: "Recording ended before capture was finalized.")
            if (meeting.captured == null) append(" Total captured duration is unknown.")
        }
        warnBox.addView(Ui.text(this, detail, 13f, palette.warn).apply {
            setPadding(0, Ui.dp(this@renderTranscript, 4), 0, 0)
        })
        content.addView(warnBox, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = Ui.dp(this@renderTranscript, 10)
        })

        if (canRecover) {
            val recFrames = product.spool.pendingFrames(meeting.id, meeting.chunks)
            val recBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, Ui.dp(this@renderTranscript, 4), 0, Ui.dp(this@renderTranscript, 12))
            }
            recBox.addView(Ui.text(this, "Recovery available", 15f, palette.ink, bold = true))
            recBox.addView(Ui.text(this, "${pendingSeconds(recFrames)} s of recoverable audio · within your 24-hour window", 13f, palette.muted).apply {
                setPadding(0, Ui.dp(this@renderTranscript, 3), 0, Ui.dp(this@renderTranscript, 10))
            })
            val recBtns = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            recBtns.addView(Ui.pillButton(this, palette, "Resume processing", ButtonStyle.OUTLINE, UiIcon.PLAY, enabled = !product.status.busy) {
                startCaptureIntent(Intent(this, CaptureService::class.java).setAction("recover").putExtra("session", id), microphone = false)
            }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(this@renderTranscript, 8) })
            recBtns.addView(Ui.pillButton(this, palette, "Remove audio", ButtonStyle.QUIET, enabled = !product.status.busy) {
                confirm("Remove pending audio?", "Finalized text will stay. Unprocessed audio will be deleted.") {
                    product.store.revokeRecovery(id)
                    product.spool.discard(id)
                    rerender()
                }
            })
            recBox.addView(recBtns)
            content.addView(recBox)
            content.addView(Ui.divider(this, palette))
        }
    } else {
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, Ui.dp(this@renderTranscript, 8))
        }
        statusRow.addView(Ui.tag(this, palette, "Complete", TagStyle.OK, UiIcon.CHECK))
        if (editCount > 0) {
            statusRow.addView(Ui.tag(this, palette, "$editCount edited", TagStyle.NEUTRAL).apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(this@renderTranscript, 8) }
            })
        }
        content.addView(statusRow)
    }

    // Unsaved prompt (preserves 0.1 Save/Discard lifecycle)
    if (!meeting.saved) {
        val saveBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.roundedBox(palette.layer, radiusPx = Ui.dpF(this@renderTranscript, 14f))
            setPadding(Ui.dp(this@renderTranscript, 12), Ui.dp(this@renderTranscript, 8), Ui.dp(this@renderTranscript, 8), Ui.dp(this@renderTranscript, 8))
        }
        saveBar.addView(Ui.text(this, "Review complete. Save to History?", 13f, palette.ink, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@renderTranscript, 8) }
        })
        saveBar.addView(Ui.pillButton(this, palette, "Save", ButtonStyle.PRIMARY) {
            product.store.save(id)
            message("Saved to History.")
            rerender()
        }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(this@renderTranscript, 4) })
        saveBar.addView(Ui.pillButton(this, palette, "Discard", ButtonStyle.QUIET) {
            confirm("Discard this session?", "The transcript and any pending audio will be permanently removed.") {
                product.store.revokeRecovery(id)
                product.spool.discard(id)
                product.store.delete(id)
                openTab(MainTab.HISTORY)
            }
        })
        content.addView(saveBar, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = Ui.dp(this@renderTranscript, 10)
        })
    }

    // Find in transcript
    lateinit var segmentsContainer: LinearLayout
    lateinit var emptySearchLabel: TextView
    lateinit var matchStatusText: TextView

    val (searchView, _) = Ui.searchField(this, palette, "Find in transcript", transcriptQuery) { q ->
        transcriptQuery = q
        renderTranscriptSegments(segmentsContainer, emptySearchLabel, matchStatusText, nonEmptySegments, palette, meeting)
    }
    content.addView(searchView, LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = Ui.dp(this@renderTranscript, 4)
        bottomMargin = Ui.dp(this@renderTranscript, 6)
    })

    // Timestamp & Edit toolbar row
    val toolbarRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, Ui.dp(this@renderTranscript, 2), 0, Ui.dp(this@renderTranscript, 4))
    }
    matchStatusText = Ui.text(this, "Captured-audio timestamps", 13f, palette.muted).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    }
    toolbarRow.addView(matchStatusText)
    val editToggle = Ui.iconButton(
        this,
        palette,
        UiIcon.EDIT,
        if (transcriptEditMode) "Done editing" else "Edit transcript sections",
        tint = if (transcriptEditMode) palette.onTonal else palette.ink
    ) {
        transcriptEditMode = !transcriptEditMode
        rerender()
    }.apply {
        if (transcriptEditMode) {
            background = Ui.ripple(this@renderTranscript, palette, palette.tonal, radiusDp = 24f)
        }
    }
    toolbarRow.addView(editToggle)
    content.addView(toolbarRow)

    if (transcriptEditMode) {
        content.addView(Ui.text(this, "Tap any section below to edit. Original ASR text is preserved.", 12.5f, palette.primary, bold = true).apply {
            setPadding(0, 0, 0, Ui.dp(this@renderTranscript, 6))
        })
    }

    segmentsContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    content.addView(segmentsContainer)
    emptySearchLabel = Ui.text(this, "No matching sections.", 14f, palette.muted).apply {
        visibility = View.GONE
        setPadding(0, Ui.dp(this@renderTranscript, 12), 0, Ui.dp(this@renderTranscript, 12))
    }
    content.addView(emptySearchLabel)

    // Dock views initialized before populating segments
    val selectionStatus = Ui.text(this, "", 13f, palette.muted)
    val selectActionLink = Ui.text(this, "", 13f, palette.primary, bold = true).apply {
        minimumHeight = Ui.dp(this@renderTranscript, 40)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(this@renderTranscript, 8), 0, Ui.dp(this@renderTranscript, 4), 0)
    }
    val statusRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    statusRow.addView(selectionStatus, LinearLayout.LayoutParams(0, -2, 1f))
    statusRow.addView(selectActionLink)
    dock.addView(statusRow)

    val actionRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
    dock.addView(actionRow)

    fun refreshDock() {
        val selected = nonEmptySegments.filter { it.sequence in selectedSequences }
        val count = selected.size
        selectionStatus.text = when {
            nonEmptySegments.isEmpty() -> "No finalized speech text."
            count == 0 -> "Select sections for an excerpt."
            count == 1 -> "1 section selected"
            else -> "$count sections selected"
        }
        selectActionLink.text = if (count > 0) "Clear" else if (nonEmptySegments.isNotEmpty()) "Select all" else ""
        selectActionLink.visibility = if (nonEmptySegments.isEmpty()) View.GONE else View.VISIBLE
        selectActionLink.setOnClickListener {
            if (count > 0) selectedSequences.clear()
            else selectedSequences.addAll(nonEmptySegments.map { it.sequence })
            rerender()
        }

        val copyLabel = when {
            count > 0 -> "Copy selected"
            meeting.state == "interrupted" -> "Copy available"
            else -> "Copy all"
        }
        val copyContent = if (count > 0) {
            transcriptText(selected.map { it.effectiveText })
        } else {
            transcriptText(nonEmptySegments.map { it.effectiveText })
        }
        actionRow.removeAllViews()
        actionRow.addView(Ui.pillButton(
            this,
            palette,
            copyLabel,
            ButtonStyle.TONAL,
            UiIcon.COPY,
            enabled = copyContent.isNotEmpty()
        ) {
            AiLauncher.copySensitive(this, "ThaiBridge transcript", copyContent)
            message(if (count > 0) "Selected sections copied." else "Transcript copied.")
        }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@renderTranscript, 8) })

        actionRow.addView(Ui.pillButton(
            this,
            palette,
            "Use with AI",
            ButtonStyle.PRIMARY,
            UiIcon.SPARK,
            enabled = nonEmptySegments.isNotEmpty()
        ) {
            openAiHandoff(id)
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }

    renderTranscriptSegments(segmentsContainer, emptySearchLabel, matchStatusText, nonEmptySegments, palette, meeting) {
        refreshDock()
    }
    refreshDock()
}

private fun MainActivity.renderTranscriptSegments(
    container: LinearLayout,
    emptyView: TextView,
    statusText: TextView,
    segments: List<TranscriptSegment>,
    palette: Palette,
    meeting: Meeting,
    onSelectionChanged: (() -> Unit)? = null
) {
    container.removeAllViews()
    val query = transcriptQuery.trim()
    val filtered = if (query.isEmpty()) segments else segments.filter {
        findMatchRanges(it.effectiveText, query).isNotEmpty()
    }
    if (query.isNotEmpty()) {
        val totalHits = filtered.sumOf { findMatchRanges(it.effectiveText, query).size }
        statusText.text = if (totalHits == 0) "No matches" else "$totalHits match${if (totalHits == 1) "" else "es"} in ${filtered.size} section${if (filtered.size == 1) "" else "s"}"
    } else {
        statusText.text = "Captured-audio timestamps"
    }

    if (segments.isEmpty()) {
        emptyView.text = "No finalized speech text."
        emptyView.visibility = View.VISIBLE
        return
    }
    if (filtered.isEmpty()) {
        emptyView.text = "No matching sections."
        emptyView.visibility = View.VISIBLE
        return
    }
    emptyView.visibility = View.GONE

    for (seg in filtered) {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, Ui.dp(this@renderTranscriptSegments, 8), 0, Ui.dp(this@renderTranscriptSegments, 12))
            if (transcriptEditMode) {
                background = Ui.ripple(this@renderTranscriptSegments, palette, Color.TRANSPARENT, radiusDp = 12f)
                setOnClickListener { showEditSegmentDialog(meeting.id, seg) }
            }
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        // Flexible head row: timestamp + edited badge + future space for speaker label (no empty placeholder).
        val headLeft = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        headLeft.addView(Ui.text(this, seg.timeRange(), 12.5f, palette.primary, bold = true, tabular = true))
        if (seg.isEdited || seg.boostedText != null) {
            val title = if (seg.isEdited) "Edited" else "Keyword boost"
            headLeft.addView(Ui.tag(this, palette, title, TagStyle.NEUTRAL).apply {
                layoutParams = LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(this@renderTranscriptSegments, 8) }
            })
        }
        header.addView(headLeft, LinearLayout.LayoutParams(0, -2, 1f))

        if (transcriptEditMode) {
            header.addView(Ui.iconButton(this, palette, UiIcon.EDIT, "Edit section ${seg.timeRange()}", palette.primary) {
                showEditSegmentDialog(meeting.id, seg)
            })
        }

        val check = CheckBox(widgetContext()).apply {
            isChecked = seg.sequence in selectedSequences
            contentDescription = "Select section ${seg.timeRange()}"
            minimumWidth = Ui.dp(this@renderTranscriptSegments, 48)
            minimumHeight = Ui.dp(this@renderTranscriptSegments, 48)
            setOnCheckedChangeListener { _, checked ->
                if (checked) selectedSequences.add(seg.sequence) else selectedSequences.remove(seg.sequence)
                onSelectionChanged?.invoke()
            }
        }
        header.addView(check)
        row.addView(header)

        val bodyText = if (query.isNotEmpty()) {
            Ui.highlightMatches(seg.effectiveText, query, palette)
        } else {
            seg.effectiveText
        }
        row.addView(Ui.text(this, bodyText, 15.5f, palette.ink).apply {
            setLineSpacing(Ui.dpF(this@renderTranscriptSegments, 4f), 1.25f)
            setTextIsSelectable(!transcriptEditMode)
            Ui.applySelectionTheme(this, palette)
            setPadding(0, Ui.dp(this@renderTranscriptSegments, 2), 0, 0)
        })

        container.addView(row)
        container.addView(Ui.divider(this, palette))
    }
}

private fun MainActivity.showEditSegmentDialog(sessionId: String, seg: TranscriptSegment) {
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(this@showEditSegmentDialog, 20), Ui.dp(this@showEditSegmentDialog, 12), Ui.dp(this@showEditSegmentDialog, 20), 0)
    }
    val edit = EditText(widgetContext()).apply {
        setText(seg.effectiveText)
        minLines = 3
        setSelection(text.length)
    }
    container.addView(edit)
    if (seg.isEdited || seg.boostedText != null) {
        container.addView(TextView(this).apply {
            text = "Original ASR:\n${seg.originalText}"
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12.5f)
            setPadding(0, Ui.dp(this@showEditSegmentDialog, 10), 0, 0)
        })
    }

    val builder = dialog()
        .setTitle("Edit ${seg.timeRange()}")
        .setView(container)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ ->
            product.store.saveEdit(sessionId, seg.sequence, edit.text.toString())
            rerender()
        }
    if (seg.isEdited) {
        builder.setNeutralButton("Reset edit") { _, _ ->
            product.store.resetEdit(sessionId, seg.sequence)
            rerender()
        }
    }
    builder.show()
}

internal fun MainActivity.showTranscriptOverflowMenu(id: String) {
    val meeting = product.store.find(id) ?: return
    val segments = product.store.segments(id)
    val editCount = segments.count { it.isEdited }
    val originalAll = transcriptText(segments.map { it.originalText })

    val actions = mutableListOf<Pair<String, () -> Unit>>()
    actions.add("Details & original ASR" to { showTranscriptDetailsDialog(meeting, segments) })
    if (originalAll.isNotEmpty()) {
        actions.add("Copy original ASR text" to {
            AiLauncher.copySensitive(this, "ThaiBridge original ASR", originalAll)
            message("Original ASR transcript copied.")
        })
    }
    if (editCount > 0) {
        actions.add("Reset all edits ($editCount)" to {
            confirm("Reset all edits?", "Your edited text will revert to the saved recognition.") {
                product.store.resetAllEdits(id)
                rerender()
            }
        })
    }
    actions.add("Rename session" to {
        val edit = EditText(widgetContext()).apply {
            setText(meeting.name)
            isSingleLine = true
            filters = arrayOf(InputFilter.LengthFilter(100))
        }
        dialog()
            .setTitle("Rename session")
            .setView(edit)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Save") { _, _ ->
                product.store.rename(id, edit.text.toString())
                rerender()
            }
            .show()
    })
    actions.add("Export TXT" to { startExport(meeting, markdown = false) })
    actions.add("Export Markdown" to { startExport(meeting, markdown = true) })
    if (!meeting.saved) {
        actions.add("Save transcript" to { product.store.save(id); rerender() })
    }
    actions.add((if (meeting.saved) "Delete session" else "Discard session") to {
        confirm("Delete this session?", "The transcript and any pending audio will be permanently removed.") {
            product.store.revokeRecovery(id)
            product.spool.discard(id)
            product.store.delete(id)
            openTab(MainTab.HISTORY)
        }
    })

    dialog()
        .setTitle("Transcript options")
        .setItems(actions.map { it.first }.toTypedArray()) { _, which -> actions[which].second() }
        .setNegativeButton("Close", null)
        .show()
}

private fun MainActivity.showTranscriptDetailsDialog(meeting: Meeting, segments: List<TranscriptSegment>) {
    val originalAll = transcriptText(segments.map { it.originalText })
    val edits = segments.count { it.isEdited }
    val details = buildString {
        appendLine("Status: ${meeting.completion()}")
        if (meeting.reason != null) appendLine("Detail: ${meeting.reason}")
        appendLine("Captured: ${if (meeting.captured == null) "Unknown" else duration(meeting.captured)}")
        appendLine("Finalized: ${duration(meeting.finalized)} (${meeting.chunks} chunks)")
        appendLine("Edits: $edits section${if (edits == 1) "" else "s"} modified")
        appendLine("Model: ${meeting.model.displayName()}")
        appendLine("Model ID: ${meeting.model.id}")
        appendLine("Weights: ${meeting.model.version}")
        appendLine("Engine: ${meeting.model.engine}")
        appendLine("Profile: ${meeting.model.profile}")
        appendLine("Session ID: ${meeting.id}")
        appendLine()
        appendLine("Original ASR transcript:")
        append(originalAll.ifEmpty { "(No finalized speech text)" })
    }
    val textView = TextView(widgetContext()).apply {
        text = details
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setTextColor(UiTheme.resolve(this@showTranscriptDetailsDialog, product.store.themeMode()).ink)
        setTextIsSelectable(true)
        Ui.applySelectionTheme(this, UiTheme.resolve(this@showTranscriptDetailsDialog, product.store.themeMode()))
        setPadding(Ui.dp(this@showTranscriptDetailsDialog, 20), Ui.dp(this@showTranscriptDetailsDialog, 12), Ui.dp(this@showTranscriptDetailsDialog, 20), Ui.dp(this@showTranscriptDetailsDialog, 8))
    }
    val scroll = ScrollView(this).apply { addView(textView) }
    val builder = dialog()
        .setTitle("Transcript details")
        .setView(scroll)
        .setNegativeButton("Close", null)
    if (originalAll.isNotEmpty()) {
        builder.setPositiveButton("Copy original") { _, _ ->
            AiLauncher.copySensitive(this, "ThaiBridge original ASR", originalAll)
            message("Original ASR transcript copied.")
        }
    }
    builder.show()
}

internal fun MainActivity.renderAiHandoff(
    content: LinearLayout,
    dock: LinearLayout,
    palette: Palette,
    id: String
) {
    val meeting = product.store.find(id) ?: run { openTab(MainTab.HISTORY); return }
    val allSegments = product.store.segments(id).filter { it.effectiveText.isNotBlank() }
    val selectedSegs = allSegments.filter { it.sequence in selectedSequences }
    if (selectedSegs.isNotEmpty() && aiScope == "auto") aiScope = "excerpt"
    else if (selectedSegs.isEmpty() || aiScope == "auto") aiScope = "all"

    lateinit var scopePicker: TextView
    lateinit var taskPicker: TextView
    lateinit var langPicker: TextView
    lateinit var customWrap: LinearLayout
    lateinit var customEdit: EditText
    lateinit var previewSizeLabel: TextView
    lateinit var previewBody: TextView
    lateinit var oversizeWarn: LinearLayout
    lateinit var oversizeText: TextView
    lateinit var previewContent: LinearLayout

    fun activeTranscriptText(): String {
        val chosen = if (aiScope == "excerpt" && selectedSegs.isNotEmpty()) selectedSegs else allSegments
        return formatTimestampedExcerpt(chosen)
    }

    fun buildCurrentPayload(): String =
        AiHandoff.buildPayload(aiTask, aiLanguage, activeTranscriptText(), aiCustomPrompt)

    fun refreshPreview() {
        val payload = buildCurrentPayload()
        val bytes = AiHandoff.payloadUtf8Bytes(payload)
        val oversize = AiHandoff.exceedsShareLimit(payload)
        val scopeLabel = if (aiScope == "excerpt" && selectedSegs.isNotEmpty()) {
            "Selected sections (${selectedSegs.size})"
        } else if (meeting.state == "interrupted") {
            "Available transcript"
        } else {
            "Complete transcript"
        }
        scopePicker.text = scopeLabel
        taskPicker.text = aiTask.label
        langPicker.text = aiLanguage.label
        val langDisabled = aiTask == AiTask.PLAIN
        langPicker.isEnabled = !langDisabled
        langPicker.alpha = if (langDisabled) 0.5f else 1f
        customWrap.visibility = if (aiTask == AiTask.CUSTOM) View.VISIBLE else View.GONE

        previewSizeLabel.text = "${payload.length} chars · ${(bytes + 1023) / 1024} KB"
        previewBody.text = payload.ifEmpty { "(Empty transcript)" }
        oversizeWarn.visibility = if (oversize) View.VISIBLE else View.GONE
        if (oversize) {
            oversizeText.text = "Payload is ${(bytes + 1023) / 1024} KB, exceeding Android's safe Share limit. Copy to clipboard, select fewer sections, or export TXT — nothing will be truncated."
        }
    }

    fun makePickerField(label: String, onTap: () -> Unit): TextView {
        content.addView(Ui.text(this, label, 12.5f, palette.muted, bold = true).apply {
            setPadding(0, Ui.dp(this@renderAiHandoff, 6), 0, Ui.dp(this@renderAiHandoff, 4))
        })
        return Ui.text(this, "", 15f, palette.ink, medium = true).apply {
            minimumHeight = Ui.dp(this@renderAiHandoff, 48)
            gravity = Gravity.CENTER_VERTICAL
            background = Ui.ripple(this@renderAiHandoff, palette, palette.surface, palette.line, 14f)
            setPadding(Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10))
            setCompoundDrawablesWithIntrinsicBounds(null, null, VectorIconDrawable(UiIcon.CHEVRON, palette.muted, Ui.dp(this@renderAiHandoff, 16)), null)
            setOnClickListener { onTap() }
            content.addView(this, LinearLayout.LayoutParams(-1, -2))
        }
    }

    scopePicker = makePickerField("Transcript scope") {
        val fullLabel = if (meeting.state == "interrupted") "Available transcript" else "Complete transcript"
        if (selectedSegs.isEmpty()) {
            message("Select sections on the Transcript screen to use an excerpt.")
        } else {
            val items = arrayOf(fullLabel, "Selected sections (${selectedSegs.size})")
            val checked = if (aiScope == "excerpt") 1 else 0
            dialog()
                .setTitle("Transcript scope")
                .setSingleChoiceItems(items, checked) { d, w ->
                    aiScope = if (w == 1) "excerpt" else "all"
                    d.dismiss()
                    refreshPreview()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    // 2-column grid for Task & Output language
    val grid = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, Ui.dp(this@renderAiHandoff, 8), 0, 0)
    }
    val leftCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    leftCol.addView(Ui.text(this, "Task", 12.5f, palette.muted, bold = true).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderAiHandoff, 4))
    })
    taskPicker = Ui.text(this, "", 14.5f, palette.ink, medium = true).apply {
        minimumHeight = Ui.dp(this@renderAiHandoff, 48)
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.ripple(this@renderAiHandoff, palette, palette.surface, palette.line, 14f)
        setPadding(Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 10))
        setOnClickListener {
            val tasks = AiTask.entries
            dialog()
                .setTitle("Task")
                .setSingleChoiceItems(tasks.map { it.label }.toTypedArray(), tasks.indexOf(aiTask)) { d, w ->
                    aiTask = tasks[w]
                    product.store.saveDefaultAiTask(aiTask.key)
                    d.dismiss()
                    refreshPreview()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }
    leftCol.addView(taskPicker)
    grid.addView(leftCol, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@renderAiHandoff, 8) })

    val rightCol = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    rightCol.addView(Ui.text(this, "Output language", 12.5f, palette.muted, bold = true).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderAiHandoff, 4))
    })
    langPicker = Ui.text(this, "", 14.5f, palette.ink, medium = true).apply {
        minimumHeight = Ui.dp(this@renderAiHandoff, 48)
        gravity = Gravity.CENTER_VERTICAL
        background = Ui.ripple(this@renderAiHandoff, palette, palette.surface, palette.line, 14f)
        setPadding(Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 10))
        setOnClickListener {
            val langs = AiLanguage.entries
            dialog()
                .setTitle("Output language")
                .setSingleChoiceItems(langs.map { it.label }.toTypedArray(), langs.indexOf(aiLanguage)) { d, w ->
                    aiLanguage = langs[w]
                    product.store.saveDefaultAiLanguage(aiLanguage.label)
                    d.dismiss()
                    refreshPreview()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }
    rightCol.addView(langPicker)
    grid.addView(rightCol, LinearLayout.LayoutParams(0, -2, 1f))
    content.addView(grid)

    // Custom prompt section
    customWrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, Ui.dp(this@renderAiHandoff, 10), 0, 0)
    }
    val customTop = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    customTop.addView(Ui.text(this, "Custom prompt", 12.5f, palette.muted, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    val savedPrompts = product.store.customPrompts()
    if (savedPrompts.isNotEmpty()) {
        customTop.addView(Ui.pillButton(this, palette, "Choose saved", ButtonStyle.QUIET) {
            dialog()
                .setTitle("Saved prompts")
                .setItems(savedPrompts.map { it.title }.toTypedArray()) { _, which ->
                    aiCustomPrompt = savedPrompts[which].body
                    customEdit.setText(aiCustomPrompt)
                    refreshPreview()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
    }
    customTop.addView(Ui.pillButton(this, palette, "Library", ButtonStyle.QUIET) {
        openPromptLibrary(returnTo = "handoff")
    })
    customWrap.addView(customTop)

    customEdit = EditText(widgetContext()).apply {
        hint = "Write a reusable instruction (optional {transcript} placeholder)"
        setHintTextColor(palette.muted)
        setTextColor(palette.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14.5f)
        background = Ui.roundedBox(palette.surface, palette.line, Ui.dp(this@renderAiHandoff, 1), Ui.dpF(this@renderAiHandoff, 14f))
        minLines = 2
        setPadding(Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10))
        setText(aiCustomPrompt)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: android.text.Editable?) {
                aiCustomPrompt = s?.toString().orEmpty()
                refreshPreview()
            }
        })
    }
    customWrap.addView(customEdit, LinearLayout.LayoutParams(-1, -2))
    customWrap.addView(Ui.pillButton(this, palette, "Save prompt to library", ButtonStyle.OUTLINE) {
        val text = customEdit.text.toString().trim()
        if (text.isEmpty()) {
            message("Enter a prompt instruction first.")
        } else {
            val nameEdit = EditText(widgetContext()).apply { hint = "Prompt name"; isSingleLine = true; filters = arrayOf(InputFilter.LengthFilter(80)) }
            dialog()
                .setTitle("Save custom prompt")
                .setView(nameEdit)
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Save") { _, _ ->
                    safely {
                        product.store.saveCustomPrompt(UUID.randomUUID().toString(), nameEdit.text.toString(), text)
                        message("Prompt saved to library.")
                        rerender()
                    }
                }
                .show()
        }
    }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(this@renderAiHandoff, 6) })
    content.addView(customWrap)

    // Keep the payload out of the way until the user expands it.
    val previewBox = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.layer, radiusPx = Ui.dpF(this@renderAiHandoff, 14f))
        setPadding(Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10))
    }
    val previewTitle = Ui.text(this, "", 14f, palette.ink, bold = true)
    fun previewLabel() = if (aiPreviewExpanded) "Hide payload" else "Preview payload"
    previewTitle.text = previewLabel()
    val previewHeader = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@renderAiHandoff, 48)
        isFocusable = true
        setOnClickListener {
            aiPreviewExpanded = !aiPreviewExpanded
            previewTitle.text = previewLabel()
            previewContent.visibility = if (aiPreviewExpanded) View.VISIBLE else View.GONE
        }
    }
    previewHeader.addView(previewTitle, LinearLayout.LayoutParams(0, -2, 1f))
    previewSizeLabel = Ui.text(this, "", 12f, palette.muted)
    previewHeader.addView(previewSizeLabel)
    previewBox.addView(previewHeader)

    previewContent = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        visibility = if (aiPreviewExpanded) View.VISIBLE else View.GONE
    }
    previewBody = Ui.text(this, "", 13.5f, palette.ink).apply {
        setLineSpacing(Ui.dpF(this@renderAiHandoff, 3f), 1.15f)
        setTextIsSelectable(true)
        Ui.applySelectionTheme(this, palette)
        setPadding(0, Ui.dp(this@renderAiHandoff, 6), 0, Ui.dp(this@renderAiHandoff, 2))
    }
    previewContent.addView(previewBody)
    previewBox.addView(previewContent)
    content.addView(previewBox, LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = Ui.dp(this@renderAiHandoff, 12)
        bottomMargin = Ui.dp(this@renderAiHandoff, 8)
    })

    // Oversize warning box
    oversizeWarn = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.warnBg, radiusPx = Ui.dpF(this@renderAiHandoff, 14f))
        setPadding(Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10), Ui.dp(this@renderAiHandoff, 12), Ui.dp(this@renderAiHandoff, 10))
        visibility = View.GONE
    }
    oversizeText = Ui.text(this, "", 13f, palette.warn, bold = true)
    oversizeWarn.addView(oversizeText)
    content.addView(oversizeWarn, LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = Ui.dp(this@renderAiHandoff, 8)
    })

    content.addView(Ui.text(this, "Share only authorized text. You paste and submit in the AI app.", 12.5f, palette.muted).apply {
        setPadding(0, Ui.dp(this@renderAiHandoff, 2), 0, Ui.dp(this@renderAiHandoff, 6))
    })

    val destinations = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        isBaselineAligned = false
    }
    val bottomActions = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        isBaselineAligned = false
    }
    val primarySlot = LinearLayout(this)

    bottomActions.addView(Ui.iconButton(this, palette, UiIcon.COPY, "Copy payload") {
        val payload = buildCurrentPayload()
        if (payload.isEmpty()) { message("Nothing to copy."); return@iconButton }
        AiLauncher.copySensitive(this, "ThaiBridge AI prompt", payload)
        message("Payload copied to clipboard.")
    })
    bottomActions.addView(Ui.iconButton(this, palette, UiIcon.SHARE, "Share payload") {
        val payload = buildCurrentPayload()
        if (payload.isEmpty()) { message("Nothing to share."); return@iconButton }
        if (AiHandoff.exceedsShareLimit(payload)) {
            dialog()
                .setTitle("Payload too large for Share")
                .setMessage("This payload is ${(AiHandoff.payloadUtf8Bytes(payload) + 1023) / 1024} KB and exceeds Android's safe Share intent limit. ThaiBridge will not truncate your transcript.\n\nCopy it to the clipboard, select smaller sections, or export a TXT file instead.")
                .setPositiveButton("Copy to clipboard") { _, _ ->
                    AiLauncher.copySensitive(this, "ThaiBridge AI prompt", payload)
                    message("Full payload copied to clipboard.")
                }
                .setNeutralButton("Export TXT") { _, _ -> startExport(meeting, markdown = false) }
                .setNegativeButton("Cancel", null)
                .show()
        } else {
            if (!AiLauncher.sharePlainText(this, meeting.label(), payload)) {
                message("No compatible sharing app available.")
            }
        }
    })

    fun launchWithCopy(target: AiTargetApp) {
        val payload = buildCurrentPayload()
        if (payload.isEmpty()) {
            message("Nothing to copy.")
            return
        }
        AiLauncher.copySensitive(this, "ThaiBridge AI prompt", payload)
        if (aiRememberDestination) {
            product.store.savePreferredAiApp(target.id)
        } else if (product.store.preferredAiApp() != "ask") {
            product.store.savePreferredAiApp("ask")
        }
        val launched = AiLauncher.launchApp(this, target)
        if (!launched) {
            dialog()
                .setTitle("Copied to clipboard")
                .setMessage("${target.label} is not installed or could not be opened on this device. Your confirmed payload is on the clipboard.")
                .setNegativeButton("Copy only") { _, _ ->
                    message("Payload kept on clipboard.")
                }
                .setPositiveButton("Open ${target.label} website") { _, _ ->
                    if (!AiLauncher.openWebsite(this, target)) {
                        message("No browser available. Your payload remains on the clipboard.")
                    }
                }
                .show()
        } else {
            message("Copied. Paste and submit in ${target.label}.")
        }
    }

    fun refreshDestination() {
        for (index in AiTargetApp.entries.indices) {
            val selected = AiTargetApp.entries[index] == aiDestination
            val option = destinations.getChildAt(index) as TextView
            option.isSelected = selected
            option.setTextColor(if (selected) palette.onTonal else palette.ink)
            option.background = Ui.ripple(
                this, palette, if (selected) palette.tonal else palette.surface, palette.line
            )
        }
        primarySlot.removeAllViews()
        primarySlot.addView(Ui.pillButton(this, palette, "Copy & open ${aiDestination.label}", ButtonStyle.PRIMARY) {
            launchWithCopy(aiDestination)
        }, LinearLayout.LayoutParams(-1, -2))
    }

    for (target in AiTargetApp.entries) {
        destinations.addView(Ui.text(this, target.label, 14f, palette.ink, medium = true).apply {
            minimumHeight = Ui.dp(this@renderAiHandoff, 48)
            gravity = Gravity.CENTER
            isFocusable = true
            setOnClickListener {
                aiDestination = target
                refreshDestination()
            }
        }, LinearLayout.LayoutParams(0, -2, 1f).apply {
            if (target != AiTargetApp.entries.last()) marginEnd = Ui.dp(this@renderAiHandoff, 8)
        })
    }

    val destinationIndex = content.indexOfChild(previewBox)
    content.addView(Ui.text(this, "AI destination", 12.5f, palette.muted, bold = true).apply {
        setPadding(0, Ui.dp(this@renderAiHandoff, 8), 0, Ui.dp(this@renderAiHandoff, 4))
    }, destinationIndex)
    content.addView(destinations, destinationIndex + 1)
    content.addView(CheckBox(widgetContext()).apply {
        text = "Remember selected app"
        setTextColor(palette.ink)
        minimumHeight = Ui.dp(this@renderAiHandoff, 48)
        isChecked = aiRememberDestination
        setOnCheckedChangeListener { _, checked -> aiRememberDestination = checked }
    }, destinationIndex + 2)

    bottomActions.addView(primarySlot, LinearLayout.LayoutParams(0, -2, 1f).apply {
        marginStart = Ui.dp(this@renderAiHandoff, 6)
    })
    dock.addView(bottomActions)
    refreshDestination()
    refreshPreview()
}
