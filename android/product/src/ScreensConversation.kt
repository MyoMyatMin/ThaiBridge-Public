package org.thaibridge.app

import android.content.Intent
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.util.UUID

internal data class QuickConversationRefs(
    val scroll: ScrollView,
    val partialCard: LinearLayout,
    val partialText: TextView,
    val micCaption: TextView,
    val lastRenderedTurnCount: Int,
    val lastRenderedPhase: QuickPhase,
    val lastRenderedSaved: Boolean,
    val lastRenderedLookahead: Int?,
    val lastRenderedError: String?
)

internal fun MainActivity.renderQuickConversation(
    content: LinearLayout,
    dock: LinearLayout,
    scroll: ScrollView,
    palette: Palette
): QuickConversationRefs {
    val snap = product.quickConversation.snapshot()
    val destination = product.store.quickDestination()
    val streamingReady = isModelInstalled(STREAMING)
    val streamingAvail = availability(STREAMING)
    val batchBusy = product.status.busy
    val runtimeAvailable = QuickConversationRunner.isAvailable()

    // Status row: Offline Thai ASR · lookahead · Temporary/Saved · Phase · Destination switcher
    val statusWrap = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, Ui.dp(this@renderQuickConversation, 2), 0, Ui.dp(this@renderQuickConversation, 12))
    }
    val pillsRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    val ms = snap.actualLookaheadMs ?: product.store.quickLookaheadMs()
    pillsRow.addView(Ui.tag(this, palette, "Offline Thai · ${ms} ms", TagStyle.NEUTRAL))
    val tempGap = Ui.dp(this, 6)
    pillsRow.addView(
        Ui.tag(
            this,
            palette,
            if (snap.isSaved) "Saved" else "Temporary",
            if (snap.isSaved) TagStyle.OK else TagStyle.NEUTRAL
        ),
        LinearLayout.LayoutParams(-2, -2).apply { marginStart = tempGap }
    )
    when (snap.phase) {
        QuickPhase.LISTENING -> pillsRow.addView(
            Ui.tag(this, palette, "Listening", TagStyle.LIVE),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = tempGap }
        )
        QuickPhase.LOADING -> pillsRow.addView(
            Ui.tag(this, palette, "Loading", TagStyle.NEUTRAL),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = tempGap }
        )
        QuickPhase.PROCESSING -> pillsRow.addView(
            Ui.tag(this, palette, "Processing", TagStyle.NEUTRAL),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = tempGap }
        )
        QuickPhase.ERROR -> pillsRow.addView(
            Ui.tag(this, palette, "Error", TagStyle.WARN, UiIcon.WARNING),
            LinearLayout.LayoutParams(-2, -2).apply { marginStart = tempGap }
        )
        QuickPhase.IDLE -> Unit
    }
    statusWrap.addView(pillsRow)

    // Preferred external destination chip
    val destRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, Ui.dp(this@renderQuickConversation, 8), 0, 0)
    }
    destRow.addView(Ui.text(this, "Translate with", 12.5f, palette.muted).apply {
        setPadding(0, 0, Ui.dp(this@renderQuickConversation, 8), 0)
    })
    val destChip = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@renderQuickConversation, 36)
        background = Ui.ripple(this@renderQuickConversation, palette, palette.tonal, stroke = palette.line, radiusDp = 999f)
        setPadding(Ui.dp(this@renderQuickConversation, 12), Ui.dp(this@renderQuickConversation, 6),
            Ui.dp(this@renderQuickConversation, 10), Ui.dp(this@renderQuickConversation, 6))
        contentDescription = "Preferred translation destination: ${destination.label}"
        setOnClickListener { showQuickDestinationPicker(destination) }
    }
    destChip.addView(Ui.text(this, destination.label, 13f, palette.onTonal, bold = true))
    destChip.addView(ImageView(this).apply {
        setImageDrawable(VectorIconDrawable(UiIcon.DOWN, palette.onTonal, Ui.dp(this@renderQuickConversation, 14)))
        setPadding(Ui.dp(this@renderQuickConversation, 6), 0, 0, 0)
    })
    destRow.addView(destChip)
    if (snap.gapCount > 0) {
        destRow.addView(
            Ui.text(this, "· ${snap.gapCount} audio gap${if (snap.gapCount == 1) "" else "s"}", 12f, palette.warn).apply {
                setPadding(Ui.dp(this@renderQuickConversation, 8), 0, 0, 0)
            }
        )
    }
    statusWrap.addView(destRow)
    content.addView(statusWrap)
    content.addView(Ui.divider(this, palette))

    // Streaming pack setup banner (if not yet installed/verified)
    if (!runtimeAvailable) {
        content.addView(quickNoticeCard(
            palette = palette,
            title = "Streaming engine unavailable",
            detail = "This build does not include the Quick Conversation native streaming library.",
            warn = true
        ), quickCardParams())
    } else if (!streamingReady) {
        val packCard = quickNoticeCard(
            palette = palette,
            title = "Streaming model pack required",
            detail = if (streamingAvail == "Checking files…") "Checking local streaming model files…"
            else "Import the separate verified four-file Typhoon Edge Streaming export to use Quick Conversation. Meeting recording continues to use Typhoon ASR Edge.",
            warn = streamingAvail != "Checking files…"
        )
        if (streamingAvail != "Checking files…") {
            packCard.addView(
                Ui.pillButton(this, palette, "Import streaming pack", ButtonStyle.PRIMARY) {
                    pickModel(STREAMING)
                },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@renderQuickConversation, 12) }
            )
        }
        content.addView(packCard, quickCardParams())
    }

    // Error banner (always shown ABOVE preserved turns so nothing is hidden on error)
    if (snap.phase == QuickPhase.ERROR && !snap.errorMessage.isNullOrBlank()) {
        val errCard = quickNoticeCard(
            palette = palette,
            title = "Capture interrupted",
            detail = snap.errorMessage,
            warn = true
        )
        content.addView(errCard, quickCardParams())
    }

    // Batch recording exclusivity notice
    if (batchBusy) {
        content.addView(quickNoticeCard(
            palette = palette,
            title = "Meeting recording in progress",
            detail = "Finish or stop the active meeting recording before starting Quick Conversation.",
            warn = false
        ), quickCardParams())
    }

    // Finalized conversation turns
    if (snap.turns.isEmpty() && snap.partial == null) {
        val empty = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(Ui.dp(this@renderQuickConversation, 12), Ui.dp(this@renderQuickConversation, 32),
                Ui.dp(this@renderQuickConversation, 12), Ui.dp(this@renderQuickConversation, 24))
        }
        empty.addView(Ui.text(
            this,
            when (snap.phase) {
                QuickPhase.LOADING -> "Preparing ${ms} ms streaming model…"
                QuickPhase.LISTENING -> "Listening for Thai speech…"
                QuickPhase.PROCESSING -> "Finalizing speech…"
                else -> "Tap the microphone to start"
            },
            16f,
            palette.ink,
            bold = true
        ).apply { gravity = Gravity.CENTER })
        empty.addView(Ui.text(
            this,
            "Spoken Thai turns appear here as temporary cards. Use Save in the top bar to keep a conversation in History.",
            13.5f,
            palette.muted
        ).apply {
            gravity = Gravity.CENTER
            setPadding(0, Ui.dp(this@renderQuickConversation, 6), 0, 0)
        })
        content.addView(empty, LinearLayout.LayoutParams(-1, -2))
    } else {
        if (snap.droppedTurnCount > 0) {
            content.addView(
                Ui.text(
                    this,
                    "Showing latest ${snap.turns.size} turns (${snap.droppedTurnCount} earlier trimmed from temporary memory).",
                    12f,
                    palette.muted
                ).apply { setPadding(0, Ui.dp(this@renderQuickConversation, 8), 0, Ui.dp(this@renderQuickConversation, 2)) }
            )
        }
        for (turn in snap.turns) {
            content.addView(quickTurnCard(turn, destination, palette), quickCardParams())
        }
    }

    // Progressive live partial card (always present in tree; toggled cleanly by tick)
    val partialCard = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.layer, stroke = palette.line, strokeWidthPx = Ui.dp(this@renderQuickConversation, 1), radiusPx = Ui.dpF(this@renderQuickConversation, 16f))
        setPadding(Ui.dp(this@renderQuickConversation, 14), Ui.dp(this@renderQuickConversation, 12),
            Ui.dp(this@renderQuickConversation, 14), Ui.dp(this@renderQuickConversation, 12))
        visibility = if (snap.partial != null) View.VISIBLE else View.GONE
    }
    partialCard.addView(Ui.text(this, "Listening…", 11.5f, palette.muted, bold = true))
    val partialText = Ui.text(this, snap.partial?.text.orEmpty(), 17f, palette.ink).apply {
        setPadding(0, Ui.dp(this@renderQuickConversation, 4), 0, 0)
    }
    partialCard.addView(partialText)
    content.addView(partialCard, quickCardParams())

    // Bottom dock: centered 76dp circular mic start/stop button
    val dockInner = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        gravity = Gravity.CENTER_HORIZONTAL
        setPadding(0, Ui.dp(this@renderQuickConversation, 4), 0, Ui.dp(this@renderQuickConversation, 2))
    }
    val isActive = snap.phase.isActive
    val isListeningOrLoading = snap.phase == QuickPhase.LOADING || snap.phase == QuickPhase.LISTENING
    val canStart = runtimeAvailable && streamingReady && !batchBusy && !preparing
    val micEnabled = if (isListeningOrLoading) true else (!isActive && canStart)
    val micSize = Ui.dp(this, 76)
    val micFill = when {
        isListeningOrLoading -> palette.live
        else -> palette.primary
    }
    val micIconTint = when {
        isListeningOrLoading -> android.graphics.Color.WHITE
        else -> palette.onPrimary
    }
    val micButton = FrameLayout(this).apply {
        isEnabled = micEnabled
        isClickable = micEnabled
        alpha = if (micEnabled) 1f else 0.38f
        background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(micFill)
        }
        contentDescription = if (isListeningOrLoading) "Stop listening" else "Start Quick Conversation"
        setOnClickListener {
            if (isListeningOrLoading) {
                stopQuickConversation()
            } else if (canStart) {
                startQuickConversation()
            }
        }
    }
    micButton.addView(ImageView(this).apply {
        setImageDrawable(VectorIconDrawable(
            if (isListeningOrLoading) UiIcon.STOP else UiIcon.MIC,
            micIconTint,
            Ui.dp(this@renderQuickConversation, 28)
        ))
    }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
    dockInner.addView(micButton, LinearLayout.LayoutParams(micSize, micSize))

    val micCaption = Ui.text(
        this,
        when (snap.phase) {
            QuickPhase.LOADING -> "Loading ${ms} ms model…"
            QuickPhase.LISTENING -> "Listening · Tap to stop"
            QuickPhase.PROCESSING -> "Finalizing…"
            QuickPhase.ERROR -> "Tap to try again"
            QuickPhase.IDLE -> if (!streamingReady) "Import streaming pack first" else "Tap to speak"
        },
        12.5f,
        if (snap.phase == QuickPhase.LISTENING) palette.live else palette.muted,
        bold = snap.phase == QuickPhase.LISTENING
    ).apply {
        setPadding(0, Ui.dp(this@renderQuickConversation, 8), 0, 0)
    }
    dockInner.addView(micCaption)
    dock.addView(dockInner, LinearLayout.LayoutParams(-1, -2))

    scroll.post { scroll.fullScroll(View.FOCUS_DOWN) }

    return QuickConversationRefs(
        scroll = scroll,
        partialCard = partialCard,
        partialText = partialText,
        micCaption = micCaption,
        lastRenderedTurnCount = snap.turns.size,
        lastRenderedPhase = snap.phase,
        lastRenderedSaved = snap.isSaved,
        lastRenderedLookahead = snap.actualLookaheadMs,
        lastRenderedError = snap.errorMessage
    )
}

internal fun MainActivity.updateQuickConversationView(refs: QuickConversationRefs) {
    val snap = product.quickConversation.snapshot()
    if (snap.turns.size != refs.lastRenderedTurnCount ||
        snap.phase != refs.lastRenderedPhase ||
        snap.isSaved != refs.lastRenderedSaved ||
        snap.actualLookaheadMs != refs.lastRenderedLookahead ||
        snap.errorMessage != refs.lastRenderedError
    ) {
        rerender()
        return
    }
    val partial = snap.partial
    if (partial != null) {
        if (refs.partialCard.visibility != View.VISIBLE) {
            refs.partialCard.visibility = View.VISIBLE
        }
        if (refs.partialText.text.toString() != partial.text) {
            refs.partialText.text = partial.text
            refs.scroll.post { refs.scroll.fullScroll(View.FOCUS_DOWN) }
        }
    } else if (refs.partialCard.visibility != View.GONE) {
        refs.partialCard.visibility = View.GONE
        refs.partialText.text = ""
    }
}

private fun MainActivity.quickCardParams(): LinearLayout.LayoutParams =
    LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = Ui.dp(this@quickCardParams, 10)
    }

private fun MainActivity.quickNoticeCard(
    palette: Palette,
    title: String,
    detail: String,
    warn: Boolean
): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = Ui.roundedBox(
        if (warn) palette.warnBg else palette.surface,
        stroke = if (warn) null else palette.line,
        strokeWidthPx = if (warn) 0 else Ui.dp(this@quickNoticeCard, 1),
        radiusPx = Ui.dpF(this@quickNoticeCard, 16f)
    )
    setPadding(Ui.dp(this@quickNoticeCard, 14), Ui.dp(this@quickNoticeCard, 12),
        Ui.dp(this@quickNoticeCard, 14), Ui.dp(this@quickNoticeCard, 12))
    addView(Ui.text(this@quickNoticeCard, title, 14.5f, if (warn) palette.warn else palette.ink, bold = true))
    addView(Ui.text(this@quickNoticeCard, detail, 13f, if (warn) palette.warn else palette.muted).apply {
        setPadding(0, Ui.dp(this@quickNoticeCard, 4), 0, 0)
    })
}

private fun MainActivity.quickTurnCard(
    turn: ConversationTurn,
    destination: QuickDestination,
    palette: Palette
): LinearLayout {
    val card = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.surface, stroke = palette.line, strokeWidthPx = Ui.dp(this@quickTurnCard, 1), radiusPx = Ui.dpF(this@quickTurnCard, 16f))
        setPadding(Ui.dp(this@quickTurnCard, 14), Ui.dp(this@quickTurnCard, 10),
            Ui.dp(this@quickTurnCard, 14), Ui.dp(this@quickTurnCard, 12))
    }
    val top = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    top.addView(Ui.text(this, turn.clockLabel(), 12f, palette.muted, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    top.addView(Ui.iconButton(this, palette, UiIcon.COPY, "Copy turn") {
        AiLauncher.copySensitive(this, "ThaiBridge turn", QuickConversationState.formatTurnForCopy(turn))
        message("Turn copied.")
    })
    card.addView(top)

    card.addView(Ui.text(this, turn.originalText, 17f, palette.ink).apply {
        setTextIsSelectable(true)
        Ui.applySelectionTheme(this, palette)
        setPadding(0, Ui.dp(this@quickTurnCard, 4), 0, Ui.dp(this@quickTurnCard, 12))
    })

    // Single primary external translation action per turn card (explicit user action only).
    card.addView(
        Ui.pillButton(this, palette, destination.primaryActionLabel, ButtonStyle.TONAL, UiIcon.SHARE) {
            val lang = AiLanguage.fromLabel(product.store.defaultAiLanguage())
            val payload = QuickConversationState.buildTranslatePayload(turn.originalText, destination, lang)
            val feedback = AiLauncher.handoffQuickTranslation(this, destination, payload)
            message(feedback)
        },
        LinearLayout.LayoutParams(-1, -2)
    )
    return card
}

internal fun MainActivity.showQuickDestinationPicker(current: QuickDestination) {
    val items = QuickDestination.entries.map { it.label }.toTypedArray()
    val checked = QuickDestination.entries.indexOf(current).coerceAtLeast(0)
    dialog()
        .setTitle("Preferred translation destination")
        .setSingleChoiceItems(items, checked) { dlg, which ->
            product.store.saveQuickDestination(QuickDestination.entries[which])
            dlg.dismiss()
            rerender()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

internal fun MainActivity.showQuickOverflowMenu() {
    val snap = product.quickConversation.snapshot()
    val options = mutableListOf<Pair<String, () -> Unit>>()
    if (snap.hasTurns) {
        options.add("Copy entire conversation" to {
            val all = QuickConversationState.formatConversationForCopy(snap.turns)
            AiLauncher.copySensitive(this, "ThaiBridge Quick Conversation", all)
            message("Conversation copied.")
        })
        val dest = product.store.quickDestination()
        options.add("${dest.primaryActionLabel} (all turns)" to {
            val all = QuickConversationState.formatConversationForCopy(snap.turns)
            val lang = AiLanguage.fromLabel(product.store.defaultAiLanguage())
            val payload = QuickConversationState.buildTranslatePayload(all, dest, lang)
            message(AiLauncher.handoffQuickTranslation(this, dest, payload))
        })
        if (!snap.isSaved) {
            options.add("Save to History" to { saveQuickConversationToHistory() })
        }
    }
    if (!snap.phase.isActive && snap.hasTurns) {
        options.add("Clear temporary conversation" to {
            confirm("Clear conversation?", "Unsaved turns will be removed from memory.") {
                product.quickConversation.clearConversation()
                rerender()
            }
        })
    }
    if (!snap.phase.isActive) {
        val currentMs = product.store.quickLookaheadMs()
        options.add("Streaming latency (${currentMs} ms)" to {
            val modes = listOf(
                960 to "960 ms · Balanced (recommended for mobile)",
                480 to "480 ms · Faster partials (higher CPU load)"
            )
            val checked = modes.indexOfFirst { it.first == currentMs }.coerceAtLeast(0)
            dialog()
                .setTitle("Streaming look-ahead")
                .setSingleChoiceItems(modes.map { it.second }.toTypedArray(), checked) { dlg, which ->
                    product.store.saveQuickLookaheadMs(modes[which].first)
                    dlg.dismiss()
                    rerender()
                }
                .setNegativeButton("Cancel", null)
                .show()
        })
        options.add(
            (if (isModelInstalled(STREAMING)) "Replace streaming pack" else "Import streaming pack") to {
                if (isModelInstalled(STREAMING)) {
                    confirm("Replace streaming pack?", "Remove the installed streaming pack and import a new verified folder.") {
                        background("Removed streaming pack.") {
                            product.models.removeStreaming {
                                val dir = product.directory(STREAMING)
                                check(!dir.exists() || dir.deleteRecursively()) { "Could not remove streaming pack." }
                            }
                            runOnUiThread {
                                refreshModelsPublic()
                                pickModel(STREAMING)
                            }
                        }
                    }
                } else {
                    pickModel(STREAMING)
                }
            }
        )
    }
    dialog()
        .setTitle("Quick Conversation")
        .setItems(options.map { it.first }.toTypedArray()) { _, which ->
            options[which].second.invoke()
        }
        .setNegativeButton("Close", null)
        .show()
}

internal fun MainActivity.saveQuickConversationToHistory() {
    val snap = product.quickConversation.snapshot()
    if (!snap.hasTurns) {
        message("No finalized turns to save.")
        return
    }
    if (snap.isSaved) {
        message("Already saved to History.")
        return
    }
    val lookahead = snap.actualLookaheadMs ?: snap.lookaheadMs
    val id = UUID.randomUUID().toString()
    safely {
        product.store.saveQuickConversation(
            id = id,
            turns = snap.turns,
            lookaheadMs = lookahead,
            interrupted = snap.phase == QuickPhase.ERROR,
            issue = snap.errorMessage
        )
        product.quickConversation.markSaved(id)
        message("Saved to History.")
        rerender()
    }
}

internal fun MainActivity.quickTopBarRightAction(palette: Palette): LinearLayout {
    val snap = product.quickConversation.snapshot()
    return LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        if (snap.hasTurns) {
            addView(
                Ui.pillButton(
                    this@quickTopBarRightAction,
                    palette,
                    if (snap.isSaved) "Saved" else "Save",
                    if (snap.isSaved) ButtonStyle.TONAL else ButtonStyle.PRIMARY
                ) {
                    saveQuickConversationToHistory()
                }.apply {
                    isEnabled = !snap.isSaved
                    alpha = if (snap.isSaved) 0.55f else 1f
                    minimumHeight = Ui.dp(this@quickTopBarRightAction, 38)
                    setPadding(Ui.dp(this@quickTopBarRightAction, 12), Ui.dp(this@quickTopBarRightAction, 6),
                        Ui.dp(this@quickTopBarRightAction, 12), Ui.dp(this@quickTopBarRightAction, 6))
                },
                LinearLayout.LayoutParams(-2, -2).apply { marginEnd = Ui.dp(this@quickTopBarRightAction, 4) }
            )
        }
        addView(Ui.iconButton(this@quickTopBarRightAction, palette, UiIcon.MORE, "Quick Conversation options") {
            showQuickOverflowMenu()
        })
    }
}
