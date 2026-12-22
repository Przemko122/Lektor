package pl.lektor

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaSession
import android.media.session.PlaybackState
import android.os.Build
import android.os.IBinder

/** Czyta przy wygaszonym ekranie, pokazuje powiadomienie i odbiera przyciski słuchawek. */
class ReaderService : Service() {

    companion object {
        private const val CH = "lektor"
        private const val ID = 1
        const val A_TOGGLE = "pl.lektor.TOGGLE"
        const val A_STOP = "pl.lektor.STOP"
        const val A_FWD = "pl.lektor.FWD"
        const val A_BACK = "pl.lektor.BACK"
        @Volatile var running = false

        fun start(ctx: Context) {
            ctx.startForegroundService(Intent(ctx, ReaderService::class.java))
        }

        fun stop(ctx: Context) {
            if (running) ctx.stopService(Intent(ctx, ReaderService::class.java))
        }
    }

    private lateinit var session: MediaSession
    private val listener: () -> Unit = { update() }

    private val noisy = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, i: Intent?) {
            if (i?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) Speaker.pause()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        running = true
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Czytanie", NotificationManager.IMPORTANCE_LOW))

        session = MediaSession(this, "Lektor")
        session.setCallback(object : MediaSession.Callback() {
            override fun onPlay() { Speaker.play(this@ReaderService) }
            override fun onPause() { Speaker.pause() }
            override fun onStop() { Speaker.stop() }
            override fun onSkipToNext() { Speaker.skipSeconds(30) }
            override fun onSkipToPrevious() { Speaker.skipSeconds(-30) }
            override fun onFastForward() { Speaker.skipSeconds(30) }
            override fun onRewind() { Speaker.skipSeconds(-30) }
        })
        session.isActive = true
        updateSession()

        val f = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(noisy, f, Context.RECEIVER_NOT_EXPORTED)
        else registerReceiver(noisy, f)

        Speaker.addListener(listener)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        goForeground()
        when (intent?.action) {
            A_TOGGLE -> Speaker.toggle(this)
            A_STOP -> Speaker.stop()
            A_FWD -> Speaker.skipSeconds(30)
            A_BACK -> Speaker.skipSeconds(-30)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        Speaker.removeListener(listener)
        try { unregisterReceiver(noisy) } catch (e: Exception) { }
        session.isActive = false
        session.release()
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

    private fun updateSession() {
        val playing = Speaker.state == Speaker.State.PLAYING
        session.setPlaybackState(
            PlaybackState.Builder()
                .setActions(
                    PlaybackState.ACTION_PLAY or PlaybackState.ACTION_PAUSE or PlaybackState.ACTION_PLAY_PAUSE or
                        PlaybackState.ACTION_STOP or PlaybackState.ACTION_SKIP_TO_NEXT or PlaybackState.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackState.ACTION_FAST_FORWARD or PlaybackState.ACTION_REWIND
                )
                .setState(
                    if (playing) PlaybackState.STATE_PLAYING else PlaybackState.STATE_PAUSED,
                    PlaybackState.PLAYBACK_POSITION_UNKNOWN, 1f
                )
                .build()
        )
        session.setMetadata(
            MediaMetadata.Builder()
                .putString(MediaMetadata.METADATA_KEY_TITLE, Library.titleOf(Speaker.text))
                .putString(MediaMetadata.METADATA_KEY_ARTIST, "Lektor")
                .build()
        )
    }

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
            .addAction(action(R.drawable.ic_back30, "−30 s", A_BACK, 1))
            .addAction(
                if (playing) action(R.drawable.ic_pause, "Pauza", A_TOGGLE, 2)
                else action(R.drawable.ic_play, "Czytaj", A_TOGGLE, 2)
            )
            .addAction(action(R.drawable.ic_fwd30, "+30 s", A_FWD, 3))
            .addAction(action(R.drawable.ic_stop, "Stop", A_STOP, 4))
            .setStyle(Notification.MediaStyle().setMediaSession(session.sessionToken).setShowActionsInCompactView(0, 1, 2))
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
        updateSession()
        getSystemService(NotificationManager::class.java).notify(ID, build())
    }
}
