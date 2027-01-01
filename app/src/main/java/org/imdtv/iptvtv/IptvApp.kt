package org.imdtv.iptvtv

import android.app.Application
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.data.settings.AppZone
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import org.imdtv.iptvtv.data.db.login

/** How long after the app opens its background work starts. */
const val AFTER_START_MS = 4_000L

class IptvApp : Application(), coil.ImageLoaderFactory {
    lateinit var container: AppContainer
        private set

    override fun attachBaseContext(base: android.content.Context) = super.attachBaseContext(org.imdtv.iptvtv.ui.AppLanguage.wrap(base))

    override fun onCreate() {
        super.onCreate()
        org.imdtv.iptvtv.data.support.CrashReport.install(this)
        container = AppContainer(this)
        org.imdtv.iptvtv.data.net.LenientTls.forPlayer()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            container.settings.settings.map { it.timeZone }.distinctUntilChanged().collect { z -> AppZone.apply(z); org.imdtv.iptvtv.ui.appZone = z }
        }
        // The system puts its own zone back when that changes.
        registerReceiver(object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: android.content.Intent) = AppZone.apply(org.imdtv.iptvtv.ui.appZone, again = true)
        }, android.content.IntentFilter(android.content.Intent.ACTION_TIMEZONE_CHANGED))
        // Once per old playlist: encrypt its login and take it out of saved links (no-op afterwards).
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            org.imdtv.iptvtv.data.support.LogCollector.start(this@IptvApp)
            container.vpnForPicture("") // read before the first picture asks on another thread
            container.search // created here, not lazily on the main thread (it registers a Room observer)
            runCatching { container.providerRepository.sealOldRows() }.onFailure { android.util.Log.e("IptvApp", "Sealing logins failed", it) }
            // A fresh process runs no recording: alarms are set again (boot and updates clear them) and cut-off rows closed.
            runCatching { container.recordingScheduler.rearm { container.recordings.running.value.keys } }
                .onFailure { android.util.Log.e("IptvApp", "Setting recording alarms failed", it) }
            // What the first screen doesn't need waits until it is there: on a slow box they shared its few seconds.
            kotlinx.coroutines.delay(AFTER_START_MS)
            container.sync.start()
            container.startTidy()
            runCatching { container.recordRules.apply() }.onFailure { android.util.Log.e("IptvApp", "Recording rules failed", it) }
            runCatching { container.recordings.server?.syncAll() }.onFailure { android.util.Log.e("IptvApp", "Dispatcharr recordings failed", it) }
        }
    }

    /** The box is about to close apps for memory: the guide can be read again. Merely leaving the screen keeps it. */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        @Suppress("DEPRECATION") if (level == TRIM_MEMORY_RUNNING_CRITICAL || level >= TRIM_MEMORY_MODERATE) if (::container.isInitialized) container.guideCache.clear()
    }

    /** Coil's loader with one change: Plex image links get their server's token back (saved with PASS_TOKEN, see PlexSource). */
    override fun newImageLoader(): coil.ImageLoader = coil.ImageLoader.Builder(this).callFactory {
        val direct = okhttp3.OkHttpClient.Builder().dns(container.names.provider).addInterceptor { container.backups.intercept(it) }.addInterceptor { chain ->
            val r = chain.request()
            if (r.url.queryParameter("X-Plex-Token") != org.imdtv.iptvtv.data.security.PASS_TOKEN) return@addInterceptor chain.proceed(r)
            val login = plexLogins(r.url.host)
            chain.proceed(r.newBuilder().url(org.imdtv.iptvtv.data.security.withLogin(r.url.toString(), login)).build())
        }.build()
        val tunnels = java.util.concurrent.ConcurrentHashMap<String, okhttp3.OkHttpClient>()
        // A playlist with a VPN: its pictures too, or the servers would see this device after all.
        okhttp3.Call.Factory { r -> container.vpnForPicture(r.url.host).let { id -> if (id.isEmpty()) direct else tunnels.getOrPut(id) { container.vpns.through(id, direct) } }.newCall(r) }
    }.respectCacheHeaders(false).build() // many logo servers forbid saving: every scroll downloaded the same logos again

    @Volatile private var plexByHost: Map<String, org.imdtv.iptvtv.data.security.Login> = emptyMap()
    /** On Coil's IO thread; re-reads the Plex playlists when a host is new (a server just added). */
    private fun plexLogins(host: String) = plexByHost[host] ?: kotlinx.coroutines.runBlocking {
        container.db.providerDao().all().filter { it.type == org.imdtv.iptvtv.data.db.ProviderType.PLEX }
            .mapNotNull { p -> p.login()?.let { (p.url.toHttpUrlOrNull()?.host ?: return@mapNotNull null) to it } }.toMap()
    }.also { plexByHost = it }[host]
}
