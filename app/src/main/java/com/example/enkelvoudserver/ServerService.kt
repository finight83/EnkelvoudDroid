package com.example.enkelvoudserver

import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat

class ServerService : Service() {

    private var server: EnkelvoudServer? = null
    private var projection: MediaProjection? = null

    companion object {
        @Volatile var lastStatus: String = "Idle"
        const val CHAN = "enkelvoud-fgs"
        const val NOTIF_ID = 42
        const val EXTRA_PROJECTION_RESULT = "projection_result"
    }

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CHAN)
            .setContentTitle("Enkelvoud Server")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_speakerphone)
            .setOngoing(true)
            .build()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHAN, "Enkelvoud", NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val resultData: Intent? = intent?.getParcelableExtra(EXTRA_PROJECTION_RESULT)
        if (resultData == null) {
            // Called by the system (restart) with no projection — cannot run.
            LogRing.w("EVD", "onStartCommand without projection result — stopping")
            stopSelf()
            return START_NOT_STICKY
        }
        if (server != null) return START_STICKY

        // 1. Obtain projection BEFORE startForeground (required on API 34+).
        val mpm = getSystemService(MediaProjectionManager::class.java)
        projection = try {
            mpm.getMediaProjection(Activity.RESULT_OK, resultData)
        } catch (t: Throwable) {
            LogRing.e("EVD", "getMediaProjection failed", t); null
        }
        if (projection == null) {
            lastStatus = "MediaProjection token unavailable"
            LogRing.e("EVD", "aborting: no projection token")
            stopSelf()
            return START_NOT_STICKY
        }

        // 2. Android 14 requires a callback before the token is usable.
        projection!!.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() {
                LogRing.w("EVD", "MediaProjection revoked by system")
                lastStatus = "Projection revoked"
                stopSelf()
            }
        }, null)

        // 3. startForeground with explicit type (API 34+ enforces the type
        //    matches the projection); older versions use the 2-arg form.
        val notif = buildNotification("Streaming internal audio")
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(NOTIF_ID, notif,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
            } else {
                startForeground(NOTIF_ID, notif)
            }
        } catch (t: Throwable) {
            LogRing.e("EVD", "startForeground(mediaProjection) failed", t)
            stopSelf()
            return START_NOT_STICKY
        }

        server = EnkelvoudServer(this, projection!!) { s ->
            lastStatus = s
            try {
                getSystemService(NotificationManager::class.java)
                    .notify(NOTIF_ID, buildNotification(s))
            } catch (_: Throwable) {}
        }
        server!!.start()
        return START_STICKY
    }

    override fun onDestroy() {
        server?.stop(); server = null
        try { projection?.stop() } catch (_: Throwable) {}
        projection = null
        super.onDestroy()
    }
}