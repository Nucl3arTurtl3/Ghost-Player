package org.imdtv.iptvtv.player

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import org.imdtv.iptvtv.data.source.StreamRequest

/** A link another app can play (a network share's too: the app asks for its login itself, ours isn't passed on, #292): not a portal/add-on link still to be resolved. */
fun canOpenExternally(url: String) = url.startsWith("http://") || url.startsWith("https://") || url.startsWith("smb://")

/** A share's file names are plain text in our links; other apps need them encoded ("Film #1 50%.mkv"). */
internal fun externalLink(url: String) = if (url.startsWith("smb://")) "smb://" + Uri.encode(url.removePrefix("smb://"), "/:") else url

/** Opens [req] in the user's own video player (#77); false when the box has none. Extras: MX Player / Just Player / mpv names. */
fun openExternally(context: Context, req: StreamRequest, title: String, startMs: Long = 0): Boolean = try {
    context.startActivity(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse(externalLink(req.url)), "video/*").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        .putExtra("title", title).putExtra("position", startMs.toInt())
        .putExtra("headers", req.headers.flatMap { listOf(it.key, it.value) }.toTypedArray()))
    true
} catch (e: ActivityNotFoundException) { false }
