package org.imdtv.iptvtv.ui.settings

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.IptvApp
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.addons.DeviceCode

/** Settings › Movies & Series › Trakt: sign in with a code on a phone, then update now or disconnect. */
@Composable
fun TraktRows(first: FocusRequester) {
    val c = (LocalContext.current.applicationContext as IptvApp).container
    val scope = rememberCoroutineScope()
    val account by c.trakt.account.collectAsState()
    val syncedAt by c.trakt.syncedAt.collectAsState()
    var code by remember { mutableStateOf<DeviceCode?>(null) }
    var job by remember { mutableStateOf<Job?>(null) }
    var failed by remember { mutableStateOf(false) }
    var sure by remember { mutableStateOf(false) }
    val busy = job != null && code == null
    fun run(block: suspend () -> Boolean) { failed = false; sure = false; job = scope.launch { try { failed = !block() } catch (e: CancellationException) { throw e } catch (e: Exception) { failed = true } finally { code = null; job = null } } }
    val problem = stringResource(R.string.trakt_failed)
    // One call for every state: a row of its own for each lost the focus to the section list, which closed this page and the sign-in.
    val a = account
    val shown = code.takeIf { a == null }
    SettingRow(
        when { a != null -> stringResource(R.string.trakt_update); shown != null -> stringResource(R.string.set_b_plex_code, shown.code); else -> stringResource(R.string.trakt_connect) },
        when {
            shown != null -> stringResource(R.string.trakt_code_expl, shown.url.removePrefix("https://"))
            failed -> problem
            a != null -> stringResource(R.string.trakt_connected, a)
            else -> stringResource(R.string.trakt_expl)
        },
        when { shown != null -> stringResource(R.string.live_cancel); a != null && syncedAt > 0 -> updatedLabel(syncedAt); else -> null },
        Modifier.focusRequester(first), busy = busy,
    ) {
        when {
            shown != null -> job?.cancel()
            job != null -> Unit
            a != null -> run { c.trakt.sync(force = true) }
            // The first update belongs to the app: it goes on if this page is closed.
            else -> run { c.trakt.connect { code = it }.also { ok -> if (ok) c.background.launch { c.trakt.sync(force = true) } } }
        }
    }
    if (shown != null) SignInQr(shown.url)
    if (a != null) SettingRow(stringResource(R.string.trakt_disconnect), stringResource(if (sure) R.string.trakt_disconnect_sure else R.string.trakt_disconnect_expl), null) {
        if (!sure) sure = true else { runCatching { first.requestFocus() }; sure = false; c.background.launch { c.trakt.disconnect() } }
    }
    SettingRow(stringResource(R.string.trakt), stringResource(R.string.trakt_notice), null, info = true) {}
}

/** The address of a sign-in page, for a phone's camera. */
@Composable
internal fun SignInQr(url: String) = Image(qrImage(url), contentDescription = url, filterQuality = FilterQuality.None,
    modifier = Modifier.padding(start = 16.dp, top = 4.dp).clip(RoundedCornerShape(8.dp)).background(Color.White).padding(10.dp).size(150.dp))
