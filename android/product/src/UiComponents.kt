package org.thaibridge.app

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.RippleDrawable
import android.provider.Settings
import android.text.Editable
import android.text.SpannableString
import android.text.Spanned
import android.text.TextWatcher
import android.text.style.BackgroundColorSpan
import android.text.style.ForegroundColorSpan
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView

internal enum class ButtonStyle { PRIMARY, TONAL, OUTLINE, STOP, QUIET, HERO }
internal enum class TagStyle { NEUTRAL, OK, LIVE, WARN }
internal enum class MainTab(val id: String, val label: String, val icon: UiIcon) {
    HOME("home", "Home", UiIcon.HOME),
    HISTORY("history", "History", UiIcon.HISTORY),
    SETTINGS("settings", "Settings", UiIcon.SETTINGS)
}

internal object Ui {
    fun dp(context: Context, value: Int): Int =
        (value * context.resources.displayMetrics.density + 0.5f).toInt()

    fun dpF(context: Context, value: Float): Float =
        value * context.resources.displayMetrics.density

    fun roundedBox(fill: Int, stroke: Int? = null, strokeWidthPx: Int = 0, radiusPx: Float): Drawable =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = radiusPx
            if (stroke != null && strokeWidthPx > 0) setStroke(strokeWidthPx, stroke)
        }

    fun ripple(context: Context, palette: Palette, fill: Int, stroke: Int? = null, radiusDp: Float = 999f): Drawable {
        val r = dpF(context, radiusDp)
        val content = roundedBox(fill, stroke, if (stroke != null) dp(context, 1) else 0, r)
        val mask = roundedBox(Color.BLACK, null, 0, r)
        val rippleColor = ColorStateList.valueOf(
            if (palette.isDark) Color.argb(48, 255, 255, 255) else Color.argb(30, 0, 0, 0)
        )
        return RippleDrawable(rippleColor, content, mask)
    }

    fun reducedMotion(context: Context): Boolean = runCatching {
        Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)

    fun text(
        context: Context,
        value: CharSequence,
        sizeSp: Float = 16f,
        color: Int,
        medium: Boolean = false,
        bold: Boolean = false,
        tabular: Boolean = false
    ): TextView = TextView(context).apply {
        text = value
        setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
        setTextColor(color)
        typeface = when {
            bold -> Typeface.create("sans-serif-medium", Typeface.BOLD)
            medium -> Typeface.create("sans-serif-medium", Typeface.NORMAL)
            else -> Typeface.DEFAULT
        }
        if (tabular) fontFeatureSettings = "tnum"
    }

    fun iconButton(
        context: Context,
        palette: Palette,
        icon: UiIcon,
        contentDescription: String,
        tint: Int = palette.ink,
        onClick: () -> Unit
    ): FrameLayout {
        val size48 = dp(context, 48)
        return FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(size48, size48)
            this.contentDescription = contentDescription
            isClickable = true
            isFocusable = true
            background = ripple(context, palette, Color.TRANSPARENT, radiusDp = 24f)
            setOnClickListener { onClick() }
            addView(ImageView(context).apply {
                setImageDrawable(VectorIconDrawable(icon, tint, dp(context, 22)))
                scaleType = ImageView.ScaleType.CENTER
            }, FrameLayout.LayoutParams(size48, size48, Gravity.CENTER))
        }
    }

    fun pillButton(
        context: Context,
        palette: Palette,
        label: String,
        style: ButtonStyle,
        icon: UiIcon? = null,
        enabled: Boolean = true,
        onClick: () -> Unit
    ): LinearLayout {
        val (bg, fg, border) = when (style) {
            ButtonStyle.PRIMARY -> Triple(palette.primary, palette.onPrimary, null)
            ButtonStyle.TONAL -> Triple(palette.tonal, palette.onTonal, null)
            ButtonStyle.OUTLINE -> Triple(Color.TRANSPARENT, palette.ink, palette.line)
            ButtonStyle.STOP -> Triple(palette.liveBg, palette.live, null)
            ButtonStyle.QUIET -> Triple(Color.TRANSPARENT, palette.primary, null)
            ButtonStyle.HERO -> Triple(palette.heroAction, palette.heroActionInk, null)
        }
        val effectiveBg = if (enabled) bg else palette.layer
        val effectiveFg = if (enabled) fg else palette.muted
        val effectiveBorder = if (enabled) border else palette.line
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            minimumHeight = dp(context, 48)
            setPadding(dp(context, 14), dp(context, 10), dp(context, 14), dp(context, 10))
            isClickable = enabled
            isFocusable = enabled
            isEnabled = enabled
            background = if (enabled) ripple(context, palette, effectiveBg, effectiveBorder, 100f)
            else roundedBox(effectiveBg, effectiveBorder, if (effectiveBorder != null) dp(context, 1) else 0, dpF(context, 100f))
            if (enabled) setOnClickListener { onClick() }
            if (icon != null) {
                addView(ImageView(context).apply {
                    setImageDrawable(VectorIconDrawable(icon, effectiveFg, dp(context, 18)))
                }, LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                    marginEnd = dp(context, 7)
                })
            }
            addView(text(context, label, 14f, effectiveFg, bold = true).apply {
                gravity = Gravity.CENTER
                maxLines = 2
            })
        }
    }

    fun tag(
        context: Context,
        palette: Palette,
        label: String,
        style: TagStyle = TagStyle.NEUTRAL,
        icon: UiIcon? = null,
        leadingDot: Boolean = false
    ): LinearLayout {
        val (bg, fg) = when (style) {
            TagStyle.NEUTRAL -> palette.layer to palette.ink
            TagStyle.OK -> palette.tonal to palette.onTonal
            TagStyle.LIVE -> palette.liveBg to palette.live
            TagStyle.WARN -> palette.warnBg to palette.warn
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = roundedBox(bg, radiusPx = dpF(context, 100f))
            setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5))
            if (leadingDot) {
                addView(View(context).apply {
                    background = roundedBox(fg, radiusPx = dpF(context, 4f))
                }, LinearLayout.LayoutParams(dp(context, 7), dp(context, 7)).apply {
                    marginEnd = dp(context, 6)
                })
            } else if (icon != null) {
                addView(ImageView(context).apply {
                    setImageDrawable(VectorIconDrawable(icon, fg, dp(context, 13)))
                }, LinearLayout.LayoutParams(dp(context, 13), dp(context, 13)).apply {
                    marginEnd = dp(context, 5)
                })
            }
            addView(text(context, label, 12f, fg, bold = true))
        }
    }

    fun divider(context: Context, palette: Palette): View = View(context).apply {
        setBackgroundColor(palette.line)
        layoutParams = LinearLayout.LayoutParams(-1, maxOf(1, dp(context, 1)))
    }

    fun tile(context: Context, palette: Palette, icon: UiIcon, warn: Boolean = false): FrameLayout {
        val bg = if (warn) palette.warnBg else palette.tonal
        val fg = if (warn) palette.warn else palette.onTonal
        val size = dp(context, 36)
        return FrameLayout(context).apply {
            layoutParams = LinearLayout.LayoutParams(size, size)
            background = roundedBox(bg, radiusPx = dpF(context, 11f))
            addView(ImageView(context).apply {
                setImageDrawable(VectorIconDrawable(icon, fg, dp(context, 18)))
            }, FrameLayout.LayoutParams(dp(context, 18), dp(context, 18), Gravity.CENTER))
        }
    }

    fun appBarTop(
        context: Context,
        palette: Palette,
        title: String,
        brandMark: Boolean = false,
        onBack: (() -> Unit)? = null,
        rightAction: View? = null
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        minimumHeight = dp(context, 56)
        setPadding(dp(context, if (onBack != null) 4 else 16), dp(context, 6), dp(context, 8), dp(context, 6))
        if (onBack != null) {
            addView(iconButton(context, palette, UiIcon.BACK, "Back", onClick = onBack))
        } else if (brandMark) {
            addView(ImageView(context).apply {
                setImageDrawable(BrandMarkDrawable(dp(context, 30)))
            }, LinearLayout.LayoutParams(dp(context, 30), dp(context, 30)).apply {
                marginEnd = dp(context, 10)
            })
        }
        addView(text(context, title, 17f, palette.ink, bold = true).apply {
            layoutParams = LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (onBack != null) marginStart = dp(context, 4)
            }
        })
        if (rightAction != null) addView(rightAction)
    }

    fun bottomNav(
        context: Context,
        palette: Palette,
        active: MainTab,
        bottomInsetPx: Int,
        onSelect: (MainTab) -> Unit
    ): LinearLayout = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        setBackgroundColor(palette.surface)
        addView(divider(context, palette))
        val bar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(context, 8), dp(context, 6), dp(context, 8), dp(context, 6) + bottomInsetPx)
        }
        bar.isBaselineAligned = false
        for (tab in MainTab.entries) {
            val selected = tab == active
            val fg = if (selected) palette.ink else palette.muted
            val item = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.CENTER
                minimumHeight = dp(context, 56)
                isClickable = true
                isFocusable = true
                isSelected = selected
                contentDescription = tab.label
                background = ripple(context, palette, Color.TRANSPARENT, radiusDp = 12f)
                setOnClickListener { if (!selected) onSelect(tab) }
                addView(FrameLayout(context).apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    background = if (selected) roundedBox(palette.tonal, radiusPx = dpF(context, 100f)) else null
                    addView(ImageView(context).apply {
                        setImageDrawable(VectorIconDrawable(tab.icon, fg, dp(context, 21)))
                    }, FrameLayout.LayoutParams(dp(context, 21), dp(context, 21), Gravity.CENTER))
                }, LinearLayout.LayoutParams(dp(context, 48), dp(context, 27)).apply {
                    gravity = Gravity.CENTER_HORIZONTAL
                    bottomMargin = dp(context, 3)
                })
                addView(text(context, tab.label, 12f, fg, medium = selected).apply {
                    gravity = Gravity.CENTER
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                }, LinearLayout.LayoutParams(-1, -2))
            }
            bar.addView(item, LinearLayout.LayoutParams(0, -2, 1f))
        }
        addView(bar)
    }

    fun searchField(
        context: Context,
        palette: Palette,
        hintText: String,
        initial: String,
        onQueryChange: (String) -> Unit
    ): Pair<LinearLayout, EditText> {
        lateinit var edit: EditText
        lateinit var clearBtn: View
        val container = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(context, 48)
            background = roundedBox(palette.surface, palette.line, dp(context, 1), dpF(context, 14f))
            setPadding(dp(context, 12), 0, dp(context, 4), 0)
            addView(ImageView(context).apply {
                setImageDrawable(VectorIconDrawable(UiIcon.SEARCH, palette.muted, dp(context, 18)))
            }, LinearLayout.LayoutParams(dp(context, 18), dp(context, 18)).apply {
                marginEnd = dp(context, 8)
            })
            edit = EditText(UiTheme.widgetContext(context, palette)).apply {
                hint = hintText
                setHintTextColor(palette.muted)
                setTextColor(palette.ink)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                background = null
                isSingleLine = true
                setPadding(0, dp(context, 10), 0, dp(context, 10))
                setText(initial)
                setSelection(initial.length)
            }
            addView(edit, LinearLayout.LayoutParams(0, -2, 1f))
            clearBtn = iconButton(context, palette, UiIcon.CLEAR, "Clear search", palette.muted) {
                edit.setText("")
            }.apply {
                visibility = if (initial.isEmpty()) View.GONE else View.VISIBLE
            }
            addView(clearBtn)
        }
        edit.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val q = s?.toString().orEmpty()
                clearBtn.visibility = if (q.isEmpty()) View.GONE else View.VISIBLE
                onQueryChange(q)
            }
        })
        return container to edit
    }

    fun highlightMatches(text: String, query: String, palette: Palette): CharSequence {
        val ranges = findMatchRanges(text, query)
        if (ranges.isEmpty()) return text
        return SpannableString(text).apply {
            for (r in ranges) {
                setSpan(BackgroundColorSpan(palette.highlightBg), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                setSpan(ForegroundColorSpan(palette.highlightFg), r.first, r.last + 1, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
        }
    }
}

/** Real-time audio telemetry bar strip driven by AudioRecord RMS/peak values (no synthetic animation). */
internal class MicMeterView(context: Context, private var palette: Palette) : View(context) {
    private val barCount = 27
    private val levels = FloatArray(barCount)
    private var cursor = 0
    private var active = false
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val idlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val rect = RectF()

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        updatePalette(palette)
    }

    fun updatePalette(newPalette: Palette) {
        palette = newPalette
        barPaint.color = palette.primary
        idlePaint.color = palette.muted
        idlePaint.alpha = 165
        val dash = Ui.dpF(context, 6f)
        val gap = Ui.dpF(context, 4f)
        idlePaint.strokeWidth = Ui.dpF(context, 2.5f)
        idlePaint.pathEffect = DashPathEffect(floatArrayOf(dash, gap), 0f)
        invalidate()
    }

    fun pushSample(level: Float, isActive: Boolean) {
        active = isActive
        if (!isActive) {
            levels.fill(0f)
            cursor = 0
        } else {
            levels[cursor] = level.coerceIn(0f, 1f)
            cursor = (cursor + 1) % barCount
        }
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val desiredH = Ui.dp(context, 44)
        val resolvedH = resolveSize(desiredH, heightMeasureSpec)
        val resolvedW = resolveSize(Ui.dp(context, 240), widthMeasureSpec)
        setMeasuredDimension(resolvedW, resolvedH)
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        if (!active) {
            val cy = h / 2f
            canvas.drawLine(Ui.dpF(context, 2f), cy, w - Ui.dpF(context, 2f), cy, idlePaint)
            return
        }
        val gap = Ui.dpF(context, 3f)
        val pad = Ui.dpF(context, 2f)
        val usableW = (w - pad * 2f).coerceAtLeast(1f)
        val barW = ((usableW - gap * (barCount - 1)) / barCount).coerceAtLeast(Ui.dpF(context, 2f))
        val minH = Ui.dpF(context, 4f)
        val maxH = (h - Ui.dpF(context, 4f)).coerceAtLeast(minH)
        val radius = barW / 2f
        val cy = h / 2f
        for (i in 0 until barCount) {
            val idx = (cursor + i) % barCount
            val level = levels[idx]
            val barH = minH + (maxH - minH) * level
            val x = pad + i * (barW + gap)
            barPaint.alpha = if ((i + 1) % 3 == 0) 160 else 210
            rect.set(x, cy - barH / 2f, x + barW, cy + barH / 2f)
            canvas.drawRoundRect(rect, radius, radius, barPaint)
        }
    }
}

/** Pill-shaped linear progress bar matching the approved mockup. */
internal class PillProgressBar(context: Context, private var palette: Palette) : View(context) {
    private var fraction = 0f
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val rect = RectF()

    init {
        updatePalette(palette)
    }

    fun updatePalette(newPalette: Palette) {
        palette = newPalette
        trackPaint.color = palette.key
        fillPaint.color = palette.primary
        invalidate()
    }

    fun setProgress(value: Long, max: Long) {
        fraction = if (max <= 0L) 0f else (value.toFloat() / max.toFloat()).coerceIn(0f, 1f)
        invalidate()
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        setMeasuredDimension(resolveSize(Ui.dp(context, 200), widthMeasureSpec), resolveSize(Ui.dp(context, 6), heightMeasureSpec))
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val r = h / 2f
        rect.set(0f, 0f, w, h)
        canvas.drawRoundRect(rect, r, r, trackPaint)
        if (fraction > 0f) {
            val fillW = maxOf(h, w * fraction).coerceAtMost(w)
            rect.set(0f, 0f, fillW, h)
            canvas.drawRoundRect(rect, r, r, fillPaint)
        }
    }
}
