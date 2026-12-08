package app.snoretracker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** Bar chart of snores over the night. */
class TimelineView(ctx: Context, private val s: Session) : View(ctx) {

    private val density = resources.displayMetrics.density
    private val bucketMs: Long
    private val counts: IntArray

    private val bgPaint = Paint().apply { color = 0xFF111829.toInt() }
    private val barPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = MainActivity.SNORE }
    private val gridPaint = Paint().apply { color = 0xFF2A3350.toInt(); strokeWidth = density }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = MainActivity.MUTED
        textSize = 11f * density
        textAlign = Paint.Align.CENTER
    }
    private val timeFmt = SimpleDateFormat("HH:mm", Locale.getDefault())

    init {
        val dur = max(s.durationMs, 60_000L)
        bucketMs = when {
            dur <= 2 * 3_600_000L -> 60_000L
            dur <= 6 * 3_600_000L -> 3 * 60_000L
            else -> 5 * 60_000L
        }
        val n = ((dur + bucketMs - 1) / bucketMs).toInt().coerceAtLeast(1)
        counts = IntArray(n)
        for (e in s.events) {
            if (!e.snore) continue
            val i = ((e.startMs - s.startMs) / bucketMs).toInt()
            if (i in counts.indices) counts[i]++
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        val axisH = 18f * density
        val chartH = h - axisH
        canvas.drawRect(0f, 0f, w, chartH, bgPaint)

        val total = counts.size * bucketMs
        val maxCount = max(1, counts.maxOrNull() ?: 1)
        val bw = w / counts.size
        val gap = min(density, bw * 0.15f)
        for (i in counts.indices) {
            if (counts[i] == 0) continue
            val bh = max(2f * density, (chartH - 4f * density) * counts[i] / maxCount)
            canvas.drawRect(i * bw + gap, chartH - bh, (i + 1) * bw - gap, chartH, barPaint)
        }

        val cal = Calendar.getInstance().apply {
            timeInMillis = s.startMs
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
        }
        val stepHours = if (total > 8 * 3_600_000L) 2 else 1
        val half = textPaint.measureText("00:00") / 2
        while (cal.timeInMillis < s.startMs + total) {
            val x = (cal.timeInMillis - s.startMs).toFloat() / total * w
            canvas.drawLine(x, 0f, x, chartH, gridPaint)
            val tx = x.coerceIn(half, w - half)
            canvas.drawText(timeFmt.format(Date(cal.timeInMillis)), tx, h - 4f * density, textPaint)
            cal.add(Calendar.HOUR_OF_DAY, stepHours)
        }

        if (counts.all { it == 0 }) {
            canvas.drawText("No snoring detected", w / 2, chartH / 2, textPaint)
        }
    }
}
