package app.snoretracker

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import java.io.File
import kotlin.math.max

/** Listens through the microphone all night as a foreground service. */
class SnoreService : Service() {

    companion object {
        const val ACTION_START = "app.snoretracker.START"
        const val ACTION_STOP = "app.snoretracker.STOP"
        private const val CHANNEL_ID = "snore_tracking"
        private const val NOTIF_ID = 42
        private const val MAX_CLIPS = 60
        private const val SAVE_EVERY_MS = 30_000L
        private const val MIN_KEEP_MS = 60_000L
    }

    @Volatile private var stopRequested = false
    private var worker: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopRequested = true
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }
        if (worker == null) {
            startInForeground()
            begin()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        stopRequested = true
        try {
            worker?.join(3000)
        } catch (ignored: InterruptedException) {
        }
        worker = null
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        LiveState.running = false
        super.onDestroy()
    }

    private fun startInForeground() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Sleep tracking", NotificationManager.IMPORTANCE_LOW)
        )
        val openApp = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, SnoreService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val notification = Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle("Listening for snoring")
            .setContentText("Tap to open. Keep the phone near your bed and plugged in.")
            .setOngoing(true)
            .setContentIntent(openApp)
            .addAction(
                Notification.Action.Builder(Icon.createWithResource(this, R.drawable.ic_moon), "Stop", stop).build()
            )
            .build()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, notification)
        }
    }

    private fun begin() {
        stopRequested = false
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SnoreTracker:listen").apply {
            acquire(14 * 60 * 60 * 1000L)
        }
        worker = Thread({ runLoop() }, "snore-audio").apply { start() }
    }

    private fun quitFromWorker() {
        LiveState.running = false
        Handler(Looper.getMainLooper()).post {
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
        }
    }

    @SuppressLint("MissingPermission")
    private fun openMic(sr: Int): AudioRecord? {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) return null
        val minBuf = AudioRecord.getMinBufferSize(sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val size = max(minBuf, SnoreDetector.FRAME * 8)
        // VOICE_RECOGNITION avoids automatic gain control on most phones, so levels stay comparable.
        for (source in intArrayOf(MediaRecorder.AudioSource.VOICE_RECOGNITION, MediaRecorder.AudioSource.MIC)) {
            try {
                val rec = AudioRecord(source, sr, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, size)
                if (rec.state == AudioRecord.STATE_INITIALIZED) return rec
                rec.release()
            } catch (ignored: Exception) {
            }
        }
        return null
    }

    private fun runLoop() {
        val sr = SnoreDetector.SAMPLE_RATE
        val rec = openMic(sr)
        if (rec == null) {
            LiveState.error = "Could not open the microphone (is permission granted?)"
            quitFromWorker()
            return
        }

        val startMs = System.currentTimeMillis()
        val dir = SessionStore.createDir(this, startMs)
        val det = SnoreDetector(sr).apply { marginDb = LiveState.marginDb }
        val ring = RingBuffer(sr * 6)
        val frame = ShortArray(SnoreDetector.FRAME)
        var filled = 0
        var samples = 0L
        var clips = 0
        var lastSave = startMs
        val levels = ArrayList<Float>()
        var minuteMax = 0f
        LiveState.begin(startMs)

        fun saveClip(ev: SnoreEvent) {
            if (clips >= MAX_CLIPS) return
            val nowMs = startMs + samples * 1000L / sr
            val count = ((nowMs - ev.startMs + 500L) * sr / 1000L).toInt()
            val name = "clip_${ev.startMs}.wav"
            try {
                WavWriter.write(File(dir, name), ring.last(count), sr)
                ev.clip = name
                clips++
            } catch (ignored: Exception) {
            }
        }

        try {
            rec.startRecording()
            while (!stopRequested) {
                val n = rec.read(frame, filled, frame.size - filled)
                if (n < 0) {
                    LiveState.error = "Microphone stopped working (code $n)"
                    break
                }
                filled += n
                if (filled < frame.size) continue
                filled = 0

                val frameStart = startMs + samples * 1000L / sr
                samples += frame.size
                ring.write(frame)
                det.marginDb = LiveState.marginDb
                det.process(frame, frameStart)?.let { saveClip(it) }
                val minute = ((frameStart - startMs) / 60_000L).toInt()
                while (levels.size < minute) {
                    levels.add(minuteMax)
                    minuteMax = 0f
                }
                minuteMax = max(minuteMax, det.levelDb - det.floorDb)
                LiveState.update(det)

                val now = System.currentTimeMillis()
                if (now - lastSave >= SAVE_EVERY_MS) {
                    SessionStore.save(dir, startMs, now, det.marginDb, det.events, levels)
                    lastSave = now
                }
            }
        } catch (e: Exception) {
            LiveState.error = e.message ?: e.toString()
        } finally {
            try {
                rec.stop()
            } catch (ignored: Exception) {
            }
            rec.release()
            det.flush()?.let { saveClip(it) }
            val end = System.currentTimeMillis()
            if (end - startMs < MIN_KEEP_MS && det.events.isEmpty()) {
                dir.deleteRecursively()  // nothing worth keeping
            } else {
                levels.add(minuteMax)
                SessionStore.save(dir, startMs, end, det.marginDb, det.events, levels)
            }
            LiveState.running = false
        }
        if (!stopRequested) quitFromWorker()
    }
}
