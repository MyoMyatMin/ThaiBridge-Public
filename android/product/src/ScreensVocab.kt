package org.thaibridge.app

import android.app.AlertDialog
import android.content.Intent
import android.text.InputType
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

internal fun MainActivity.renderVocabulary(content: LinearLayout, palette: Palette) {
    val ctx = this
    content.addView(Ui.text(ctx, "Custom vocabulary", 24f, palette.ink, bold = true).apply {
        setPadding(0, Ui.dp(ctx, 2), 0, Ui.dp(ctx, 4))
    })
    content.addView(
        Ui.text(
            ctx,
            "Local keyword list for offline Typhoon ASR Edge boosting. Original ASR text stays preserved. Streaming Quick Conversation does not use Edge keyword boosting.",
            13f,
            palette.muted
        ).apply {
            setPadding(0, 0, 0, Ui.dp(ctx, 12))
        }
    )

    lateinit var list: LinearLayout
    lateinit var quotaCount: TextView
    lateinit var quotaBar: PillProgressBar

    fun refreshVocabulary() {
        list.removeAllViews()
        if (vocabKeywords.isEmpty()) {
            list.addView(Ui.text(ctx, "No keywords yet. Add a keyword, bulk paste, or import a .txt file.", 14f, palette.muted).apply {
                setPadding(0, Ui.dp(ctx, 12), 0, Ui.dp(ctx, 12))
            })
        } else {
            for ((index, entry) in vocabKeywords.withIndex()) {
                list.addView(vocabRow(index, entry, palette, ::refreshVocabulary))
                if (index < vocabKeywords.size - 1) list.addView(Ui.divider(ctx, palette))
            }
        }
        quotaCount.text = "${vocabKeywords.size} / $VOCAB_MAX_KEYWORDS"
        quotaBar.setProgress(vocabKeywords.size.toLong(), VOCAB_MAX_KEYWORDS.toLong())
    }

    // Header enable switch (only active when verified acoustic verifiers are available)
    val verifierSource = product.keywordVerifierSource()
    val verifiersReady = verifierSource != "none"
    val toggleRow = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(ctx, 56)
        background = Ui.ripple(ctx, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
        setPadding(Ui.dp(ctx, 2), Ui.dp(ctx, 8), Ui.dp(ctx, 2), Ui.dp(ctx, 8))
    }
    val left = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    left.addView(Ui.text(ctx, "Enable keyword boosting", 15f, palette.ink, bold = true))
    left.addView(
        Ui.text(
            ctx,
            when (verifierSource) {
                "local_edge", "local_standalone" -> "Applies to new Typhoon ASR Edge meeting sessions (local verifiers ready)"
                "bundled" -> "Applies to new Typhoon ASR Edge meeting sessions"
                else -> "Keyword boosting unavailable — optional acoustic verifiers not installed"
            },
            12f,
            palette.muted
        )
    )
    toggleRow.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(ctx, 8) })
    val enabledSwitch = Ui.switchControl(ctx, palette, vocabEnabled && verifiersReady, "Enable keyword boosting") { checked ->
        vocabEnabled = checked
        saveVocab()
        refreshVocabulary()
    }.apply { isEnabled = verifiersReady }
    toggleRow.addView(enabledSwitch)
    content.addView(toggleRow)

    if (!verifiersReady) {
        val notice = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            background = Ui.roundedBox(palette.layer, radiusPx = Ui.dpF(ctx, 13f))
            setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
        }
        notice.addView(Ui.text(ctx, "Keyword boosting is unavailable (BYOM)", 13f, palette.ink, bold = true))
        notice.addView(
            Ui.text(
                ctx,
                "This public build does not bundle acoustic keyword verifiers. You can still manage your vocabulary list now, or prepare kws_verifier.json and kws_verifier_stage1.json locally with tools/prepare-models.py --with-keyword-verifiers and import the folder.",
                12f,
                palette.muted
            ).apply { setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 8)) }
        )
        notice.addView(
            Ui.pillButton(ctx, palette, "Import verifiers folder…", ButtonStyle.TONAL, enabled = !product.status.busy) {
                pickKeywordVerifiers()
            }
        )
        content.addView(notice, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = Ui.dp(ctx, 6)
            bottomMargin = Ui.dp(ctx, 8)
        })
    } else if (verifierSource == "local_standalone") {
        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, Ui.dp(ctx, 4), 0, Ui.dp(ctx, 8))
        }
        row.addView(
            Ui.text(ctx, "Verified local acoustic verifiers installed.", 12f, palette.muted),
            LinearLayout.LayoutParams(0, -2, 1f)
        )
        row.addView(
            Ui.pillButton(ctx, palette, "Remove", ButtonStyle.OUTLINE, enabled = !product.status.busy) {
                removeLocalKeywordVerifiers()
            }
        )
        content.addView(row)
    }
    content.addView(Ui.divider(ctx, palette))

    // Quota bar
    val quota = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        background = Ui.roundedBox(palette.layer, radiusPx = Ui.dpF(ctx, 13f))
        setPadding(Ui.dp(ctx, 12), Ui.dp(ctx, 10), Ui.dp(ctx, 12), Ui.dp(ctx, 10))
    }
    val quotaLabel = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }
    quotaLabel.addView(Ui.text(ctx, "Keyword limit", 13f, palette.ink, bold = true).apply {
        layoutParams = LinearLayout.LayoutParams(0, -2, 1f)
    })
    quotaCount = Ui.text(ctx, "${vocabKeywords.size} / $VOCAB_MAX_KEYWORDS", 13f, palette.muted, tabular = true)
    quotaLabel.addView(quotaCount)
    quota.addView(quotaLabel)
    quotaBar = PillProgressBar(ctx, palette)
    quotaBar.setProgress(vocabKeywords.size.toLong(), VOCAB_MAX_KEYWORDS.toLong())
    quota.addView(quotaBar, LinearLayout.LayoutParams(-1, Ui.dp(ctx, 6)).apply { topMargin = Ui.dp(ctx, 8) })
    content.addView(quota, LinearLayout.LayoutParams(-1, -2).apply {
        topMargin = Ui.dp(ctx, 10)
        bottomMargin = Ui.dp(ctx, 12)
    })

    // Add / bulk paste actions
    val actionRow = LinearLayout(ctx).apply { orientation = LinearLayout.HORIZONTAL }
    actionRow.addView(
        Ui.pillButton(ctx, palette, "Add keyword", ButtonStyle.PRIMARY, UiIcon.ADD, enabled = vocabKeywords.size < VOCAB_MAX_KEYWORDS) {
            showVocabEditor(null, palette)
        },
        LinearLayout.LayoutParams(-2, -2)
    )
    actionRow.addView(
        Ui.pillButton(ctx, palette, "Bulk paste", ButtonStyle.OUTLINE, UiIcon.COPY, enabled = vocabKeywords.size < VOCAB_MAX_KEYWORDS) {
            showVocabBulkPaste(palette)
        },
        LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(ctx, 8) }
    )
    content.addView(actionRow, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = Ui.dp(ctx, 10) })

    list = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    content.addView(list, LinearLayout.LayoutParams(-1, -2))
    refreshVocabulary()
}

private fun MainActivity.vocabRow(
    index: Int,
    entry: VocabEntry,
    palette: Palette,
    onChanged: () -> Unit
): LinearLayout {
    val ctx = this
    val row = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = Ui.dp(ctx, 56)
        background = Ui.ripple(ctx, palette, android.graphics.Color.TRANSPARENT, radiusDp = 12f)
        setPadding(Ui.dp(ctx, 2), Ui.dp(ctx, 8), Ui.dp(ctx, 2), Ui.dp(ctx, 8))
    }
    val text = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }
    text.addView(Ui.text(ctx, entry.word, 15f, palette.ink, bold = true).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    })
    val sub = if (entry.prons.isNotEmpty()) entry.prons.joinToString(" · ") else "No custom pronunciations"
    text.addView(Ui.text(ctx, sub, 12.5f, palette.muted).apply {
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
        setPadding(0, Ui.dp(ctx, 2), 0, 0)
    })
    row.addView(text, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = Ui.dp(ctx, 8) })
    row.addView(Ui.iconButton(ctx, palette, UiIcon.EDIT, "Edit ${entry.word}", palette.ink) {
        showVocabEditor(index, palette)
    })
    row.addView(Ui.iconButton(ctx, palette, UiIcon.DELETE, "Delete ${entry.word}", palette.live) {
        confirm("Delete \"${entry.word}\"?", "This keyword will be removed from your local list.") {
            vocabKeywords.removeAt(index)
            saveVocab()
            onChanged()
        }
    })
    return row
}

internal fun MainActivity.saveVocab() {
    val serialized = serializeVocabList(vocabKeywords)
    val effectiveEnabled = vocabEnabled && serialized.isNotEmpty()
    product.store.saveKeywordSettings(effectiveEnabled, serialized)
}

private fun MainActivity.showVocabEditor(index: Int?, palette: Palette) {
    vocabEditingIndex = index
    val entry = if (index == null) VocabEntry("", emptyList()) else vocabKeywords[index]
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(this@showVocabEditor, 20), Ui.dp(this@showVocabEditor, 10), Ui.dp(this@showVocabEditor, 20), Ui.dp(this@showVocabEditor, 8))
    }
    container.addView(
        Ui.text(this, "Up to 3 optional Thai pronunciations per keyword (120 chars max per form).", 13f, palette.muted).apply {
            setPadding(0, 0, 0, Ui.dp(this@showVocabEditor, 10))
        }
    )
    val (wordField, wordEdit) = Ui.inputField(this, palette, "Keyword", "e.g. Kubernetes", entry.word, singleLine = true)
    container.addView(wordField, LinearLayout.LayoutParams(-1, -2))
    val pronEdits = (1..VOCAB_MAX_PRONS).map { i ->
        val (field, edit) = Ui.inputField(
            this,
            palette,
            "Thai pronunciation $i (optional)",
            if (i == 1) "e.g. คูเบอร์เนทิส" else "Optional pronunciation",
            entry.prons.getOrElse(i - 1) { "" },
            singleLine = true
        )
        container.addView(field, LinearLayout.LayoutParams(-1, -2))
        edit
    }
    val errLabel = Ui.text(this, "", 12f, palette.live, bold = true).apply {
        visibility = View.GONE
        setPadding(0, Ui.dp(this@showVocabEditor, 4), 0, 0)
    }
    container.addView(errLabel)

    val scroll = ScrollView(this).apply { addView(container) }
    val alert = Ui.dialog(this, palette)
        .setTitle(if (index == null) "Add keyword" else "Edit keyword")
        .setView(scroll)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Save", null)
        .show()
    alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val w = wordEdit.text.toString()
        val prons = pronEdits.map { it.text.toString() }
        val err = validateVocabEntry(w, prons, vocabEditingIndex, vocabKeywords)
        if (err != null) {
            errLabel.text = err
            errLabel.visibility = View.VISIBLE
            return@setOnClickListener
        }
        val clean = VocabEntry(w.trim(), prons.map { it.trim() }.filter { it.isNotEmpty() })
        if (vocabEditingIndex == null) {
            if (vocabKeywords.size >= VOCAB_MAX_KEYWORDS) {
                errLabel.text = "Maximum $VOCAB_MAX_KEYWORDS keywords reached."
                errLabel.visibility = View.VISIBLE
                return@setOnClickListener
            }
            vocabKeywords.add(clean)
        } else {
            vocabKeywords[vocabEditingIndex!!] = clean
        }
        vocabEditingIndex = null
        saveVocab()
        alert.dismiss()
        rerender()
        message("Saved keyword.")
    }
}

private fun MainActivity.showVocabBulkPaste(palette: Palette) {
    val edit = EditText(UiTheme.widgetContext(this, palette)).apply {
        hint = "Keyword = Thai 1 | Thai 2 | Thai 3"
        setHintTextColor(palette.muted)
        setTextColor(palette.ink)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        background = Ui.roundedBox(palette.surface, palette.line, Ui.dp(this@showVocabBulkPaste, 1), Ui.dpF(this@showVocabBulkPaste, 13f))
        minLines = 6
        maxLines = 10
        gravity = Gravity.TOP or Gravity.START
        setPadding(Ui.dp(this@showVocabBulkPaste, 12), Ui.dp(this@showVocabBulkPaste, 10), Ui.dp(this@showVocabBulkPaste, 12), Ui.dp(this@showVocabBulkPaste, 10))
        inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
        Ui.applySelectionTheme(this, palette)
    }
    val errLabel = Ui.text(this, "", 12f, palette.live, bold = true).apply {
        visibility = View.GONE
        setPadding(0, Ui.dp(this@showVocabBulkPaste, 6), 0, 0)
    }
    val container = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(Ui.dp(this@showVocabBulkPaste, 20), Ui.dp(this@showVocabBulkPaste, 10), Ui.dp(this@showVocabBulkPaste, 20), Ui.dp(this@showVocabBulkPaste, 8))
        addView(Ui.text(this@showVocabBulkPaste, "One entry per line. Changes are previewed before saving; existing keywords are never overwritten.", 13f, palette.muted).apply {
            setPadding(0, 0, 0, Ui.dp(this@showVocabBulkPaste, 10))
        })
        addView(edit, LinearLayout.LayoutParams(-1, -2))
        addView(errLabel)
    }
    val alert = Ui.dialog(this, palette)
        .setTitle("Bulk paste keywords")
        .setView(container)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Preview import", null)
        .show()
    alert.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
        val raw = edit.text.toString().trim()
        if (raw.isEmpty()) {
            errLabel.text = "Paste at least one line."
            errLabel.visibility = View.VISIBLE
            return@setOnClickListener
        }
        val lines = raw.split(Regex("\\r?\\n")).map { it.trim() }.filter { it.isNotEmpty() }
        alert.dismiss()
        previewAndConfirmVocabImport(lines)
    }
}

internal fun MainActivity.previewAndConfirmVocabImport(lines: List<String>) {
    val result = validateVocabImport(lines, vocabKeywords)
    val summary = buildString {
        appendLine("New keywords to add: ${result.added.size}")
        if (result.duplicates.isNotEmpty()) {
            appendLine("Duplicates skipped (existing kept): ${result.duplicates.size}")
            result.duplicates.take(5).forEach { appendLine("• $it") }
            if (result.duplicates.size > 5) appendLine("• …")
        }
        if (result.invalid.isNotEmpty()) {
            appendLine("Invalid lines skipped: ${result.invalid.size}")
            result.invalid.take(5).forEach { (line, reason) -> appendLine("• $line — $reason") }
            if (result.invalid.size > 5) appendLine("• …")
        }
        if (result.stoppedAtLimit) {
            appendLine("Reached the $VOCAB_MAX_KEYWORDS-keyword limit; remaining entries were skipped.")
        }
    }.trim()

    if (result.added.isEmpty()) {
        dialog()
            .setTitle("Import preview")
            .setMessage(summary.ifEmpty { "No new keywords found." })
            .setPositiveButton("OK", null)
            .show()
        return
    }
    confirm("Import ${result.added.size} keyword${if (result.added.size == 1) "" else "s"}?", summary) {
        vocabKeywords.addAll(result.added)
        saveVocab()
        rerender()
        message("Added ${result.added.size} keyword${if (result.added.size == 1) "" else "s"}.")
    }
}

internal fun MainActivity.showVocabTools(palette: Palette) {
    Ui.dialog(this, palette)
        .setTitle("Vocabulary file")
        .setItems(arrayOf("Import from local file (.txt)", "Export to local file (.txt)")) { _, which ->
            if (which == 0) pickVocabImport() else exportVocab()
        }
        .setNegativeButton("Cancel", null)
        .show()
}

@Suppress("DEPRECATION")
private fun MainActivity.pickVocabImport() {
    val intent = Intent(Intent.ACTION_OPEN_DOCUMENT)
        .addCategory(Intent.CATEGORY_OPENABLE)
        .setType("text/plain")
        .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
    startActivityForResult(intent, 4)
}

@Suppress("DEPRECATION")
private fun MainActivity.exportVocab() {
    val output = serializeVocabList(vocabKeywords)
    if (output.isBlank()) {
        message("No keywords to export.")
        return
    }
    pendingVocabExport = output
    startActivityForResult(
        Intent(Intent.ACTION_CREATE_DOCUMENT)
            .addCategory(Intent.CATEGORY_OPENABLE)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            .putExtra(Intent.EXTRA_TITLE, "ThaiBridge-vocabulary.txt"),
        5
    )
}

internal fun MainActivity.openVocabulary() {
    vocabEnabled = product.store.setting("edge_boost_enabled") == "1"
    vocabKeywords = parseVocabList(product.store.setting("edge_boost_list").orEmpty()).toMutableList()
    vocabEditingIndex = null
    screen = "vocab"
    rerender()
}
