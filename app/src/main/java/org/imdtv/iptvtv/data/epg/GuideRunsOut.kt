package org.imdtv.iptvtv.data.epg

/**
 * Some providers send only a few hours of guide, so it went blank long before the next update. After each update this works out when to
 * fetch it again. The idea and its limits follow VesperTV's guide_runs_out.dart (GPL-3.0, see NOTICE).
 */
object GuideRunsOut {
    private const val HOUR = 3_600_000L

    /**
     * When a guide runs out: a quarter of its channels have nothing left. [stops]: when each channel's last programme ends. Channels with
     * nothing half an hour after the update aren't counted (event channels, ones the guide stopped sending). Null = no channel left.
     */
    fun endsAt(stops: List<Long>, updated: Long): Long? =
        stops.filter { it > updated + HOUR / 2 }.sorted().let { if (it.isEmpty()) null else it[(it.size / 4).coerceAtMost(it.lastIndex)] }

    /**
     * When to fetch it early: an hour before it runs out, at least an hour after [updated]. Null when the [scheduled] update comes
     * first, or when an early one was made for this end already ([tried]) and brought nothing later: some never send more.
     */
    fun earlyAt(endsAt: Long, updated: Long, scheduled: Long, tried: Long?): Long? {
        if (tried != null && endsAt <= tried + HOUR) return null
        return maxOf(endsAt - HOUR, updated + HOUR).takeIf { it < scheduled }
    }
}
