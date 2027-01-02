package org.imdtv.iptvtv.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.MainActivity
import org.imdtv.iptvtv.R

/** Keeps this phone awake and on the Wi-Fi while a Chromecast plays through it, with Pause and Stop in the notifications. */
class CastService : Service() {
    private val caster get() = (application as IptvApp).container.caster
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null; private var lastStart = 0; private var shown: Any? = null
    private var wake: PowerManager.WakeLock? = null; private var wifi: WifiManager.WifiLock? = null

    override fun onBind(intent: Intent?): IBinder? = null
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId; shown = null; show(caster.now.value)
        when (intent?.action) { TOGGLE -> caster.toggle(); STOP -> caster.stop() }
        if (job == null) {
            hold()
            job = scope.launch { caster.now.collect { n -> if (n == null || n.play == CastPlay.ENDED || n.play == CastPlay.FAILED) finish() else show(n) } }
        }
        return START_NOT_STICKY
    }
    private fun hold() {
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "ghost:cast").apply { setReferenceCounted(false); acquire() }
        @Suppress("DEPRECATION") wifi = runCatching { applicationContext.getSystemService(WifiManager::class.java).createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "ghost:cast").apply { acquire() } }.getOrNull()
    }
    private fun finish() {
        job?.cancel(); job = null
        wake?.let { if (it.isHeld) it.release() }; wake = null
        wifi?.let { if (it.isHeld) it.release() }; wifi = null
        stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(lastStart)
    }
    override fun onDestroy() { super.onDestroy(); if (job != null) finish(); scope.cancel() }

    private fun action(name: String, icon: Int, label: Int) = Notification.Action.Builder(Icon.createWithResource(this, icon), getString(label),
        PendingIntent.getService(this, 0, Intent(this, CastService::class.java).setAction(name), PendingIntent.FLAG_IMMUTABLE)).build()

    /** Only when what it says changed: the place moves every second. */
    private fun show(n: CastNow?) {
        val state = listOf(n?.item?.title, n?.device?.name, n?.play); if (state == shown) return; shown = state
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.cast_title), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false); lockscreenVisibility = Notification.VISIBILITY_PUBLIC })
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java).setAction(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE)
        @Suppress("DEPRECATION") val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else Notification.Builder(this)).setSmallIcon(R.drawable.ic_ph_cast)
            .setContentTitle(n?.item?.title ?: getString(R.string.app_name)).setContentText(n?.let { getString(if (it.play == CastPlay.LOADING) R.string.cast_connecting else R.string.cast_on, it.device.name) })
            .setContentIntent(open).setVisibility(Notification.VISIBILITY_PUBLIC).setShowWhen(false).setOngoing(true)
            .addAction(if (n?.play == CastPlay.PAUSED) action(TOGGLE, R.drawable.ic_ph_play, R.string.vod_btn_play) else action(TOGGLE, R.drawable.ic_ph_pause, R.string.phone_pause))
            .addAction(action(STOP, R.drawable.ic_ph_close, R.string.cast_stop)).setStyle(Notification.MediaStyle().setShowActionsInCompactView(0, 1)).build()
        runCatching { if (Build.VERSION.SDK_INT >= 29) startForeground(ID, b, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) else startForeground(ID, b) }.onFailure { Log.w("IptvCast", "no notification: $it") }
    }

    companion object {
        private const val TOGGLE = "toggle"; private const val STOP = "stop"; private const val CHANNEL = "cast"
        private const val ID = 6 // 1 recordings, 2 playlists, 3 new episodes, 4 downloads, 5 sound
        /** With the app on screen. */
        fun start(c: Context) { val i = Intent(c, CastService::class.java); runCatching { if (Build.VERSION.SDK_INT >= 26) c.startForegroundService(i) else c.startService(i) }.onFailure { Log.w("IptvCast", "no service: $it") } }
    }
}
