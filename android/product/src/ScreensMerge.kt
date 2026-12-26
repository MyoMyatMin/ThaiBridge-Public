package org.thaibridge.app

import android.app.AlertDialog
import android.content.Context
import android.content.res.ColorStateList
import android.text.InputFilter
import android.text.TextUtils
import android.view.DragEvent
import android.view.Gravity
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.BaseAdapter
import android.widget.CheckBox
import android.widget.CheckedTextView
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView

private fun Meeting.canMerge() = saved && chunks > 0 && state != "active"

internal fun MainActivity.renderMerge(content: LinearLayout, dock: LinearLayout, palette: Palette) {
    content.isFocusableInTouchMode = true
    val selected = mergeOrdered.mapNotNull(product.store::find).filter { it.canMerge() }.toMutableList()
    val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    val summary = Ui.text(this, "", 14f, palette.ink, bold = true)
    val total = Ui.text(this, "", 13f, palette.muted, tabular = true)
    val dockRow = LinearLayout(this).apply {
        gravity = Gravity.CENTER_VERTICAL
        addView(LinearLayout(this@renderMerge).apply {
            orientation = LinearLayout.VERTICAL
            addView(summary)
            addView(total)
        }, LinearLayout.LayoutParams(0, -2, 1f))
    }
    dock.addView(dockRow, LinearLayout.LayoutParams(-1, -2))

    fun submitMerge() {
        if (mergePending) return
        val ids = selected.map { it.id }
        val title = mergeTitleDraft.trim()
        val continuous = mergeContinuous
        mergePending = true
        rerender()
        product.io.execute {
            val result = runCatching { product.store.mergeSessions(ids, title, continuous, System.currentTimeMillis()) }
            runOnUiThread {
                mergePending = false
                if (result.isSuccess) {
                    mergeOrdered.clear()
                    mergeTitleDraft = ""
                }
                if (!isDestroyed && screen == "merge") {
                    result.onSuccess { openTranscript(it, MainTab.HISTORY) }.onFailure {
                        rerender()
                        dialog().setMessage(it.message ?: "Could not merge sessions.")
                            .setPositiveButton("OK", null).show()
                    }
                }
            }
        }
    }

    var mergeEnabled: Boolean? = null
    fun refreshDock() {
        val count = selected.size
        summary.text = if (count == 1) "1 session selected" else "$count sessions selected"
        val frames = selected.sumOf { it.captured ?: it.finalized }
        val label = if (selected.any { it.captured == null }) "available" else "combined"
        total.text = "${formatTimestamp(frames)} $label"
        val enabled = count >= 2 && mergeTitleDraft.isNotBlank() && !mergePending
        if (enabled != mergeEnabled) {
            mergeEnabled = enabled
            if (dockRow.childCount > 1) dockRow.removeViewAt(1)
            dockRow.addView(Ui.pillButton(this, palette, if (mergePending) "Merging…" else "Merge",
                ButtonStyle.PRIMARY, enabled = enabled, onClick = ::submitMerge),
                LinearLayout.LayoutParams(-2, -2).apply { marginStart = Ui.dp(this@renderMerge, 12) })
        }
    }

    fun refreshRows() {
        mergeOrdered.clear()
        mergeOrdered.addAll(selected.map { it.id })
        list.removeAllViews()
        if (selected.isEmpty()) {
            list.addView(Ui.text(this, "Add at least two saved sessions.", 14f, palette.muted).apply {
                setPadding(0, Ui.dp(this@renderMerge, 10), 0, Ui.dp(this@renderMerge, 10))
            })
        }
        fun move(from: Int, to: Int) {
            if (mergePending || from == to || from !in selected.indices || to !in selected.indices) return
            val moved = selected.removeAt(from)
            selected.add(to, moved)
            refreshRows()
            list.announceForAccessibility("${moved.label()} moved to position ${to + 1}")
        }
        selected.forEachIndexed { index, meeting ->
            if (index > 0) list.addView(Ui.divider(this, palette))
            list.addView(mergeSessionRow(meeting, index, selected.size, palette,
                move = { from, to -> move(from, to) },
                remove = {
                    selected.removeAt(index)
                    refreshRows()
                },
                indexOf = { id -> selected.indexOfFirst { it.id == id } }))
        }
        refreshDock()
    }

    val name = EditText(widgetContext()).apply {
        hint = "Transcript name"
        contentDescription = "Transcript name"
        setHintTextColor(palette.muted)
        setTextColor(palette.ink)
        textSize = 15f
        isSingleLine = true
        imeOptions = EditorInfo.IME_ACTION_DONE
        filters = arrayOf(InputFilter.LengthFilter(100))
        minimumHeight = Ui.dp(this@renderMerge, 48)
        background = Ui.roundedBox(palette.surface, palette.line, Ui.dp(this@renderMerge, 1), Ui.dpF(this@renderMerge, 10f))
        setPadding(Ui.dp(this@renderMerge, 12), 0, Ui.dp(this@renderMerge, 12), 0)
        setText(mergeTitleDraft)
        isEnabled = !mergePending
        Ui.applySelectionTheme(this, palette)
        addTextChangedListener(object : android.text.TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: android.text.Editable?) {
                mergeTitleDraft = s?.toString().orEmpty()
                refreshDock()
            }
        })
    }
    content.addView(name, LinearLayout.LayoutParams(-1, -2))
    content.addView(CheckBox(widgetContext()).apply {
        text = "Continuous timestamps"
        setTextColor(palette.ink)
        textSize = 14f
        minimumHeight = Ui.dp(this@renderMerge, 48)
        isChecked = mergeContinuous
        isEnabled = !mergePending
        setOnCheckedChangeListener { _, checked -> mergeContinuous = checked }
    })
    content.addView(Ui.pillButton(this, palette, "Add sessions", ButtonStyle.OUTLINE, UiIcon.ADD,
        enabled = !mergePending) {
        showMergePicker(palette, mergeOrdered.toSet()) { added ->
            selected.addAll(added)
            refreshRows()
        }
    }, LinearLayout.LayoutParams(-2, -2))
    content.addView(list, LinearLayout.LayoutParams(-1, -2).apply { topMargin = Ui.dp(this@renderMerge, 6) })
    refreshRows()
    content.requestFocus()
}

private fun MainActivity.mergeSessionRow(
    meeting: Meeting, index: Int, count: Int, palette: Palette,
    move: (Int, Int) -> Unit, remove: () -> Unit, indexOf: (String) -> Int
): View = LinearLayout(this).apply {
    orientation = LinearLayout.HORIZONTAL
    gravity = Gravity.CENTER_VERTICAL
    minimumHeight = Ui.dp(this@mergeSessionRow, 52)
    val row = this
    fun action(icon: UiIcon, label: String, enabled: Boolean = true, click: () -> Unit): View =
        Ui.iconButton(this@mergeSessionRow, palette, icon, "$label ${meeting.label()}", palette.muted, click).apply {
            isEnabled = enabled && !mergePending
            isFocusable = isEnabled
            alpha = if (isEnabled) 1f else 0.36f
        }

    if (count > 1 && !mergePending) {
        addView(ImageView(this@mergeSessionRow).apply {
            setImageDrawable(VectorIconDrawable(UiIcon.REORDER, palette.muted, Ui.dp(this@mergeSessionRow, 18)))
            scaleType = ImageView.ScaleType.CENTER
            tooltipText = "Hold to reorder"
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            setOnLongClickListener { startDragAndDrop(null, View.DragShadowBuilder(row), meeting.id, 0) }
        }, LinearLayout.LayoutParams(Ui.dp(this@mergeSessionRow, 40), Ui.dp(this@mergeSessionRow, 48)))
        setOnDragListener { view, event ->
            val from = (event.localState as? String)?.let(indexOf) ?: -1
            if (from < 0) return@setOnDragListener false
            when (event.action) {
                DragEvent.ACTION_DRAG_ENTERED -> if (from != index) view.setBackgroundColor(palette.tonal)
                DragEvent.ACTION_DRAG_EXITED, DragEvent.ACTION_DRAG_ENDED -> view.background = null
                DragEvent.ACTION_DROP -> { view.background = null; move(from, index) }
            }
            true
        }
    }
    addView(LinearLayout(this@mergeSessionRow).apply {
        orientation = LinearLayout.VERTICAL
        addView(Ui.text(this@mergeSessionRow, meeting.label(), 14f, palette.ink, bold = true).apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        })
        val duration = formatTimestamp(meeting.captured ?: meeting.finalized)
        addView(Ui.text(this@mergeSessionRow, "${index + 1} · $duration", 12f, palette.muted, tabular = true))
    }, LinearLayout.LayoutParams(0, -2, 1f))
    if (count > 1) {
        addView(action(UiIcon.UP, "Move up", index > 0) { move(index, index - 1) })
        addView(action(UiIcon.DOWN, "Move down", index + 1 < count) { move(index, index + 1) })
    }
    addView(action(UiIcon.CLEAR, "Remove") { if (!mergePending) remove() })
}

private data class MergePickerRow(val meeting: Meeting, val label: String, val searchText: String)

private class MergePickerAdapter(
    private val context: Context, private val palette: Palette, private val checked: Set<String>
) : BaseAdapter() {
    private var visible = emptyList<MergePickerRow>()
    fun show(rows: List<MergePickerRow>) {
        visible = rows
        notifyDataSetChanged()
    }
    override fun getCount() = visible.size
    override fun getItem(position: Int) = visible[position]
    override fun getItemId(position: Int) = position.toLong()
    override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
        val cell = convertView as? CheckedTextView ?: (LayoutInflater.from(context)
            .inflate(android.R.layout.simple_list_item_multiple_choice, parent, false) as CheckedTextView).apply {
            setTextColor(palette.ink)
            checkMarkTintList = ColorStateList.valueOf(palette.ink)
            textSize = 14f
            minimumHeight = Ui.dp(context, 48)
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        }
        val row = getItem(position)
        cell.text = row.label
        cell.isChecked = row.meeting.id in checked
        return cell
    }
}

private fun MainActivity.showMergePicker(
    palette: Palette, exclude: Set<String>, onAdd: (List<Meeting>) -> Unit
) {
    val context = widgetContext()
    val checked = linkedSetOf<String>()
    val adapter = MergePickerAdapter(context, palette, checked)
    var rows = emptyList<MergePickerRow>()
    var query = ""
    var loaded = false
    val empty = Ui.text(this, "Loading sessions…", 14f, palette.muted).apply { gravity = Gravity.CENTER }
    val list = ListView(context).apply {
        this.adapter = adapter
        divider = android.graphics.drawable.ColorDrawable(palette.line)
        dividerHeight = Ui.dp(this@showMergePicker, 1)
    }
    val pad = Ui.dp(this, 16)
    val pickerListHeight = (resources.displayMetrics.heightPixels * 0.42f).toInt()
    val panel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(pad, Ui.dp(context, 8), pad, 0)
        addView(Ui.searchField(this@showMergePicker, palette, "Search sessions", "") { text ->
            query = normalizeForSearch(text.trim())
            if (loaded) {
                adapter.show(rows.filter { query in it.searchText })
                empty.text = if (query.isBlank()) "No sessions to add." else "No matching sessions."
                list.setSelection(0)
            }
        }.first)
        addView(FrameLayout(context).apply {
            addView(list, FrameLayout.LayoutParams(-1, -1))
            addView(empty, FrameLayout.LayoutParams(-1, -1))
        }, LinearLayout.LayoutParams(-1, minOf(Ui.dp(context, 400), pickerListHeight)).apply {
            topMargin = Ui.dp(context, 8)
        })
    }
    list.emptyView = empty
    val picker = dialog().setTitle("Add sessions").setView(panel)
        .setNegativeButton("Cancel", null)
        .setPositiveButton("Add") { _, _ ->
            val byId = rows.associate { it.meeting.id to it.meeting }
            onAdd(checked.mapNotNull(byId::get))
        }.show()
    picker.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN or
        WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
    val add = picker.getButton(AlertDialog.BUTTON_POSITIVE)
    add.isEnabled = false
    list.setOnItemClickListener { _, cell, position, _ ->
        val id = adapter.getItem(position).meeting.id
        if (!checked.add(id)) checked.remove(id)
        (cell as CheckedTextView).isChecked = id in checked
        add.isEnabled = checked.isNotEmpty()
        add.text = if (checked.isEmpty()) "Add" else "Add (${checked.size})"
    }

    product.io.execute {
        val result = runCatching {
            product.store.meetings(limit = -1).filter { it.canMerge() && it.id !in exclude }.map { meeting ->
                val detail = "${meeting.shortDate()} · ${formatTimestamp(meeting.captured ?: meeting.finalized)} · ${meeting.model.displayName()}"
                MergePickerRow(meeting, "${meeting.label()}\n$detail", normalizeForSearch("${meeting.label()} $detail"))
            }
        }
        runOnUiThread {
            if (isDestroyed || !picker.isShowing) return@runOnUiThread
            result.onSuccess {
                rows = it
                loaded = true
                adapter.show(rows.filter { query in it.searchText })
                empty.text = if (query.isBlank()) "No sessions to add." else "No matching sessions."
            }.onFailure {
                empty.text = "Could not load saved sessions."
            }
        }
    }
}
