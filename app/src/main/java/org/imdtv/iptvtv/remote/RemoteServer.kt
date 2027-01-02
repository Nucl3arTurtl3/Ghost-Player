package org.imdtv.iptvtv.remote

import java.io.IOException
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URLDecoder
import java.util.concurrent.Semaphore

/** The remote's buttons. */
enum class RemoteKey { UP, DOWN, LEFT, RIGHT, OK, /** OK held down. */ HOLD, BACK, MENU, PLAY, REWIND, FORWARD, CHANNEL_UP, CHANNEL_DOWN, LOUDER, SOFTER, MUTE, ERASE, FULL }

/** The app being told what to do; called on the server's own threads. */
interface Remoted {
    /** False = nothing to do it to right now. */ fun press(k: RemoteKey): Boolean
    /** Typed on the phone, for the box that has the focus. */ fun type(text: String): Boolean
    /** What plays, for the top of the page; "" = nothing. */ fun title(): String
}

/** The page's words, in the app's language. */
class RemoteWords(val title: String, val back: String, val menu: String, val channel: String, val volume: String, val mute: String, val type: String, val send: String, val hold: String, val gone: String)

/**
 * The phone as the remote: a page with buttons, served on the home network while the app is open and the remote is on. A phone's camera
 * reads the address off the screen, so nothing needs installing. Who doesn't have the secret [word] in the address gets nothing.
 */
class RemoteServer(lan: InetAddress, word: String, port: Int, private val buttons: Set<RemoteKey>, private val words: RemoteWords, private val app: Remoted) {
    private val path = "/$word"
    private val socket = ServerSocket().apply { reuseAddress = true; runCatching { bind(InetSocketAddress(lan, port), 20) }.getOrElse { bind(InetSocketAddress(lan, 0), 20) } }
    val url = "http://${lan.hostAddress}:${socket.localPort}$path"
    private val few = Semaphore(12)

    init { Thread({ while (!socket.isClosed) {
        val c = try { socket.accept() } catch (e: IOException) { break }
        if (!few.tryAcquire()) { runCatching { c.close() }; continue }
        Thread({ try { c.use(::serve) } catch (e: Exception) { /* went away */ } finally { few.release() } }, "remote-request").apply { isDaemon = true }.start()
    } }, "remote").apply { isDaemon = true }.start() }
    fun close() { runCatching { socket.close() } }

    private fun serve(c: Socket) {
        c.soTimeout = 8_000; c.tcpNoDelay = true
        // One connection for many presses: a new one each time would be felt.
        while (true) {
            val head = StringBuilder(); val i = c.getInputStream()
            while (head.length < 8192 && !head.endsWith("\r\n\r\n")) { val b = i.read(); if (b < 0) return; head.append(b.toChar()) }
            val line = head.lineSequence().first().split(' '); if (line.size != 3) return
            val size = Regex("(?im)^content-length:\\s*(\\d+)").find(head)?.groupValues?.get(1)?.toIntOrNull() ?: 0
            if (size !in 0..4_000) return say(c, "413 Payload Too Large", "")
            val body = ByteArray(size).let { b -> var n = 0; while (n < size) { val x = i.read(b, n, size - n); if (x < 0) return; n += x }; String(b) }
            when {
                line[0] == "GET" && line[1].trimEnd('/') == path -> say(c, "200 OK", page(), "text/html; charset=utf-8")
                line[0] == "GET" && line[1] == "$path/now" -> say(c, "200 OK", app.title())
                line[0] == "POST" && line[1] == "$path/key" -> RemoteKey.entries.find { it.name == body && it in buttons }?.let { say(c, if (app.press(it)) "200 OK" else "409 Conflict", app.title()) } ?: say(c, "400 Bad Request", "")
                line[0] == "POST" && line[1] == "$path/type" -> say(c, if (app.type(URLDecoder.decode(body, "UTF-8").filter { !it.isISOControl() }.take(300))) "200 OK" else "409 Conflict", "")
                else -> return say(c, "404 Not Found", "")
            }
        }
    }
    private fun say(c: Socket, what: String, text: String, type: String = "text/plain; charset=utf-8") {
        val b = text.toByteArray()
        c.getOutputStream().run { write("HTTP/1.1 $what\r\nContent-Type: $type\r\nContent-Length: ${b.size}\r\nCache-Control: no-store\r\nReferrer-Policy: no-referrer\r\nX-Frame-Options: DENY\r\n\r\n".toByteArray() + b); flush() }
    }

    private fun page(): String {
        fun b(k: RemoteKey, sign: String, label: String, css: String = "") = if (k !in buttons) "" else "<button data-k=${k.name} type=button aria-label=\"${esc(label)}\" class=\"$css\">$sign</button>"
        fun svg(d: String) = "<svg viewBox='0 0 24 24'><path d='$d'/></svg>"
        val up = svg("M12 7l7 8H5z"); val play = svg("M4 6l8 6-8 6zM14 6h2.6v12H14zM18.4 6H21v12h-2.6z")
        return """<!doctype html><html><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1,viewport-fit=cover,user-scalable=no"><meta name=theme-color content="#0B1416"><meta name=apple-mobile-web-app-capable content=yes><title>${esc(words.title)}</title><style>
*{box-sizing:border-box;-webkit-tap-highlight-color:transparent}html,body{height:100%;margin:0;overscroll-behavior:none}body{font:16px/1.3 system-ui,-apple-system,'Segoe UI',Roboto,sans-serif;color:#EAF6F6;background:radial-gradient(120% 70% at 50% 0,#16383D,#0B1416 70%) fixed;touch-action:manipulation;-webkit-user-select:none;user-select:none}
main{max-width:430px;min-height:100%;margin:auto;padding:max(16px,env(safe-area-inset-top)) 20px max(18px,env(safe-area-inset-bottom));display:flex;flex-direction:column;justify-content:space-between;gap:16px}
h1{font-size:17px;font-weight:600;margin:0;text-align:center;min-height:44px;display:flex;align-items:center;justify-content:center}
button{font:inherit;color:inherit;border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.08);border-radius:18px;min-height:56px;display:flex;align-items:center;justify-content:center;gap:8px;font-weight:600;touch-action:none}
button:active,button.on{background:#5FD4D6;color:#06282B;border-color:transparent}svg{width:28px;height:28px;fill:currentColor;display:block}
.pad{position:relative;width:min(78vw,300px);aspect-ratio:1;margin:auto;border-radius:50%;background:rgba(255,255,255,.06);border:1px solid rgba(255,255,255,.14)}
.pad button{position:absolute;border:0;background:none}.pad button:active,.pad button.on{background:rgba(95,212,214,.35);color:#fff}
.u{top:0;left:30%;width:40%;height:31%;border-radius:50% 50% 12px 12px!important}.d{bottom:0;left:30%;width:40%;height:31%;border-radius:12px 12px 50% 50%!important}.d svg{transform:rotate(180deg)}
.l{left:0;top:30%;width:31%;height:40%;border-radius:50% 12px 12px 50%!important}.l svg{transform:rotate(-90deg)}.r{right:0;top:30%;width:31%;height:40%;border-radius:12px 50% 50% 12px!important}.r svg{transform:rotate(90deg)}
.pad .o{left:33%;top:33%;width:34%;height:34%;border-radius:50%;background:#5FD4D6;color:#06282B;font-size:20px}.pad .o:active,.pad .o.on{background:#fff;color:#06282B}
.row{display:grid;grid-auto-flow:column;grid-auto-columns:1fr;gap:12px}.two{display:grid;grid-template-columns:1fr 1fr;gap:12px}.up{display:grid;grid-template-columns:1fr auto 1fr;align-items:center;border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.06);border-radius:18px;overflow:hidden}.up button{border:0;background:none;font-size:26px;border-radius:0}.up span{font-size:13px;color:#A9C4C6}
form{display:flex;gap:10px}input{flex:1;min-width:0;font:inherit;padding:14px 16px;color:#fff;border-radius:18px;border:1px solid rgba(255,255,255,.14);background:rgba(255,255,255,.08);outline:0}input:focus{border-color:#5FD4D6}form button{padding:0 18px}form [data-k]{font-size:20px}
#off{position:fixed;inset:0;display:none;align-items:center;justify-content:center;text-align:center;padding:30px;background:rgba(11,20,22,.93);font-size:18px}</style></head><body><main><h1 id=t></h1>
<div class=pad>${b(RemoteKey.UP, up, "Up", "u")}${b(RemoteKey.LEFT, up, "Left", "l")}<button class=o data-k=OK data-h=${if (RemoteKey.HOLD in buttons) "1" else "0"} aria-label="OK">OK</button>${b(RemoteKey.RIGHT, up, "Right", "r")}${b(RemoteKey.DOWN, up, "Down", "d")}</div>
<div class=row>${b(RemoteKey.BACK, esc(words.back), words.back)}${b(RemoteKey.MENU, esc(words.menu), words.menu)}${b(RemoteKey.FULL, svg("M4 4h6v2.5H6.5V10H4zM14 4h6v6h-2.5V6.5H14zM4 14h2.5v3.5H10V20H4zM17.5 14H20v6h-6v-2.5h3.5z"), "Full screen")}${b(RemoteKey.MUTE, esc(words.mute), words.mute)}</div>
<div class=row>${b(RemoteKey.REWIND, svg("M12 6v12l-8-6zM21 6v12l-8-6z"), "Rewind")}${b(RemoteKey.PLAY, play, "Play or pause")}${b(RemoteKey.FORWARD, svg("M12 6v12l8-6zM3 6v12l8-6z"), "Forward")}</div>
<div class=two><div class=up>${b(RemoteKey.SOFTER, "−", "${words.volume} −")}<span>${esc(words.volume)}</span>${b(RemoteKey.LOUDER, "+", "${words.volume} +")}</div><div class=up>${b(RemoteKey.CHANNEL_DOWN, "−", "${words.channel} −")}<span>${esc(words.channel)}</span>${b(RemoteKey.CHANNEL_UP, "+", "${words.channel} +")}</div></div>
<form id=f>${b(RemoteKey.ERASE, "⌫", "Erase")}<input id=x placeholder="${esc(words.type)}" autocomplete=off autocapitalize=off autocorrect=off><button>${esc(words.send)}</button></form></main><div id=off>${esc(words.gone)}</div><script>
var P=location.pathname.replace(/\/$/,''),T=document.getElementById('t'),O=document.getElementById('off'),N=${js(words.title)},q=Promise.resolve();
function ok(r){O.style.display='none';return r}function no(){O.style.display='flex'}
function show(s){T.textContent=s||N}
function post(u,b){q=q.then(function(){return fetch(P+u,{method:'POST',body:b}).then(ok).then(function(r){return u=='/key'&&r.ok?r.text().then(show):r}).catch(no)});return q}
function press(k){if(navigator.vibrate)navigator.vibrate(12);return post('/key',k)}
var again={UP:1,DOWN:1,LEFT:1,RIGHT:1,LOUDER:1,SOFTER:1,ERASE:1};
document.querySelectorAll('[data-k]').forEach(function(e){var k=e.dataset.k,w,i,held;
function end(){clearTimeout(w);clearInterval(i);e.classList.remove('on')}
e.addEventListener('pointerdown',function(v){v.preventDefault();e.classList.add('on');held=false;
if(e.dataset.h=='1'){w=setTimeout(function(){held=true;press('HOLD')},550);return}
press(k);if(again[k])w=setTimeout(function(){i=setInterval(function(){press(k)},170)},420)});
e.addEventListener('pointerup',function(){if(e.dataset.h=='1'&&!held&&e.classList.contains('on'))press(k);end()});
e.addEventListener('pointercancel',end);e.addEventListener('pointerleave',end);
e.addEventListener('click',function(v){if(v.detail===0)press(k)});e.addEventListener('contextmenu',function(v){v.preventDefault()})});
document.getElementById('f').onsubmit=function(v){v.preventDefault();var x=document.getElementById('x');if(x.value){post('/type',encodeURIComponent(x.value));x.value='';x.blur()}};
function now(){if(!document.hidden)fetch(P+'/now').then(ok).then(function(r){return r.text()}).then(show).catch(no)}now();setInterval(now,4000);document.addEventListener('visibilitychange',now)
</script></body></html>"""
    }

    companion object {
        /** A new secret word, short enough to be typed if it must: 59 bits, and every guess is a request over the home network. */
        fun newWord(): String = java.security.SecureRandom().let { r -> String(CharArray(12) { "abcdefghjkmnpqrstuvwxyz23456789"[r.nextInt(31)] }) }
        const val PORT = 8060
        private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
        private fun js(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("<", "\\u003c") + "\""
    }
}
