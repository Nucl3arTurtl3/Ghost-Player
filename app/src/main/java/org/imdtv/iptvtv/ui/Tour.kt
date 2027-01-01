package org.imdtv.iptvtv.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.tv.material3.Text
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.settings.AppSettings
import org.imdtv.iptvtv.ui.theme.LocalTheme

/** The short tour: by itself once, on the first page after the very first playlist; later only from Settings. */
class Tour(context: Context) {
    private val prefs = context.getSharedPreferences("tour", Context.MODE_PRIVATE)
    val open = MutableStateFlow(false)

    /** The app started with nothing in it. Someone who updates never comes past here. */
    fun firstStart() { if (!prefs.contains(DUE)) prefs.edit().putBoolean(DUE, true).apply() }
    val due get() = prefs.getBoolean(DUE, false)
    fun close() { open.value = false; prefs.edit().putBoolean(DUE, false).apply() }

    private companion object { const val DUE = "due" }
}

/** What of the remote a step is about; GEAR and the phone's steps have a picture instead. */
internal enum class TourKey { UP, LEFT, OK, UP_DOWN, GEAR, NONE }
internal class TourStep(val key: TourKey, @StringRes val title: Int, @StringRes val text: Int)

/** Only what works with these settings: a theme without a top menu has nothing to hold Up for. */
internal fun tourSteps(phone: Boolean, s: AppSettings): List<TourStep> = if (phone) listOf(
    TourStep(TourKey.NONE, R.string.tour_p_tabs, R.string.tour_p_tabs_text),
    TourStep(TourKey.NONE, R.string.tour_p_live, R.string.tour_p_live_text),
    TourStep(TourKey.NONE, R.string.tour_p_full, R.string.tour_p_full_text),
    TourStep(TourKey.GEAR, R.string.tour_p_gear, R.string.tour_p_gear_text),
) else listOfNotNull(
    TourStep(TourKey.UP, R.string.tour_up, R.string.tour_up_text).takeIf { s.holdUpMenu && s.theme !in NO_TOP_MENU },
    TourStep(TourKey.LEFT, R.string.tour_left, R.string.tour_left_text),
    TourStep(TourKey.OK, R.string.tour_ok, R.string.tour_ok_text),
    TourStep(TourKey.UP_DOWN, R.string.tour_zap, R.string.tour_zap_text).takeIf { !s.zapLeftRight && s.dpadKeys.isEmpty() },
    TourStep(TourKey.GEAR, R.string.tour_gear, R.string.tour_gear_text),
)

/** Opens the tour when it's due, and shows it. */
@Composable
internal fun TourHost(tour: Tour, stack: List<Screen>, s: AppSettings, phone: Boolean) {
    val top = stack.last()
    LaunchedEffect(top, stack.size) {
        if (top is Screen.Setup && stack.size == 1) tour.firstStart()
        else if ((top == Screen.Home || top == Screen.Live || top == Screen.Vod) && tour.due) { delay(1_500); tour.open.value = true }
    }
    if (tour.open.collectAsState().value) TourCard(tourSteps(phone, s), phone, tour::close)
}

@Composable
private fun TourCard(steps: List<TourStep>, phone: Boolean, onClose: () -> Unit) {
    var at by remember { mutableIntStateOf(0) }
    val step = steps[at.coerceAtMost(steps.lastIndex)]
    val next = remember { FocusRequester() }
    GuideCard(stringResource(R.string.tour_title), at to steps.size, onClose, buttons = {
        GuidePill(stringResource(if (at < steps.lastIndex) R.string.tour_next else R.string.tour_done), Modifier.focusRequester(next)) { if (at < steps.lastIndex) at++ else onClose() }
        if (at < steps.lastIndex) GuidePill(stringResource(R.string.tour_skip), Modifier, main = false, onClose)
    }) {
        val words = @Composable { m: Modifier ->
            Column(m) {
                Text(stringResource(step.title), fontSize = 22.sp, fontWeight = FontWeight.Bold, color = Color.White)
                Text(stringResource(step.text), fontSize = 16.sp, lineHeight = 23.sp, color = Color(0xFFD5DEE0), modifier = Modifier.padding(top = 8.dp))
            }
        }
        if (phone) Column(Modifier.padding(vertical = 18.dp).heightIn(min = 190.dp).verticalScroll(rememberScrollState())) {
            if (step.key == TourKey.GEAR) { Picture(step.key); Spacer(Modifier.size(14.dp)) }
            words(Modifier)
        } else Row(Modifier.padding(vertical = 18.dp).heightIn(min = 150.dp), verticalAlignment = Alignment.CenterVertically) {
            Picture(step.key); Spacer(Modifier.size(26.dp)); words(Modifier.weight(1f))
        }
    }
    LaunchedEffect(Unit) { androidx.compose.runtime.withFrameNanos { }; runCatching { next.requestFocus() } }
}

/** The window of the tour and of the Sync steps: a line on top, the step, then the buttons with a dot for each step. */
@Composable
internal fun GuideCard(title: String, /** Which step, of how many. */ at: Pair<Int, Int>, onBack: () -> Unit, buttons: @Composable () -> Unit, content: @Composable () -> Unit) {
    val c = LocalTheme.current.colors
    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Column(Modifier.padding(20.dp).widthIn(max = 620.dp).clip(RoundedCornerShape(24.dp)).background(Color(0xFF101A1D)).border(1.5.dp, c.accent, RoundedCornerShape(24.dp)).padding(24.dp)) {
            Text(title, fontSize = 14.sp, color = c.muted)
            Box(Modifier.weight(1f, fill = false)) { content() }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                buttons()
                Spacer(Modifier.weight(1f))
                repeat(at.second) { Box(Modifier.size(8.dp).clip(CircleShape).background(if (it == at.first) c.accent else Color(0x40FFFFFF))) }
            }
        }
    }
}

@Composable
internal fun GuidePill(label: String, modifier: Modifier, main: Boolean = true, onClick: () -> Unit) = FocusBox(onClick, modifier) { f ->
    Text(label, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White, maxLines = 1,
        modifier = Modifier.clip(CircleShape).background(if (f) Color.White else if (main) Color(0x40FFFFFF) else Color(0x1AFFFFFF)).padding(horizontal = 20.dp, vertical = 10.dp))
}

/** The remote's ring with the key it's about lit, or the Settings gear. */
@Composable
private fun Picture(key: TourKey) {
    val c = LocalTheme.current.colors
    if (key == TourKey.GEAR) return Box(Modifier.size(if (LocalMenuCentred.current) 64.dp else 130.dp).clip(CircleShape).background(Color(0xFF1D2A2E)), contentAlignment = Alignment.Center) {
        androidx.compose.foundation.Image(painterResource(R.drawable.ic_tab_settings), null, Modifier.size(if (LocalMenuCentred.current) 32.dp else 62.dp), colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(c.accent))
    }
    Box(Modifier.size(130.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(130.dp)) {
            val off = Color(0xFF1D2A2E)
            drawCircle(off)
            fun lit(start: Float) = drawArc(c.accent, start, 90f, useCenter = true, topLeft = Offset.Zero, size = Size(size.width, size.height))
            when (key) { TourKey.UP -> lit(225f); TourKey.LEFT -> lit(135f); TourKey.UP_DOWN -> { lit(225f); lit(45f) }; else -> Unit }
            drawCircle(Color(0xFF101A1D), size.width * .25f)
            drawCircle(if (key == TourKey.OK) c.accent else off, size.width * .21f)
        }
        Text("OK", fontSize = 15.sp, fontWeight = FontWeight.Bold, color = if (key == TourKey.OK) Color.Black else Color(0xFF8C9A9E))
    }
}
