package app.snoretracker

import android.content.Context
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/** A recorded night, stored in files/sessions/<startMs>/ as meta.txt + events.csv + clips. */
class Session(
    val dir: File,
    val startMs: Long,
    val endMs: Long,
    val marginDb: Float,
    val events: List<SnoreEvent>,
    /** Loudest moment of each minute, in dB above the room's background (index 0 = first minute). */
    val levels: List<Float> = emptyList(),
) {
    val durationMs: Long get() = max(0L, endMs - startMs)
    val snoreCount: Int get() = events.count { it.snore }

    /** Minutes that contain at least two snores. */
    val snoringMinutes: Int
        get() = events.filter { it.snore }.groupBy { (it.startMs - startMs) / 60_000L }.count { it.value.size >= 2 }

    val snoringPercent: Float
        get() {
            val minutes = durationMs / 60_000f
            return if (minutes < 1f) 0f else min(100f, snoringMinutes * 100f / minutes)
        }

    val loudestAboveFloor: Float
        get() = events.filter { it.snore }.maxOfOrNull { it.aboveFloorDb } ?: 0f
}

object SessionStore {

    private fun root(ctx: Context) = File(ctx.filesDir, "sessions").apply { mkdirs() }

    fun createDir(ctx: Context, startMs: Long) = File(root(ctx), startMs.toString()).apply { mkdirs() }

    fun save(
        dir: File, startMs: Long, endMs: Long, marginDb: Float, events: List<SnoreEvent>,
        levels: List<Float> = emptyList(),
    ) {
        if (levels.isNotEmpty()) writeAtomic(File(dir, "levels.csv"), levels.joinToString("\n") { fmt(it) })
        writeAtomic(File(dir, "meta.txt"), "start=$startMs\nend=$endMs\nmargin=$marginDb\n")
        val sb = StringBuilder("start_ms,duration_ms,peak_db,floor_db,snore,clip,pitch_hz\n")
        for (e in events) {
            sb.append(e.startMs).append(',')
                .append(e.durationMs).append(',')
                .append(fmt(e.peakDb)).append(',')
                .append(fmt(e.floorDb)).append(',')
                .append(if (e.snore) 1 else 0).append(',')
                .append(e.clip ?: "").append(',')
                .append(e.pitchHz.toInt()).append('\n')
        }
        writeAtomic(File(dir, "events.csv"), sb.toString())
    }

    fun load(dir: File): Session? {
        val meta = File(dir, "meta.txt")
        if (!meta.exists()) return null
        val m = meta.readLines().mapNotNull {
            val p = it.split('=', limit = 2)
            if (p.size == 2) p[0].trim() to p[1].trim() else null
        }.toMap()
        val start = m["start"]?.toLongOrNull() ?: return null
        val end = m["end"]?.toLongOrNull() ?: start
        val margin = m["margin"]?.toFloatOrNull() ?: 12f

        val events = ArrayList<SnoreEvent>()
        val csv = File(dir, "events.csv")
        if (csv.exists()) {
            for (line in csv.readLines().drop(1)) {
                val p = line.split(',')
                if (p.size < 5) continue
                val s = p[0].toLongOrNull() ?: continue
                events.add(
                    SnoreEvent(
                        startMs = s,
                        durationMs = p[1].toLongOrNull() ?: 0L,
                        peakDb = p[2].toFloatOrNull() ?: 0f,
                        floorDb = p[3].toFloatOrNull() ?: 0f,
                        snore = p[4] == "1",
                        clip = p.getOrNull(5)?.takeIf { it.isNotBlank() },
                        pitchHz = p.getOrNull(6)?.toFloatOrNull() ?: 0f,
                    )
                )
            }
        }
        val levelsFile = File(dir, "levels.csv")
        val levels = if (levelsFile.exists()) levelsFile.readLines().mapNotNull { it.trim().toFloatOrNull() } else emptyList()
        return Session(dir, start, end, margin, events, levels)
    }

    fun list(ctx: Context): List<Session> =
        (root(ctx).listFiles() ?: emptyArray())
            .filter { it.isDirectory }
            .mapNotNull { load(it) }
            .sortedByDescending { it.startMs }

    fun delete(s: Session) {
        s.dir.deleteRecursively()
    }

    private fun fmt(f: Float) = String.format(Locale.US, "%.1f", f)

    private fun writeAtomic(f: File, text: String) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text)
        if (!tmp.renameTo(f)) {
            f.writeText(text)
            tmp.delete()
        }
    }
}

/** Keeps the last few seconds of audio so a clip of each sound can be saved. */
class RingBuffer(size: Int) {
    private val data = ShortArray(size)
    private var pos = 0
    private var total = 0L

    fun write(src: ShortArray) {
        for (s in src) {
            data[pos] = s
            pos = (pos + 1) % data.size
        }
        total += src.size
    }

    fun last(n: Int): ShortArray {
        val c = min(n.toLong(), min(total, data.size.toLong())).toInt().coerceAtLeast(0)
        val out = ShortArray(c)
        var p = (pos - c + data.size) % data.size
        for (i in 0 until c) {
            out[i] = data[p]
            p = (p + 1) % data.size
        }
        return out
    }
}

object WavWriter {
    fun write(file: File, samples: ShortArray, sampleRate: Int) {
        val dataLen = samples.size * 2
        val bb = ByteBuffer.allocate(44 + dataLen).order(ByteOrder.LITTLE_ENDIAN)
        bb.put("RIFF".toByteArray(Charsets.US_ASCII))
        bb.putInt(36 + dataLen)
        bb.put("WAVE".toByteArray(Charsets.US_ASCII))
        bb.put("fmt ".toByteArray(Charsets.US_ASCII))
        bb.putInt(16)
        bb.putShort(1.toShort())          // PCM
        bb.putShort(1.toShort())          // mono
        bb.putInt(sampleRate)
        bb.putInt(sampleRate * 2)         // byte rate
        bb.putShort(2.toShort())          // block align
        bb.putShort(16.toShort())         // bits per sample
        bb.put("data".toByteArray(Charsets.US_ASCII))
        bb.putInt(dataLen)
        for (s in samples) bb.putShort(s)
        file.writeBytes(bb.array())
    }
}

/** Shared between the recording service and the screen. */
object LiveState {
    @Volatile var running = false
    @Volatile var startMs = 0L
    @Volatile var levelDb = -90f
    @Volatile var floorDb = -90f
    @Volatile var active = false
    @Volatile var snores = 0
    @Volatile var sounds = 0
    @Volatile var lastSnoreMs = 0L
    @Volatile var marginDb = 12f
    @Volatile var error: String? = null

    fun begin(start: Long) {
        startMs = start
        snores = 0
        sounds = 0
        lastSnoreMs = 0L
        error = null
        running = true
    }

    fun update(d: SnoreDetector) {
        levelDb = d.levelDb
        floorDb = if (d.floorDb.isNaN()) d.levelDb else d.floorDb
        active = d.active
        snores = d.snoreCount
        sounds = d.events.size
        lastSnoreMs = d.lastSnoreMs
    }
}
