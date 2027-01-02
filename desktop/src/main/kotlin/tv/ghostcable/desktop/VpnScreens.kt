package tv.ghostcable.desktop

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.R

/** The VPN a playlist has now, and what to do with another choice. */
class VpnChoice(val selected: String, val onPick: (String) -> Unit)

/** Choose a playlist's VPN, add a file, test or delete one. */
@Composable
fun VpnWindow(app: App, c: VpnChoice) = Popup(620.dp, { app.choosingVpn = null }) {
    val scope = rememberCoroutineScope(); val list by vpns.list.collectAsState()
    var picked by remember { mutableStateOf(c.selected) }; var note by remember { mutableStateOf<String?>(null) }; var good by remember { mutableStateOf(false) }
    var test by remember { mutableStateOf<Job?>(null) }; var deleting by remember { mutableStateOf(false) }; var paste by remember { mutableStateOf<String?>(null) }; var added by remember { mutableStateOf(0) }
    fun pick(id: String) { test?.cancel(); picked = id; note = null; deleting = false; c.onPick(id) }
    fun check(id: String) { test?.cancel(); note = words(R.string.vpn_testing); good = false
        test = scope.launch {
            try { val r = vpns.check(id); good = true; note = r.address?.let { words(R.string.vpn_ok).format(listOfNotNull(it, r.country?.let { x -> "($x)" }).joinToString(" ")) } ?: words(R.string.vpn_part) }
            catch (e: CancellationException) { throw e } catch (e: Exception) { note = plainError(e) }
        } }
    fun add(text: String, name: String) { scope.launch { try { val v = withContext(Dispatchers.IO) { addVpn(text, name) }; added++; paste = null; pick(v.id); check(v.id) } catch (e: java.io.IOException) { test?.cancel(); good = false; note = plainError(e) } } }
    Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
        T("VPN for this playlist", size = 20.sp, weight = FontWeight.Bold)
        T(if (OPENVPN) words(R.string.vpn_page_expl) else "You need a VPN account that gives you a WireGuard file (.conf). Only this playlist uses the VPN. If the VPN stops, the playlist stops too: it never goes around it.", Modifier.padding(top = 6.dp, bottom = 14.dp), 12.5.sp, C.muted, lines = 5)
        @Composable fun line(name: String, about: String, on: Boolean, f: () -> Unit) = Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(on, idle = C.cell, onClick = f).padding(14.dp, 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { T(name, weight = FontWeight.Medium); if (about.isNotEmpty()) T(about, size = 12.sp, color = C.muted, lines = 3) }; if (on) Icon(Icons.Filled.Check, null, tint = C.accent) }
        line("Off", "", picked.isEmpty()) { pick("") }
        if (picked.isNotEmpty() && list.none { it.id == picked }) line("Missing", "This playlist's VPN isn't on this computer. Add its file again, or choose Off.", true) {}
        for (v in list) line(v.name, (if (v.openVpn) "OpenVPN" else "WireGuard") + " · " + v.server, v.id == picked) { if (v.id != picked) pick(v.id); check(v.id) }
        note?.let { T(it, Modifier.padding(14.dp, 8.dp), 13.5.sp, if (good) C.accent else if (test?.isActive == true) C.text else C.bad, lines = 4) }
        list.find { it.id == picked && it.login }?.let { v -> key(v.id, added) {
            var user by remember { mutableStateOf(vpns.user(v.id)) }; var pass by remember { mutableStateOf("") }
            T(words(R.string.vpn_login_expl), Modifier.padding(14.dp, 4.dp), 12.5.sp, C.muted)
            Row(Modifier.padding(vertical = 4.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) { Field("Username", user, Modifier.weight(1f)) { user = it }; Field("Password", pass, Modifier.weight(1f), secret = true) { pass = it }
                Btn("Save", enabled = user.isNotBlank() && pass.isNotEmpty()) { scope.launch { if (withContext(Dispatchers.IO) { vpns.login(v.id, user.trim(), pass) }) check(v.id) } } }
        } }
        Row(Modifier.padding(top = 12.dp), Arrangement.spacedBy(8.dp)) {
            Btn("Add a VPN file", icon = Icons.Filled.FolderOpen) { chooseFile("Choose a VPN file", "*.conf;*.ovpn")?.let { f -> scope.launch { add(withContext(Dispatchers.IO) { runCatching { f.inputStream().use { String(it.readNBytes(64 * 1024)) } }.getOrDefault("") }, f.name) } } }
            Btn("Paste its text", main = false) { paste = if (paste == null) "" else null }
            if (list.any { it.id == picked }) Btn("Test", main = false) { check(picked) }
        }
        paste?.let { t -> OutlinedTextField(t, { paste = it.take(64 * 1024) }, Modifier.fillMaxWidth().padding(top = 10.dp).height(150.dp), placeholder = { Text("[Interface]…", color = C.muted) }); Spacer(Modifier.height(8.dp)); Btn("Save this text", enabled = t.isNotBlank()) { add(t, "") } }
        if (list.any { it.id == picked }) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (!deleting) TextButton({ deleting = true }) { Text("Delete this VPN", color = C.bad) }
            else { T("Playlists that use it won't work until you choose another VPN or Off.", Modifier.weight(1f), 12.5.sp, C.muted, lines = 2); Btn("Delete") { val id = picked; pick(""); scope.launch(Dispatchers.IO) { vpns.remove(id) } }; Spacer(Modifier.width(8.dp)); Btn("Keep", main = false) { deleting = false } }
        }
        T(words(R.string.vpn_shop) + " " + words(R.string.vpn_shop_expl).format(words(R.string.vpn_shop_site)), Modifier.padding(top = 8.dp).pressable { browse("https://ghostcable.vip/p/veil-vpn") }.padding(14.dp, 8.dp), 12.5.sp, C.accent, lines = 2)
    }
    Row(Modifier.fillMaxWidth().padding(top = 12.dp), Arrangement.End, Alignment.CenterVertically) { T("Then press Save and open.", Modifier.padding(end = 14.dp), 12.5.sp, C.muted); Btn("Done") { app.choosingVpn = null } }
}
