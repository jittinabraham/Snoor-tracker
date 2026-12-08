package app.snoretracker

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import kotlin.math.roundToInt

class MainActivity : Activity() {

    companion object {
        private const val REQ_PERMS = 7
        private const val PREF_MARGIN = "margin_db"
    }

    private val handler = Handler(Looper.getMainLooper())
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var liveGraph: LiveLevelView
    private lateinit var liveStats: TextView
    private lateinit var startButton: TextView
    private lateinit var sensText: TextView
    private lateinit var lastNightBox: LinearLayout
    private lateinit var historyBox: LinearLayout
    private var wasRunning = false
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
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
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

    // ---------- UI ----------

    private fun buildUi(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(28), dp(16), dp(40))
        }
        root.addView(label("Snore Tracker", 28f, Palette.TEXT, MEDIUM))
        root.addView(label(Fmt.day(System.currentTimeMillis()), 14f, Palette.MUTED), lp(top = 2))

        // Tracking card
        val track = card()
        val statusRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        statusDot = View(this).apply { background = rounded(Palette.MUTED, 5) }
        statusRow.addView(statusDot, LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) })
        statusText = label("Ready", 17f, Palette.TEXT, MEDIUM)
        statusRow.addView(statusText)
        track.addView(statusRow)

        track.addView(overline("Live sound"), lp(top = 14))
        liveGraph = LiveLevelView(this)
        track.addView(liveGraph, lp(top = 6, height = dp(70)))
        liveStats = label("Put your phone near your pillow, plugged in, and tap Start when you go to bed.", 13f, Palette.MUTED)
        track.addView(liveStats, lp(top = 8))

        startButton = label("", 17f, Palette.BG, MEDIUM).apply {
            gravity = Gravity.CENTER
            setOnClickListener { toggle() }
        }
        track.addView(startButton, lp(top = 16, height = dp(54)))

        sensText = label("", 13f, Palette.TEXT)
        track.addView(sensText, lp(top = 16))
        val seek = SeekBar(this).apply {
            max = 14
            progress = (20f - LiveState.marginDb).roundToInt().coerceIn(0, 14)
            progressTintList = ColorStateList.valueOf(Palette.ACCENT)
            thumbTintList = ColorStateList.valueOf(Palette.ACCENT)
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
        track.addView(seek, lp(top = 2))
        updateSensitivityText()
        root.addView(track, lp(top = 18))

        lastNightBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(lastNightBox)

        historyBox = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(historyBox)

        root.addView(label("See a sample report  ›", 14f, Palette.ACCENT, MEDIUM).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { NightReportActivity.openSample(this@MainActivity) }
        }, lp(top = 16))

        root.addView(
            label(
                "Snore Tracker is a self-check, not a medical device. If you snore loudly most nights, " +
                    "gasp or choke in your sleep, or feel very tired by day, talk to a doctor about sleep apnea.",
                12f, Palette.MUTED
            ),
            lp(top = 8)
        )

        return ScrollView(this).apply {
            setBackgroundColor(Palette.BG)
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
        sensText.text = "Sensitivity: $word  ·  counts sounds $m dB above the background"
        if (::liveGraph.isInitialized) liveGraph.marginDb = LiveState.marginDb
    }

    private fun refreshLive() {
        val running = LiveState.running
        startButton.text = if (running) "Stop & see report" else "Start sleep tracking"
        startButton.background = rounded(if (running) Palette.SNORE else Palette.ACCENT, 16)

        if (running) {
            val start = LiveState.startMs
            val elapsed = if (start == 0L) 0L else System.currentTimeMillis() - start
            val snoringNow = LiveState.active
            statusDot.background = rounded(if (snoringNow) Palette.SNORE else Palette.GOOD, 5)
            statusText.text = if (snoringNow) "Recording · sound detected" else "Recording"
            liveGraph.add(LiveState.levelDb - LiveState.floorDb, snoringNow)
            val last = LiveState.lastSnoreMs
            liveStats.text = "Tracking for ${Fmt.duration(elapsed)}   ·   ${LiveState.snores} snores" +
                (if (last > 0) "   ·   last at ${Fmt.clock(last)}" else "") +
                "\nYou can turn the screen off. The full report is ready when you tap Stop."
        } else {
            statusDot.background = rounded(Palette.MUTED, 5)
            statusText.text = LiveState.error?.let { "Stopped: $it" } ?: "Ready"
            if (wasRunning) liveGraph.clear()
        }

        if (wasRunning && !running) {
            val nights = refreshHistory()
            nights.firstOrNull()?.let { NightReportActivity.open(this, it) }
        }
        wasRunning = running
    }

    /** Rebuilds the last-night card, trend and list. Returns the nights, newest first. */
    private fun refreshHistory(): List<Session> {
        val nights = SessionStore.list(this).filter { !(LiveState.running && it.startMs == LiveState.startMs) }
        lastNightBox.removeAllViews()
        historyBox.removeAllViews()
        if (nights.isEmpty()) {
            val empty = card()
            empty.addView(overline("Your nights"))
            empty.addView(label("No nights recorded yet. Your first report will appear here the morning after.", 14f, Palette.MUTED), lp(top = 6))
            historyBox.addView(empty, lp(top = 14))
            return nights
        }

        // Last night summary
        val last = nights.first()
        val a = NightAnalysis(last)
        val color = Palette.forPercent(a.percent)
        val c = card()
        c.addView(overline("Last night · ${Fmt.shortDay(last.startMs)}"))
        val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        row.addView(ScoreRingView(this, a.percent, color, big = false), LinearLayout.LayoutParams(dp(76), dp(76)))
        val txt = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        txt.addView(label(Palette.verdict(a.percent, last.durationMs), 19f, color, MEDIUM))
        txt.addView(
            label("${Fmt.minutes(a.snoringMinutes)} snoring · ${a.snores.size} snores · ${Fmt.duration(last.durationMs)} tracked", 13f, Palette.MUTED),
            lp(top = 2)
        )
        row.addView(txt, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply { leftMargin = dp(14) })
        c.addView(row, lp(top = 10))
        c.addView(LevelTimelineView(this, a), lp(top = 12, height = dp(120)))
        c.addView(label("Open full report  ›", 14f, Palette.ACCENT, MEDIUM), lp(top = 10))
        c.setOnClickListener { NightReportActivity.open(this, last) }
        lastNightBox.addView(c, lp(top = 14))

        // Trend
        if (nights.size >= 2) {
            val t = card()
            t.addView(overline("Trend · % of night snoring"))
            t.addView(TrendView(this, nights.take(14).reversed()), lp(top = 8, height = dp(130)))
            historyBox.addView(t, lp(top = 14))
        }

        // All nights
        val list = card()
        list.addView(overline("All nights"))
        for ((i, s) in nights.withIndex()) {
            val p = s.snoringPercent
            val r = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(12), 0, dp(12))
                setOnClickListener { NightReportActivity.open(this@MainActivity, s) }
            }
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            col.addView(label(Fmt.shortDay(s.startMs), 15f, Palette.TEXT, MEDIUM))
            col.addView(
                label("${Fmt.clock(s.startMs)}–${Fmt.clock(s.endMs)} · ${Fmt.minutes(s.snoringMinutes)} snoring", 12f, Palette.MUTED),
                lp(top = 1)
            )
            r.addView(col, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            r.addView(pill("${p.roundToInt()}%", Palette.forPercent(p)))
            r.addView(label("  ›", 18f, Palette.MUTED))
            if (i > 0) list.addView(View(this).apply { setBackgroundColor(Palette.GRID) }, lp(height = 1))
            list.addView(r)
        }
        historyBox.addView(list, lp(top = 14))
        return nights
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
        liveGraph.clear()
        startForegroundService(Intent(this, SnoreService::class.java).setAction(SnoreService.ACTION_START))
    }
}
