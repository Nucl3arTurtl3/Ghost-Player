package org.imdtv.iptvtv.ui.vod

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Text
import coil.compose.AsyncImage
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.ui.FocusBox
import org.imdtv.iptvtv.ui.Spinner
import org.imdtv.iptvtv.ui.theme.LocalTheme
import org.imdtv.iptvtv.ui.theme.themeBackground

/** A few questions, one at a time, then five titles that fit. On a TV and, with [phone], on a phone. */
@Composable
fun DiscoverScreen(vm: VodViewModel, phone: Boolean = false, onOpen: (VodItem) -> Unit) {
    val d = vm.discover
    val c = LocalTheme.current.colors
    val five = d.five
    BackHandler(enabled = five != null || d.looking || d.step > 0) { d.back() }
    Column((if (phone) Modifier.fillMaxSize() else Modifier.fillMaxSize().themeBackground(c.vodBg)).verticalScroll(rememberScrollState())
        .padding(horizontal = if (phone) 18.dp else 50.dp, vertical = if (phone) 12.dp else 34.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        when {
            d.looking && five == null -> Box(Modifier.fillMaxWidth().padding(top = 140.dp), contentAlignment = Alignment.Center) { Spinner(size = 34.dp) }
            five != null -> Five(vm, d, five, phone, onOpen)
            else -> Ask(d, phone)
        }
    }
}

@Composable
private fun ColumnScope.Ask(d: Discover, phone: Boolean) {
    val c = LocalTheme.current.colors
    val q = d.questions[d.step.coerceAtMost(d.questions.lastIndex)]
    val a = d.answers
    Row(Modifier.padding(top = if (phone) 6.dp else 18.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        repeat(d.questions.size) { i -> Box(Modifier.size(if (i == d.step) 26.dp else 8.dp, 8.dp).clip(CircleShape).background(if (i <= d.step) c.accent else Color(0x33FFFFFF))) }
    }
    Text(stringResource(q.text), fontSize = if (phone) 25.sp else 30.sp, lineHeight = if (phone) 31.sp else 36.sp, fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center,
        modifier = Modifier.padding(top = 18.dp, bottom = if (phone) 18.dp else 26.dp))
    val choices: List<Triple<Int, Boolean, Answers>> = when (q) {
        Question.KIND -> listOf(Triple(R.string.live_tab_movies, a.kind == Kind.MOVIE, a.copy(kind = Kind.MOVIE)), Triple(R.string.live_tab_series, a.kind == Kind.SERIES, a.copy(kind = Kind.SERIES)))
        Question.MOOD -> Mood.of(a.kind).map { Triple(it.label, it == a.mood, a.copy(mood = it)) }
        Question.TIME -> Span.entries.mapNotNull { t -> t.label(a.kind)?.let { Triple(it, t == a.time, a.copy(time = t)) } }
        Question.AGE -> Age.entries.map { Triple(it.label, it == a.age, a.copy(age = it)) }
    }
    // The remote starts on the first choice, or on what was answered before once you come back to it.
    val first = remember(q) { FocusRequester() }
    val start = if (d.returned) choices.indexOfFirst { it.second }.coerceAtLeast(0) else 0
    LaunchedEffect(q) { withFrameNanos { }; withFrameNanos { }; runCatching { first.requestFocus() } }
    val across = if (phone || choices.size <= 4) 2 else 3
    Column(Modifier.widthIn(max = if (across == 3) 780.dp else 560.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        choices.withIndex().chunked(across).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                row.forEach { (i, o) -> Choice(stringResource(o.first), Modifier.weight(1f).then(if (i == start) Modifier.focusRequester(first) else Modifier)) { d.answer(o.third) } }
                repeat(across - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
    if (d.noKey && q == Question.AGE) Text(stringResource(R.string.discover_key), fontSize = 13.sp, lineHeight = 18.sp, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 24.dp).widthIn(max = 520.dp))
}

@Composable
private fun Choice(text: String, modifier: Modifier = Modifier, small: Boolean = false, onClick: () -> Unit) = FocusBox(onClick = onClick, modifier = modifier) { f ->
    Box((if (small) Modifier.heightIn(min = 44.dp) else Modifier.fillMaxWidth().heightIn(min = 62.dp)).clip(RoundedCornerShape(31.dp)).background(if (f) Color.White else Color(0x1FFFFFFF))
        .border(1.dp, if (f) Color.White else Color(0x26FFFFFF), RoundedCornerShape(31.dp)).padding(horizontal = 20.dp, vertical = 8.dp), contentAlignment = Alignment.Center) {
        Text(text, fontSize = if (small) 15.sp else 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White, textAlign = TextAlign.Center)
    }
}

@Composable
private fun ColumnScope.Five(vm: VodViewModel, d: Discover, five: List<VodItem>, phone: Boolean, onOpen: (VodItem) -> Unit) {
    val c = LocalTheme.current.colors
    val start = five.indexOfFirst { it.detailKey == d.focus }.coerceAtLeast(0)
    val first = remember(five) { FocusRequester() }
    LaunchedEffect(five) { withFrameNanos { }; withFrameNanos { }; runCatching { first.requestFocus() } }
    val a = d.answers
    Text(stringResource(if (five.isNotEmpty()) R.string.discover_results else if (d.over) R.string.discover_over else R.string.discover_none), fontSize = if (phone) 24.sp else 28.sp, lineHeight = 33.sp,
        fontWeight = FontWeight.Bold, color = Color.White, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
    Text(listOfNotNull(stringResource(if (a.kind == Kind.MOVIE) R.string.live_tab_movies else R.string.live_tab_series), stringResource(a.mood.label),
        a.time.takeIf { it != Span.ANY && Question.TIME in d.questions }?.label(a.kind)?.let { stringResource(it) }, a.age.takeIf { it != Age.ANY }?.let { stringResource(it.label) }).joinToString("  ·  "),
        fontSize = 14.sp, color = c.accent, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 6.dp, bottom = 16.dp))
    val details by vm.details.collectAsState()
    if (phone) five.forEach { i ->
        LaunchedEffect(i.detailKey) { vm.loadDetail(i) }
        FocusBox(onClick = { d.focus = i.detailKey; onOpen(i) }, modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                AsyncImage(i.poster, null, contentScale = ContentScale.Crop, modifier = Modifier.size(80.dp, 120.dp).clip(RoundedCornerShape(12.dp)).background(c.vodCard))
                Column(Modifier.weight(1f).padding(start = 14.dp)) {
                    Text(i.name, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, color = Color.White, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(factsOf(i, details[i.detailKey]), fontSize = 13.sp, color = c.muted, modifier = Modifier.padding(top = 3.dp))
                    details[i.detailKey]?.plot?.let { Text(it, fontSize = 13.sp, lineHeight = 17.sp, color = Color(0xFFD5DDDE), maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp)) }
                }
            }
        }
    } else if (five.isNotEmpty()) {
        var on by remember(five) { mutableStateOf(five[start]) }
        LaunchedEffect(on.detailKey) { kotlinx.coroutines.delay(300); vm.loadDetail(on) }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            five.forEachIndexed { n, i -> Poster(i, if (n == start) Modifier.focusRequester(first) else Modifier, height = 200.dp, onFocused = { on = i }) { d.focus = i.detailKey; onOpen(i) } }
        }
        // Its own height whatever it says, so the buttons below stay where they are.
        Column(Modifier.widthIn(max = 720.dp).height(104.dp).padding(top = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(on.name, fontSize = 19.sp, fontWeight = FontWeight.Bold, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(factsOf(on, details[on.detailKey]), fontSize = 13.sp, color = c.muted, maxLines = 1, modifier = Modifier.padding(top = 2.dp))
            details[on.detailKey]?.plot?.let { Text(it, fontSize = 13.sp, lineHeight = 18.sp, color = Color(0xFFD6D6D6), maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
        if (five.isNotEmpty()) Choice(stringResource(R.string.discover_more), small = true) { d.next() }
        Choice(stringResource(R.string.discover_again), if (five.isEmpty()) Modifier.focusRequester(first) else Modifier, small = true) { d.open() }
        if (d.looking) Spinner(size = 22.dp)
    }
    if (d.noKey) Text(stringResource(R.string.discover_key), fontSize = 12.sp, lineHeight = 16.sp, color = c.muted, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp))
}

private fun factsOf(i: VodItem, d: VodDetail?): String = listOfNotNull(i.year?.toString(), d?.durationSecs?.takeIf { it > 0 }?.let { org.imdtv.iptvtv.ui.vod.discoverMinutes(it) }, d?.genre, i.rating?.takeIf { it > 0 }?.let { "★ %.1f".format(it) }).joinToString("  ·  ")
internal fun discoverMinutes(secs: Int): String = (secs / 60).let { if (it >= 60) "${it / 60}h ${it % 60}m" else "${it}m" }
