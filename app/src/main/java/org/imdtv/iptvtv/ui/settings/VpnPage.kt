package org.imdtv.iptvtv.ui.settings

import android.app.Activity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.files.displayName
import org.imdtv.iptvtv.data.files.pickFileIntent
import org.imdtv.iptvtv.data.source.uiText
import org.imdtv.iptvtv.data.support.PhoneField
import org.imdtv.iptvtv.data.vpn.Vpn
import org.imdtv.iptvtv.data.vpn.Vpns
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** What a playlist's VPN row shows for [id]: its name, Off, or that it isn't on this device. */
@Composable
fun vpnName(vpns: Vpns, id: String): String = if (id.isEmpty()) stringResource(R.string.set_b_off) else vpns.list.collectAsState().value.firstOrNull { it.id == id }?.name ?: "⚠"

/** A playlist's VPN row: opens [VpnPage]. */
@Composable
fun VpnRow(vpns: Vpns, selected: String, modifier: Modifier = Modifier, onPick: (String) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val row = remember { FocusRequester() }
    val here = selected.isEmpty() || vpns.list.collectAsState().value.any { it.id == selected }
    SettingRow(stringResource(R.string.vpn_title), stringResource(if (here) R.string.vpn_row_expl else R.string.vpn_missing), vpnName(vpns, selected), modifier.focusRequester(row)) { open = true }
    if (open) VpnPage(vpns, selected, phone = false, onPick) { open = false; runCatching { row.requestFocus() } }
}

/** [VpnScreen] over whatever opened it. */
@Composable
fun VpnPage(vpns: Vpns, selected: String, phone: Boolean, onPick: (String) -> Unit, onClose: () -> Unit) =
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) { VpnScreen(vpns, selected, phone, onPick, onClose) }

/** Choose the VPN of one playlist ([selected], empty = none), add a WireGuard or OpenVPN file, test or delete one. [phone]: pasted here, not sent from a phone. */
@Composable
internal fun VpnScreen(vpns: Vpns, selected: String, phone: Boolean, onPick: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val list by vpns.list.collectAsState()
    var picked by remember { mutableStateOf(selected) }
    var note by remember { mutableStateOf<String?>(null) } // what happened last: a test's answer, or what is wrong with a file
    var good by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<Job?>(null) }
    var deleting by remember { mutableStateOf(false) }
    var added by remember { mutableStateOf(0) } // the same file again may bring a new login
    val first = remember { FocusRequester() }
    fun pick(id: String) { test?.cancel(); picked = id; deleting = false; note = null; onPick(id) }
    fun check(id: String) {
        test?.cancel(); note = context.getString(R.string.vpn_testing); good = false
        test = scope.launch {
            try {
                val r = vpns.check(id)
                good = true
                note = r.address?.let { context.getString(R.string.vpn_ok, listOfNotNull(it, r.country?.let { c -> "($c)" }).joinToString(" ")) } ?: context.getString(R.string.vpn_part)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { note = e.uiText(context) ?: e.toString() }
        }
    }
    fun add(file: String, name: String, user: String = "", pass: String = "") {
        scope.launch {
            try { val v = withContext(Dispatchers.IO) { vpns.add(file, name, user, pass) }; added++; pick(v.id); check(v.id) } // chosen at once, and tried
            catch (e: java.io.IOException) { test?.cancel(); good = false; note = e.uiText(context) }
        }
    }
    val choose = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val uri = r.data?.data?.takeIf { r.resultCode == Activity.RESULT_OK } ?: return@rememberLauncherForActivityResult
        scope.launch {
            // A WireGuard file is a few hundred bytes, an OpenVPN one a few thousand: whatever else was picked isn't read whole.
            val text = withContext(Dispatchers.IO) { runCatching { context.contentResolver.openInputStream(uri)!!.use { s -> val b = ByteArray(MAX_FILE); var n = 0; while (n < b.size) { val k = s.read(b, n, b.size - n); if (k < 0) break; n += k }; String(b, 0, n) } }.getOrDefault("") }
            add(text, withContext(Dispatchers.IO) { displayName(context, uri) }.orEmpty())
        }
    }
    val addFile = { runCatching { choose.launch(pickFileIntent(if (phone) "*/*" else "application/octet-stream").apply { if (!phone) asked()?.putExtra(android.content.Intent.EXTRA_MIME_TYPES, arrayOf("application/octet-stream", "text/plain", "application/x-openvpn-profile")) }) }
        .onFailure { good = false; note = context.getString(R.string.vpn_no_picker) }; Unit }

    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
    val rows: @Composable (Modifier) -> Unit = { mod ->
        Column(mod, verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(stringResource(R.string.vpn_title), fontSize = 24.sp, color = Color.White)
            Text(stringResource(R.string.vpn_page_expl), fontSize = 13.sp, lineHeight = 18.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(bottom = 10.dp))
            Choice(stringResource(R.string.set_b_off), "", picked.isEmpty(), if (picked.isEmpty()) Modifier.focusRequester(first) else Modifier) { pick("") }
            val gone = picked.takeIf { it.isNotEmpty() && list.none { v -> v.id == it } }
            if (gone != null) Choice("⚠", stringResource(R.string.vpn_missing), true, Modifier.focusRequester(first)) { }
            list.forEach { v: Vpn -> Choice(v.name, if (v.openVpn) "OpenVPN · ${v.server}" else "WireGuard · ${v.server}", v.id == picked, if (v.id == picked) Modifier.focusRequester(first) else Modifier) { if (v.id != picked) pick(v.id); check(v.id) } }
            note?.let { Text(it, fontSize = 14.sp, lineHeight = 19.sp, color = if (good) Color(0xFF8CE99A) else if (test?.isActive == true) Color.White else Color(0xFFFF8A80), modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) }
            list.firstOrNull { it.id == picked && it.login }?.let { v -> androidx.compose.runtime.key(v.id, added) { Login(vpns, v.id) { check(v.id) } } }
            SettingRow(stringResource(R.string.vpn_add_file), stringResource(R.string.vpn_add_expl), null) { addFile() }
            if (phone) Paste { add(it, "") }
            if (list.any { it.id == picked }) {
                SettingRow(stringResource(R.string.vpn_test), "", null, busy = test?.isActive == true) { check(picked) }
                SettingRow(stringResource(R.string.vpn_delete), if (deleting) stringResource(R.string.vpn_delete_q) else "", null) {
                    if (!deleting) deleting = true else { val id = picked; runCatching { first.requestFocus() }; pick(""); scope.launch(Dispatchers.IO) { vpns.remove(id) } }
                }
            }
            Shop(phone)
            if (phone) SettingRow(stringResource(R.string.set_b_close), "", null) { onClose() }
        }
    }
    val page = Modifier.fillMaxSize().background(LocalTheme.current.colors.bg.last()).background(Color(0x66000000))
    if (phone) rows(page.windowInsetsPadding(WindowInsets.safeDrawing).verticalScroll(rememberScrollState()).padding(16.dp))
    else Row(page.padding(horizontal = 48.dp, vertical = 28.dp), horizontalArrangement = Arrangement.spacedBy(32.dp)) {
        rows(Modifier.width(560.dp).verticalScroll(rememberScrollState()))
        PhoneFormQr("vpn", stringResource(R.string.vpn_add_file), emptyList(), "",
            listOf(PhoneField("file", stringResource(R.string.vpn_field), file = true), PhoneField("name", stringResource(R.string.set_b_name_optional)),
                PhoneField("user", stringResource(R.string.vpn_form_user)), PhoneField("pass", stringResource(R.string.vpn_form_pass), secret = true)),
            onSubmit = { f -> add(f["file"].orEmpty(), f["name"].orEmpty(), f["user"].orEmpty().trim(), f["pass"].orEmpty()) }, Modifier.width(240.dp).padding(top = 56.dp))
    }
}

@Suppress("DEPRECATION")
private fun android.content.Intent.asked(): android.content.Intent? = getParcelableExtra(android.content.Intent.EXTRA_INTENT)

@Composable
private fun Choice(title: String, explanation: String, on: Boolean, modifier: Modifier, onClick: () -> Unit) =
    SettingRow(title, explanation, if (on) "✓ " + stringResource(R.string.vpn_using) else null, modifier, onClick = onClick)

/** Where to get a VPN that gives such a file. A phone opens the shop; a TV has no browser, so there it is only said. */
@Composable
private fun Shop(phone: Boolean) {
    val site = stringResource(R.string.vpn_shop_site)
    val title = stringResource(R.string.vpn_shop); val text = stringResource(R.string.vpn_shop_expl, site)
    val context = LocalContext.current
    if (phone) return SettingRow(title, text, null) { runCatching { context.startActivity(android.content.Intent(android.content.Intent.ACTION_VIEW, android.net.Uri.parse("https://" + site.replaceBefore('/', site.substringBefore('/').lowercase())))) } }
    val accent = LocalTheme.current.colors.accent
    Column(Modifier.padding(horizontal = 18.dp, vertical = 8.dp)) {
        Text(title, fontSize = 15.sp, color = Color.White)
        Text(androidx.compose.ui.text.buildAnnotatedString {
            append(text); val at = text.indexOf(site)
            addStyle(androidx.compose.ui.text.SpanStyle(color = accent, fontWeight = androidx.compose.ui.text.font.FontWeight.Bold), at, at + site.length)
        }, fontSize = 13.sp, lineHeight = 18.sp, color = LocalTheme.current.colors.muted)
    }
}

/** The user name and password an OpenVPN server asks for. Tried as soon as both are there. */
@Composable
private fun Login(vpns: Vpns, id: String, onSaved: () -> Unit) {
    val scope = rememberCoroutineScope()
    var user by remember { mutableStateOf(vpns.user(id)) }
    var whole by remember { mutableStateOf(vpns.login(id)) }
    EditRow(stringResource(R.string.set_b_username), stringResource(R.string.vpn_login_expl), user.ifEmpty { "–" }, user) { u -> user = u; scope.launch { if (withContext(Dispatchers.IO) { vpns.login(id, user = u) }) { whole = true; onSaved() } } }
    EditRow(stringResource(R.string.set_b_password), "", if (whole) "••••" else "–", "", secret = true) { p -> scope.launch { if (withContext(Dispatchers.IO) { vpns.login(id, pass = p) }) { whole = true; onSaved() } } }
}

/** The file's text, for a phone where it came in an email or on a web page. */
@Composable
private fun Paste(onDone: (String) -> Unit) {
    var text by remember { mutableStateOf<String?>(null) }
    SettingRow(stringResource(R.string.vpn_paste), "", null) { text = if (text == null) "" else null }
    val t = text ?: return
    BasicTextField(t, { text = it.take(MAX_FILE) }, textStyle = TextStyle(color = Color.White, fontSize = 13.sp, fontFamily = FontFamily.Monospace), cursorBrush = SolidColor(Color.White),
        modifier = Modifier.fillMaxWidth().heightIn(min = 160.dp, max = 260.dp).background(Color(0x1FFFFFFF), RoundedCornerShape(12.dp)).verticalScroll(rememberScrollState()).padding(12.dp))
    PillButton(stringResource(R.string.set_a_save)) { if (t.isNotBlank()) { onDone(t); text = null } }
}

private const val MAX_FILE = 64 * 1024
