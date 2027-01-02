package org.imdtv.iptvtv.data.catalogue

/** One category in the editor of what Live TV shows, by its channels' ids. Shared with the computer app. */
data class Shown<K>(val categoryOn: Boolean, /** Its channels that are hidden one by one. */ val hidden: Set<K>) {
    /** A hidden category hides all it holds, whatever its channels say. */
    fun isOn(channel: K) = categoryOn && channel !in hidden
    /** Turning on one channel of a hidden category brings back that one, not the rest with it. */
    fun tapped(channel: K, all: Collection<K>) = if (!categoryOn) Shown(true, all.toSet() - channel) else copy(hidden = if (channel in hidden) hidden - channel else hidden + channel)
}
