package tv.ghostcable.desktop

import kotlinx.serialization.Serializable
import org.imdtv.iptvtv.data.parental.Pin

const val MAX_PROFILES = 8

/** What each profile has of its own, as on Android; playlists and every other setting are shared. */
@Serializable data class Own(val favourites: Set<String> = emptySet(), val places: Map<String, Place> = emptyMap(), val lastChannel: Map<String, String> = emptyMap(),
    val sport: String = Config().sport, val leagues: Set<String> = emptySet(), val teams: Set<String> = emptySet()) {
    /** Without the playlist [id], which is gone. */
    fun without(id: String) = copy(favourites = favourites.filterNot { it.startsWith("$id/") }.toSet(), places = places.filterKeys { !it.startsWith("$id/") }, lastChannel = lastChannel - id)
}
/** [colour]: which of [PROFILE_COLOURS]. [pin]: by [Pin.hash]. [own]: out of date for the profile in use. */
@Serializable data class Profile(val id: String, val name: String, val colour: Int = 0, val pin: String? = null, val own: Own = Own())

fun Config.own() = Own(favourites, places, lastChannel, sport, leagues, teams)
private fun Config.with(o: Own) = copy(favourites = o.favourites, places = o.places, lastChannel = o.lastChannel, sport = o.sport, leagues = o.leagues, teams = o.teams)

/** Everything saved so far belongs to the first one. */
fun Config.withMain() = if (profiles.isEmpty()) copy(profiles = listOf(Profile("main", "Main")), profile = "main") else this
fun Config.withProfile(name: String): Config {
    if (name.isBlank() || profiles.size >= MAX_PROFILES) return this
    val free = (0 until MAX_PROFILES).firstOrNull { c -> profiles.none { it.colour == c } } ?: 0
    return copy(profiles = profiles + Profile(java.util.UUID.randomUUID().toString().take(8), name.trim().take(24), free))
}
fun Config.switchedTo(id: String): Config {
    val to = profiles.find { it.id == id }
    if (to == null || id == profile) return this
    return copy(profiles = profiles.map { if (it.id == profile) it.copy(own = own()) else it }, profile = id).with(to.own)
}
fun Config.editProfile(id: String, f: (Profile) -> Profile) = copy(profiles = profiles.map { if (it.id == id) f(it) else it })
/** A PIN may go on one only while another has none: a forgotten PIN then never locks everyone out. */
fun Config.pinAllowed(id: String) = profiles.any { it.id == id && it.pin != null } || profiles.any { it.id != id && it.pin == null }
/** The one in use stays, and so does the last one without a PIN. */
fun Config.deleteAllowed(id: String) = id != profile && profiles.any { it.id != id && it.pin == null }
fun Config.withoutProfile(id: String) = if (deleteAllowed(id)) copy(profiles = profiles.filter { it.id != id }) else this
fun Config.withPin(id: String, pin: String?) = if (pin != null && !pinAllowed(id)) this else editProfile(id) { it.copy(pin = pin?.let(Pin::hash)) }
/** "Who's watching?" when the app opens. */
fun Config.asksWho() = profiles.size > 1 && (askProfile || profiles.find { it.id == profile }?.pin != null)
