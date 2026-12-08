package app.snoretracker

import android.Manifest
import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.MediaPlayer
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

class MainActivity : Activity() {

    companion object {
        val BG = 0xFF0E1320.toInt()
        val CARD = 0xFF182035.toInt()
        val TEXT = 0xFFE8ECF5.toInt()
        val MUTED = 0xFF8C96AD.toInt()
        val ACCENT = 0xFF7C9CFF.toInt()
        val SNORE = 0xFFFF8A65.toInt()
        val GOOD = 0xFF7BD88F.toInt()
        val WARN = 0xFFFFC857.toInt()
        private const val REQ_PERMS = 7
        private const val PREF_MARGIN = "margin_db"
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusText: TextView
    private lateinit var levelBar: ProgressBar
    private lateinit var liveText: TextView
    private lateinit var startButton: Button
    private lateinit var sensText: TextView
    private lateinit var historyBox: LinearLayout
    private var wasRunning = false
    private var selected: File? = null
    private var player: MediaPlayer? = null
    private val prefs by lazy { getSharedPreferences("settings", MODE_PRIVATE) }

    private val ticker = object : Runnable {
        override fun run() {
            refreshLive()
            handler.postDelayed(this, 250)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        LiveState.marginDb = prefs.getFloat(PREF_MARGIN, 12f)
        window.statusBarColor = BG
        window.navigationBarColor = BG
        setContentView(buildUi())
    }

    override fun onResume() {
        super.onResume()
        wasRunning = LiveState.running
        refreshHistory()
        handler.post(ticker)
    }

    override fun onPause() {
        handler.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    // ---------- UI ----------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(28), dp(20), dp(40))
        }
        root.addView(label("Snore Tracker", 28f, TEXT, bold = true))
        root.addView(
            label("Put your phone near your pillow, plugged in, and tap Start when you go to bed.", 14f, MUTED),
            lp(top = 4)
        )

        val card = card()
        statusText = label("Not listening", 18f, TEXT, bold = true)
        card.addView(statusText)
        levelBar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            progressTintList = ColorStateList.valueOf(ACCENT)
            progressBackgroundTintList = ColorStateList.valueOf(0xFF2A3350.toInt())
        }
        card.addView(levelBar, lp(top = 12, height = dp(10)))
        liveText = label("", 14f, MUTED)
        card.addView(liveText, lp(top = 8))

        startButton = Button(this).apply {
            textSize = 17f
            isAllCaps = false
            setTextColor(BG)
            setOnClickListener { toggle() }
        }
        card.addView(startButton, lp(top = 16, height = dp(56)))

        sensText = label("", 14f, TEXT)
        card.addView(sensText, lp(top = 18))
        val seek = SeekBar(this).apply {
            max = 14
            progress = (20f - LiveState.marginDb).roundToInt().coerceIn(0, 14)
            progressTintList = ColorStateList.valueOf(ACCENT)
            thumbTintList = ColorStateList.valueOf(ACCENT)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, p: Int, fromUser: Boolean) {
                    LiveState.marginDb = 20f - p
                    prefs.edit().putFloat(PREF_MARGIN, LiveState.marginDb).apply()
                    updateSensitivityText()
                }
                override fun onStartTrackingTouch(sb: SeekBar) {}
                override fun onStopTrackingTouch(sb: SeekBar) {}
            })
        }
        card.addView(seek, lp(top = 4))
        card.addView(
            label("Raise it if quiet snoring is missed. Lower it if a fan, pet or partner causes false hits.", 12f, MUTED)
        )
        updateSensitivityText()
        root.addView(card, lp(top = 20))

        root.addView(label("Your nights", 20f, TEXT, bold = true), lp(top = 28))
        historyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyBox, lp(top = 4))

        root.addView(
            label(
                "Snore Tracker is a self-check, not a medical device. If you snore loudly most nights, " +
                    "gasp or choke in your sleep, or feel very tired by day, talk to a doctor about sleep apnea.",
                12f, MUTED
            ),
            lp(top = 24)
        )

        return ScrollView(this).apply {
            setBackgroundColor(BG)
            addView(root)
        }
    }

    private fun updateSensitivityText() {
        val m = LiveState.marginDb.roundToInt()
        val word = when {
            m <= 9 -> "High"
            m <= 14 -> "Medium"
            else -> "Low"
        }
        sensText.text = "Sensitivity: $word (sounds $m dB above the room's background)"
    }

    private fun refreshLive() {
        val running = LiveState.running
        startButton.text = if (running) "Stop & see results" else "Start sleep tracking"
        startButton.background = rounded(if (running) SNORE else ACCENT, 14)

        if (running) {
            val start = LiveState.startMs
            val elapsed = if (start == 0L) 0L else System.currentTimeMillis() - start
            statusText.text = if (LiveState.active) "Listening… sound detected" else "Listening…"
            val above = LiveState.levelDb - LiveState.floorDb
            levelBar.progress = (above / 30f * 100f).roundToInt().coerceIn(0, 100)
            levelBar.progressTintList = ColorStateList.valueOf(if (LiveState.active) SNORE else ACCENT)
            val last = LiveState.lastSnoreMs
            val lastTxt = if (last > 0) "\nLast snore: ${clock(last)}" else ""
            liveText.text = "Tracking for ${duration(elapsed)}\n" +
                "Snores: ${LiveState.snores}   ·   Sounds heard: ${LiveState.sounds}$lastTxt"
        } else {
            statusText.text = LiveState.error?.let { "Stopped: $it" } ?: "Not listening"
            levelBar.progress = 0
            liveText.text = ""
        }

        if (wasRunning && !running) refreshHistory(selectNewest = true)
        wasRunning = running
    }

    private fun refreshHistory(selectNewest: Boolean = false) {
        val sessions = SessionStore.list(this).filter {
            !(LiveState.running && it.startMs == LiveState.startMs)
        }
        if (selectNewest) selected = sessions.firstOrNull()?.dir
        historyBox.removeAllViews()
        if (sessions.isEmpty()) {
            historyBox.addView(label("No nights recorded yet.", 14f, MUTED), lp(top = 8))
            return
        }
        for (s in sessions) {
            val row = card()
            row.addView(label(nightTitle(s), 16f, TEXT, bold = true))
            row.addView(
                label(
                    "${s.snoreCount} snores · about ${s.snoringMinutes} min of snoring · ${duration(s.durationMs)} tracked",
                    13f, MUTED
                ),
                lp(top = 2)
            )
            row.setOnClickListener {
                selected = if (selected == s.dir) null else s.dir
                refreshHistory()
            }
            if (s.dir == selected) row.addView(detail(s))
            historyBox.addView(row, lp(top = 10))
        }
    }

    private fun detail(s: Session): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            isClickable = true  // taps inside the details don't collapse the card
        }
        val (verdictText, verdictColor) = verdict(s)
        box.addView(label(verdictText, 20f, verdictColor, bold = true), lp(top = 14))

        val pct = String.format(Locale.getDefault(), "%.0f", s.snoringPercent)
        val loud = s.loudestAboveFloor.roundToInt()
        val stats = buildString {
            append("Snoring in about $pct% of the night (${s.snoringMinutes} min)\n")
            append("${s.snoreCount} snores, ${s.events.size} sounds heard in total")
            if (s.snoreCount > 0) append("\nLoudest snore: $loud dB above room background")
        }
        box.addView(label(stats, 14f, TEXT), lp(top = 4))

        box.addView(label("Snores through the night", 13f, MUTED), lp(top = 14))
        box.addView(TimelineView(this, s), lp(top = 6, height = dp(130)))

        val clipEvents = s.events.filter { it.clip != null && File(s.dir, it.clip!!).exists() }
        if (clipEvents.isNotEmpty()) {
            box.addView(label("Listen back", 13f, MUTED), lp(top = 16))
            val picks = clipEvents.sortedWith(
                compareByDescending<SnoreEvent> { it.snore }.thenByDescending { it.aboveFloorDb }
            ).take(8).sortedBy { it.startMs }
            for (e in picks) {
                val kind = if (e.snore) "Snore" else "Other sound"
                val b = smallButton("▶  ${clock(e.startMs)}  ·  $kind  ·  +${e.aboveFloorDb.roundToInt()} dB")
                b.setOnClickListener { play(File(s.dir, e.clip!!)) }
                box.addView(b, lp(top = 6))
            }
        }

        val del = smallButton("Delete this night")
        del.setTextColor(SNORE)
        del.setOnClickListener {
            AlertDialog.Builder(this)
                .setMessage("Delete this night and its recordings?")
                .setPositiveButton("Delete") { _, _ ->
                    SessionStore.delete(s)
                    selected = null
                    refreshHistory()
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
        box.addView(del, lp(top = 16))
        return box
    }

    private fun verdict(s: Session): Pair<String, Int> = when {
        s.durationMs < 20 * 60_000L -> "Too short to judge" to MUTED
        s.snoringPercent < 2f -> "Little or no snoring" to GOOD
        s.snoringPercent < 15f -> "Some snoring" to WARN
        else -> "Frequent snoring" to SNORE
    }

    // ---------- actions ----------

    private fun toggle() {
        if (LiveState.running) {
            startService(Intent(this, SnoreService::class.java).setAction(SnoreService.ACTION_STOP))
            return
        }
        val needed = mutableListOf<String>()
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            needed += Manifest.permission.RECORD_AUDIO
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            needed += Manifest.permission.POST_NOTIFICATIONS
        }
        if (needed.isNotEmpty()) {
            requestPermissions(needed.toTypedArray(), REQ_PERMS)
            return
        }
        startTracking()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode != REQ_PERMS) return
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startTracking()
        } else {
            Toast.makeText(this, "The microphone is needed to hear snoring.", Toast.LENGTH_LONG).show()
        }
    }

    private fun startTracking() {
        LiveState.error = null
        LiveState.startMs = 0L
        LiveState.snores = 0
        LiveState.sounds = 0
        LiveState.lastSnoreMs = 0L
        LiveState.running = true
        startForegroundService(Intent(this, SnoreService::class.java).setAction(SnoreService.ACTION_START))
    }

    private fun play(file: File) {
        try {
            player?.release()
            player = MediaPlayer().apply {
                setDataSource(file.absolutePath)
                setOnCompletionListener {
                    it.release()
                    if (player === it) player = null
                }
                prepare()
                start()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "Could not play this clip.", Toast.LENGTH_SHORT).show()
        }
    }

    // ---------- helpers ----------

    private fun dp(v: Int) = (v * resources.displayMetrics.density).roundToInt()

    private fun lp(top: Int = 0, height: Int = LinearLayout.LayoutParams.WRAP_CONTENT) =
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, height).apply { topMargin = dp(top) }

    private fun label(s: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = s
        textSize = size
        setTextColor(color)
        setLineSpacing(0f, 1.15f)
        if (bold) setTypeface(typeface, Typeface.BOLD)
    }

    private fun rounded(color: Int, radiusDp: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(radiusDp).toFloat()
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = rounded(CARD, 16)
        setPadding(dp(16), dp(16), dp(16), dp(16))
    }

    private fun smallButton(s: String) = Button(this).apply {
        text = s
        isAllCaps = false
        textSize = 14f
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        setTextColor(TEXT)
        background = rounded(0xFF232C47.toInt(), 10)
        setPadding(dp(14), dp(10), dp(14), dp(10))
    }

    private fun clock(ms: Long): String = SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(ms))

    private fun nightTitle(s: Session): String {
        val day = SimpleDateFormat("EEE d MMM", Locale.getDefault()).format(Date(s.startMs))
        return "$day  ·  ${clock(s.startMs)}–${clock(s.endMs)}"
    }

    private fun duration(ms: Long): String {
        val totalMin = ms / 60_000L
        val h = totalMin / 60
        val m = totalMin % 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
    }
}
