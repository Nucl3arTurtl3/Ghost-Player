package tv.ghostcable.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material.icons.automirrored.filled.*
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.cast.*
import org.imdtv.iptvtv.remote.RemoteKey
import org.imdtv.iptvtv.remote.RemoteServer
import org.imdtv.iptvtv.remote.RemoteWords
import org.imdtv.iptvtv.remote.Remoted
import java.io.File
import java.net.DatagramSocket
import java.net.Inet4Address
import java.net.InetAddress
import java.net.NetworkInterface
import javax.swing.SwingUtilities

private val MADE_UP = Regex("(?i)docker|virbr|veth|br-|vethernet|virtual|vmware|hyper-v|wsl|tailscale|zerotier|tap-|wintun|wireguard|bluetooth")

/** This computer's address on the home network: the card the internet is on, and never a VPN's or a virtual machine's. Null = none. */
fun lan(): InetAddress? = if (System.getenv("GHOST_SELF_TEST") != null) InetAddress.getLoopbackAddress() else runCatching {
    val cards = NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback && !it.isPointToPoint && !it.isVirtual && !MADE_UP.containsMatchIn(it.name + " " + it.displayName) }
    val mine = cards.flatMap { it.inetAddresses.toList() }.filter { it is Inet4Address && it.isSiteLocalAddress }
    // Nothing is sent: it only says which card would be used.
    val out = runCatching { DatagramSocket().use { it.connect(InetAddress.getByAddress(byteArrayOf(8, 8, 8, 8)), 53); it.localAddress } }.getOrNull()
    mine.find { it == out } ?: mine.firstOrNull()
}.getOrNull()

// To a Chromecast

/** What plays here goes on there, from where it is; the player here makes way. */
fun App.castTo(d: CastDevice) {
    val on = playing ?: return; val r = player.source ?: return; val live = on.channel != null; val past = on.past
    val file = r.url.takeIf { it.startsWith("file:") }?.let { runCatching { File(java.net.URI(it)) }.getOrNull() }
    val source = if (file != null) CastSource.Saved(castFile(file)) else CastSource.Web(r, live)
    val k = on.place; val show = on.show; val len = player.length
    val at = if (live || past != null) 0 else player.position.takeIf { len <= 0 || it < len - 5_000 } ?: 0
    val line = on.channel?.let { guide?.at(it, System.currentTimeMillis())?.title }
    choosingCast = false; stop()
    caster.cast(d, CastItem(on.title, line, on.channel?.logo, source, at, lengthMs = if (live) 0 else len, moved = { p, l -> if (k != null && l >= 60_000) set { c -> c.copy(places = c.places + (k to Place(p, l, System.currentTimeMillis(), show))) } }))
}

private fun castLine(n: CastNow): String = when (n.play) {
    CastPlay.LOADING -> words(R.string.cast_connecting).format(n.device.name); CastPlay.ENDED -> words(R.string.cast_ended).format(n.device.name)
    CastPlay.FAILED -> when (n.trouble) { CastTrouble.AWAY -> words(R.string.cast_away).format(n.device.name); CastTrouble.KIND -> words(R.string.cast_kind).format(n.device.name); else -> words(R.string.cast_nothing) }
    else -> words(R.string.cast_on).format(n.device.name)
}

@Composable
fun CastWindow(app: App) = Popup(480.dp, { app.choosingCast = false }) {
    val found by app.caster.devices.collectAsState(); LaunchedEffect(Unit) { app.caster.look() }
    T(words(R.string.cast_title), size = 20.sp, weight = FontWeight.Bold); Spacer(Modifier.height(12.dp))
    for (d in found) Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(idle = C.cell) { app.castTo(d) }.padding(14.dp, 12.dp), verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Icon(Icons.Filled.Tv, null, Modifier.size(22.dp), C.accent); Spacer(Modifier.width(14.dp)); Column { T(d.name, weight = FontWeight.SemiBold); if (d.model.isNotEmpty() && d.model != d.name) T(d.model, size = 12.sp, color = C.muted) }
    }
    Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp); Spacer(Modifier.width(12.dp))
        T(if (found.isEmpty()) "Looking for a Chromecast… It must be on the same network as this computer." + (if (WINDOWS) " If Windows asks whether the app may use your network, choose Allow." else "") else "Keep this computer on while the TV plays: the stream goes through it.", color = C.muted, size = 13.sp, lines = 4)
    }
}

/** What the TV plays, on every page while it does. */
@Composable
fun CastBar(app: App, modifier: Modifier) {
    val n = app.caster.now.collectAsState().value ?: return
    var tick by remember { mutableStateOf(0) }; LaunchedEffect(n.play) { while (n.play == CastPlay.PLAYING) { delay(500); tick++ } }; tick
    Column(modifier.width(560.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xF20C262B)).border(1.dp, C.line, RoundedCornerShape(16.dp)).padding(16.dp, 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(n.item.title, size = 14.sp, weight = FontWeight.SemiBold); T(castLine(n), size = 12.sp, color = if (n.play == CastPlay.FAILED) C.bad else C.muted, lines = 2) }
            if (n.length > 0) IconBtn(Icons.Filled.Replay10, "10 seconds back", size = 20.dp) { app.caster.seek(n.position - 10_000) }
            if (n.play == CastPlay.LOADING) CircularProgressIndicator(Modifier.padding(12.dp).size(20.dp), strokeWidth = 2.dp)
            else IconBtn(if (n.play == CastPlay.PLAYING) Icons.Filled.Pause else if (n.play == CastPlay.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Replay, "Play or pause") { app.caster.toggle() }
            if (n.length > 0) IconBtn(Icons.Filled.Forward10, "10 seconds forward", size = 20.dp) { app.caster.seek(n.position + 10_000) }
            IconBtn(Icons.AutoMirrored.Filled.VolumeUp, "Louder or softer", size = 18.dp) { app.caster.volume(if (n.volume > 0) 0f else .5f) }
            Slider(n.volume, { app.caster.volume(it) }, Modifier.width(90.dp)); IconBtn(Icons.Filled.Close, words(R.string.cast_stop), size = 20.dp) { app.caster.stop() }
        }
        if (n.length > 0) { var drag by remember { mutableStateOf<Float?>(null) }
            Row(verticalAlignment = Alignment.CenterVertically) { T(span(drag?.let { (it * n.length).toLong() } ?: n.position), size = 12.sp)
                Slider(drag ?: (n.position.toFloat() / n.length).coerceIn(0f, 1f), { drag = it }, Modifier.weight(1f).height(28.dp).padding(horizontal = 10.dp), onValueChangeFinished = { drag?.let { app.caster.seek((it * n.length).toLong()) }; drag = null }); T(span(n.length), size = 12.sp) } }
    }
}

// The phone as the remote

/** [text] as a QR code; empty = it couldn't be made. */
private fun qr(text: String) = com.google.zxing.qrcode.QRCodeWriter().encode(text, com.google.zxing.BarcodeFormat.QR_CODE, 0, 0, mapOf(com.google.zxing.EncodeHintType.MARGIN to 0))
@Composable
fun Qr(text: String, modifier: Modifier) { val m = remember(text) { qr(text) }
    Canvas(modifier.clip(RoundedCornerShape(12.dp)).background(Color.White).padding(14.dp)) { val s = size.minDimension / m.width
        for (y in 0 until m.height) for (x in 0 until m.width) if (m.get(x, y)) drawRect(Color.Black, Offset(x * s, y * s), Size(s + .5f, s + .5f)) } }

/** Serves the phone's page while it's turned on and the app is open. */
class PhoneRemote(private val app: App) : Remoted {
    var url by mutableStateOf<String?>(null); private set
    var showing by mutableStateOf(false)
    private var server: RemoteServer? = null; private var at: InetAddress? = null; private var failed = false

    /** Every few seconds: on or off, and after the network when it changes. */
    suspend fun follow() {
        val here = if (app.config.remote) withContext(Dispatchers.IO) { lan() } else null
        if (!app.config.remote || here != at) close()
        if (here != null && server == null) {
            val word = Vault.open(app.config.remoteWord).ifEmpty { RemoteServer.newWord().also { w -> app.set { it.copy(remoteWord = Vault.lock(w)) } } }
            server = withContext(Dispatchers.IO) { runCatching { RemoteServer(here, word, RemoteServer.PORT, KEYS, WORDS, this@PhoneRemote) }.onFailure { if (!failed) log("Phone remote: $it"); failed = true }.getOrNull() }
            at = here; url = server?.url
        }
    }
    suspend fun turn(on: Boolean) { app.set { it.copy(remote = on) }; follow(); showing = on && url != null }
    /** Phones with the old code are out. */
    suspend fun renew() { app.set { it.copy(remoteWord = "") }; close(); follow() }
    fun close() { server?.close(); server = null; at = null; url = null }

    private fun <T> onScreen(f: () -> T): T { var r: Result<T>? = null; SwingUtilities.invokeAndWait { r = runCatching(f) }; return r!!.getOrThrow() }
    override fun title() = onScreen { app.playing?.title ?: app.caster.now.value?.let { "${it.item.title} · ${it.device.name}" } ?: "" }
    override fun type(text: String) = false
    override fun press(k: RemoteKey): Boolean = onScreen { if (app.who) false else if (app.playing == null && app.casting) onTv(k) else here(k) }

    private fun onTv(k: RemoteKey): Boolean { val c = app.caster; val n = c.now.value ?: return false
        when (k) { RemoteKey.PLAY -> c.toggle(); RemoteKey.REWIND -> c.seek(n.position - 10_000); RemoteKey.FORWARD -> c.seek(n.position + 10_000)
            RemoteKey.LOUDER -> c.volume(n.volume + .05f); RemoteKey.SOFTER -> c.volume(n.volume - .05f); RemoteKey.MUTE -> c.volume(if (n.volume > 0) 0f else .5f); RemoteKey.BACK -> c.stop(); else -> return false }
        return true }
    private fun here(k: RemoteKey): Boolean {
        val p = app.player; val live = app.playing?.channel != null
        when (k) {
            RemoteKey.LOUDER -> app.volume(p.volume + 5); RemoteKey.SOFTER -> app.volume(p.volume - 5); RemoteKey.MUTE -> if (app.multi.on) app.multi.mute() else p.mute()
            RemoteKey.FULL -> app.fullscreen = !app.fullscreen
            RemoteKey.BACK -> if (app.multi.on) app.multi.leave() else if (app.theatre) app.leaveTheatre() else return false
            // Nothing on: the channel it was last on.
            RemoteKey.PLAY -> if (app.multi.on) return false else if (app.playing != null) p.toggle() else { val last = app.library?.playlist?.id?.let { app.config.lastChannel[it] }; app.watch(app.catalogue?.channels?.find { it.remoteId == last } ?: return false, asked = true) }
            RemoteKey.CHANNEL_UP -> if (live) app.zap(1) else return here(RemoteKey.PLAY).takeIf { app.playing == null } ?: false
            RemoteKey.CHANNEL_DOWN -> if (live) app.zap(-1) else return false
            RemoteKey.REWIND -> if (app.playing != null && !live) app.seek(app.position - app.jump) else return false
            RemoteKey.FORWARD -> if (app.playing != null && !live) app.seek(app.position + app.jump) else return false
            else -> return false
        }
        return true
    }
    private companion object {
        val KEYS = setOf(RemoteKey.BACK, RemoteKey.PLAY, RemoteKey.REWIND, RemoteKey.FORWARD, RemoteKey.CHANNEL_UP, RemoteKey.CHANNEL_DOWN, RemoteKey.LOUDER, RemoteKey.SOFTER, RemoteKey.MUTE, RemoteKey.FULL)
        val WORDS = RemoteWords("Ghost Cable TV", "Back", "Menu", words(R.string.remote_channel), words(R.string.remote_volume), words(R.string.remote_mute), "", "", "Full screen", "The computer isn't answering. Open Ghost Cable TV on it.")
    }
}

@Composable
fun RemoteSettings(app: App, switch: @Composable (String, String, Boolean, (Boolean) -> Unit) -> Unit) { val scope = rememberCoroutineScope(); val r = app.remote
    switch(words(R.string.remote_title), "Scan a code with your phone's camera to pause, change channel and volume from the sofa. Nothing to install, and it works while this app is open", app.config.remote) { on -> scope.launch { r.turn(on); if (on && r.url == null) app.say("Connect this computer to your home network first.") } }
    if (app.config.remote) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { Btn(words(R.string.remote_show), main = false, icon = Icons.Filled.QrCode2, enabled = r.url != null) { r.showing = true }; Btn(words(R.string.remote_new), main = false) { scope.launch { r.renew(); r.showing = r.url != null } } }
}

@Composable
fun RemoteWindow(app: App) { val url = app.remote.url ?: return
    Popup(420.dp, { app.remote.showing = false }) { Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        T(words(R.string.remote_scan), size = 18.sp, weight = FontWeight.Bold, lines = 2); Spacer(Modifier.height(16.dp)); Qr(url, Modifier.size(230.dp)); Spacer(Modifier.height(14.dp))
        SelectionContainer { T(url, size = 13.sp, color = C.accent, lines = 2) }
        T("Your phone must be on the same network as this computer." + if (WINDOWS) " If Windows asks whether the app may use your network, choose Allow." else "", Modifier.padding(top = 8.dp, bottom = 16.dp), 13.sp, C.muted, lines = 3); Btn("Done") { app.remote.showing = false }
    } }
}
