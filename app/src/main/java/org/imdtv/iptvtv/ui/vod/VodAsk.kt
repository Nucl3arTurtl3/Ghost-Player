package org.imdtv.iptvtv.ui.vod

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.tv.material3.Icon
import androidx.tv.material3.Text
import org.imdtv.iptvtv.R
import org.imdtv.iptvtv.data.model.Kind
import org.imdtv.iptvtv.ui.FocusBox
import org.imdtv.iptvtv.ui.LocalMenuAnchor
import org.imdtv.iptvtv.ui.LocalMenuCentred
import org.imdtv.iptvtv.ui.MenuFrame
import org.imdtv.iptvtv.ui.theme.LocalTheme

private val KINDS = listOf(Triple(Kind.MOVIE, R.drawable.ic_tab_movies, R.string.live_tab_movies), Triple(Kind.SERIES, R.drawable.ic_tab_series, R.string.live_tab_series))

/** Videos on Demand was picked: Movies or TV Shows? A window in the middle of the screen, on a TV and a phone; [last] (looked at before) has the focus. */
@Composable
fun VodAsk(last: Kind, onDismiss: () -> Unit, /** Can't decide: a few questions. */ onDiscover: () -> Unit, onPick: (Kind) -> Unit) = CompositionLocalProvider(LocalMenuCentred provides true, LocalMenuAnchor provides null) {
    MenuFrame(stringResource(R.string.vod_ask), onDismiss) { first ->
        val c = LocalTheme.current.colors
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            KINDS.forEach { (k, icon, label) ->
                FocusBox(onClick = { onPick(k) }, modifier = Modifier.weight(1f).then(if (k == last) Modifier.focusRequester(first) else Modifier)) { f ->
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (f) Color.White else Color(0x1AFFFFFF))
                        .border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(14.dp)).padding(horizontal = 8.dp, vertical = 22.dp),
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Icon(painterResource(icon), null, tint = if (f) Color.Black else c.accent, modifier = Modifier.size(40.dp))
                        Text(stringResource(label), fontSize = 18.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, color = if (f) Color.Black else Color.White)
                    }
                }
            }
        }
        FocusBox(onClick = onDiscover, modifier = Modifier.padding(top = 12.dp)) { f ->
            Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (f) Color.White else Color(0x1AFFFFFF)).border(1.dp, Color(0x26FFFFFF), RoundedCornerShape(14.dp))
                .padding(horizontal = 18.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(painterResource(R.drawable.ic_discover), null, tint = if (f) Color.Black else c.accent, modifier = Modifier.size(30.dp))
                Column {
                    Text(stringResource(R.string.discover_help), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = if (f) Color.Black else Color.White)
                    Text(stringResource(R.string.discover_help_expl), fontSize = 13.sp, lineHeight = 17.sp, color = if (f) Color(0xCC000000) else c.muted)
                }
            }
        }
    }
}

/** On the page itself: Movies | TV Shows, to go from one to the other. [plain]: the other one's text, on a theme with a light page. */
@Composable
fun KindChips(kind: Kind, modifier: Modifier = Modifier, plain: Color = Color.White, onKind: (Kind) -> Unit) = Row(modifier, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
    val c = LocalTheme.current.colors
    KINDS.forEach { (k, _, label) ->
        FocusBox(onClick = { onKind(k) }, modifier = Modifier.semantics { selected = k == kind }) { f ->
            Text(stringResource(label), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, softWrap = false,
                color = if (f) Color.Black else if (k == kind) Color.White else plain.copy(alpha = .75f),
                modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (f) Color.White else if (k == kind) (if (plain == Color.White) Color(0x66000000) else c.cell) else Color.Transparent)
                    .border(1.5.dp, if (k == kind || f) c.accent else plain.copy(alpha = .3f), RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 5.dp))
        }
    }
}
