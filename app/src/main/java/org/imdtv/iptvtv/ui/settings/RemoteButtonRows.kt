package org.imdtv.iptvtv.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.ui.MenuItem
import org.imdtv.iptvtv.data.settings.RemoteAction
import org.imdtv.iptvtv.data.settings.RemoteCapture
import org.imdtv.iptvtv.data.settings.encodeRemoteButtons
import org.imdtv.iptvtv.data.settings.keyName
import org.imdtv.iptvtv.data.settings.parseRemoteButtons
import org.imdtv.iptvtv.data.settings.suggestedAction

/** Settings › Remote control: buttons the user gave an action (Guide, colour buttons, Record…), and Add a Button. */
@Composable
internal fun RemoteButtonRows(vm: SettingsViewModel) {
    val s by vm.settings.collectAsState()
    val buttons = parseRemoteButtons(s.remoteButtons).filterKeys { org.imdtv.iptvtv.data.settings.assignableKey(it, s.numberButtonsForChannels) }
    var waiting by remember { mutableStateOf(false) }
    val addRow = remember { androidx.compose.ui.focus.FocusRequester() }
    var refocus by remember { mutableStateOf(0) }
    androidx.compose.runtime.LaunchedEffect(refocus) { if (refocus > 0) { androidx.compose.runtime.withFrameNanos { }; runCatching { addRow.requestFocus() } } }
    fun save(m: Map<Int, RemoteAction>) = vm.update { it.copy(remoteButtons = encodeRemoteButtons(m)) }
    DisposableEffect(Unit) { onDispose { RemoteCapture.listener = null } }

    SettingsHeading(R.string.set_h_remote_buttons)
    SwitchRow(stringResource(R.string.set_b_number_buttons), stringResource(R.string.set_b_number_buttons_expl), s.numberButtonsForChannels) { on ->
        vm.update { it.copy(numberButtonsForChannels = on) }
    }
    buttons.forEach { (code, action) ->
        // null = Remove
        ChoiceRow(keyName(code), stringResource(R.string.set_b_btn_expl), RemoteAction.entries + listOf<RemoteAction?>(null), action,
            { it?.let { a -> stringResource(a.labelRes) } ?: stringResource(R.string.set_b_btn_remove) }) { picked ->
            // A removed row goes: focus moves to Add a Button first, or it falls to the section list.
            if (picked == null) { runCatching { addRow.requestFocus() }; refocus++ }
            save(if (picked == null) buttons - code else buttons + (code to picked))
        }
    }
    SettingRow(stringResource(R.string.set_b_btn_add), stringResource(if (waiting) R.string.set_b_btn_press else R.string.set_b_btn_add_expl), null,
        Modifier.focusRequester(addRow)) {
        waiting = true
        RemoteCapture.listener = { code ->
            RemoteCapture.listener = null; waiting = false
            if (code >= 0 && code !in buttons) save(buttons + (code to suggestedAction(code)))
        }
    }
}

/** Any phone at home as the remote: a switch, and the code to scan. */
@Composable
internal fun PhoneRemoteRows(vm: SettingsViewModel) {
    val s by vm.settings.collectAsState()
    val remote = (androidx.compose.ui.platform.LocalContext.current.applicationContext as org.imdtv.iptvtv.IptvApp).container.phoneRemote
    val url by remote.url.collectAsState()
    var open by remember { mutableStateOf(false) }
    SwitchRow(stringResource(R.string.remote_title), stringResource(R.string.remote_expl), s.phoneRemote) { on -> vm.update { it.copy(phoneRemote = on) }; open = on }
    if (s.phoneRemote) SettingRow(stringResource(R.string.remote_show), stringResource(R.string.remote_show_expl), "›") { open = true }
    if (open && s.phoneRemote) org.imdtv.iptvtv.ui.MenuFrame(stringResource(R.string.remote_scan), onDismiss = { open = false }) { first ->
        val u = url
        Box(Modifier.fillMaxWidth().padding(vertical = 8.dp), contentAlignment = androidx.compose.ui.Alignment.Center) {
            if (u != null) Image(remember(u) { qrImage(u) }, contentDescription = u, filterQuality = androidx.compose.ui.graphics.FilterQuality.None,
                modifier = Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp)).background(Color.White).padding(12.dp).size(200.dp))
        }
        androidx.tv.material3.Text(if (u == null) stringResource(R.string.remote_no_net) else u.removePrefix("http://") + "\n" + stringResource(R.string.remote_same), fontSize = 15.sp, color = Color.White,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp))
        MenuItem(stringResource(R.string.set_b_close), Modifier.focusRequester(first)) { open = false }
        MenuItem(stringResource(R.string.remote_new), Modifier) { remote.renew() }
    }
}
