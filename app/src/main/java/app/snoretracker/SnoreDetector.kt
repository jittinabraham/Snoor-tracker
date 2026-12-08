package app.snoretracker

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** One loud, low-pitched sound. [snore] becomes true once it is part of a rhythmic series. */
class SnoreEvent(
    val startMs: Long,
    var durationMs: Long,
    var peakDb: Float,
    var floorDb: Float,
    var snore: Boolean = false,
    var clip: String? = null,
    /** Energy-weighted spectral centre (45-1000 Hz) of the sound: low = rumble, high = raspy. */
    var pitchHz: Float = 0f,
) {
    /** How much louder than the room's background noise the sound was, in dB. */
    val aboveFloorDb: Float get() = peakDb - floorDb
}

/**
 * Finds snoring in a stream of 16-bit mono audio.
 *
 * 1. Every frame (64 ms) it measures loudness and how much of the energy sits in the
 *    low band (45-500 Hz), where snoring lives. Speech, hiss and clicks are higher-pitched.
 * 2. It tracks the room's background level, so a fan or traffic hum is ignored.
 * 3. A run of loud, low-pitched frames lasting 0.3-3.5 s is a candidate sound.
 * 4. Candidates that repeat with a breathing rhythm (1.5-12 s apart, 3+ within a minute)
 *    are counted as snores.
 */
class SnoreDetector(private val sampleRate: Int = SAMPLE_RATE) {

    companion object {
        const val SAMPLE_RATE = 16000
        const val FRAME = 1024
        private const val MIN_EVENT_MS = 300L
        private const val MAX_EVENT_MS = 3500L
        private const val MAX_GAP_FRAMES = 2
        private const val LOW_RATIO = 0.55f
        private const val CONFIRM_WINDOW_MS = 60_000L
        private const val MIN_INTERVAL_MS = 1_500L
        private const val MAX_INTERVAL_MS = 12_000L
    }

    /** dB above the background a sound must reach. Lower = more sensitive. */
    @Volatile var marginDb = 12f

    val events = ArrayList<SnoreEvent>()
    var snoreCount = 0
        private set
    var lastSnoreMs = 0L
        private set
    var levelDb = -90f
        private set
    var floorDb = Float.NaN
        private set
    var active = false
        private set

    private val frameMs = FRAME * 1000L / sampleRate
    private val re = DoubleArray(FRAME)
    private val im = DoubleArray(FRAME)
    private val window = DoubleArray(FRAME) { 0.5 - 0.5 * cos(2.0 * PI * it / (FRAME - 1)) }
    private val binHz = sampleRate.toDouble() / FRAME
    private val lowStart = ceil(45.0 / binHz).toInt()
    private val lowEnd = (500.0 / binHz).toInt()
    private val highEnd = min((4000.0 / binHz).toInt(), FRAME / 2)
    private val pitchEnd = min((1000.0 / binHz).toInt(), FRAME / 2)

    private var curStart = -1L
    private var curEnd = 0L
    private var curPeak = -90f
    private var curFloor = 0f
    private var gap = 0
    private var curPitchSum = 0.0
    private var curPitchWeight = 0.0

    /** Feed exactly [FRAME] samples. Returns a sound that just ended, if any. */
    fun process(frame: ShortArray, frameStartMs: Long): SnoreEvent? {
        var sumSq = 0.0
        for (i in 0 until FRAME) {
            val v = frame[i].toDouble()
            sumSq += v * v
            re[i] = v * window[i]
            im[i] = 0.0
        }
        val rms = sqrt(sumSq / FRAME)
        val db = (20.0 * log10(rms / 32768.0 + 1e-9)).toFloat()

        fft(re, im)
        var low = 0.0
        var total = 1e-12
        var centroidNum = 0.0
        var centroidDen = 1e-12
        for (k in lowStart..highEnd) {
            val p = re[k] * re[k] + im[k] * im[k]
            total += p
            if (k <= lowEnd) low += p
            if (k <= pitchEnd) {
                centroidNum += k * binHz * p
                centroidDen += p
            }
        }
        val centroid = centroidNum / centroidDen
        val ratio = (low / total).toFloat()

        // Background follows quiet moments quickly and loud moments very slowly.
        val f = if (floorDb.isNaN()) db else floorDb
        floorDb = if (db < f) 0.9f * f + 0.1f * db else f + 0.002f * (db - f)
        levelDb = db
        active = db > floorDb + marginDb && ratio > LOW_RATIO

        if (active) {
            if (curStart < 0) {
                curStart = frameStartMs
                curPeak = db
                curFloor = floorDb
                curPitchSum = 0.0
                curPitchWeight = 0.0
            }
            curPitchSum += centroid * sumSq
            curPitchWeight += sumSq
            curEnd = frameStartMs + frameMs
            if (db > curPeak) curPeak = db
            gap = 0
        } else if (curStart >= 0) {
            gap++
            if (gap > MAX_GAP_FRAMES) return finishEvent()
        }
        return null
    }

    /** Close any sound still in progress (call when recording stops). */
    fun flush(): SnoreEvent? = if (curStart >= 0) finishEvent() else null

    private fun finishEvent(): SnoreEvent? {
        val start = curStart
        val dur = curEnd - curStart
        curStart = -1L
        gap = 0
        if (dur < MIN_EVENT_MS || dur > MAX_EVENT_MS) return null
        val pitch = if (curPitchWeight > 0.0) (curPitchSum / curPitchWeight).toFloat() else 0f
        val ev = SnoreEvent(start, dur, curPeak, curFloor, pitchHz = pitch)
        events.add(ev)
        confirm(ev)
        return ev
    }

    private fun confirm(ev: SnoreEvent) {
        var inWindow = 0
        var hasRhythm = false
        for (i in events.size - 2 downTo 0) {
            val dt = ev.startMs - events[i].startMs
            if (dt > CONFIRM_WINDOW_MS) break
            inWindow++
            if (dt in MIN_INTERVAL_MS..MAX_INTERVAL_MS) hasRhythm = true
        }
        if (!hasRhythm || inWindow < 2) return
        for (i in events.size - 1 downTo 0) {
            val e = events[i]
            if (ev.startMs - e.startMs > CONFIRM_WINDOW_MS) break
            if (!e.snore) {
                e.snore = true
                snoreCount++
            }
        }
        lastSnoreMs = ev.startMs
    }

    /** In-place radix-2 FFT. */
    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while ((j and bit) != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = re[i]; re[i] = re[j]; re[j] = tr
                val ti = im[i]; im[i] = im[j]; im[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wr = cos(ang)
            val wi = sin(ang)
            val half = len / 2
            var i = 0
            while (i < n) {
                var cr = 1.0
                var ci = 0.0
                for (k in 0 until half) {
                    val a = i + k
                    val b = a + half
                    val vr = re[b] * cr - im[b] * ci
                    val vi = re[b] * ci + im[b] * cr
                    re[b] = re[a] - vr
                    im[b] = im[a] - vi
                    re[a] += vr
                    im[a] += vi
                    val ncr = cr * wr - ci * wi
                    ci = cr * wi + ci * wr
                    cr = ncr
                }
                i += len
            }
            len = len shl 1
        }
    }
}
