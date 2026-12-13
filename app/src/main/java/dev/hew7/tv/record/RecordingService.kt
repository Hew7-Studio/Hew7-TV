package dev.hew7.tv.record

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Environment
import android.os.IBinder
import dev.hew7.tv.MainActivity
import dev.hew7.tv.R
import dev.hew7.tv.data.ProviderRepository
import dev.hew7.tv.i18n.tr
import dev.hew7.tv.platform.get
import java.io.File

/**
 * Keeps Hew7 TV running while it records or downloads, or has a recording due within a day, even
 * when the viewer leaves it: Android lets an app with a foreground service (and its notification)
 * keep working. It holds no data of its own; [FileRecorder] does the work and says when it's busy.
 */
class RecordingService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, tr("Recordings & Downloads"), NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val busy = FileRecorder.items.count { it.state == Recording.State.RECORDING }
        val note = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(if (busy > 0) tr("Hew7 TV is recording") else tr("Hew7 TV has a recording set"))
            .setContentText(tr("Recordings & Downloads"))
            .setContentIntent(open)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE, note, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC) else startForeground(NOTE, note)
        return START_STICKY
    }

    /** Android ends long background work after a while; what's recorded so far is kept. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        FileRecorder.items.filter { it.state == Recording.State.RECORDING }.forEach { FileRecorder.stop(it.id) }
        stopSelf()
    }

    companion object {
        private const val CHANNEL = "recordings"
        private const val NOTE = 7

        @Volatile private var running = false

        /** Starts the recorder once per process, saving into the app's own Movies folder, and its service when busy. */
        fun setUp(context: Context) {
            if (Recordings.recorder != null) return
            val app = context.applicationContext
            val repo = ProviderRepository.get(app)
            // The app's own folder on the device's storage: no permission needed, removed with the app.
            val folder = File(app.getExternalFilesDir(Environment.DIRECTORY_MOVIES) ?: File(app.filesDir, "movies"), "Hew7 TV")
            FileRecorder.onBusy = { busy -> setRunning(app, busy) }
            FileRecorder.start(repo, app.filesDir, folder)
            Recordings.recorder = FileRecorder
        }

        private fun setRunning(app: Context, busy: Boolean) {
            if (busy == running) return
            running = busy
            val intent = Intent(app, RecordingService::class.java)
            if (busy) runCatching { app.startForegroundService(intent) } else app.stopService(intent)
        }
    }
}
