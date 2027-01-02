package tv.ghostcable.desktop

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import org.imdtv.iptvtv.data.parental.Pin

/** The Android app's. */
val PROFILE_COLOURS = listOf(0xFF35E0D8, 0xFFFF8A65, 0xFFB388FF, 0xFFFFD54F, 0xFF81C784, 0xFFF06292, 0xFF64B5F6, 0xFFE0E0E0).map { Color(it) }

/** A small ghost in the profile's colour, drawn as on Android. */
@Composable
fun ProfileGhost(colour: Int, modifier: Modifier) = Canvas(modifier) {
    val c = PROFILE_COLOURS[colour.mod(PROFILE_COLOURS.size)]; drawRect(Brush.verticalGradient(listOf(c.copy(alpha = .38f), c.copy(alpha = .12f))))
    val w = size.width; val h = size.height; val l = w * .24f; val r = w * .76f; val top = h * .18f; val foot = h * .82f; val wave = (r - l) / 3
    drawPath(Path().apply {
        moveTo(l, foot); lineTo(l, top + (r - l) / 2); arcTo(Rect(l, top, r, top + (r - l)), 180f, 180f, false); lineTo(r, foot)
        for (i in 0 until 3) { val x = r - wave * i; quadraticTo(x - wave / 2, foot - h * .13f, x - wave, foot) }
        close()
    }, c)
    val eye = Size(w * .075f, h * .11f); for (x in listOf(.40f, .60f)) drawOval(Color(0xFF10181B), Offset(w * x - eye.width / 2, h * .40f), eye)
}

/** Who's watching?, before anything else shows. */
@Composable
fun WhoPage(app: App) = Box(Modifier.fillMaxSize(), Alignment.Center) {
    var locked by remember { mutableStateOf<Profile?>(null) }
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        T("Who's watching?", Modifier.padding(bottom = 30.dp), 30.sp, weight = FontWeight.Bold)
        for (row in app.config.profiles.chunked(4)) Row(Modifier.padding(bottom = 18.dp), Arrangement.spacedBy(18.dp)) {
            for (p in row) Column(Modifier.pressable(radius = 20.dp) { if (p.pin == null) app.watching(p) else locked = p }.padding(12.dp).width(132.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                ProfileGhost(p.colour, Modifier.size(128.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, C.line, RoundedCornerShape(18.dp)))
                Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { if (p.pin != null) { androidx.compose.material3.Icon(Icons.Filled.Lock, "Has a PIN", Modifier.size(15.dp), C.muted); Spacer(Modifier.width(5.dp)) }; T(p.name, size = 16.sp, weight = FontWeight.Medium) }
            }
        }
    }
    locked?.let { p -> PinWindow(p.name, "Enter the PIN", { Pin.matches(it, p.pin) }, { locked = null }) { locked = null; app.watching(p) } }
}

/** A PIN asked for over the whole window. */
class PinAsk(val title: String, val hint: String, val check: (String) -> Boolean, val done: (String) -> Unit)

/** Four digits. [check] false: wrong, start again. */
@Composable
fun PinWindow(title: String, hint: String, check: (String) -> Boolean, onAway: () -> Unit, onDone: (String) -> Unit) = Popup(360.dp, onAway) {
    var typed by remember(hint) { mutableStateOf("") }; var wrong by remember(hint) { mutableStateOf(false) }; val focus = remember { FocusRequester() }
    LaunchedEffect(hint) { focus.requestFocus() }
    T(title, size = 20.sp, weight = FontWeight.Bold); T(if (wrong) "That's not the PIN. Try again." else hint, Modifier.padding(top = 6.dp, bottom = 12.dp), color = if (wrong) C.bad else C.muted)
    Field("4 digits", typed, Modifier.fillMaxWidth().focusRequester(focus), secret = true) { s ->
        typed = s.filter { it in '0'..'9' }.take(4); if (typed.isNotEmpty()) wrong = false
        if (typed.length == 4) { val pin = typed; if (check(pin)) onDone(pin) else { wrong = true; typed = "" } }
    }
    Spacer(Modifier.height(16.dp)); Btn("Cancel", main = false, onClick = onAway)
}

/** Settings, Profiles. */
@Composable
fun ProfileSettings(app: App) {
    val c = app.config.withMain(); var open by remember { mutableStateOf<String?>(null) }; var name by remember { mutableStateOf("") }; var adding by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    /** A profile with a PIN is changed or opened only by someone who knows it. */
    fun asked(p: Profile, then: () -> Unit) { if (p.pin == null || p.id == c.profile) then() else app.pin = PinAsk(p.name, "Enter the PIN", { Pin.matches(it, p.pin) }) { then() } }
    fun newPin(p: Profile) { app.pin = PinAsk(p.name, "Choose a 4-digit PIN", { true }) { one -> app.pin = PinAsk(p.name, "Type the same PIN again", { it == one }) { app.set { c -> c.withMain().withPin(p.id, it) } } } }
    for (p in c.profiles) Column(Modifier.fillMaxWidth().padding(vertical = 3.dp).pressable(p.id == c.profile, idle = C.cell) { if (open == p.id) open = null else asked(p) { open = p.id; name = p.name; deleting = false } }.padding(14.dp, 10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ProfileGhost(p.colour, Modifier.size(42.dp).clip(RoundedCornerShape(10.dp))); Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) { T(p.name, weight = FontWeight.Medium); T((if (p.id == c.profile) "In use" else "Click to change it") + if (p.pin != null) " · has a PIN" else "", Modifier.padding(top = 2.dp), 12.5.sp, C.muted) }
            if (p.id != c.profile) Btn("Switch", main = false) { asked(p) { app.watching(p) } }
        }
        if (open == p.id) {
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) { Field("Name", name, Modifier.weight(1f)) { name = it.take(24) }; Spacer(Modifier.width(10.dp))
                Btn("Save", enabled = name.isNotBlank() && name.trim() != p.name) { app.set { it.withMain().editProfile(p.id) { x -> x.copy(name = name.trim()) } } } }
            Row(Modifier.padding(top = 10.dp), Arrangement.spacedBy(8.dp)) {
                Btn("Next color", main = false) { app.set { it.withMain().editProfile(p.id) { x -> x.copy(colour = (x.colour + 1) % PROFILE_COLOURS.size) } } }
                if (c.pinAllowed(p.id)) Btn(if (p.pin == null) "Set a PIN" else "Change PIN", main = false) { newPin(p) }
                if (p.pin != null) Btn("Remove PIN", main = false) { app.set { it.withPin(p.id, null) } }
                if (c.deleteAllowed(p.id)) { if (deleting) Btn("Delete with its favorites and history") { open = null; app.set { it.withoutProfile(p.id) } } else Btn("Delete", main = false) { deleting = true } }
            }
        }
    }
    if (c.profiles.size < MAX_PROFILES) { Spacer(Modifier.height(8.dp))
        if (adding) { var new by remember { mutableStateOf("") }; Row(verticalAlignment = Alignment.CenterVertically) { Field("Name", new, Modifier.weight(1f)) { new = it.take(24) }; Spacer(Modifier.width(10.dp)); Btn("Add", enabled = new.isNotBlank()) { app.set { it.withMain().withProfile(new) }; adding = false }; Spacer(Modifier.width(8.dp)); Btn("Cancel", main = false) { adding = false } } }
        else Btn("Add a profile", main = false, icon = Icons.Filled.Add) { adding = true }
    }
    T("Each profile has its own favorites, watch history and SportsHub teams. Playlists and other settings are shared.", Modifier.padding(top = 6.dp), 12.5.sp, C.muted, lines = 2)
}
