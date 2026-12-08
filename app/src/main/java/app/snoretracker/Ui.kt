package app.snoretracker

import android.content.Context
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.widget.LinearLayout
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/** Shared colours, text styles and small building blocks for the screens. */
object Palette {
    val BG = 0xFF0B1020.toInt()
    val CARD = 0xFF151C30.toInt()
    val CARD_RAISED = 0xFF1D2640.toInt()
    val GRID = 0xFF263049.toInt()
    val TEXT = 0xFFEEF1F8.toInt()
    val MUTED = 0xFF8D97AE.toInt()
    val ACCENT = 0xFF7C9CFF.toInt()
    val SNORE = 0xFFFF7A59.toInt()
    val GOOD = 0xFF5FD39A.toInt()
    val WARN = 0xFFFFC555.toInt()
    val MODERATE = 0xFFFF9F43.toInt()

    /** Colour for a "percent of the night snoring" value. */
    fun forPercent(p: Float): Int = when {
        p < 2f -> GOOD
        p < 10f -> WARN
        p < 25f -> MODERATE
        else -> SNORE
    }

    fun verdict(p: Float, durationMs: Long): String = when {
        durationMs < 20 * 60_000L -> "Too short to judge"
        p < 2f -> "Quiet night"
        p < 10f -> "Light snoring"
        p < 25f -> "Moderate snoring"
        else -> "Heavy snoring"
    }
}

val MEDIUM: Typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
val LIGHT: Typeface = Typeface.create("sans-serif-light", Typeface.NORMAL)

fun Context.dp(v: Int): Int = (v * resources.displayMetrics.density).roundToInt()

fun Context.lp(top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) =
    LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height).apply { topMargin = dp(top) }

fun Context.label(
    s: CharSequence,
    size: Float,
    color: Int = Palette.TEXT,
    face: Typeface = Typeface.DEFAULT,
    bold: Boolean = false,
): TextView = TextView(this).apply {
    text = s
    textSize = size
    setTextColor(color)
    typeface = if (bold) Typeface.create(face, Typeface.BOLD) else face
    setLineSpacing(0f, 1.15f)
}

fun Context.rounded(color: Int, radiusDp: Int): GradientDrawable = GradientDrawable().apply {
    setColor(color)
    cornerRadius = dp(radiusDp).toFloat()
}

fun Context.card(): LinearLayout = LinearLayout(this).apply {
    orientation = LinearLayout.VERTICAL
    background = rounded(Palette.CARD, 18)
    setPadding(dp(18), dp(18), dp(18), dp(18))
}

/** Small uppercase heading used at the top of cards. */
fun Context.overline(s: String): TextView = label(s.uppercase(Locale.getDefault()), 11f, Palette.MUTED, MEDIUM).apply {
    letterSpacing = 0.12f
}

/** A tile with a big number, e.g. "46 min / Snoring time". */
fun Context.statTile(value: String, caption: String, sub: String?, color: Int): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(Palette.CARD, 16)
        setPadding(dp(16), dp(14), dp(16), dp(14))
        addView(label(caption, 12f, Palette.MUTED, MEDIUM))
        addView(label(value, 24f, color, MEDIUM), lp(top = 4))
        if (sub != null) addView(label(sub, 12f, Palette.MUTED), lp(top = 2))
    }

/** Two views side by side with equal width. */
fun Context.row2(a: android.view.View, b: android.view.View, gapDp: Int = 10): LinearLayout =
    LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(a, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f))
        addView(b, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f).apply {
            leftMargin = dp(gapDp)
        })
    }

fun Context.pill(text: String, color: Int): TextView = label(text, 12f, color, MEDIUM).apply {
    background = rounded((color and 0x00FFFFFF) or 0x26000000, 20)
    setPadding(dp(10), dp(4), dp(10), dp(4))
    gravity = Gravity.CENTER
}

object Fmt {
    fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))
    fun day(ms: Long): String = SimpleDateFormat("EEEE, d MMMM", Locale.getDefault()).format(Date(ms))
    fun shortDay(ms: Long): String = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(ms))

    fun duration(ms: Long): String {
        val totalMin = ms / 60_000L
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }

    fun minutes(min: Int): String = if (min >= 60) "${min / 60}h ${min % 60}m" else "$min min"
}
