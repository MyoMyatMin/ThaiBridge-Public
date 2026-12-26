package org.thaibridge.app

import android.content.Intent
import android.text.InputFilter
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.CheckBox
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.TextView
import java.util.Locale
import java.util.UUID

internal fun MainActivity.renderHome(content: LinearLayout, palette: Palette) {
    val busy = product.status.busy
    val defaultModel = currentDefault()

    // Hero card
    val hero = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.hero, radiusPx = Ui.dpF(this@renderHome, 22f))
        setPadding(Ui.dp(this@renderHome, 18), Ui.dp(this@renderHome, 18), Ui.dp(this@renderHome, 18), Ui.dp(this@renderHome, 18))
    }
    if (busy) {
        val statusLabel = when (product.status.state) {
            "Paused" -> "Paused"
            "Draining" -> "Processing audio"
            "Recovering" -> "Recovering transcript"
            else -> "Recording active"
        }
        hero.addView(Ui.text(this, statusLabel.uppercase(Locale.ENGLISH), 11f, palette.heroMuted, bold = true).apply {
            setPadding(0, 0, 0, Ui.dp(this@renderHome, 4))
        })
        hero.addView(Ui.text(this, product.status.title.ifBlank { "Untitled recording" }, 22f, palette.onHero, bold = true))
        val timerText = if (product.status.capturedUnknown) {
            "${duration(product.status.finalizedFrames)} finalized"
        } else {
            duration(product.status.frames)
        }
        val modelLabel = product.status.model?.displayName().orEmpty()
        val heroSub = Ui.text(this, "$modelLabel · $timerText", 14f, palette.heroMuted).apply {
            setPadding(0, Ui.dp(this@renderHome, 4), 0, Ui.dp(this@renderHome, 14))
        }
        homeHeroTimer = heroSub
        hero.addView(heroSub)
        hero.addView(Ui.pillButton(this, palette, "Return to recording", ButtonStyle.HERO, UiIcon.MIC) {
            openRecording()
        }, LinearLayout.LayoutParams(-1, -2))
    } else if (listOf(EDGE, BASE).all { availability(it) != "Checking files…" && !isModelInstalled(it) }) {
        hero.addView(Ui.text(this, "Install a speech model", 24f, palette.onHero, bold = true))
        hero.addView(Ui.text(this, "Import a verified model before recording. Typhoon ASR Edge is the default. Transcription runs offline.", 14f, palette.heroMuted).apply {
            setPadding(0, Ui.dp(this@renderHome, 6), 0, Ui.dp(this@renderHome, 14))
        })
        hero.addView(Ui.pillButton(this, palette, "Model setup", ButtonStyle.HERO) {
            showModelSetup()
        }, LinearLayout.LayoutParams(-1, -2))
    } else {
        hero.addView(Ui.text(this, "Record a meeting", 24f, palette.onHero, bold = true))
        hero.addView(Ui.text(this, "Thai transcription runs on this device.", 14f, palette.heroMuted).apply {
            setPadding(0, Ui.dp(this@renderHome, 6), 0, Ui.dp(this@renderHome, 14))
        })
        hero.addView(Ui.pillButton(this, palette, "New recording", ButtonStyle.HERO, UiIcon.MIC) {
            openNewRecording()
        }, LinearLayout.LayoutParams(-1, -2))
    }
    content.addView(hero, LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = Ui.dp(this@renderHome, 4)
        bottomMargin = Ui.dp(this@renderHome, 12)
    })

    // Quick Conversation entry card (opt-in live Thai speech, separate streaming pack)
    val quickSnap = product.quickConversation.snapshot()
    val quickCard = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@renderHome, 64)
        background = Ui.ripple(this@renderHome, palette, palette.surface, stroke = palette.line, radiusDp = 18f)
        setPadding(Ui.dp(this@renderHome, 14), Ui.dp(this@renderHome, 12), Ui.dp(this@renderHome, 14), Ui.dp(this@renderHome, 12))
        setOnClickListener { openQuickConversation() }
    }
    quickCard.addView(
        Ui.tile(this, palette, UiIcon.MIC, warn = quickSnap.phase == QuickPhase.ERROR),
        LinearLayout.LayoutParams(Ui.dp(this, 40), Ui.dp(this, 40)).apply { marginEnd = Ui.dp(this@renderHome, 12) }
    )
    val quickText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    quickText.addView(Ui.text(this, "Quick Conversation", 16f, palette.ink, bold = true))
    val quickMs = product.store.quickLookaheadMs()
    val quickSub = when {
        quickSnap.phase == QuickPhase.LISTENING -> "Listening · ${quickSnap.turns.size} turn${if (quickSnap.turns.size == 1) "" else "s"}"
        quickSnap.phase == QuickPhase.LOADING -> "Loading ${quickMs} ms streaming model…"
        quickSnap.hasTurns -> "${quickSnap.turns.size} temporary turn${if (quickSnap.turns.size == 1) "" else "s"} · Tap to resume"
        isModelInstalled(STREAMING) -> "Offline Thai · ${quickMs} ms · Temporary by default"
        else -> "Live Thai speech · Separate streaming pack"
    }
    quickText.addView(Ui.text(this, quickSub, 13f, palette.muted).apply {
        setPadding(0, Ui.dp(this@renderHome, 2), 0, 0)
    })
    quickCard.addView(quickText, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@renderHome, 8) })
    if (quickSnap.phase == QuickPhase.LISTENING) {
        quickCard.addView(Ui.tag(this, palette, "Live", TagStyle.LIVE))
    } else {
        quickCard.addView(ImageView(this).apply {
            setImageDrawable(VectorIconDrawable(UiIcon.CHEVRON, palette.muted, Ui.dp(this@renderHome, 18)))
        })
    }
    content.addView(quickCard, LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = Ui.dp(this@renderHome, 14)
    })

    // Default model readiness row
    val modelRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@renderHome, 56)
        background = Ui.ripple(this@renderHome, palette, android.graphics.Color.TRANSPARENT, radiusDp = 14f)
        setPadding(Ui.dp(this@renderHome, 4), Ui.dp(this@renderHome, 8), Ui.dp(this@renderHome, 4), Ui.dp(this@renderHome, 8))
        setOnClickListener { openTab(MainTab.SETTINGS) }
    }
    val modelLeft = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    modelLeft.addView(Ui.text(this, defaultModel?.displayName() ?: "Default unavailable", 16f, palette.ink, bold = true))
    modelLeft.addView(Ui.text(this, "Default model", 13f, palette.muted).apply {
        setPadding(0, Ui.dp(this@renderHome, 2), 0, 0)
    })
    modelRow.addView(modelLeft, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@renderHome, 10) })
    val ready = defaultModel != null && isModelInstalled(defaultModel)
    val badgeText = when {
        ready -> "Ready"
        defaultModel == null -> "Unavailable"
        else -> availability(defaultModel)
    }
    modelRow.addView(Ui.tag(this, palette, badgeText, if (ready) TagStyle.OK else TagStyle.WARN, if (ready) UiIcon.CHECK else UiIcon.WARNING))
    content.addView(modelRow)
    content.addView(Ui.divider(this, palette))

    // Recent sessions header
    val recentHeader = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, Ui.dp(this@renderHome, 14), 0, Ui.dp(this@renderHome, 4))
    }
    recentHeader.addView(Ui.text(this, "Recent sessions", 18f, palette.ink, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    val viewAll = Ui.text(this, "View all", 14f, palette.primary, bold = true).apply {
        minimumHeight = Ui.dp(this@renderHome, 48)
        gravity = Gravity.CENTER_VERTICAL
        setPadding(Ui.dp(this@renderHome, 10), 0, Ui.dp(this@renderHome, 4), 0)
        background = Ui.ripple(this@renderHome, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
        setOnClickListener { openTab(MainTab.HISTORY) }
    }
    recentHeader.addView(viewAll)
    content.addView(recentHeader)

    val meetings = product.store.meetings(5, 0)
    if (meetings.isEmpty()) {
        content.addView(Ui.text(this, "Your recordings and transcripts will appear here.", 14f, palette.muted).apply {
            setPadding(Ui.dp(this@renderHome, 2), Ui.dp(this@renderHome, 12), 0, Ui.dp(this@renderHome, 12))
        })
    } else {
        for (meeting in meetings) {
            content.addView(sessionListRow(meeting, palette))
            content.addView(Ui.divider(this, palette))
        }
    }
}

internal fun MainActivity.sessionListRow(meeting: Meeting, palette: Palette): LinearLayout {
    val warn = meeting.state == "interrupted" || (!meeting.saved && meeting.state != "active")
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@sessionListRow, 68)
        background = Ui.ripple(this@sessionListRow, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
        setPadding(Ui.dp(this@sessionListRow, 2), Ui.dp(this@sessionListRow, 10), Ui.dp(this@sessionListRow, 2), Ui.dp(this@sessionListRow, 10))
        setOnClickListener {
            if (meeting.state == "active") openRecording() else openTranscript(meeting.id, fromTab = currentTab)
        }
    }
    row.addView(Ui.tile(this, palette, if (warn) UiIcon.WARNING else UiIcon.CHECK, warn), LinearLayout.LayoutParams(Ui.dp(this, 36), Ui.dp(this, 36)).apply {
        marginEnd = Ui.dp(this@sessionListRow, 12)
    })
    val middle = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    middle.addView(Ui.text(this, meeting.label(), 16f, palette.ink, bold = true).apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    })
    val durationPart = if (meeting.captured != null) {
        shortDurationMinutes(meeting.captured)
    } else {
        "${shortDurationMinutes(meeting.finalized)} finalized"
    }
    val subText = "${meeting.shortDate()} · $durationPart · ${meeting.shortState()}"
    middle.addView(Ui.text(this, subText, 13f, palette.muted).apply {
        setPadding(0, Ui.dp(this@sessionListRow, 3), 0, 0)
    })
    row.addView(middle, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@sessionListRow, 8) })
    row.addView(ImageView(this).apply {
        setImageDrawable(VectorIconDrawable(UiIcon.CHEVRON, palette.muted, Ui.dp(this@sessionListRow, 18)))
    }, LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)))
    return row
}

internal fun MainActivity.renderHistory(content: LinearLayout, palette: Palette) {
    val mergeableCount = product.store.meetings().count { it.saved && it.chunks > 0 && it.state != "active" }

    val header = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(0, Ui.dp(this@renderHistory, 2), 0, Ui.dp(this@renderHistory, 10))
    }
    header.addView(Ui.text(this, "History", 27f, palette.ink, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    header.addView(mergeHeaderButton(palette, mergeableCount >= 2))
    content.addView(header)

    lateinit var listContainer: LinearLayout
    lateinit var headerLabel: TextView
    lateinit var emptyLabel: TextView
    val filterButtons = mutableMapOf<String, LinearLayout>()

    fun refreshList() {
        val query = historyQuery
        val filter = historyFilter
        product.io.execute {
            val matches = product.store.searchMeetings(query, filter, 200)
            runOnUiThread {
                if (isDestroyed || screen != "history") return@runOnUiThread
                headerLabel.text = if (query.isBlank() && filter == "all") "Recent sessions" else "Matching sessions (${matches.size})"
                listContainer.removeAllViews()
                if (matches.isEmpty()) {
                    emptyLabel.visibility = View.VISIBLE
                } else {
                    emptyLabel.visibility = View.GONE
                    for (m in matches) {
                        listContainer.addView(sessionListRow(m, palette))
                        listContainer.addView(Ui.divider(this, palette))
                    }
                }
            }
        }
    }

    val (searchView, _) = Ui.searchField(this, palette, "Search sessions or text", historyQuery) { q ->
        historyQuery = q
        scheduleHistoryFilter { refreshList() }
    }
    content.addView(searchView, LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = Ui.dp(this@renderHistory, 10)
    })

    val filtersRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, Ui.dp(this@renderHistory, 6))
    }
    val filterSpecs = listOf("all" to "All", "completed" to "Completed", "needs_review" to "Needs review")
    fun styleFilters() {
        for ((key, _) in filterSpecs) {
            val btn = filterButtons[key] ?: continue
            val selected = historyFilter == key
            btn.background = Ui.ripple(
                this,
                palette,
                if (selected) palette.tonal else palette.surface,
                if (selected) null else palette.line,
                100f
            )
            val tv = btn.getChildAt(0) as TextView
            tv.setTextColor(if (selected) palette.onTonal else palette.ink)
            btn.isSelected = selected
        }
    }
    for ((key, label) in filterSpecs) {
        val chip = LinearLayout(this).apply {
            gravity = Gravity.CENTER
            minimumHeight = Ui.dp(this@renderHistory, 48)
            setPadding(Ui.dp(this@renderHistory, 14), Ui.dp(this@renderHistory, 8), Ui.dp(this@renderHistory, 14), Ui.dp(this@renderHistory, 8))
            addView(Ui.text(this@renderHistory, label, 13f, palette.ink, bold = true))
            setOnClickListener {
                historyFilter = key
                styleFilters()
                refreshList()
            }
        }
        filterButtons[key] = chip
        filtersRow.addView(chip, LinearLayout.LayoutParams(-2, -2).apply {
            marginEnd = Ui.dp(this@renderHistory, 8)
        })
    }
    styleFilters()
    content.addView(filtersRow)

    headerLabel = Ui.text(this, "Recent sessions", 16f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderHistory, 12), 0, Ui.dp(this@renderHistory, 4))
    }
    content.addView(headerLabel)

    listContainer = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    content.addView(listContainer)

    emptyLabel = Ui.text(this, "No matching sessions.", 14f, palette.muted).apply {
        visibility = View.GONE
        setPadding(0, Ui.dp(this@renderHistory, 14), 0, Ui.dp(this@renderHistory, 14))
    }
    content.addView(emptyLabel)

    refreshList()
}

internal fun MainActivity.renderSettings(content: LinearLayout, palette: Palette) {
    content.addView(Ui.text(this, "Settings", 28f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderSettings, 2), 0, Ui.dp(this@renderSettings, 8))
    })

    // Appearance row
    val themeMode = product.store.themeMode()
    content.addView(settingsRow(
        palette = palette,
        title = "Appearance",
        subtitle = "Theme used across ThaiBridge",
        trailingTag = Ui.tag(this, palette, UiTheme.modeLabel(themeMode), TagStyle.NEUTRAL)
    ) {
        val modes = listOf("system" to "System default", "light" to "Light", "dark" to "Dark")
        val checked = modes.indexOfFirst { it.first == themeMode }.coerceAtLeast(0)
        dialog()
            .setTitle("Appearance")
            .setSingleChoiceItems(modes.map { it.second }.toTypedArray(), checked) { dialog, which ->
                product.store.saveThemeMode(modes[which].first)
                dialog.dismiss()
                recreate()
            }
            .setNegativeButton("Cancel", null)
            .show()
    })
    content.addView(Ui.divider(this, palette))

    if (preparing) {
        content.addView(Ui.text(this, "Verifying and staging model files…", 14f, palette.primary, bold = true).apply {
            setPadding(0, Ui.dp(this@renderSettings, 12), 0, Ui.dp(this@renderSettings, 4))
        })
    }

    content.addView(Ui.text(this, "Transcription models", 16f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderSettings, 18), 0, Ui.dp(this@renderSettings, 4))
    })

    val defaultModel = currentDefault()
    for (model in listOf(EDGE, BASE)) {
        val isDefault = model == defaultModel
        val statusText = availability(model)
        val note = when {
            model == EDGE -> "$statusText · Recommended"
            else -> "$statusText · Available per session"
        }
        val tag = when {
            isDefault -> Ui.tag(this, palette, "Default", TagStyle.OK)
            model == BASE -> Ui.tag(this, palette, "Experimental", TagStyle.WARN)
            else -> null
        }
        val rowTitle = if (model == BASE) "Whisper Base" else model.displayName()
        content.addView(settingsRow(
            palette = palette,
            title = rowTitle,
            subtitle = note,
            trailingTag = tag,
            trailingChevron = false
        ) {
            showModelDetailsDialog(model, isDefault)
        })
        content.addView(Ui.divider(this, palette))
    }

    content.addView(settingsRow(
        palette = palette,
        title = "Import model files",
        subtitle = "Model setup and verified local import",
        trailingChevron = true
    ) {
        showModelSetup()
    })
    content.addView(Ui.divider(this, palette))

    val vadMode = product.store.vadMode()
    content.addView(settingsRow(
        palette = palette,
        title = "Speech detection",
        subtitle = "Skip quiet intervals and split at pauses in new recordings",
        trailingTag = Ui.tag(this, palette, vadMode.title, TagStyle.NEUTRAL)
    ) {
        val modes = VadMode.entries
        dialog().setTitle("Speech detection")
            .setSingleChoiceItems(modes.map { it.title }.toTypedArray(), vadMode.ordinal) { choice, index ->
                product.store.saveSetting("vad_mode", modes[index].name)
                choice.dismiss()
                rerender()
            }
            .setNegativeButton("Cancel", null).show()
    })
    content.addView(Ui.divider(this, palette))

    val verifiersReady = product.hasKeywordVerifiers()
    val vocabEnabledSetting = product.store.setting("edge_boost_enabled") == "1" && verifiersReady
    val vocabCount = parseVocabList(product.store.setting("edge_boost_list").orEmpty()).size
    val vocabBadge = when {
        !verifiersReady -> "Unavailable"
        vocabEnabledSetting && vocabCount > 0 -> "On · $vocabCount"
        vocabCount > 0 -> "Off · $vocabCount"
        else -> "Off"
    }
    content.addView(settingsRow(
        palette = palette,
        title = "Custom vocabulary",
        subtitle = if (verifiersReady) "Keywords and Thai pronunciations for Typhoon ASR Edge"
        else "Keyword boosting unavailable — import optional local verifiers",
        trailingTag = Ui.tag(this, palette, vocabBadge, if (vocabEnabledSetting && vocabCount > 0) TagStyle.OK else TagStyle.NEUTRAL),
        trailingChevron = true
    ) { openVocabulary() })
    content.addView(Ui.divider(this, palette))

    content.addView(Ui.text(this, "AI workflow", 16f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderSettings, 18), 0, Ui.dp(this@renderSettings, 4))
    })

    val pref = product.store.preferredAiApp()
    val prefLabel = when (pref) {
        "chatgpt" -> "ChatGPT"
        "gemini" -> "Gemini"
        else -> "Ask each time"
    }
    content.addView(settingsRow(
        palette = palette,
        title = "Preferred AI app",
        subtitle = "Preselected in the AI handoff preview",
        trailingTag = Ui.tag(this, palette, prefLabel, TagStyle.NEUTRAL)
    ) {
        val options = listOf("ask" to "Ask each time", "chatgpt" to "ChatGPT", "gemini" to "Gemini")
        val checked = options.indexOfFirst { it.first == pref }.coerceAtLeast(0)
        dialog()
            .setTitle("Preferred AI app")
            .setSingleChoiceItems(options.map { it.second }.toTypedArray(), checked) { dialog, which ->
                product.store.savePreferredAiApp(options[which].first)
                dialog.dismiss()
                rerender()
            }
            .setNegativeButton("Cancel", null)
            .show()
    })
    content.addView(Ui.divider(this, palette))

    val promptCount = product.store.customPrompts().size
    content.addView(settingsRow(
        palette = palette,
        title = "Prompt library",
        subtitle = if (promptCount == 0) "Create reusable AI prompts" else "$promptCount saved prompt${if (promptCount == 1) "" else "s"}",
        trailingChevron = true
    ) {
        openPromptLibrary(returnTo = "settings")
    })
    content.addView(Ui.divider(this, palette))
}

private fun MainActivity.showModelSetup() {
    if (preparing || product.status.busy) {
        message("Wait for the current model operation or recording to finish.")
        return
    }
    dialog()
        .setTitle("Set up offline transcription")
        .setMessage(
            "Use the ThaiBridge model setup guide to obtain the pinned files and copy them to this phone. " +
                "For Typhoon ASR Edge, select a folder containing config.json, model.safetensors, tokenizer.json and vocab.json. " +
                "For Whisper Base (Experimental), select ggml-base-q5_1.bin. ThaiBridge verifies the files before installing them."
        )
        .setPositiveButton("Import Edge") { _, _ -> pickModel(EDGE) }
        .setNeutralButton("Import Whisper") { _, _ -> pickModel(BASE) }
        .setNegativeButton("Cancel", null)
        .show()
}

private fun MainActivity.showKeywordSettings() {
    val panel = LinearLayout(widgetContext()).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(context, 20), 0, Ui.dp(context, 20), 0)
    }
    val enabled = android.widget.Switch(widgetContext()).apply {
        text = "Boost keywords in new Edge sessions"
        isChecked = product.store.setting("edge_boost_enabled") == "1"
    }
    val editor = EditText(widgetContext()).apply {
        hint = "Keyword or Keyword = Thai pronunciation"
        inputType = android.text.InputType.TYPE_CLASS_TEXT or
            android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        imeOptions = android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        filters = arrayOf(android.text.InputFilter.LengthFilter(8192))
        minLines = 3
        maxLines = 7
        setText(product.store.setting("edge_boost_list").orEmpty())
    }
    panel.addView(enabled)
    panel.addView(editor)
    val modal = dialog()
        .setTitle("Edge keyword boosting")
        .setMessage("One entry per line, up to 64. Add up to three pronunciations separated by |. Original ASR remains available.")
        .setView(panel)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save", null)
        .show()
    modal.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
        val list = editor.text.toString().trim()
        if (!keywordListValid(list) || (enabled.isChecked && list.isEmpty())) {
            editor.error = "Enter 1–64 keywords when enabled, with up to 120 characters per form."
        } else {
            product.store.saveKeywordSettings(enabled.isChecked, list)
            modal.dismiss()
            rerender()
        }
    }
}

private fun MainActivity.settingsRow(
    palette: Palette,
    title: String,
    subtitle: String? = null,
    trailingTag: View? = null,
    trailingChevron: Boolean = false,
    onClick: () -> Unit
): LinearLayout {
    val row = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@settingsRow, 60)
        background = Ui.ripple(this@settingsRow, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
        setPadding(Ui.dp(this@settingsRow, 2), Ui.dp(this@settingsRow, 10), Ui.dp(this@settingsRow, 2), Ui.dp(this@settingsRow, 10))
        setOnClickListener { onClick() }
    }
    val left = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    left.addView(Ui.text(this, title, 16f, palette.ink, bold = true))
    if (!subtitle.isNullOrBlank()) {
        left.addView(Ui.text(this, subtitle, 13f, palette.muted).apply {
            setPadding(0, Ui.dp(this@settingsRow, 3), 0, 0)
        })
    }
    row.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(this@settingsRow, 10) })
    if (trailingTag != null) row.addView(trailingTag)
    if (trailingChevron) {
        row.addView(ImageView(this).apply {
            setImageDrawable(VectorIconDrawable(UiIcon.CHEVRON, palette.muted, Ui.dp(this@settingsRow, 18)))
        }, LinearLayout.LayoutParams(Ui.dp(this, 18), Ui.dp(this, 18)))
    }
    return row
}

private fun MainActivity.mergeHeaderButton(palette: Palette, enabled: Boolean): LinearLayout {
    val ctx = this
    val size40 = Ui.dp(ctx, 40)
    val iconSize = Ui.dp(ctx, 16)
    return LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER
        minimumHeight = size40
        setPadding(Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12), 0)
        background = Ui.ripple(ctx, palette, palette.tonal, null, 100f)
        isClickable = enabled
        isFocusable = enabled
        isEnabled = enabled
        contentDescription = "Merge sessions"
        alpha = if (enabled) 1f else 0.36f
        setOnClickListener { if (enabled) openMerge() }
        addView(ImageView(ctx).apply {
            setImageDrawable(VectorIconDrawable(UiIcon.MERGE, palette.onTonal, iconSize))
            scaleType = ImageView.ScaleType.CENTER
        }, LinearLayout.LayoutParams(iconSize, iconSize).apply { marginEnd = Ui.dp(ctx, 6) })
        addView(Ui.text(ctx, "Merge", 13f, palette.onTonal, bold = true))
    }
}

private fun MainActivity.showModelDetailsDialog(model: Model, isDefault: Boolean) {
    val sizeMiB = ModelFiles.assets(model).sumOf { it.bytes } / 1_048_576.0
    val status = availability(model)
    val installed = isModelInstalled(model)
    val exists = product.directory(model).exists()
    val info = buildString {
        appendLine(String.format(Locale.ENGLISH, "Size: %.1f MiB", sizeMiB))
        appendLine("Status: $status")
        if (model == BASE) appendLine("Disposition: Experimental (higher latency, may hallucinate on silence)")
        else {
            appendLine("Disposition: Recommended default")
            val kwStatus = when (product.keywordVerifierSource()) {
                "local_edge", "local_standalone" -> "Installed (local verified)"
                "bundled" -> "Bundled"
                else -> "Not installed (optional — boosting unavailable)"
            }
            appendLine("Keyword verifiers: $kwStatus")
        }
        appendLine("Model ID: ${model.id}")
        appendLine("Weights: ${model.version}")
        appendLine("Engine: ${model.engine}")
        append("Profile: ${model.profile}")
    }
    val actions = mutableListOf<Pair<String, () -> Unit>>()
    if (installed && !isDefault && !product.status.busy) {
        actions.add("Set as default" to {
            safely { product.models.setDefault(model.id); rerender() }
        })
    }
    if (!exists && !preparing && !product.status.busy) {
        val importLabel = if (model == EDGE) "Import Edge export folder" else "Import Whisper Base file"
        actions.add(importLabel to { pickModel(model) })
    }
    if (exists && !preparing && !product.status.busy) {
        actions.add("Remove model files" to {
            confirm("Remove ${model.displayName()}?", "The model files will be deleted. Existing transcripts will stay.") {
                product.models.remove(model.id)
                modelStatus[model.id] = "Not installed"
                rerender()
            }
        })
    }

    val builder = dialog()
        .setTitle(model.displayName())
        .setMessage(info)
        .setNegativeButton("Close", null)
    if (actions.isNotEmpty()) {
        builder.setPositiveButton(actions[0].first) { _, _ -> actions[0].second() }
    }
    if (actions.size > 1) {
        builder.setNeutralButton(actions[1].first) { _, _ -> actions[1].second() }
    }
    builder.show()
}

internal fun MainActivity.renderNewRecording(content: LinearLayout, dock: LinearLayout, palette: Palette) {
    content.addView(Ui.text(this, "Meeting setup", 26f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderNewRecording, 2), 0, Ui.dp(this@renderNewRecording, 12))
    })

    content.addView(Ui.text(this, "Session name (optional)", 13f, palette.muted, bold = true).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderNewRecording, 6))
    })
    val nameInput = EditText(widgetContext()).apply {
        hint = "e.g. Weekly operations sync"
        setHintTextColor(palette.muted)
        setTextColor(palette.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
        background = Ui.roundedBox(palette.surface, palette.line, Ui.dp(this@renderNewRecording, 1), Ui.dpF(this@renderNewRecording, 14f))
        minimumHeight = Ui.dp(this@renderNewRecording, 48)
        setPadding(Ui.dp(this@renderNewRecording, 12), Ui.dp(this@renderNewRecording, 10), Ui.dp(this@renderNewRecording, 12), Ui.dp(this@renderNewRecording, 10))
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(100))
        setText(titleDraft)
        Ui.applySelectionTheme(this, palette)
    }
    content.addView(nameInput, LinearLayout.LayoutParams(-1, -2).apply {
        bottomMargin = Ui.dp(this@renderNewRecording, 16)
    })

    content.addView(Ui.text(this, "Transcription model", 16f, palette.ink, bold = true).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderNewRecording, 6))
    })

    val defaultModel = currentDefault()
    val defaultInstalled = defaultModel?.let(::isModelInstalled) == true
    var selectedOverride: String? = overrideDraft
    val choiceSpecs = mutableListOf<Triple<String, String, Pair<Model?, Boolean>>>()
    choiceSpecs.add(Triple(
        "Use default",
        "${defaultModel?.displayName() ?: "Unavailable"} · ${defaultModel?.let(::availability) ?: "Not installed"}",
        null to defaultInstalled
    ))
    for (model in listOf(EDGE, BASE).filter { it != defaultModel }) {
        val label = if (model == BASE) "Whisper Base" else model.displayName()
        val tag = if (model == BASE) "Experimental · This session only" else "Recommended · This session only"
        val status = if (isModelInstalled(model)) tag else "${availability(model)} · This session only"
        choiceSpecs.add(Triple(label, status, model to isModelInstalled(model)))
    }
    if (choiceSpecs.none { it.third.second && it.third.first?.id == selectedOverride }) {
        selectedOverride = choiceSpecs.firstOrNull { it.third.second }?.third?.first?.id
    }
    val radioViews = mutableListOf<Pair<Model?, TbRadioButton>>()
    fun syncRadios() {
        for ((model, radio) in radioViews) {
            radio.isSelected = model?.id == selectedOverride
        }
    }
    for ((title, subtitle, meta) in choiceSpecs) {
        val (model, available) = meta
        val radio = Ui.radioButton(this, palette, available && model?.id == selectedOverride, title) {
            if (available) {
                selectedOverride = model?.id
                syncRadios()
            }
        }.apply { isEnabled = available }
        radioViews += model to radio
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = Ui.dp(this@renderNewRecording, 54)
            isClickable = available
            isFocusable = available
            alpha = if (available) 1f else 0.5f
            background = Ui.ripple(this@renderNewRecording, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
            setPadding(0, Ui.dp(this@renderNewRecording, 6), Ui.dp(this@renderNewRecording, 6), Ui.dp(this@renderNewRecording, 6))
            if (available) setOnClickListener {
                selectedOverride = model?.id
                syncRadios()
            }
        }
        row.addView(radio)
        val labels = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        labels.addView(Ui.text(this, title, 15f, palette.ink, bold = true))
        labels.addView(Ui.text(this, subtitle, 12.5f, palette.muted).apply {
            setPadding(0, Ui.dp(this@renderNewRecording, 2), 0, 0)
        })
        row.addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        content.addView(row)
    }
    syncRadios()

    val canStart = choiceSpecs.any { it.third.second }
    if (!defaultInstalled) {
        val banner = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.roundedBox(palette.warnBg, radiusPx = Ui.dpF(this@renderNewRecording, 14f))
            setPadding(Ui.dp(this@renderNewRecording, 14), Ui.dp(this@renderNewRecording, 12), Ui.dp(this@renderNewRecording, 14), Ui.dp(this@renderNewRecording, 12))
        }
        val msg = if (canStart) {
            "Your default model is unavailable. Select an installed model above or check Settings."
        } else {
            "No verified model is installed on this device. Import a model in Settings before recording."
        }
        banner.addView(Ui.text(this, msg, 13f, palette.warn, bold = true))
        banner.addView(Ui.pillButton(this, palette, "Open Settings", ButtonStyle.OUTLINE) {
            rememberDraft()
            openTab(MainTab.SETTINGS)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = Ui.dp(this@renderNewRecording, 8) })
        content.addView(banner, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = Ui.dp(this@renderNewRecording, 10)
        })
    }

    content.addView(Ui.text(this, "Recovery", 16f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderNewRecording, 16), 0, Ui.dp(this@renderNewRecording, 4))
    })
    var consentChecked = consentDraft
    lateinit var consentCheck: TbCheckBox
    val consentRow = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(this@renderNewRecording, 56)
        background = Ui.ripple(this@renderNewRecording, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
        setPadding(0, Ui.dp(this@renderNewRecording, 6), Ui.dp(this@renderNewRecording, 6), Ui.dp(this@renderNewRecording, 6))
        setOnClickListener {
            consentChecked = !consentChecked
            consentCheck.setChecked(consentChecked)
        }
    }
    consentCheck = Ui.checkBox(this, palette, consentChecked, "Allow pending audio recovery") {
        consentChecked = !consentChecked
        consentCheck.setChecked(consentChecked)
    }
    consentRow.addView(consentCheck)
    val consentText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    consentText.addView(Ui.text(this, "Allow pending audio recovery", 14.5f, palette.ink, bold = true))
    consentText.addView(Ui.text(this, "Keep unfinished audio on this device for up to 24 hours.", 12.5f, palette.muted).apply {
        setPadding(0, Ui.dp(this@renderNewRecording, 2), 0, 0)
    })
    consentRow.addView(consentText, LinearLayout.LayoutParams(0, -2, 1f))
    content.addView(consentRow)
    content.addView(Ui.text(this, "Finished audio chunks are deleted as text commits.", 13f, palette.muted).apply {
        setPadding(Ui.dp(this@renderNewRecording, 4), Ui.dp(this@renderNewRecording, 4), 0, 0)
    })

    draftSnapshot = {
        titleDraft = nameInput.text.toString()
        consentDraft = consentChecked
        overrideDraft = selectedOverride
    }

    dock.addView(Ui.pillButton(this, palette, "Start recording", ButtonStyle.PRIMARY, UiIcon.MIC, enabled = canStart) {
        startCaptureIntent(
            Intent(this, CaptureService::class.java)
                .setAction("start")
                .putExtra("model_override", selectedOverride)
                .putExtra("title", nameInput.text.toString())
                .putExtra("recovery_consent", consentChecked),
            microphone = true
        )
    }, LinearLayout.LayoutParams(-1, -2))
}

internal fun MainActivity.renderPromptLibrary(
    content: LinearLayout,
    dock: LinearLayout,
    palette: Palette,
    returnTo: String
) {
    content.addView(Ui.text(this, "Prompt library", 24f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(this@renderPromptLibrary, 2), 0, Ui.dp(this@renderPromptLibrary, 4))
    })
    content.addView(Ui.text(this, "Reusable instructions stored locally on this device. Use {transcript} where text should appear.", 13f, palette.muted).apply {
        setPadding(0, 0, 0, Ui.dp(this@renderPromptLibrary, 12))
    })

    val prompts = product.store.customPrompts()
    if (prompts.isEmpty()) {
        content.addView(Ui.text(this, "No custom prompts saved yet.", 14f, palette.muted).apply {
            setPadding(0, Ui.dp(this@renderPromptLibrary, 12), 0, Ui.dp(this@renderPromptLibrary, 12))
        })
    } else {
        for (prompt in prompts) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Ui.ripple(this@renderPromptLibrary, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
                setPadding(Ui.dp(this@renderPromptLibrary, 2), Ui.dp(this@renderPromptLibrary, 12), Ui.dp(this@renderPromptLibrary, 2), Ui.dp(this@renderPromptLibrary, 12))
                setOnClickListener { showPromptEditorDialog(prompt, returnTo) }
            }
            val top = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            top.addView(Ui.text(this, prompt.title, 16f, palette.ink, bold = true).apply {
                layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
            })
            if (returnTo == "handoff") {
                top.addView(Ui.pillButton(this, palette, "Use", ButtonStyle.TONAL) {
                    aiTask = AiTask.CUSTOM
                    aiCustomPrompt = prompt.body
                    openAiHandoff(session.orEmpty())
                })
            }
            row.addView(top)
            row.addView(Ui.text(this, prompt.body, 13f, palette.muted).apply {
                maxLines = 3
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, Ui.dp(this@renderPromptLibrary, 4), 0, 0)
            })
            content.addView(row)
            content.addView(Ui.divider(this, palette))
        }
    }

    dock.addView(Ui.pillButton(this, palette, "New custom prompt", ButtonStyle.PRIMARY, UiIcon.EDIT) {
        showPromptEditorDialog(null, returnTo)
    }, LinearLayout.LayoutParams(-1, -2))
}

internal fun MainActivity.showPromptEditorDialog(existing: CustomPrompt?, returnTo: String) {
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(this@showPromptEditorDialog, 20), Ui.dp(this@showPromptEditorDialog, 12), Ui.dp(this@showPromptEditorDialog, 20), 0)
    }
    val titleEdit = EditText(widgetContext()).apply {
        hint = "Prompt name"
        isSingleLine = true
        filters = arrayOf(InputFilter.LengthFilter(80))
        setText(existing?.title.orEmpty())
    }
    val bodyEdit = EditText(widgetContext()).apply {
        hint = "Instruction (optional {transcript} placeholder)"
        minLines = 3
        setText(existing?.body.orEmpty())
    }
    container.addView(titleEdit)
    container.addView(bodyEdit)

    val builder = dialog()
        .setTitle(if (existing == null) "New custom prompt" else "Edit prompt")
        .setView(container)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save") { _, _ ->
            safely {
                product.store.saveCustomPrompt(
                    existing?.id ?: UUID.randomUUID().toString(),
                    titleEdit.text.toString(),
                    bodyEdit.text.toString()
                )
                rerender()
            }
        }
    if (existing != null) {
        builder.setNeutralButton("Delete") { _, _ ->
            confirm("Delete \"${existing.title}\"?", "This prompt will be removed from your local library.") {
                product.store.deleteCustomPrompt(existing.id)
                rerender()
            }
        }
    }
    builder.show()
}
