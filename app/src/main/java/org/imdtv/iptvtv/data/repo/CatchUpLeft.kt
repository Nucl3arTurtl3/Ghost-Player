package org.imdtv.iptvtv.data.repo

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.Json
import org.imdtv.iptvtv.data.db.ChannelEntity

/** A catch-up programme left part-way (Discord, 21 Dec: Continue Watching for catch-up). */
@Serializable
data class CatchUpLeft(val channelId: Long, val title: String, val desc: String? = null, val start: Long, val stop: Long, val icon: String? = null, val positionMs: Long, val at: Long) {
    val programme get() = GuideProgramme(title, desc, null, start, stop, icon = icon)
    fun same(o: CatchUpLeft) = channelId == o.channelId && start == o.start
}

private const val KEPT = 20

/** [e] first in the list (one entry per programme, the newest [KEPT] kept); watched to the end ([done]): taken out. */
internal fun List<CatchUpLeft>.with(e: CatchUpLeft, done: Boolean) = filterNot { it.same(e) }.let { if (done) it else (listOf(e) + it).take(KEPT) }

/** The provider still has it: its channel exists, keeps past programmes, and [CatchUpLeft.start] is within those days. */
internal fun List<CatchUpLeft>.playable(channels: List<ChannelEntity>, now: Long): List<Pair<ChannelEntity, CatchUpLeft>> = mapNotNull { e ->
    channels.find { it.id == e.channelId }?.takeIf { ch -> ch.archiveDays?.let { now - e.start < it * 86_400_000L } == true }?.let { it to e }
}

/** Kept in a small file of its own: about this TV, so not in a backup. */
class CatchUpHistory(private val file: java.io.File) {
    private val format = ListSerializer(CatchUpLeft.serializer())
    private val json = Json { ignoreUnknownKeys = true }
    private val _left = MutableStateFlow(runCatching { json.decodeFromString(format, file.readText()) }.getOrDefault(emptyList()))
    val left: StateFlow<List<CatchUpLeft>> = _left

    @Synchronized fun save(e: CatchUpLeft, done: Boolean) {
        _left.value = _left.value.with(e, done)
        runCatching { file.writeText(json.encodeToString(format, _left.value)) }
    }
}
