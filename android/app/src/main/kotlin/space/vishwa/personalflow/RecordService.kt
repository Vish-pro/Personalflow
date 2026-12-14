package space.vishwa.personalflow

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.MediaRecorder
import android.os.Build
import android.os.IBinder
import java.io.File

/**
 * Records one voice clip. Runs as a short foreground service of type
 * "microphone" so Android allows recording while a chat app is on screen.
 * It stops as soon as the clip is done.
 */
class RecordService : Service() {
    private var recorder: MediaRecorder? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> start()
            ACTION_STOP -> stop(deliver = true)
            ACTION_CANCEL -> stop(deliver = false)
        }
        return START_NOT_STICKY
    }

    private fun start() {
        try {
            goForeground()
            val file = Recorder.file(this)
            file.delete()
            val r = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else @Suppress("DEPRECATION") MediaRecorder()
            r.setAudioSource(MediaRecorder.AudioSource.MIC)
            r.setOutputFormat(MediaRecorder.OutputFormat.AAC_ADTS)
            r.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            r.setAudioChannels(1)
            r.setAudioSamplingRate(16_000)
            r.setAudioEncodingBitRate(32_000)
            r.setMaxDuration(Recorder.MAX_MS)
            r.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED) stop(deliver = true)
            }
            r.setOutputFile(file.absolutePath)
            r.prepare()
            r.start()
            recorder = r
            Recorder.onStarted()
        } catch (e: Exception) {
            recorder?.release()
            recorder = null
            Recorder.onFailed("Couldn't start the microphone. Check that Personal Flow is allowed to use it.")
            finish()
        }
    }

    private fun stop(deliver: Boolean) {
        val r = recorder
        recorder = null
        var ok = false
        if (r != null) {
            ok = try {
                r.stop()
                true
            } catch (e: Exception) {
                false // stop() throws when nothing was recorded
            }
            r.release()
        }
        val file = Recorder.file(this)
        if (deliver && ok && file.length() > 0) Recorder.onFinished(file)
        else if (deliver) Recorder.onFailed("I didn't catch any speech. Try again.")
        else file.delete()
        finish()
    }

    private fun finish() {
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE) else @Suppress("DEPRECATION") stopForeground(true)
        stopSelf()
    }

    private fun goForeground() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Voice typing", NotificationManager.IMPORTANCE_LOW),
            )
        }
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Personal Flow is listening")
            .setContentText("Recording your message. Tap Done in the panel to finish.")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIF_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE)
        } else {
            startForeground(NOTIF_ID, n)
        }
    }

    override fun onDestroy() {
        recorder?.release()
        recorder = null
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "start"
        const val ACTION_STOP = "stop"
        const val ACTION_CANCEL = "cancel"
        private const val CHANNEL = "voice"
        private const val NOTIF_ID = 7
    }
}

/** Bridge between the panel and [RecordService]; both run on the main thread. */
object Recorder {
    const val MAX_MS = 120_000
    const val MIME = "audio/aac"

    interface Listener {
        fun onRecordingStarted()
        fun onRecordingFinished(file: File)
        fun onRecordingFailed(message: String)
    }

    var listener: Listener? = null

    fun file(ctx: Context) = File(ctx.cacheDir, "dictation.aac")

    fun start(ctx: Context) = send(ctx, RecordService.ACTION_START, foreground = true)
    fun stop(ctx: Context) = send(ctx, RecordService.ACTION_STOP, foreground = false)
    fun cancel(ctx: Context) = send(ctx, RecordService.ACTION_CANCEL, foreground = false)

    private fun send(ctx: Context, action: String, foreground: Boolean) {
        val i = Intent(ctx, RecordService::class.java).setAction(action)
        try {
            if (foreground && Build.VERSION.SDK_INT >= 26) ctx.startForegroundService(i) else ctx.startService(i)
        } catch (e: Exception) {
            if (foreground) onFailed("Android didn't let Personal Flow use the microphone here.")
        }
    }

    internal fun onStarted() { listener?.onRecordingStarted() }
    internal fun onFinished(f: File) { listener?.onRecordingFinished(f) }
    internal fun onFailed(m: String) { listener?.onRecordingFailed(m) }
}
