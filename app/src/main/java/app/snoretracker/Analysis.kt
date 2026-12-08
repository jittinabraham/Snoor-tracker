package app.snoretracker

import java.util.Calendar
import kotlin.math.max
import kotlin.math.sqrt

/** A continuous stretch of snoring (snores no more than 3 minutes apart). */
class Episode(val snores: List<SnoreEvent>) {
    val startMs: Long = snores.first().startMs
    val endMs: Long = snores.last().let { it.startMs + it.durationMs }
    val durationMs: Long get() = endMs - startMs
    val loudest: SnoreEvent = snores.maxByOrNull { it.aboveFloorDb }!!
    val type: SoundType = Analysis.dominantType(snores)
    val loudness: Loudness = Loudness.of(snores.map { it.aboveFloorDb }.sorted()[snores.size / 2])

    /** Regular = breaths evenly spaced (interval spread under 35%). */
    val regular: Boolean
        get() {
            val gaps = snores.zipWithNext { a, b -> (b.startMs - a.startMs).toDouble() }.filter { it < 10_000 }
            if (gaps.size < 3) return true
            val mean = gaps.average()
            val sd = sqrt(gaps.sumOf { (it - mean) * (it - mean) } / gaps.size)
            return sd / mean < 0.35
        }

    /** Silences of 10-90 s inside the episode that ended with snoring again. */
    val pauses: List<Pause> = snores.zipWithNext().mapNotNull { (a, b) ->
        val gap = b.startMs - (a.startMs + a.durationMs)
        if (gap in Analysis.PAUSE_MIN_MS..Analysis.PAUSE_MAX_MS) Pause(a.startMs + a.durationMs, gap) else null
    }
}

class Pause(val startMs: Long, val durationMs: Long)

enum class Loudness(val title: String, val color: Int, val range: String) {
    SOFT("Soft", Palette.WARN, "under 12 dB above background"),
    MODERATE("Moderate", Palette.MODERATE, "12–20 dB above background"),
    LOUD("Loud", Palette.SNORE, "over 20 dB above background");

    companion object {
        fun of(aboveDb: Float): Loudness = when {
            aboveDb < 12f -> SOFT
            aboveDb < 20f -> MODERATE
            else -> LOUD
        }
    }
}

enum class SoundType(val title: String, val color: Int, val note: String) {
    LOW("Low rumble", 0xFF7C9CFF.toInt(), "Deep, fluttering sound. Often linked to the soft palate vibrating."),
    MID("Mid-tone", 0xFFB38CFF.toInt(), "In between. Often mixed sources, e.g. mouth breathing."),
    HIGH("High-pitched / raspy", 0xFFFF6FA8.toInt(), "Harsher sound. Often linked to the tongue base or a narrower airway.");

    companion object {
        fun of(pitchHz: Float): SoundType = when {
            pitchHz <= 0f || pitchHz < 200f -> LOW
            pitchHz < 400f -> MID
            else -> HIGH
        }
    }
}

class HourSlot(val hourStartMs: Long, val minutes: Int)

/** Everything the report shows, computed once from a session. */
class NightAnalysis(val session: Session) {
    val snores: List<SnoreEvent> = session.events.filter { it.snore }.sortedBy { it.startMs }
    val episodes: List<Episode> = Analysis.episodes(snores)
    val snoringMinutes: Int = session.snoringMinutes
    val percent: Float = session.snoringPercent
    val longest: Episode? = episodes.maxByOrNull { it.durationMs }
    val loudest: SnoreEvent? = snores.maxByOrNull { it.aboveFloorDb }
    val pauses: List<Pause> = episodes.flatMap { it.pauses }
    val pausesPerHour: Float =
        if (session.durationMs < 60_000L) 0f else pauses.size / (session.durationMs / 3_600_000f)
    val loudnessCounts: Map<Loudness, Int> = Loudness.values().associateWith { l ->
        snores.count { Loudness.of(it.aboveFloorDb) == l }
    }
    val typeCounts: Map<SoundType, Int> = SoundType.values().associateWith { t ->
        snores.count { SoundType.of(it.pitchHz) == t }
    }
    val mainType: SoundType? = if (snores.isEmpty()) null else Analysis.dominantType(snores)
    val regularEpisodes: Int = episodes.count { it.regular }
    val hours: List<HourSlot> = Analysis.hourly(session)
    val peakHour: HourSlot? = hours.filter { it.minutes > 0 }.maxByOrNull { it.minutes }

    /** Snoring level for every minute: 0 = not snoring, 1 = soft, 2 = moderate, 3 = loud. */
    val stages: IntArray = IntArray(((session.durationMs + 59_999L) / 60_000L).toInt().coerceAtLeast(1)).also { arr ->
        snores.groupBy { ((it.startMs - session.startMs) / 60_000L).toInt() }.forEach { (m, list) ->
            if (m in arr.indices && list.size >= 2) {
                val median = list.map { it.aboveFloorDb }.sorted()[list.size / 2]
                arr[m] = Loudness.of(median).ordinal + 1
            }
        }
    }

    /** Minutes spent at each level, indexed like [stages]. */
    val stageMinutes: IntArray = IntArray(4).also { out -> stages.forEach { out[it]++ } }

    fun summarySentence(): String {
        if (session.durationMs < 20 * 60_000L) return "Track at least 20 minutes for a meaningful report."
        if (snores.isEmpty()) return "No snoring was detected during ${Fmt.duration(session.durationMs)} of tracking."
        val sb = StringBuilder("You snored for about ${Fmt.minutes(snoringMinutes)}")
        if (episodes.size > 1) sb.append(" across ${episodes.size} episodes") else sb.append(" in one episode")
        peakHour?.let { sb.append(", mostly around ${Fmt.clock(it.hourStartMs)}") }
        sb.append('.')
        mainType?.let { sb.append(" Mainly ${it.title.lowercase()} snoring.") }
        return sb.toString()
    }
}

object Analysis {
    const val EPISODE_GAP_MS = 180_000L
    const val PAUSE_MIN_MS = 10_000L
    const val PAUSE_MAX_MS = 90_000L

    fun episodes(snores: List<SnoreEvent>): List<Episode> {
        val out = ArrayList<Episode>()
        var cur = ArrayList<SnoreEvent>()
        for (e in snores) {
            val last = cur.lastOrNull()
            if (last != null && e.startMs - (last.startMs + last.durationMs) > EPISODE_GAP_MS) {
                if (cur.size >= 3) out.add(Episode(cur))
                cur = ArrayList()
            }
            cur.add(e)
        }
        if (cur.size >= 3) out.add(Episode(cur))
        return out
    }

    fun dominantType(snores: List<SnoreEvent>): SoundType =
        snores.groupingBy { SoundType.of(it.pitchHz) }.eachCount().maxByOrNull { it.value }?.key ?: SoundType.LOW

    /** Minutes with snoring for each clock hour of the night. */
    fun hourly(s: Session): List<HourSlot> {
        val cal = Calendar.getInstance().apply {
            timeInMillis = s.startMs
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val snoringMinuteStarts = s.events.filter { it.snore }
            .groupBy { (it.startMs - s.startMs) / 60_000L }
            .filter { it.value.size >= 2 }
            .keys.map { s.startMs + it * 60_000L }
        val out = ArrayList<HourSlot>()
        while (cal.timeInMillis < s.endMs) {
            val from = cal.timeInMillis
            cal.add(Calendar.HOUR_OF_DAY, 1)
            val to = cal.timeInMillis
            out.add(HourSlot(from, snoringMinuteStarts.count { it in from until to }))
        }
        return out
    }
}

/** Builds a realistic made-up night so the report can be previewed before any recording. */
object SampleNight {
    fun create(baseDir: java.io.File): Session {
        val rnd = java.util.Random(42)
        val cal = Calendar.getInstance().apply {
            add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, 23)
            set(Calendar.MINUTE, 12)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        val end = start + (7 * 60 + 36) * 60_000L
        val floor = -62f
        val events = ArrayList<SnoreEvent>()

        // Occasional non-snore sounds (turning over, a car outside).
        repeat(45) {
            val t = start + (rnd.nextDouble() * (end - start)).toLong()
            events.add(SnoreEvent(t, 400L + rnd.nextInt(1500), floor + 10 + rnd.nextFloat() * 14, floor, false, null, 500f))
        }

        // (start minute after bedtime, length in minutes, typical loudness, pitch, pauses)
        val episodes = listOf(
            doubleArrayOf(38.0, 14.0, 13.0, 150.0, 0.0),
            doubleArrayOf(112.0, 31.0, 19.0, 170.0, 3.0),
            doubleArrayOf(205.0, 22.0, 23.0, 320.0, 5.0),
            doubleArrayOf(318.0, 9.0, 11.0, 140.0, 0.0),
            doubleArrayOf(372.0, 26.0, 17.0, 230.0, 1.0),
        )
        for (ep in episodes) {
            var t = start + (ep[0] * 60_000).toLong()
            val epEnd = t + (ep[1] * 60_000).toLong()
            var pausesLeft = ep[4].toInt()
            while (t < epEnd) {
                if (rnd.nextFloat() > 0.12f) {
                    val loud = (ep[2] + rnd.nextGaussian() * 3.5).toFloat().coerceIn(7f, 32f)
                    val pitch = (ep[3] + rnd.nextGaussian() * 45).toFloat().coerceAtLeast(80f)
                    events.add(SnoreEvent(t, 700L + rnd.nextInt(900), floor + loud, floor, true, null, pitch))
                }
                t += 3_600L + rnd.nextInt(1_400)
                if (pausesLeft > 0 && rnd.nextFloat() < 0.012f) {
                    t += 14_000L + rnd.nextInt(25_000)
                    pausesLeft--
                }
            }
        }
        events.sortBy { it.startMs }
        val minutes = ((end - start) / 60_000L).toInt()
        val levels = MutableList(minutes) { 2f + rnd.nextFloat() * 4f }
        for (e in events) {
            val m = ((e.startMs - start) / 60_000L).toInt()
            if (m in levels.indices) levels[m] = max(levels[m], e.aboveFloorDb)
        }
        return Session(java.io.File(baseDir, "sample"), start, end, 12f, events, levels)
    }
}
