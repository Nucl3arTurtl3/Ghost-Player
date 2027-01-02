package tv.ghostcable.desktop

import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState

fun main() {
    Thread.setDefaultUncaughtExceptionHandler { t, e -> log("Crash in ${t.name}: ${e.stackTraceToString().take(4000)}") }
    log("Ghost Cable TV $VERSION for $SYSTEM on ${System.getProperty("os.name")} ${System.getProperty("os.version")}")
    coil3.SingletonImageLoader.setSafe { c ->
        coil3.ImageLoader.Builder(c).components { add(coil3.network.okhttp.OkHttpNetworkFetcherFactory(callFactory = { okhttp3.Call.Factory { r -> (if (Net.pictures.isEmpty()) http else Net.client(Net.pictures)).newCall(r) } })) }
            .diskCache { coil3.disk.DiskCache.Builder().directory(okio.Path.Companion.run { java.io.File(dataDir, "pictures").toOkioPath() }).maxSizeBytes(300L shl 20).build() }.build()
    }
    application {
        val app = remember { App() }
        val window = rememberWindowState(size = androidx.compose.ui.unit.DpSize(1360.dp, 820.dp), position = WindowPosition(Alignment.Center))
        var before by remember { mutableStateOf(WindowPlacement.Floating) }
        LaunchedEffect(app.fullscreen) {
            if (app.fullscreen) { before = window.placement; window.placement = WindowPlacement.Fullscreen } else if (window.placement == WindowPlacement.Fullscreen) window.placement = before
        }
        Window({ if (app.closing || app.mayClose()) { app.close(); exitApplication() } }, window, title = "Ghost Cable TV", icon = painterResource("icon.png"), onPreviewKeyEvent = { multiKey(app, it) || playerKey(app, it) },
            onKeyEvent = { e -> if (e.type == KeyEventType.KeyDown && e.key == Key.Escape) { if (app.closing) app.closing = false else if (app.choosingCast) app.choosingCast = false else if (app.signIn != null) app.signInGone++ else if (app.sync.choosing) app.sync.choosing = false else if (app.remote.showing) app.remote.showing = false else if (app.choosingVpn != null) app.choosingVpn = null else if (app.pin != null) app.pin = null else if (app.ask != null) app.ask = null else if (app.hiding) app.hiding = false else if (app.fileInfo != null) app.closeFile() else if (app.movie == null && app.show == null && app.choose.on) app.choose.back() else app.closeDetail(); true } else false }) {
            LaunchedEffect(Unit) { this@Window.window.minimumSize = java.awt.Dimension(1080, 640) }
            Look { Shell(app) { app.close(); exitApplication() } }
            System.getenv("GHOST_SELF_TEST")?.let { out -> LaunchedEffect(Unit) { selfTest(app, this@Window.window, java.io.File(out)) } }
        }
    }
}
