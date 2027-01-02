package org.imdtv.iptvtv.data.addons

/** As in the Android app's Trailers.kt, whose file needs its screens. This version shows no trailers and no actors. */
fun youtubeId(link: String?): String? = null
data class CastMember(val id: Long, val name: String, val role: String?, val photo: String?)
data class TitleExtras(val trailer: String?, val cast: List<CastMember>)
data class Person(val id: Long, val name: String, val photo: String?, val biography: String?, val born: String?, val died: String?, val place: String?, val films: List<String>, val series: List<String>)
/** As in Trakt.kt: a sign-in on another screen, by a code. */
data class DeviceCode(val device: String, val code: String, val url: String, val expiresIn: Int, val interval: Int)
