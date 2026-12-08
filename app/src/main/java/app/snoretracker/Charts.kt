package app.snoretracker

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.view.MotionEvent
import android.view.View
import java.util.Calendar
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Shared paints and helpers for the custom charts. */
abstract class ChartView(ctx: Context) : View(ctx) {
    protected val d = resources.displayMetrics.density

    protected val gridPaint = Paint().apply { color = Palette.GRID; strokeWidth = d }
    protected val axisText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.MUTED
        textSize = 10.5f * d
        typeface = MEDIUM
    }
    protected val fill = Paint(Paint.ANTI_ALIAS_FLAG)

    protected fun alpha(color: Int, a: Int) = (color and 0x00FFFFFF) or (a shl 24)

    /** Draws hour gridlines and HH:mm labels under [r] for the time range. */
    protected fun drawTimeAxis(c: Canvas, r: RectF, startMs: Long, totalMs: Long) {
        val cal = Calendar.getInstance().apply {
            timeInMillis = startMs
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
            add(Calendar.HOUR_OF_DAY, 1)
        }
        val step = if (totalMs > 8 * 3_600_000L) 2 else 1
        axisText.textAlign = Paint.Align.CENTER
        val half = axisText.measureText("00:00") / 2
        while (cal.timeInMillis < startMs + totalMs) {
            val x = r.left + (cal.timeInMillis - startMs).toFloat() / totalMs * r.width()
            c.drawLine(x, r.top, x, r.bottom, gridPaint)
            c.drawText(Fmt.clock(cal.timeInMillis), x.coerceIn(r.left + half, r.right - half), r.bottom + 15f * d, axisText)
            cal.add(Calendar.HOUR_OF_DAY, step)
        }
    }
}

/** Circular gauge showing the share of the night spent snoring. */
class ScoreRingView(ctx: Context, private val percent: Float, private val color: Int, private val big: Boolean = true) :
    ChartView(ctx) {
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeCap = Paint.Cap.ROUND }
    private val valueText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textAlign = Paint.Align.CENTER
        typeface = MEDIUM
    }
    private val subText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.MUTED
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val size = min(width, height).toFloat()
        val stroke = size * 0.09f
        val r = RectF(
            (width - size) / 2 + stroke / 2, (height - size) / 2 + stroke / 2,
            (width + size) / 2 - stroke / 2, (height + size) / 2 - stroke / 2
        )
        ring.strokeWidth = stroke
        ring.color = Palette.GRID
        c.drawArc(r, 0f, 360f, false, ring)
        ring.color = color
        val sweep = (percent.coerceIn(0f, 100f) / 100f * 360f).coerceAtLeast(if (percent > 0f) 4f else 0f)
        if (sweep > 0f) c.drawArc(r, -90f, sweep, false, ring)

        val txt = if (percent < 10f && percent > 0f) String.format("%.1f%%", percent) else "${percent.roundToInt()}%"
        valueText.textSize = size * (if (big) 0.24f else 0.27f)
        c.drawText(txt, r.centerX(), r.centerY() + valueText.textSize * (if (big) 0.15f else 0.35f), valueText)
        if (big) {
            subText.textSize = size * 0.085f
            c.drawText("of the night", r.centerX(), r.centerY() + size * 0.2f, subText)
        }
    }
}

/**
 * The main chart: snores per few minutes across the night, coloured by loudness, with
 * shaded snoring episodes and marks for possible breathing pauses. Touch and drag to read times.
 */
class NightChartView(ctx: Context, private val a: NightAnalysis) : ChartView(ctx) {
    private val s = a.session
    private val bucketMs: Long
    private val counts: IntArray
    private val loud: FloatArray
    private var touchX = -1f

    private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.CARD_RAISED }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textSize = 12f * d
        typeface = MEDIUM
    }
    private val cursor = Paint().apply { color = Palette.TEXT; strokeWidth = d }

    init {
        val dur = max(s.durationMs, 60_000L)
        val target = dur / 110
        bucketMs = listOf(60_000L, 2 * 60_000L, 3 * 60_000L, 5 * 60_000L, 10 * 60_000L)
            .firstOrNull { it >= target } ?: 10 * 60_000L
        val n = ((dur + bucketMs - 1) / bucketMs).toInt().coerceAtLeast(1)
        counts = IntArray(n)
        loud = FloatArray(n)
        for (e in a.snores) {
            val i = ((e.startMs - s.startMs) / bucketMs).toInt()
            if (i in counts.indices) {
                counts[i]++
                loud[i] = max(loud[i], e.aboveFloorDb)
            }
        }
    }

    private fun area(): RectF = RectF(30f * d, 8f * d, width - 4f * d, height - 22f * d)

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val r = area()
        val total = counts.size * bucketMs
        val maxCount = max(4, counts.maxOrNull() ?: 0)

        // Horizontal grid with y labels (snores per bucket).
        axisText.textAlign = Paint.Align.RIGHT
        for (k in 0..2) {
            val v = maxCount * k / 2
            val y = r.bottom - r.height() * k / 2
            c.drawLine(r.left, y, r.right, y, gridPaint)
            c.drawText(v.toString(), r.left - 6f * d, y + 4f * d, axisText)
        }

        // Episode bands.
        fill.color = alpha(Palette.SNORE, 0x1F)
        for (ep in a.episodes) {
            val x1 = r.left + (ep.startMs - s.startMs).toFloat() / total * r.width()
            val x2 = r.left + (ep.endMs - s.startMs).toFloat() / total * r.width()
            c.drawRect(x1, r.top, max(x2, x1 + 2f * d), r.bottom, fill)
        }

        drawTimeAxis(c, r, s.startMs, total)

        // Bars.
        val bw = r.width() / counts.size
        val gap = min(d * 0.8f, bw * 0.2f)
        for (i in counts.indices) {
            if (counts[i] == 0) continue
            val h = max(2f * d, r.height() * counts[i] / maxCount)
            fill.color = Loudness.of(loud[i]).color
            c.drawRoundRect(i * bw + r.left + gap, r.bottom - h, (i + 1) * bw + r.left - gap, r.bottom, d, d, fill)
        }

        // Possible pauses: small white triangles on the baseline.
        fill.color = Palette.TEXT
        for (p in a.pauses) {
            val x = r.left + (p.startMs - s.startMs).toFloat() / total * r.width()
            val path = Path().apply {
                moveTo(x, r.bottom - 6f * d)
                lineTo(x - 4f * d, r.bottom)
                lineTo(x + 4f * d, r.bottom)
                close()
            }
            c.drawPath(path, fill)
        }

        if (a.snores.isEmpty()) {
            axisText.textAlign = Paint.Align.CENTER
            c.drawText("No snoring detected", r.centerX(), r.centerY(), axisText)
        }

        // Scrub tooltip.
        if (touchX >= 0f) {
            val x = touchX.coerceIn(r.left, r.right - 0.01f)
            val i = ((x - r.left) / bw).toInt().coerceIn(0, counts.size - 1)
            val from = s.startMs + i * bucketMs
            c.drawLine(x, r.top, x, r.bottom, cursor)
            val text = "${Fmt.clock(from)}–${Fmt.clock(from + bucketMs)} · " +
                if (counts[i] == 0) "no snoring" else "${counts[i]} snores · ${Loudness.of(loud[i]).title.lowercase()}"
            val tw = tipText.measureText(text) + 16f * d
            val left = (x - tw / 2).coerceIn(0f, width - tw)
            c.drawRoundRect(left, r.top, left + tw, r.top + 26f * d, 8f * d, 8f * d, tipBg)
            c.drawText(text, left + 8f * d, r.top + 17.5f * d, tipText)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touchX = e.x
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                touchX = -1f
                invalidate()
            }
        }
        return true
    }
}

/** Every snore as a dot: time across, loudness up, colour = sound type. */
class LoudnessScatterView(ctx: Context, private val a: NightAnalysis) : ChartView(ctx) {
    private val zoneText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 10f * d
        typeface = MEDIUM
        textAlign = Paint.Align.LEFT
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val s = a.session
        val r = RectF(30f * d, 8f * d, width - 4f * d, height - 22f * d)
        val total = max(s.durationMs, 60_000L)
        val top = max(30f, (a.snores.maxOfOrNull { it.aboveFloorDb } ?: 0f) + 3f)
        fun y(db: Float) = r.bottom - (db.coerceIn(0f, top) / top) * r.height()

        // Loudness zones.
        fill.color = alpha(Palette.SNORE, 0x14)
        c.drawRect(r.left, r.top, r.right, y(20f), fill)
        fill.color = alpha(Palette.MODERATE, 0x0F)
        c.drawRect(r.left, y(20f), r.right, y(12f), fill)

        axisText.textAlign = Paint.Align.RIGHT
        for (v in listOf(0, 10, 20, 30)) {
            if (v > top) continue
            val yy = y(v.toFloat())
            c.drawLine(r.left, yy, r.right, yy, gridPaint)
            c.drawText(if (v == 0) "0" else "+$v", r.left - 6f * d, yy + 4f * d, axisText)
        }
        zoneText.color = Loudness.LOUD.color
        c.drawText("LOUD", r.left + 6f * d, y(20f) - 5f * d, zoneText)
        zoneText.color = Loudness.MODERATE.color
        c.drawText("MODERATE", r.left + 6f * d, y(12f) - 5f * d, zoneText)
        zoneText.color = Loudness.SOFT.color
        c.drawText("SOFT", r.left + 6f * d, r.bottom - 5f * d, zoneText)

        drawTimeAxis(c, r, s.startMs, total)

        for (e in a.snores) {
            val x = r.left + (e.startMs - s.startMs).toFloat() / total * r.width()
            fill.color = alpha(SoundType.of(e.pitchHz).color, 0xB0)
            c.drawCircle(x, y(e.aboveFloorDb), 2.3f * d, fill)
        }
    }
}

/** Minutes of snoring in each clock hour. */
class HourBarsView(ctx: Context, private val a: NightAnalysis) : ChartView(ctx) {
    private val valueText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textSize = 10.5f * d
        typeface = MEDIUM
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val hours = a.hours
        if (hours.isEmpty()) return
        val r = RectF(4f * d, 18f * d, width - 4f * d, height - 22f * d)
        val maxM = max(10, hours.maxOf { it.minutes })
        val slot = r.width() / hours.size
        val bw = min(slot * 0.62f, 34f * d)
        c.drawLine(r.left, r.bottom, r.right, r.bottom, gridPaint)
        axisText.textAlign = Paint.Align.CENTER
        val peak = a.peakHour
        for ((i, h) in hours.withIndex()) {
            val cx = r.left + slot * (i + 0.5f)
            val bh = if (h.minutes == 0) 0f else max(3f * d, r.height() * h.minutes / maxM)
            fill.color = if (h === peak) Palette.SNORE else alpha(Palette.SNORE, 0x80)
            if (bh > 0f) c.drawRoundRect(cx - bw / 2, r.bottom - bh, cx + bw / 2, r.bottom, 4f * d, 4f * d, fill)
            if (h.minutes > 0) c.drawText("${h.minutes}m", cx, r.bottom - bh - 5f * d, valueText)
            c.drawText(Fmt.clock(h.hourStartMs).substring(0, 2), cx, r.bottom + 15f * d, axisText)
        }
    }
}

/** A single stacked horizontal bar, e.g. soft / moderate / loud shares. */
class ShareBarView(ctx: Context, private val parts: List<Pair<Int, Int>>) : ChartView(ctx) {
    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val total = parts.sumOf { it.first }
        val h = height.toFloat()
        val rr = h / 2
        fill.color = Palette.GRID
        c.drawRoundRect(0f, 0f, width.toFloat(), h, rr, rr, fill)
        if (total == 0) return
        val save = c.save()
        val clip = Path().apply { addRoundRect(RectF(0f, 0f, width.toFloat(), h), rr, rr, Path.Direction.CW) }
        c.clipPath(clip)
        var x = 0f
        for ((count, color) in parts) {
            if (count == 0) continue
            val w = width * count.toFloat() / total
            fill.color = color
            c.drawRect(x, 0f, x + w, h, fill)
            x += w
        }
        c.restoreToCount(save)
    }
}

/** Snoring share for recent nights, oldest on the left. */
class TrendView(ctx: Context, private val nights: List<Session>) : ChartView(ctx) {
    private val valueText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textSize = 10.5f * d
        typeface = MEDIUM
        textAlign = Paint.Align.CENTER
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        if (nights.isEmpty()) return
        val r = RectF(4f * d, 18f * d, width - 4f * d, height - 22f * d)
        val maxP = max(10f, nights.maxOf { it.snoringPercent })
        val slot = r.width() / max(nights.size, 7)
        val bw = min(slot * 0.55f, 26f * d)
        c.drawLine(r.left, r.bottom, r.right, r.bottom, gridPaint)
        axisText.textAlign = Paint.Align.CENTER
        for ((i, n) in nights.withIndex()) {
            val cx = r.left + slot * (i + 0.5f)
            val p = n.snoringPercent
            val bh = max(3f * d, r.height() * p / maxP)
            fill.color = Palette.forPercent(p)
            c.drawRoundRect(cx - bw / 2, r.bottom - bh, cx + bw / 2, r.bottom, 5f * d, 5f * d, fill)
            if (i == nights.size - 1 || nights.size <= 7) c.drawText("${p.roundToInt()}%", cx, r.bottom - bh - 5f * d, valueText)
            val cal = Calendar.getInstance().apply { timeInMillis = n.startMs }
            c.drawText(cal.get(Calendar.DAY_OF_MONTH).toString(), cx, r.bottom + 15f * d, axisText)
        }
    }
}

/**
 * Snoring level through the night, like a sleep-stage chart: one row per level
 * (Loud at the top, Not snoring at the bottom). Touch and drag to read times.
 */
class LevelTimelineView(ctx: Context, private val a: NightAnalysis) : ChartView(ctx) {
    private val names = arrayOf("Not snoring", "Soft", "Moderate", "Loud")
    private val colors = intArrayOf(0xFF3A4766.toInt(), Loudness.SOFT.color, Loudness.MODERATE.color, Loudness.LOUD.color)
    private val connector = Paint().apply { color = 0x55FFFFFF; strokeWidth = d }
    private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Palette.CARD_RAISED }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Palette.TEXT
        textSize = 12f * d
        typeface = MEDIUM
    }
    private val cursor = Paint().apply { color = Palette.TEXT; strokeWidth = d }
    private var touchX = -1f

    private fun area(): RectF {
        axisText.textAlign = Paint.Align.LEFT
        val labelW = names.maxOf { axisText.measureText(it) } + 10f * d
        return RectF(labelW, 6f * d, width - 4f * d, height - 22f * d)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val st = a.stages
        val r = area()
        val rowH = r.height() / 4
        fun rowY(level: Int) = r.top + rowH * (3 - level) + rowH / 2

        axisText.textAlign = Paint.Align.LEFT
        for (lv in 0..3) {
            val y = rowY(lv)
            c.drawLine(r.left, y, r.right, y, gridPaint)
            axisText.color = if (lv == 0) Palette.MUTED else colors[lv]
            c.drawText(names[lv], 0f, y + 4f * d, axisText)
        }
        axisText.color = Palette.MUTED
        val total = st.size * 60_000L
        drawTimeAxis(c, r, a.session.startMs, total)

        val mw = r.width() / st.size
        val barH = min(rowH * 0.55f, 14f * d)
        var i = 0
        var prevLevel = -1
        while (i < st.size) {
            var j = i
            while (j + 1 < st.size && st[j + 1] == st[i]) j++
            val lv = st[i]
            val x1 = r.left + i * mw
            val x2 = r.left + (j + 1) * mw
            if (prevLevel >= 0) c.drawLine(x1, rowY(prevLevel), x1, rowY(lv), connector)
            fill.color = colors[lv]
            c.drawRoundRect(x1, rowY(lv) - barH / 2, max(x2, x1 + 2f * d), rowY(lv) + barH / 2, barH / 3, barH / 3, fill)
            prevLevel = lv
            i = j + 1
        }

        if (touchX >= 0f) {
            val x = touchX.coerceIn(r.left, r.right - 0.01f)
            val m = ((x - r.left) / mw).toInt().coerceIn(0, st.size - 1)
            c.drawLine(x, r.top, x, r.bottom, cursor)
            val t = a.session.startMs + m * 60_000L
            val text = "${Fmt.clock(t)} · ${if (st[m] == 0) "not snoring" else names[st[m]].lowercase() + " snoring"}"
            val tw = tipText.measureText(text) + 16f * d
            val left = (x - tw / 2).coerceIn(0f, width - tw)
            c.drawRoundRect(left, r.top, left + tw, r.top + 26f * d, 8f * d, 8f * d, tipBg)
            c.drawText(text, left + 8f * d, r.top + 17.5f * d, tipText)
        }
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                touchX = e.x
                invalidate()
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                touchX = -1f
                invalidate()
            }
        }
        return true
    }
}

/** Loudest moment of every minute (dB above background), as a filled line. */
class SoundLevelView(ctx: Context, private val a: NightAnalysis) : ChartView(ctx) {
    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.6f * d
        color = Palette.ACCENT
        strokeJoin = Paint.Join.ROUND
    }
    private val threshold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
        color = Palette.SNORE
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val lv = a.session.levels
        val r = RectF(30f * d, 8f * d, width - 4f * d, height - 22f * d)
        val total = max(a.session.durationMs, 60_000L)
        if (lv.isEmpty()) {
            axisText.textAlign = Paint.Align.CENTER
            c.drawText("No sound levels saved for this night", r.centerX(), r.centerY(), axisText)
            return
        }
        val top = max(30f, (lv.maxOrNull() ?: 0f) + 3f)
        fun y(v: Float) = r.bottom - (v.coerceIn(0f, top) / top) * r.height()

        axisText.textAlign = Paint.Align.RIGHT
        for (v in listOf(0, 10, 20, 30, 40)) {
            if (v > top) continue
            val yy = y(v.toFloat())
            c.drawLine(r.left, yy, r.right, yy, gridPaint)
            c.drawText(if (v == 0) "0" else "+$v", r.left - 6f * d, yy + 4f * d, axisText)
        }
        drawTimeAxis(c, r, a.session.startMs, total)

        val path = Path()
        val area = Path()
        for ((i, v) in lv.withIndex()) {
            val x = r.left + (i * 60_000L + 30_000L).toFloat() / total * r.width()
            val yy = y(v)
            if (i == 0) {
                path.moveTo(x, yy)
                area.moveTo(x, r.bottom)
            } else {
                path.lineTo(x, yy)
            }
            area.lineTo(x, yy)
            if (i == lv.size - 1) area.lineTo(x, r.bottom)
        }
        area.close()
        fill.color = alpha(Palette.ACCENT, 0x40)
        c.drawPath(area, fill)
        c.drawPath(path, line)

        val ty = y(a.session.marginDb)
        c.drawLine(r.left, ty, r.right, ty, threshold)
        axisText.textAlign = Paint.Align.RIGHT
        axisText.color = Palette.SNORE
        c.drawText("detection level", r.right - 4f * d, ty - 5f * d, axisText)
        axisText.color = Palette.MUTED
    }
}

/** Rolling graph of the last ~2 minutes of sound while recording. */
class LiveLevelView(ctx: Context) : ChartView(ctx) {
    private val size = 480
    private val values = FloatArray(size)
    private val active = BooleanArray(size)
    private var count = 0
    private var pos = 0
    var marginDb = 12f

    private val line = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f * d
        color = Palette.ACCENT
    }
    private val threshold = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = d
        color = Palette.SNORE
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(5f * d, 4f * d), 0f)
    }

    fun add(aboveDb: Float, isActive: Boolean) {
        values[pos] = aboveDb.coerceAtLeast(0f)
        active[pos] = isActive
        pos = (pos + 1) % size
        if (count < size) count++
        invalidate()
    }

    fun clear() {
        count = 0
        pos = 0
        invalidate()
    }

    override fun onDraw(c: Canvas) {
        super.onDraw(c)
        val r = RectF(0f, 4f * d, width.toFloat(), height.toFloat())
        val top = 30f
        fun y(v: Float) = r.bottom - (v.coerceIn(0f, top) / top) * r.height()
        c.drawLine(r.left, r.bottom, r.right, r.bottom, gridPaint)
        val ty = y(marginDb)
        c.drawLine(r.left, ty, r.right, ty, threshold)
        if (count < 2) return
        val step = r.width() / (size - 1)
        val path = Path()
        for (k in 0 until count) {
            val idx = (pos - count + k + size) % size
            val x = r.right - (count - 1 - k) * step
            val yy = y(values[idx])
            if (k == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
            if (active[idx]) {
                fill.color = alpha(Palette.SNORE, 0x55)
                c.drawRect(x - step, r.top, x, r.bottom, fill)
            }
        }
        c.drawPath(path, line)
    }
}
