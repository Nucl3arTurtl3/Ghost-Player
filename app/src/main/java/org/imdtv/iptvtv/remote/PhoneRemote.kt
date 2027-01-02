package org.imdtv.iptvtv.remote

import android.app.Activity
import android.app.Instrumentation
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.media.AudioManager
import android.os.SystemClock
import android.util.Log
import android.view.KeyCharacterMap
import android.view.KeyEvent
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.R
import java.net.InetAddress

/** The phone as this TV's remote: the page is served only while the app is on screen. */
class PhoneRemote(private val context: Context, private val lan: () -> InetAddress?) {
    private val prefs = context.getSharedPreferences("phone_remote", Context.MODE_PRIVATE)
    /** The address to scan; null = not on, or no network. */ val url: StateFlow<String?> get() = _url
    private val _url = MutableStateFlow<String?>(null)
    private var server: Pair<InetAddress, RemoteServer>? = null
    private var renew = false

    private fun word() = prefs.getString("word", null) ?: RemoteServer.newWord().also { prefs.edit().putString("word", it).apply() }
    /** Phones with the old code are out. */
    fun renew() { prefs.edit().remove("word").apply(); renew = true }

    /** Serves until cancelled, and follows the network when it changes. */
    suspend fun serve(words: RemoteWords, app: Remoted) = try { while (true) {
        withContext(Dispatchers.IO) {
            val here = lan()
            if (renew || here != server?.first) { renew = false; server?.second?.close(); server = null
                if (here != null) server = runCatching { here to RemoteServer(here, word(), RemoteServer.PORT, RemoteKey.entries.toSet() - RemoteKey.FULL, words, app) }.onFailure { Log.w("IptvRemote", "not served: $it") }.getOrNull() }
            _url.value = server?.second?.url
        }
        for (i in 0 until 20) { if (renew) break; delay(250) }
    } } finally { server?.second?.close(); server = null; _url.value = null }

    companion object {
        fun words(c: Context) = RemoteWords(c.getString(R.string.app_name), c.getString(R.string.phone_back), c.getString(R.string.remote_menu), c.getString(R.string.remote_channel), c.getString(R.string.remote_volume), c.getString(R.string.remote_mute),
            c.getString(R.string.remote_type), c.getString(R.string.remote_send), "", c.getString(R.string.remote_gone))
    }
}

/** Presses this app's own keys, as the remote in the hand would: dialogs and text boxes get them too. Call it off the main thread. */
class KeyPresser(private val activity: Activity) {
    private val inst = Instrumentation()
    private val audio = activity.getSystemService(AudioManager::class.java)

    private fun send(e: KeyEvent) = try { inst.sendKeySync(e) } catch (x: SecurityException) { // another app's window is in front, or a box that doesn't allow it
        activity.runOnUiThread { if (activity.hasWindowFocus()) activity.dispatchKeyEvent(e) } }
    fun key(code: Int) { val t = SystemClock.uptimeMillis(); send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0)); send(KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0)) }
    fun hold(code: Int) {
        val t = SystemClock.uptimeMillis(); send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, code, 0))
        Thread.sleep(500)
        for (n in 1..6) { send(KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_DOWN, code, n, 0, KeyCharacterMap.VIRTUAL_KEYBOARD, 0, if (n == 1) KeyEvent.FLAG_LONG_PRESS else 0)); Thread.sleep(50) }
        send(KeyEvent(t, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0))
    }
    fun volume(by: Int) = audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, by, AudioManager.FLAG_SHOW_UI)

    /** Letters a keyboard has are typed; any other alphabet is pasted. */
    fun type(text: String) {
        val keys = KeyCharacterMap.load(KeyCharacterMap.VIRTUAL_KEYBOARD).getEvents(text.toCharArray())
        if (keys != null) return keys.forEach { send(KeyEvent.changeTimeRepeat(it, SystemClock.uptimeMillis(), 0)) }
        activity.runOnUiThread { activity.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText("", text)) }
        Thread.sleep(100)
        val t = SystemClock.uptimeMillis()
        send(KeyEvent(t, t, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_V, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON)); send(KeyEvent(t, t, KeyEvent.ACTION_UP, KeyEvent.KEYCODE_V, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
    }
}
