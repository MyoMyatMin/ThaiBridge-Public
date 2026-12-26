package org.thaibridge.app

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable

internal enum class UiIcon {
    HOME, HISTORY, SETTINGS, MIC, SEARCH, CHEVRON, BACK, CHECK, PAUSE, PLAY, STOP,
    COPY, SPARK, EDIT, MOON, MORE, SHARE, WARNING, DELETE, RESET, CLEAR, MERGE, ADD, REORDER, UP, DOWN
}

internal class VectorIconDrawable(
    private val icon: UiIcon,
    private val tintColor: Int,
    private val sizePx: Int
) : Drawable() {
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = tintColor
    }
    private val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = tintColor
    }
    private val path = Path()
    private val rect = RectF()

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat().coerceAtLeast(1f)
        val s = size / 24f
        canvas.save()
        canvas.translate(b.left + (b.width() - size) / 2f, b.top + (b.height() - size) / 2f)
        strokePaint.strokeWidth = 1.9f * s
        path.reset()
        when (icon) {
            UiIcon.HOME -> {
                path.moveTo(3f * s, 10f * s)
                path.lineTo(12f * s, 3f * s)
                path.lineTo(21f * s, 10f * s)
                path.lineTo(21f * s, 19f * s)
                path.quadTo(21f * s, 21f * s, 19f * s, 21f * s)
                path.lineTo(15f * s, 21f * s)
                path.lineTo(15f * s, 14f * s)
                path.lineTo(9f * s, 14f * s)
                path.lineTo(9f * s, 21f * s)
                path.lineTo(5f * s, 21f * s)
                path.quadTo(3f * s, 21f * s, 3f * s, 19f * s)
                path.close()
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.HISTORY -> {
                rect.set(3f * s, 3f * s, 21f * s, 21f * s)
                path.addArc(rect, 180f, 315f)
                path.moveTo(3f * s, 5f * s)
                path.lineTo(3f * s, 12f * s)
                path.lineTo(10f * s, 12f * s)
                path.moveTo(12f * s, 7f * s)
                path.lineTo(12f * s, 13f * s)
                path.lineTo(15f * s, 15f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.SETTINGS -> {
                path.moveTo(4f * s, 6f * s); path.lineTo(20f * s, 6f * s)
                path.moveTo(4f * s, 12f * s); path.lineTo(20f * s, 12f * s)
                path.moveTo(4f * s, 18f * s); path.lineTo(20f * s, 18f * s)
                path.moveTo(8f * s, 3f * s); path.lineTo(8f * s, 9f * s)
                path.moveTo(16f * s, 9f * s); path.lineTo(16f * s, 15f * s)
                path.moveTo(10f * s, 15f * s); path.lineTo(10f * s, 21f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.MIC -> {
                rect.set(9f * s, 3f * s, 15f * s, 15f * s)
                path.addRoundRect(rect, 3f * s, 3f * s, Path.Direction.CW)
                rect.set(5f * s, 4f * s, 19f * s, 18f * s)
                path.addArc(rect, 0f, 180f)
                path.moveTo(12f * s, 18f * s); path.lineTo(12f * s, 21f * s)
                path.moveTo(9f * s, 21f * s); path.lineTo(15f * s, 21f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.SEARCH -> {
                canvas.drawCircle(10.5f * s, 10.5f * s, 5.5f * s, strokePaint)
                path.moveTo(15f * s, 15f * s); path.lineTo(20f * s, 20f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.CHEVRON -> {
                path.moveTo(9f * s, 6f * s); path.lineTo(15f * s, 12f * s); path.lineTo(9f * s, 18f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.ADD -> {
                path.moveTo(5f * s, 12f * s); path.lineTo(19f * s, 12f * s)
                path.moveTo(12f * s, 5f * s); path.lineTo(12f * s, 19f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.REORDER -> {
                for (x in listOf(9f, 15f)) {
                    for (y in listOf(6f, 12f, 18f)) {
                        canvas.drawCircle(x * s, y * s, 1.35f * s, fillPaint)
                    }
                }
            }
            UiIcon.UP, UiIcon.DOWN -> {
                val tip = if (icon == UiIcon.UP) 8f else 16f
                val edge = if (icon == UiIcon.UP) 15f else 9f
                path.moveTo(5f * s, edge * s)
                path.lineTo(12f * s, tip * s)
                path.lineTo(19f * s, edge * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.BACK -> {
                path.moveTo(20f * s, 12f * s); path.lineTo(4f * s, 12f * s)
                path.moveTo(11f * s, 5f * s); path.lineTo(4f * s, 12f * s); path.lineTo(11f * s, 19f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.CHECK -> {
                path.moveTo(5f * s, 12f * s); path.lineTo(10f * s, 17f * s); path.lineTo(20f * s, 7f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.PAUSE -> {
                path.moveTo(9f * s, 5f * s); path.lineTo(9f * s, 19f * s)
                path.moveTo(15f * s, 5f * s); path.lineTo(15f * s, 19f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.PLAY -> {
                path.moveTo(8f * s, 5f * s); path.lineTo(20f * s, 12f * s); path.lineTo(8f * s, 19f * s); path.close()
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.STOP -> {
                rect.set(6f * s, 6f * s, 18f * s, 18f * s)
                canvas.drawRoundRect(rect, 2f * s, 2f * s, fillPaint)
            }
            UiIcon.COPY -> {
                rect.set(8f * s, 8f * s, 20f * s, 20f * s)
                path.addRoundRect(rect, 2f * s, 2f * s, Path.Direction.CW)
                path.moveTo(16f * s, 5f * s); path.lineTo(16f * s, 4f * s)
                path.lineTo(6f * s, 4f * s)
                path.quadTo(4f * s, 4f * s, 4f * s, 6f * s)
                path.lineTo(4f * s, 16f * s); path.lineTo(5f * s, 16f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.SPARK -> {
                path.moveTo(12f * s, 2f * s)
                path.lineTo(14.7f * s, 9.3f * s)
                path.lineTo(22f * s, 12f * s)
                path.lineTo(14.7f * s, 14.7f * s)
                path.lineTo(12f * s, 22f * s)
                path.lineTo(9.3f * s, 14.7f * s)
                path.lineTo(2f * s, 12f * s)
                path.lineTo(9.3f * s, 9.3f * s)
                path.close()
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.EDIT -> {
                path.moveTo(4f * s, 20f * s); path.lineTo(8f * s, 19f * s)
                path.lineTo(19f * s, 8f * s); path.lineTo(16f * s, 5f * s)
                path.lineTo(5f * s, 16f * s); path.close()
                path.moveTo(14f * s, 7f * s); path.lineTo(17f * s, 10f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.MOON -> {
                path.moveTo(20f * s, 15f * s)
                path.cubicTo(15.5f * s, 15.5f * s, 11.5f * s, 12f * s, 11f * s, 7f * s)
                path.cubicTo(11f * s, 5.5f * s, 11.5f * s, 4.2f * s, 12f * s, 3.3f * s)
                path.cubicTo(7f * s, 3.8f * s, 3.5f * s, 8f * s, 4f * s, 13f * s)
                path.cubicTo(4.5f * s, 18f * s, 9f * s, 21f * s, 14f * s, 20.5f * s)
                path.cubicTo(16.8f * s, 20.2f * s, 19f * s, 18f * s, 20f * s, 15f * s)
                path.close()
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.MORE -> {
                canvas.drawCircle(5f * s, 12f * s, 1.3f * s, fillPaint)
                canvas.drawCircle(12f * s, 12f * s, 1.3f * s, fillPaint)
                canvas.drawCircle(19f * s, 12f * s, 1.3f * s, fillPaint)
            }
            UiIcon.SHARE -> {
                path.moveTo(12f * s, 16f * s); path.lineTo(12f * s, 3f * s)
                path.moveTo(7f * s, 8f * s); path.lineTo(12f * s, 3f * s); path.lineTo(17f * s, 8f * s)
                path.moveTo(5f * s, 13f * s); path.lineTo(5f * s, 20f * s); path.lineTo(19f * s, 20f * s); path.lineTo(19f * s, 13f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.WARNING -> {
                path.moveTo(12f * s, 3f * s); path.lineTo(2f * s, 20f * s); path.lineTo(22f * s, 20f * s); path.close()
                path.moveTo(12f * s, 9f * s); path.lineTo(12f * s, 14f * s)
                canvas.drawPath(path, strokePaint)
                canvas.drawCircle(12f * s, 17f * s, 0.9f * s, fillPaint)
            }
            UiIcon.DELETE -> {
                path.moveTo(5f * s, 7f * s); path.lineTo(19f * s, 7f * s)
                path.moveTo(9f * s, 7f * s); path.lineTo(10f * s, 4f * s); path.lineTo(14f * s, 4f * s); path.lineTo(15f * s, 7f * s)
                path.moveTo(7f * s, 7f * s); path.lineTo(8f * s, 20f * s); path.lineTo(16f * s, 20f * s); path.lineTo(17f * s, 7f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.RESET -> {
                rect.set(4f * s, 4f * s, 20f * s, 20f * s)
                path.addArc(rect, 190f, 300f)
                path.moveTo(4f * s, 5f * s); path.lineTo(4f * s, 10f * s); path.lineTo(9f * s, 10f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.CLEAR -> {
                path.moveTo(6f * s, 6f * s); path.lineTo(18f * s, 18f * s)
                path.moveTo(18f * s, 6f * s); path.lineTo(6f * s, 18f * s)
                canvas.drawPath(path, strokePaint)
            }
            UiIcon.MERGE -> {
                // Two source nodes (6,6) and (6,18) curving smoothly into one target node (18,12).
                canvas.drawCircle(6f * s, 6f * s, 2.5f * s, fillPaint)
                canvas.drawCircle(6f * s, 18f * s, 2.5f * s, fillPaint)
                canvas.drawCircle(18f * s, 12f * s, 2.5f * s, fillPaint)
                path.moveTo(8.5f * s, 6f * s)
                path.cubicTo(12f * s, 6f * s, 12f * s, 12f * s, 15.5f * s, 12f * s)
                path.moveTo(8.5f * s, 18f * s)
                path.cubicTo(12f * s, 18f * s, 12f * s, 12f * s, 15.5f * s, 12f * s)
                canvas.drawPath(path, strokePaint)
            }
        }
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        strokePaint.alpha = alpha
        fillPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        strokePaint.colorFilter = colorFilter
        fillPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Android Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}

/** Brand launcher mark matching the approved ThaiBridge 0.2 bridge + audio-bars icon. */
internal class BrandMarkDrawable(private val sizePx: Int) : Drawable() {
    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#171717")
    }
    private val archPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#FFFFFF")
    }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        color = Color.parseColor("#CCCCCC")
    }
    private val rect = RectF()
    private val archPath = Path()

    override fun getIntrinsicWidth(): Int = sizePx
    override fun getIntrinsicHeight(): Int = sizePx

    override fun draw(canvas: Canvas) {
        val b = bounds
        val size = minOf(b.width(), b.height()).toFloat().coerceAtLeast(1f)
        val s = size / 64f
        canvas.save()
        canvas.translate(b.left + (b.width() - size) / 2f, b.top + (b.height() - size) / 2f)
        rect.set(0f, 0f, 64f * s, 64f * s)
        canvas.drawRoundRect(rect, 17f * s, 17f * s, bgPaint)

        barPaint.strokeWidth = 3.8f * s
        canvas.drawLine(13f * s, 42f * s, 21f * s, 42f * s, barPaint)
        canvas.drawLine(43f * s, 42f * s, 51f * s, 42f * s, barPaint)

        archPaint.strokeWidth = 4f * s
        archPath.reset()
        archPath.moveTo(16f * s, 40f * s)
        archPath.cubicTo(22f * s, 25f * s, 27f * s, 18f * s, 32f * s, 18f * s)
        archPath.cubicTo(37f * s, 18f * s, 42f * s, 25f * s, 48f * s, 40f * s)
        canvas.drawPath(archPath, archPaint)

        barPaint.strokeWidth = 3.5f * s
        canvas.drawLine(25f * s, 32f * s, 25f * s, 43f * s, barPaint)
        canvas.drawLine(32f * s, 28f * s, 32f * s, 43f * s, barPaint)
        canvas.drawLine(39f * s, 32f * s, 39f * s, 43f * s, barPaint)
        canvas.restore()
    }

    override fun setAlpha(alpha: Int) {
        bgPaint.alpha = alpha
        archPaint.alpha = alpha
        barPaint.alpha = alpha
    }

    override fun setColorFilter(colorFilter: ColorFilter?) {
        bgPaint.colorFilter = colorFilter
        archPaint.colorFilter = colorFilter
        barPaint.colorFilter = colorFilter
    }

    @Deprecated("Deprecated in Android Drawable")
    override fun getOpacity(): Int = PixelFormat.TRANSLUCENT
}
