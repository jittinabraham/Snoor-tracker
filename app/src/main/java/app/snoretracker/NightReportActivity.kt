package app.snoretracker

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.media.MediaPlayer
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/** The morning report for one night. */
class NightReportActivity : Activity() {

    companion object {
        private const val EXTRA_DIR = "dir"
        private const val EXTRA_SAMPLE = "sample"

        fun open(ctx: Context, s: Session) =
            ctx.startActivity(Intent(ctx, NightReportActivity::class.java).putExtra(EXTRA_DIR, s.dir.absolutePath))

        fun openSample(ctx: Context) =
            ctx.startActivity(Intent(ctx, NightReportActivity::class.java).putExtra(EXTRA_SAMPLE, true))
    }

    private var player: MediaPlayer? = null
    private var sample = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.statusBarColor = Palette.BG
        window.navigationBarColor = Palette.BG
        sample = intent.getBooleanExtra(EXTRA_SAMPLE, false)
        val session = if (sample) {
            SampleNight.create(filesDir)
        } else {
            intent.getStringExtra(EXTRA_DIR)?.let { SessionStore.load(File(it)) }
        }
        if (session == null) {
            finish()
            return
        }
        setContentView(build(NightAnalysis(session)))
    }

    override fun onDestroy() {
        player?.release()
        player = null
        super.onDestroy()
    }

    private fun build(a: NightAnalysis): View {
        val s = a.session
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(12), dp(16), dp(40))
        }

        // Top bar
        root.addView(label("‹  Nights", 15f, Palette.ACCENT, MEDIUM).apply {
            setPadding(0, dp(10), dp(20), dp(10))
            setOnClickListener { finish() }
        })
        if (sample) {
            root.addView(pill("SAMPLE DATA – this is what a real night will look like", Palette.ACCENT), lp(top = 4))
        }
        root.addView(label(Fmt.day(s.startMs), 26f, Palette.TEXT, MEDIUM), lp(top = 8))
        root.addView(
            label("${Fmt.clock(s.startMs)} → ${Fmt.clock(s.endMs)}   ·   ${Fmt.duration(s.durationMs)} tracked", 14f, Palette.MUTED),
            lp(top = 2)
        )

        // Hero: score ring + verdict
        val color = Palette.forPercent(a.percent)
        val hero = card().apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        hero.addView(ScoreRingView(this, a.percent, color), LinearLayout.LayoutParams(dp(118), dp(118)))
        val heroText = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        heroText.addView(label(Palette.verdict(a.percent, s.durationMs), 21f, color, MEDIUM))
        heroText.addView(label(a.summarySentence(), 14f, Palette.TEXT), lp(top = 6))
        hero.addView(heroText, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            leftMargin = dp(16)
        })
        root.addView(hero, lp(top = 16))

        // Key numbers
        val longest = a.longest
        val loudest = a.loudest
        root.addView(
            row2(
                statTile(Fmt.minutes(a.snoringMinutes), "Snoring time", "of ${Fmt.duration(s.durationMs)}", Palette.TEXT),
                statTile(a.snores.size.toString(), "Snores", "${a.episodes.size} episodes", Palette.TEXT),
            ),
            lp(top = 10)
        )
        root.addView(
            row2(
                statTile(
                    if (longest == null) "–" else Fmt.minutes((longest.durationMs / 60_000L).toInt().coerceAtLeast(1)),
                    "Longest episode",
                    longest?.let { "from ${Fmt.clock(it.startMs)}" },
                    Palette.TEXT
                ),
                statTile(
                    if (loudest == null) "–" else "+${loudest.aboveFloorDb.roundToInt()} dB",
                    "Loudest snore",
                    loudest?.let { "at ${Fmt.clock(it.startMs)}" },
                    loudest?.let { Loudness.of(it.aboveFloorDb).color } ?: Palette.TEXT
                ),
            ),
            lp(top = 10)
        )

        // 1. Snoring level through the night
        val levels = section(root, "Snoring level through the night", "Touch and drag across the chart to see the time.")
        levels.addView(LevelTimelineView(this, a), lp(top = 12, height = dp(170)))
        val names = arrayOf("Not snoring", "Soft", "Moderate", "Loud")
        val colors = intArrayOf(0xFF3A4766.toInt(), Loudness.SOFT.color, Loudness.MODERATE.color, Loudness.LOUD.color)
        val totalMin = a.stages.size.coerceAtLeast(1)
        for (lv in 3 downTo 0) {
            val m = a.stageMinutes[lv]
            levels.addView(
                legendRow(colors[lv], names[lv], Fmt.minutes(m), "${(m * 100f / totalMin).roundToInt()}%"),
                lp(top = if (lv == 3) 12 else 6)
            )
        }

        // 2. Snores over time
        val over = section(root, "Snores over time", "Bars = snores per few minutes, coloured by loudness. Shaded = snoring episode. ▲ = possible breathing pause.")
        over.addView(NightChartView(this, a), lp(top = 12, height = dp(180)))

        // 3. Sound level
        val sound = section(root, "How loud the room was", "Loudest moment of each minute, in dB above your room's normal background noise.")
        sound.addView(SoundLevelView(this, a), lp(top = 12, height = dp(160)))

        // 4. Type of snoring
        val type = section(root, "Type of snoring", "Based on the pitch of each snore.")
        val typeTotal = a.snores.size.coerceAtLeast(1)
        type.addView(ShareBarView(this, SoundType.values().map { (a.typeCounts[it] ?: 0) to it.color }), lp(top = 12, height = dp(12)))
        for (t in SoundType.values()) {
            val n = a.typeCounts[t] ?: 0
            type.addView(legendRow(t.color, t.title, "$n", "${(n * 100f / typeTotal).roundToInt()}%"), lp(top = 10))
            type.addView(label(t.note, 12f, Palette.MUTED).apply { setPadding(dp(20), 0, 0, 0) }, lp(top = 1))
        }
        type.addView(label("Each snore by loudness (dot colour = type)", 12f, Palette.MUTED, MEDIUM), lp(top = 16))
        type.addView(LoudnessScatterView(this, a), lp(top = 8, height = dp(170)))

        // 5. Loudness classes
        val loud = section(root, "Loudness", "Compared with your room's background noise.")
        loud.addView(ShareBarView(this, Loudness.values().map { (a.loudnessCounts[it] ?: 0) to it.color }), lp(top = 12, height = dp(12)))
        for (l in Loudness.values()) {
            val n = a.loudnessCounts[l] ?: 0
            loud.addView(legendRow(l.color, "${l.title}  ·  ${l.range}", "$n", "${(n * 100f / typeTotal).roundToInt()}%"), lp(top = 10))
        }

        // 6. By hour
        val hours = section(root, "Snoring minutes per hour", null)
        hours.addView(HourBarsView(this, a), lp(top = 12, height = dp(150)))

        // 7. Breathing pattern
        val breath = section(root, "Breathing pattern", null)
        breath.addView(
            legendRow(
                Palette.ACCENT, "Regular rhythm",
                "${a.regularEpisodes} of ${a.episodes.size}", "episodes"
            ),
            lp(top = 10)
        )
        val pauseColor = if (a.pausesPerHour >= 5f) Palette.SNORE else Palette.GOOD
        breath.addView(
            legendRow(
                pauseColor, "Possible breathing pauses",
                "${a.pauses.size}", String.format(Locale.getDefault(), "%.1f / hour", a.pausesPerHour)
            ),
            lp(top = 8)
        )
        val pauseNote = if (a.pausesPerHour >= 5f)
            "Several silences of 10–90 seconds happened in the middle of snoring. Frequent pauses with loud snoring can be a sign of sleep apnea – consider talking to a doctor."
        else
            "A possible pause is a 10–90 second silence in the middle of a snoring episode."
        breath.addView(label(pauseNote, 12f, Palette.MUTED), lp(top = 8))

        // 8. Episodes
        val eps = section(root, "Snoring episodes", if (a.episodes.isEmpty()) "No snoring episodes this night." else "Tap ▶ to hear the loudest snore of an episode.")
        for (ep in a.episodes) eps.addView(episodeRow(s, ep), lp(top = 10))

        // 9. Other sounds
        val others = s.events.filter { !it.snore && it.clip != null && File(s.dir, it.clip!!).exists() }
            .sortedByDescending { it.aboveFloorDb }.take(4).sortedBy { it.startMs }
        if (others.isNotEmpty()) {
            val o = section(root, "Other sounds", "Sounds that were heard but not counted as snoring.")
            for (e in others) {
                o.addView(
                    clipRow("${Fmt.clock(e.startMs)}", "+${e.aboveFloorDb.roundToInt()} dB", File(s.dir, e.clip!!)),
                    lp(top = 8)
                )
            }
        }

        if (!sample) {
            root.addView(label("Delete this night", 14f, Palette.SNORE, MEDIUM).apply {
                gravity = Gravity.CENTER
                setPadding(0, dp(14), 0, dp(14))
                setOnClickListener {
                    AlertDialog.Builder(this@NightReportActivity)
                        .setMessage("Delete this night and its recordings?")
                        .setPositiveButton("Delete") { _, _ ->
                            SessionStore.delete(s)
                            finish()
                        }
                        .setNegativeButton("Cancel", null)
                        .show()
                }
            }, lp(top = 20))
        }
        root.addView(
            label("Snore Tracker is a self-check, not a medical device.", 12f, Palette.MUTED).apply { gravity = Gravity.CENTER },
            lp(top = 8)
        )

        return ScrollView(this).apply {
            setBackgroundColor(Palette.BG)
            addView(root)
        }
    }

    private fun section(root: LinearLayout, title: String, hint: String?): LinearLayout {
        val c = card()
        c.addView(overline(title))
        if (hint != null) c.addView(label(hint, 12f, Palette.MUTED), lp(top = 4))
        root.addView(c, lp(top = 14))
        return c
    }

    private fun dot(color: Int): View = View(this).apply {
        background = rounded(color, 5)
    }

    private fun legendRow(color: Int, name: String, value: String, sub: String): LinearLayout =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(dot(color), LinearLayout.LayoutParams(dp(10), dp(10)).apply { rightMargin = dp(10) })
            addView(label(name, 14f, Palette.TEXT), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(label(value, 14f, Palette.TEXT, MEDIUM))
            addView(label(sub, 12f, Palette.MUTED).apply { gravity = Gravity.END }, LinearLayout.LayoutParams(dp(64), LinearLayout.LayoutParams.WRAP_CONTENT))
        }

    private fun episodeRow(s: Session, ep: Episode): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Palette.CARD_RAISED, 12)
            setPadding(dp(14), dp(12), dp(10), dp(12))
        }
        row.addView(View(this).apply { background = rounded(ep.loudness.color, 2) }, LinearLayout.LayoutParams(dp(4), dp(40)).apply {
            rightMargin = dp(12)
        })
        val text = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        text.addView(label("${Fmt.clock(ep.startMs)} – ${Fmt.clock(ep.endMs)}", 15f, Palette.TEXT, MEDIUM))
        val mins = (ep.durationMs / 60_000L).toInt().coerceAtLeast(1)
        text.addView(
            label(
                "${Fmt.minutes(mins)} · ${ep.snores.size} snores · ${ep.loudness.title.lowercase()} · " +
                    "${ep.type.title.lowercase()} · ${if (ep.regular) "regular" else "irregular"}" +
                    if (ep.pauses.isNotEmpty()) " · ${ep.pauses.size} pause${if (ep.pauses.size > 1) "s" else ""}" else "",
                12f, Palette.MUTED
            ),
            lp(top = 2)
        )
        row.addView(text, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))

        val clip = ep.snores.filter { it.clip != null && File(s.dir, it.clip!!).exists() }.maxByOrNull { it.aboveFloorDb }
        if (clip != null) row.addView(playButton(File(s.dir, clip.clip!!)))
        return row
    }

    private fun clipRow(title: String, sub: String, file: File): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Palette.CARD_RAISED, 12)
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }
        row.addView(label(title, 15f, Palette.TEXT, MEDIUM), LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
        row.addView(label(sub, 13f, Palette.MUTED).apply { setPadding(0, 0, dp(10), 0) })
        row.addView(playButton(file))
        return row
    }

    private fun playButton(file: File): TextView = label("▶", 15f, Palette.BG, MEDIUM).apply {
        gravity = Gravity.CENTER
        background = rounded(Palette.ACCENT, 18)
        layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
        setOnClickListener { play(file) }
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
}
