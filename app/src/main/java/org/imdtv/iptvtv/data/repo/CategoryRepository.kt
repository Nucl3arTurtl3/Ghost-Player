package org.imdtv.iptvtv.data.repo

import androidx.room.withTransaction
import org.imdtv.iptvtv.data.catalogue.matchesLanguage
import org.imdtv.iptvtv.data.db.AppDatabase
import org.imdtv.iptvtv.data.model.Kind

class CategoryRepository(private val db: AppDatabase) {
    /** "Match TV language": shows that language's categories (and ones with none detected), hides the rest; [on] false shows all.
     *  [keepHidden]: [language]'s categories hidden by hand stay so (the playlists other than the one in use). */
    suspend fun matchLanguage(providerId: Long, language: String, on: Boolean = true, keepHidden: Boolean = false) = db.withTransaction {
        val changed = db.categoryDao().allKinds(providerId).mapNotNull { c ->
            val match = matchesLanguage(c.country, language)
            val hide = if (match) keepHidden && c.hidden else on
            if (c.hidden != hide) c.copy(hidden = hide) else null
        }
        db.categoryDao().update(changed)
    }

    /** Renumbers the kind's categories 0..n−1 in their current order, then moves one [delta] places, clamped at the ends. */
    suspend fun move(providerId: Long, kind: Kind, categoryId: Long, delta: Int) = db.withTransaction {
        val list = db.categoryDao().all(providerId, kind).toMutableList()
        val from = list.indexOfFirst { it.id == categoryId }
        if (from < 0) return@withTransaction
        val cat = list.removeAt(from)
        list.add((from + delta).coerceIn(0, list.size), cat)
        db.categoryDao().update(list.mapIndexedNotNull { i, c -> if (c.sortOrder != i) c.copy(sortOrder = i) else null })
    }

    /** Renumbers the category's channels (hidden ones too) 0..n−1 in guide order, then moves one [delta] places, clamped. */
    suspend fun moveChannel(categoryId: Long, channelId: Long, delta: Int) = db.withTransaction {
        val list = db.channelDao().allByCategory(categoryId).toMutableList()
        val from = list.indexOfFirst { it.id == channelId }
        if (from < 0) return@withTransaction
        val ch = list.removeAt(from)
        list.add((from + delta).coerceIn(0, list.size), ch)
        list.forEachIndexed { i, c -> if (c.sortOrder != i) db.channelDao().setSortOrder(c.id, i) }
    }
}
