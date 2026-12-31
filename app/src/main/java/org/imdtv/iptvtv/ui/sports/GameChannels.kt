package org.imdtv.iptvtv.ui.sports

import android.content.SharedPreferences

/** The user's own changes to where a game is on (Discord, 21 Dec): channel ids added and taken off. */
internal data class GameEdit(val added: List<Long> = emptyList(), val removed: List<Long> = emptyList()) {
    /** [id] shown for the game becomes not shown, and the other way round; [found]: the guide's own answer. */
    fun toggled(id: Long, shown: Boolean, found: Boolean): GameEdit = GameEdit(
        if (shown) added - id else if (found) added else added + id,
        if (shown && found) removed + id else removed - id)
    override fun toString() = added.joinToString(",") + "|" + removed.joinToString(",")
    companion object {
        fun parse(s: String): GameEdit = s.split('|').map { l -> l.split(',').mapNotNull { it.toLongOrNull() } }.let { GameEdit(it.getOrElse(0) { emptyList() }, it.getOrElse(1) { emptyList() }) }
    }
}

/** Kept on this TV by game id; a week after the game they go. */
internal class GameEdits(private val prefs: SharedPreferences) {
    fun of(game: String): GameEdit = prefs.getString(game, null)?.substringAfter('@')?.let(GameEdit::parse) ?: GameEdit()
    fun save(game: String, start: Long, e: GameEdit, now: Long = System.currentTimeMillis()) = prefs.edit().apply {
        prefs.all.forEach { (k, v) -> if (((v as? String)?.substringBefore('@')?.toLongOrNull() ?: 0) < now - 7 * 86_400_000L) remove(k) }
        putString(game, "$start@$e")
    }.apply()
}
