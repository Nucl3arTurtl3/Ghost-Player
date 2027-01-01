package org.imdtv.iptvtv.ui.settings

import android.content.Context
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.ui.focus.focusProperties
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.sync.FoundBox
import org.imdtv.iptvtv.data.sync.SyncManager
import org.imdtv.iptvtv.data.sync.SyncRole
import org.imdtv.iptvtv.data.sync.SyncVia
import org.imdtv.iptvtv.ui.Field
import org.imdtv.iptvtv.ui.GuideCard
import org.imdtv.iptvtv.ui.GuidePill
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** Opens by itself the first time Sync is opened, for someone who has never set it up. */
internal object SyncGuide {
    private fun prefs(c: Context) = c.getSharedPreferences("tour", Context.MODE_PRIVATE)
    fun due(c: Context, role: SyncRole) = role == SyncRole.OFF && !prefs(c).getBoolean("sync_seen", false)
    fun seen(c: Context) = prefs(c).edit().putBoolean("sync_seen", true).apply()
}

/** In the order they are gone through: FROM_* on the box to copy, TO_* on the one that copies it. */
private enum class Step(val dot: Int) { WAY(0), FROM_GO(1), FROM_WAIT(2), TO_GO(1), TO_PICK(2), TO_CODE(2), DONE(3) }

/** Setting up Sync on the home network, one step a screen. It turns Sync on and pairs, as the rows on the page do. */
@Composable
internal fun SyncGuideCard(sync: SyncManager, /** The main boxes on the network. */ boxes: () -> Flow<List<FoundBox>> = sync::browse, onClose: () -> Unit) {
    val state by sync.state.collectAsState()
    val scope = rememberCoroutineScope()
    val muted = LocalTheme.current.colors.muted
    val main = remember { FocusRequester() }; val pick = remember { FocusRequester() }
    var step by remember { mutableStateOf(Step.WAY) }
    var box by remember { mutableStateOf<FoundBox?>(null) }
    var with by remember { mutableStateOf("") } // the box it was paired with
    var before by remember { mutableStateOf(emptySet<String>()) } // followers from earlier
    var code by remember { mutableStateOf("") }
    var wrong by remember { mutableStateOf<Int?>(null) }
    var busy by remember { mutableStateOf(false) }
    val paired = state.followers.isNotEmpty() || state.master != null

    fun go(to: Step) { wrong = null; step = to }
    fun back() = when (step) { Step.FROM_GO, Step.TO_GO -> go(Step.WAY); Step.FROM_WAIT -> go(Step.FROM_GO); Step.TO_PICK -> go(Step.TO_GO); Step.TO_CODE -> go(Step.TO_PICK); else -> onClose() }
    /** Sync on, over the home network at least. */
    fun turnOn(role: SyncRole, then: Step) { if (!busy) { busy = true; scope.launch {
        sync.setRole(role); if (sync.state.value.via == SyncVia.DRIVE) sync.setVia(SyncVia.BOTH)
        before = sync.state.value.followers.map { it.id }.toSet(); busy = false; go(then)
    } } }
    fun knock(b: FoundBox) { if (!busy) { busy = true; scope.launch { val ok = sync.hello(b); busy = false; box = b; code = ""; if (ok) go(Step.TO_CODE) else wrong = R.string.set_b_cant_reach } } }
    fun pair(b: FoundBox) { if (!busy) { busy = true; scope.launch { val ok = sync.pair(b, code.trim()); busy = false; if (ok) { with = b.name; go(Step.DONE) } else { box = null; go(Step.TO_PICK); wrong = R.string.set_b_wrong_code } } } }

    if (step == Step.FROM_WAIT) state.followers.firstOrNull { it.id !in before }?.let { f -> LaunchedEffect(f.id) { with = f.name; go(Step.DONE) } }
    val found = if (step == Step.TO_PICK) remember { boxes() }.collectAsState(initial = emptyList()).value else emptyList()

    val way = stringResource(R.string.set_b_settings) + " › " + stringResource(R.string.set_b_group_backup) + " › " + stringResource(R.string.set_b_sync)
    val from = stringResource(R.string.sg_from); val to = stringResource(R.string.sg_to)
    GuideCard(stringResource(R.string.set_b_sync), step.dot to 4, ::back, buttons = {
        when (step) {
            Step.WAY -> GuidePill(stringResource(R.string.set_b_cancel), Modifier, main = false, onClick = onClose)
            Step.FROM_GO -> GuidePill(stringResource(R.string.tour_next), Modifier.focusRequester(main)) { turnOn(SyncRole.MASTER, Step.FROM_WAIT) }
            Step.TO_GO -> GuidePill(stringResource(R.string.tour_next), Modifier.focusRequester(main)) { turnOn(SyncRole.FOLLOWER, Step.TO_PICK) }
            Step.TO_CODE -> GuidePill(stringResource(R.string.set_b_pair), Modifier.focusRequester(main)) { box?.let(::pair) }
            Step.DONE -> GuidePill(stringResource(R.string.set_b_ok), Modifier.focusRequester(main), onClick = onClose)
            else -> Unit
        }
        if (step != Step.WAY && step != Step.DONE) GuidePill(stringResource(R.string.sg_back), if (step == Step.FROM_WAIT || step == Step.TO_PICK) Modifier.focusRequester(main) else Modifier, main = false) { back() }
    }) {
        @Composable fun words(title: String, vararg text: String) {
            Text(title, fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
            text.forEach { Text(it, fontSize = 16.sp, lineHeight = 23.sp, color = Color(0xFFD5DEE0)) }
        }
        Column(Modifier.padding(vertical = 18.dp).heightIn(min = 170.dp).fillMaxWidth().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (step) {
                Step.WAY -> {
                    words(stringResource(R.string.sg_way), stringResource(R.string.sg_way_text))
                    GuidePill(from, Modifier.focusRequester(main)) { go(Step.FROM_GO) }
                    GuidePill(to, Modifier) { go(Step.TO_GO) }
                    if (paired) Text(stringResource(R.string.sg_forget), fontSize = 14.sp, color = muted)
                }
                Step.FROM_GO -> words(stringResource(R.string.sg_other), stringResource(R.string.sg_go_text, way, to))
                Step.FROM_WAIT -> words(stringResource(R.string.sg_wait), stringResource(R.string.sg_wait_text, sync.boxName))
                Step.TO_GO -> words(stringResource(R.string.sg_first), stringResource(R.string.sg_go_text, way, from), stringResource(R.string.sg_replace))
                Step.TO_PICK -> {
                    words(stringResource(R.string.sg_pick))
                    wrong?.let { Text(stringResource(it, box?.name ?: ""), fontSize = 15.sp, color = LocalTheme.current.colors.accent) }
                    found.forEachIndexed { i, b -> androidx.compose.runtime.key(b.name) { GuidePill(b.name, if (i == 0) Modifier.focusRequester(pick) else Modifier) { knock(b) } } }
                    if (found.isEmpty()) {
                        var slow by remember { mutableStateOf(false) }
                        LaunchedEffect(Unit) { delay(8_000); slow = true }
                        Text(stringResource(if (slow) R.string.sg_none else R.string.sg_looking), fontSize = 16.sp, lineHeight = 23.sp, color = Color(0xFFD5DEE0))
                    }
                }
                Step.TO_CODE -> {
                    words(stringResource(R.string.sg_code), stringResource(R.string.sg_code_text, box?.name ?: ""))
                    val field = remember { FocusRequester() }
                    LaunchedEffect(Unit) { withFrameNanos { }; runCatching { field.requestFocus() } }
                    Field("", code, KeyboardType.Number, modifier = Modifier.focusRequester(field).focusProperties { down = main }) { code = it.filter(Char::isDigit).take(6) }
                }
                Step.DONE -> words(stringResource(R.string.sg_done), stringResource(if (state.role == SyncRole.MASTER) R.string.sg_done_from else R.string.sg_done_to, with), stringResource(R.string.sg_watched))
            }
        }
    }
    LaunchedEffect(found.isEmpty()) { if (found.isNotEmpty()) { withFrameNanos { }; runCatching { pick.requestFocus() } } } // the first one found, ready to press
    LaunchedEffect(step) { if (step != Step.TO_CODE) { withFrameNanos { }; runCatching { main.requestFocus() } } }
}
