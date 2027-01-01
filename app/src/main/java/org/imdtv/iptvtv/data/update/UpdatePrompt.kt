package org.imdtv.iptvtv.data.update

import org.imdtv.iptvtv.R
import androidx.compose.ui.res.stringResource
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.ui.MenuFrame
import org.imdtv.iptvtv.ui.MenuItem

/** The update prompt, over every screen. The download runs in [background], so closing the prompt doesn't stop it. */
@Composable
fun UpdatePrompt(updater: Updater, background: CoroutineScope) {
    val open by updater.prompt.collectAsState()
    val update by updater.available.collectAsState()
    val progress by updater.progress.collectAsState()
    val error by updater.error.collectAsState()
    val scope = rememberCoroutineScope()
    val u = update ?: return
    if (!open) return
    MenuFrame(stringResource(R.string.set_b_update_available, u.version), onDismiss = { scope.launch { updater.later() } }) { first ->
        // No release notes here: they show once, after the update (What's new).
        val body = error ?: progress ?: stringResource(R.string.set_b_update_ready)
        Text(body, fontSize = 15.sp, color = Color.White, modifier = Modifier.fillMaxWidth().padding(bottom = 12.dp))
        if (progress != null) MenuItem(stringResource(R.string.set_b_hide), Modifier.focusRequester(first)) { updater.prompt.value = false }
        else {
            MenuItem(if (error != null) stringResource(R.string.set_b_try_again) else stringResource(R.string.set_b_update_now), Modifier.focusRequester(first)) { background.launch { updater.install(u) } }
            MenuItem(stringResource(R.string.set_b_later), Modifier) { scope.launch { updater.later() } }
        }
    }
}

/** "What's new" after an update: the main points first, all of the release notes when asked. Up/Down scroll those; at the end, Down moves to OK. */
@Composable
fun WhatsNewPrompt(updater: Updater) {
    val notes by updater.whatsNew.collectAsState()
    val scope = rememberCoroutineScope()
    val text = notes ?: return
    val close = { scope.launch { updater.closeWhatsNew() }; Unit }
    val main = remember(text) { mainNotes(text) }
    var all by remember(text) { mutableStateOf(main.isEmpty()) }
    val title = stringResource(R.string.set_b_whats_new, org.imdtv.iptvtv.BuildConfig.VERSION_NAME)
    if (!all) return MenuFrame(title, onDismiss = close) { first ->
        main.take(MAIN_POINTS).forEach { (name, line) ->
            Text(name, fontSize = 16.sp, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold, color = org.imdtv.iptvtv.ui.theme.LocalTheme.current.colors.accent, modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp))
            if (line.isNotEmpty()) Text(line, fontSize = 13.sp, lineHeight = 17.sp, color = Color.White, maxLines = 2, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.fillMaxWidth().padding(start = 8.dp, end = 8.dp, bottom = 7.dp))
        }
        MenuItem(stringResource(R.string.set_b_ok), Modifier.padding(top = 4.dp).focusRequester(first)) { close() }
        MenuItem(stringResource(R.string.whats_all), Modifier) { all = true }
    }
    MenuFrame(title, onDismiss = close) { first ->
        ScrollText(remember(text) { plainNotes(text, max = Int.MAX_VALUE) }, Modifier.focusRequester(first))
        MenuItem(stringResource(R.string.set_b_ok), Modifier.padding(top = 8.dp)) { close() }
    }
}

private const val MAIN_POINTS = 5

/** Pop-up text that Up/Down scroll while it's focused; at either end the key moves focus on (e.g. to OK). */
@Composable
fun ScrollText(text: String, modifier: Modifier = Modifier) {
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    var focused by remember { mutableStateOf(false) }
    Text(text, fontSize = 15.sp, color = Color.White, modifier = modifier.fillMaxWidth().heightIn(max = 300.dp)
        .clip(RoundedCornerShape(8.dp)).background(if (focused) Color(0x1FFFFFFF) else Color.Transparent)
        .onFocusChanged { focused = it.isFocused }
        .onPreviewKeyEvent { e ->
            val step = when (e.key) { Key.DirectionDown -> 150f; Key.DirectionUp -> -150f; else -> return@onPreviewKeyEvent false }
            if (if (step > 0) !scroll.canScrollForward else !scroll.canScrollBackward) return@onPreviewKeyEvent false
            if (e.type == KeyEventType.KeyDown) scope.launch { scroll.animateScrollBy(step) }
            true
        }.focusable().verticalScroll(scroll).padding(8.dp))
}
