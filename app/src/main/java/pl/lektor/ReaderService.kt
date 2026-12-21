package pl.lektor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Build
import android.os.IBinder

class ReaderService : Service() {

    companion object {
        private const val CH = "lektor"
        private const val ID = 1
        const val A_TOGGLE = "pl.lektor.TOGGLE"
        const val A_STOP = "pl.lektor.STOP"
        const val A_NEXT = "pl.lektor.NEXT"
        const val A_PREV = "pl.lektor.PREV"
        @Volatile var running = false

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ReaderService::class.java))
        }

        fun stop(ctx: Context) {
            if (running) ctx.stopService(Intent(ctx, ReaderService::class.java))
        }
    }

    private val listener: () -> Unit = { update() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Czytanie", NotificationManager.IMPORTANCE_LOW))
        Speaker.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            A_TOGGLE -> Speaker.toggle(this)
            A_STOP -> Speaker.stop()
            A_NEXT -> Speaker.next()
            A_PREV -> Speaker.prev()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Speaker.removeListener(listener)
        running = false
        super.onDestroy()
    }

    private fun pi(action: String, rc: Int): PendingIntent =
        PendingIntent.getService(
            this, rc,
            Intent(this, ReaderService::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun action(icon: Int, title: String, a: String, rc: Int): Notification.Action =
        Notification.Action.Builder(Icon.createWithResource(this, icon), title, pi(a, rc)).build()

    private fun build(): Notification {
        val playing = Speaker.state == Speaker.State.PLAYING
        val n = Speaker.parts.size
        val cur = Speaker.parts.getOrNull(Speaker.idx)?.text ?: ""
        val open = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CH)
            .setSmallIcon(R.drawable.ic_notif)
            .setContentTitle((if (playing) "Czytam" else "Pauza") + " · ${Speaker.idx + 1}/$n")
            .setContentText(cur)
            .setContentIntent(open)
            .setOngoing(playing)
            .setOnlyAlertOnce(true)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .addAction(action(R.drawable.ic_prev, "Wstecz", A_PREV, 1))
            .addAction(
                if (playing) action(R.drawable.ic_pause, "Pauza", A_TOGGLE, 2)
                else action(R.drawable.ic_play, "Czytaj", A_TOGGLE, 2)
            )
            .addAction(action(R.drawable.ic_next, "Dalej", A_NEXT, 3))
            .addAction(action(R.drawable.ic_stop, "Stop", A_STOP, 4))
            .setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1, 2))
            .build()
    }

    private fun goForeground() {
        val n = build()
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        } else {
            startForeground(ID, n)
        }
    }

    private fun update() {
        if (!running || Speaker.state == Speaker.State.IDLE) return
        getSystemService(NotificationManager::class.java).notify(ID, build())
    }
}
