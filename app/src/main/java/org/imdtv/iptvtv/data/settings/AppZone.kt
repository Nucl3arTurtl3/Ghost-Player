package org.imdtv.iptvtv.data.settings

import java.util.TimeZone

/**
 * Settings › Date and Time › Time Zone: for a box that keeps the wrong one. Every clock, guide time and day in the app follows the process's
 * default zone, so that is what changes; the device itself doesn't. "" = the device's own.
 */
object AppZone {
    /** One or more places for every time on earth that people live by, summer time rules included; shown sorted by [sorted]. */
    private val PLACES = """Pacific/Honolulu America/Anchorage America/Los_Angeles America/Vancouver America/Denver America/Edmonton America/Phoenix
        America/Chicago America/Winnipeg America/Regina America/Mexico_City America/New_York America/Toronto America/Jamaica America/Bogota America/Lima
        America/Halifax America/Puerto_Rico America/Santo_Domingo America/Caracas America/St_Johns America/Sao_Paulo America/Argentina/Buenos_Aires
        America/Santiago Atlantic/Azores Atlantic/Reykjavik Europe/London Europe/Dublin Europe/Lisbon Africa/Casablanca Africa/Algiers Africa/Lagos
        Europe/Paris Europe/Brussels Europe/Amsterdam Europe/Berlin Europe/Zurich Europe/Vienna Europe/Rome Europe/Madrid Europe/Copenhagen Europe/Oslo
        Europe/Stockholm Europe/Warsaw Europe/Budapest Europe/Belgrade Europe/Tirane Europe/Athens Europe/Bucharest Europe/Sofia Europe/Helsinki Europe/Kiev
        Europe/Istanbul Europe/Moscow Africa/Cairo Africa/Johannesburg Africa/Nairobi Asia/Jerusalem Asia/Beirut Asia/Baghdad Asia/Riyadh Asia/Tehran
        Asia/Dubai Asia/Baku Asia/Kabul Asia/Karachi Asia/Tashkent Asia/Kolkata Asia/Colombo Asia/Kathmandu Asia/Dhaka Asia/Yangon Asia/Bangkok
        Asia/Ho_Chi_Minh Asia/Jakarta Asia/Shanghai Asia/Hong_Kong Asia/Taipei Asia/Singapore Asia/Manila Australia/Perth Asia/Tokyo Asia/Seoul
        Australia/Darwin Australia/Adelaide Australia/Brisbane Australia/Sydney Pacific/Auckland""".split(Regex("\\s+"))

    private val known by lazy { TimeZone.getAvailableIDs().toSet() }

    /** From the west to the east at [now], then by name; [chosen] too when it isn't one of them (from a backup). */
    fun sorted(now: Long, chosen: String = "", city: (String) -> String = ::city): List<String> =
        (PLACES + chosen).distinct().filter { it in known }.sortedWith(compareBy({ TimeZone.getTimeZone(it).getOffset(now) }, { city(it) }))

    /** "America/New_York": New York. */
    fun city(id: String) = id.substringAfterLast('/').replace('_', ' ')

    private var applied = ""
    /** Left alone until someone picks a zone. An unknown one counts as the device's. [again]: the device changed its own, which undoes ours. */
    @Synchronized fun apply(id: String, again: Boolean = false) {
        val to = id.takeIf { it in known }.orEmpty()
        if (to == applied && !(again && to.isNotEmpty())) return
        applied = to
        TimeZone.setDefault(if (to.isEmpty()) null else TimeZone.getTimeZone(to))
    }
}
