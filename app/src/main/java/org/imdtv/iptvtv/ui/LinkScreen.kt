package org.imdtv.iptvtv.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.source.MyLink
import org.imdtv.iptvtv.data.source.MyLinks
import org.imdtv.iptvtv.data.support.PhoneField
import org.imdtv.iptvtv.ui.phone.*
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.theme.themeBackground

/** What is typed on the Play a Link page. */
private class LinkForm(val url: MutableState<String>, val name: MutableState<String>, val agent: MutableState<String>, val referer: MutableState<String>) {
    /** Red, or what became of it. */
    var says by mutableStateOf<Int?>(null)
    fun make(): MyLink? = MyLinks.make(url.value, name.value, agent.value, referer.value).also { says = if (it == null) R.string.link_bad else null }
        ?.takeIf { l -> !MyLinks.isPlaylist(l.url).also { if (it) says = R.string.link_playlist } }
}

/** Plays one address, and keeps the ones the user saves in a playlist of their own. */
@Composable
fun LinkScreen(app: AppViewModel, phone: Boolean, onBack: () -> Unit) {
    val f = LinkForm(rememberSaveable { mutableStateOf("") }, rememberSaveable { mutableStateOf("") }, rememberSaveable { mutableStateOf("") }, rememberSaveable { mutableStateOf("") }).let { remember { it } }
    val links by app.myLinks.collectAsState()
    var removing by remember { mutableStateOf<MyLink?>(null) }
    val play = { f.make()?.let(app::playLink); Unit }
    val save = { f.make()?.let { app.saveLink(it); f.says = R.string.link_saved }; Unit }
    if (phone) Column(Modifier.fillMaxSize()) {
        PageBar(stringResource(R.string.link_title), onBack)
        Scrolling(Modifier.imePadding()) {
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Quiet(stringResource(R.string.link_expl))
                Entry(stringResource(R.string.link_url), f.url.value, keyboard = KeyboardType.Uri, hint = "https://") { f.url.value = it }
                Entry(stringResource(R.string.set_b_name_optional), f.name.value) { f.name.value = it }
                Entry(stringResource(R.string.set_b_user_agent), f.agent.value) { f.agent.value = it }
                Entry(stringResource(R.string.link_referer), f.referer.value, keyboard = KeyboardType.Uri, last = true) { f.referer.value = it }
                Says(f)
                BigButton(stringResource(R.string.link_play), Modifier.fillMaxWidth(), icon = R.drawable.ic_ph_play, onClick = play)
                BigButton(stringResource(R.string.link_save), Modifier.fillMaxWidth(), primary = false, onClick = save)
            }
            if (links.isNotEmpty()) Head(stringResource(R.string.link_mine))
            links.forEach { l -> Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { Line(l.name, shownUrl(l), R.drawable.ic_ph_play) { app.playLink(l) } }
                IconTap(R.drawable.ic_ph_close, stringResource(R.string.set_b_remove)) { removing = l }
            } }
        }
    } else {
        val first = remember { FocusRequester() }
        LaunchedEffect(Unit) { withFrameNanos { }; runCatching { first.requestFocus() } }
        Column(Modifier.fillMaxSize().themeBackground(LocalTheme.current.colors.vodBg).padding(horizontal = 50.dp, vertical = 30.dp)) {
            Text(stringResource(R.string.link_title), fontSize = 26.sp, fontWeight = FontWeight.Bold, color = Color.White)
            Text(stringResource(R.string.link_expl), fontSize = 14.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(top = 2.dp, bottom = 14.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(28.dp)) {
                Column(Modifier.width(540.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FormField(stringResource(R.string.link_url), f.url.value, KeyboardType.Uri, modifier = Modifier.focusRequester(first)) { f.url.value = it }
                    FormField(stringResource(R.string.set_b_name_optional), f.name.value) { f.name.value = it }
                    FormField(stringResource(R.string.set_b_user_agent), f.agent.value) { f.agent.value = it }
                    FormField(stringResource(R.string.link_referer), f.referer.value, KeyboardType.Uri) { f.referer.value = it }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { FormButton(stringResource(R.string.link_play), Modifier.weight(1f), onClick = play); FormButton(stringResource(R.string.link_save), Modifier.weight(1f), onClick = save) }
                    Says(f)
                    if (links.isNotEmpty()) Text(stringResource(R.string.link_mine) + "  ·  " + stringResource(R.string.link_hint), fontSize = 13.sp, color = LocalTheme.current.colors.muted, modifier = Modifier.padding(top = 8.dp))
                    links.forEach { l -> key(l.url) { FocusBox({ app.playLink(l) }, Modifier.onLongOk { removing = l }) { on ->
                        val c = LocalTheme.current.colors
                        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(if (on) c.focus else c.cell).padding(horizontal = 16.dp, vertical = 8.dp)) {
                            Text(l.name, fontSize = 15.sp, fontWeight = FontWeight.Medium, color = if (on) c.onFocus else Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(shownUrl(l), fontSize = 12.sp, color = if (on) c.onFocus.copy(alpha = .75f) else c.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    } } }
                }
                // A long address is no fun with a remote.
                org.imdtv.iptvtv.ui.settings.PhoneFormQr("link", stringResource(R.string.link_title), emptyList(), "", listOf(PhoneField("url", stringResource(R.string.link_url), f.url.value), PhoneField("name", stringResource(R.string.set_b_name_optional), f.name.value),
                    PhoneField("agent", stringResource(R.string.set_b_user_agent), f.agent.value), PhoneField("referer", stringResource(R.string.link_referer), f.referer.value)),
                    onSubmit = { m -> f.url.value = m["url"].orEmpty().trim(); f.name.value = m["name"].orEmpty().trim(); f.agent.value = m["agent"].orEmpty().trim(); f.referer.value = m["referer"].orEmpty().trim(); f.make() }, Modifier.width(260.dp))
            }
        }
    }
    removing?.let { l -> CompositionLocalProvider(LocalMenuAnchor provides null, LocalMenuCentred provides true) { ContextMenu(l.name, listOf(stringResource(R.string.set_b_remove) to { app.removeLink(l); removing = null }, stringResource(R.string.live_cancel) to { removing = null })) { removing = null } } }
}

/** Without what follows the address: a link's key and login are nobody else's business. */
private fun shownUrl(l: MyLink) = org.imdtv.iptvtv.data.source.splitStreamHeaders(l.url).first.substringAfter("://").substringBefore('/').substringAfterLast('@')

@Composable
private fun Says(f: LinkForm) { f.says?.let { Text(stringResource(it), fontSize = 14.sp, lineHeight = 19.sp, color = if (it == R.string.link_saved) LocalTheme.current.colors.accent else Color(0xFFFF8A80)) } }
