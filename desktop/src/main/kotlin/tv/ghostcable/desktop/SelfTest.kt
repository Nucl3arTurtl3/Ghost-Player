package tv.ghostcable.desktop

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.imdtv.iptvtv.data.source.lines
import org.imdtv.iptvtv.data.source.short
import org.imdtv.iptvtv.data.model.Kind
import java.awt.Robot
import java.io.File
import javax.imageio.ImageIO

/**
 * Walks through the real app against the pretend provider in ci/provider.py, for the build machines: GHOST_SELF_TEST names the folder
 * for its pictures and result.txt. Never runs for users.
 */
suspend fun selfTest(app: App, window: java.awt.Window, out: File) {
    out.mkdirs(); val lines = ArrayList<String>(); var ok = true
    suspend fun note(what: () -> String, check: suspend () -> Boolean) { val good = check(); ok = ok && good; lines += (if (good) "ok   " else "FAIL ") + what() }
    suspend fun wait(secs: Int, f: () -> Boolean): Boolean { repeat(secs * 5) { if (f()) return true; delay(200) }; return f() }
    suspend fun shot(name: String) { delay(1200); window.toFront(); ImageIO.write(Robot().createScreenCapture(window.bounds), "png", File(out, "$name.png")) }
    fun busy(): Long = ProcessHandle.current().info().totalCpuDuration().map { it.toMillis() }.orElse(0L)
    try {
        val at = System.getenv("GHOST_SELF_TEST_SERVER")
        shot("1-start")
        app.add(Playlist("wrong", "Wrong", PlaylistType.XTREAM, at, "test", "nope", "")); wait(20) { app.problem != null }
        note({ "a wrong password is refused: ${app.problem}" }) { app.problem != null && app.config.playlists.isEmpty() }; shot("2-wrong-password")
        app.add(Playlist("test", "Test provider", PlaylistType.XTREAM, at, "test", "pass", ""))
        note({ "the playlist loads" }) { wait(30) { app.catalogue != null } }; val c = app.catalogue!!
        note({ "${c.channels.size} channels, ${c.movies.size} movies, ${c.series.size} series" }) { c.channels.size > 20 && c.movies.size > 5 && c.series.isNotEmpty() }
        note({ "the guide loads for ${app.guide?.channels}" }) { wait(30) { (app.guide?.channels ?: 0) > 10 } }
        note({ "the login is not readable on disk" }) { !File(dataDir, "config.json").readText().contains("\"pass\"") }
        app.watch(c.channels.first { !isDivider(it) })
        note({ "a channel plays: ${app.player.state}" }) { wait(30) { app.player.state == PlayState.PLAYING && app.player.frames > 60 } }; shot("3-live")
        val f = app.player.frames; delay(3000); note({ "${(app.player.frames - f) / 3} pictures a second, ${app.player.picture}" }) { app.player.frames - f > 45 }
        app.theatre = true; shot("4-theatre"); app.zap(1); val g = app.player.frames; note({ "the next channel plays" }) { wait(20) { app.player.state == PlayState.PLAYING && app.player.frames > g + 30 } }
        app.fullscreen = true; shot("5-fullscreen"); app.fullscreen = false; delay(500); app.leaveTheatre(); app.stop()
        app.page = Page.GUIDE; shot("6-guide")
        val now = System.currentTimeMillis(); val back = c.channels.first { it.archiveDays != null && app.guide!!.day(it).any { p -> p.stop < now - 3 * 3_600_000L } }
        val old = app.guide!!.day(back).last { it.stop < now - 3 * 3_600_000L }
        app.watchPast(back, old); note({ "catch-up plays ${old.title}, ${span(app.length)} long" }) { wait(30) { app.player.state == PlayState.PLAYING && app.player.frames > 60 && app.length == old.stop - old.start } }; shot("6b-catch-up")
        app.seek(10 * 60_000); note({ "catch-up jumps, now at ${span(app.position)}" }) { wait(30) { app.player.state == PlayState.PLAYING && app.position in 600_000..660_000 } }; app.stop()
        app.set { it.copy(recordTo = File(dataDir, "recordings").path) }
        app.record(back, old.title, old.start, old.stop); note({ "a past programme is saved: ${app.config.recordings.map { it.state }} ${app.config.recordings.map { it.note }}" }) { wait(40) { app.config.recordings.firstOrNull()?.state == RecState.DONE } }
        val live = c.channels.first { it.name == "Goal Zone HD" }; app.recordNow(live); note({ "a channel records" }) { wait(20) { (app.recorder.running.firstOrNull()?.let { app.recorder.sizes[it.id] } ?: 0) > 300_000 } }
        note({ "closing asks first while it records" }) { !app.mayClose() }; shot("6c-close"); app.closing = false; app.page = Page.RECORDINGS; shot("6d-recordings")
        app.recordNow(live); note({ "the recording stops and is kept" }) { wait(10) { app.config.recordings.last().let { it.state == RecState.DONE && it.size > 300_000 } } }
        app.play(app.config.recordings.last()); val h = app.player.frames; note({ "the recording plays" }) { wait(20) { app.player.state == PlayState.PLAYING && app.player.frames > h + 30 } }; shot("6e-recording"); app.stop()
        app.page = Page.SPORTS; note({ "SportsHub has ${app.sports.games?.size} games" }) { wait(40) { (app.sports.games?.size ?: 0) >= 2 } }
        app.sports.games?.firstOrNull { it.state == org.imdtv.iptvtv.data.sports.GameState.IN }?.let { app.sports.open(it) }
        note({ "the game is on ${app.sports.onTv?.map { it.channel.name }}" }) { wait(15) { app.sports.onTv?.firstOrNull()?.channel?.name == "Goal Zone HD" } }; shot("6f-sports")
        val picked = app.sports.sport; app.sports.choose(null); app.sports.tab = SportsHub.Tab.ON_NOW; note({ "the guide's sport is found" }) { app.sports.onNow(System.currentTimeMillis()).any { (_, on) -> on.any { it.name == "Goal Zone HD" } } }; shot("6g-sport-on-now")
        app.sports.choose(picked); app.sports.tab = SportsHub.Tab.FOLLOW; shot("6h-follow"); app.sports.tab = SportsHub.Tab.GAMES
        app.page = Page.MOVIES; shot("7-movies"); app.open(c.movies.first()); note({ "a movie's page loads" }) { wait(15) { app.movieDetail != null } }; note({ "above Play: ${app.stats[app.movie!!.streamUrl]?.short()}" }) { wait(15) { app.stats[app.movie!!.streamUrl]?.short(false, java.util.Locale.ENGLISH) == listOf("720p", "H.264", "Mono", "1 MB") } }; shot("8-movie")
        val film = app.movie!!; app.showFile(film.name, app.movieDetail?.file, app.movieDetail?.durationSecs, film.streamUrl); wait(25) { app.fileInfo?.reading == false }
        fun said() = app.fileInfo?.info?.lines(java.util.Locale.ENGLISH).orEmpty().joinToString(" | ") { it.second }
        note({ "File Info of a movie, from its file: ${said()}" }) { app.fileInfo?.info?.let { it.enough && it.bytes != null && it.fps != null } == true }; shot("8b-file"); app.closeFile()
        app.start(c.movies.first(), false); note({ "the quality question: ${app.ask?.choices?.map { it.label }}" }) { wait(10) { (app.ask?.choices?.size ?: 0) > 1 } }; shot("9-quality")
        app.ask!!.choices.first().start(); note({ "the movie plays, ${span(app.player.length)}" }) { wait(30) { app.player.state == PlayState.PLAYING && app.player.length > 60_000 } }
        app.player.seek(40_000); note({ "it jumps to 0:40, now ${span(app.player.position)}" }) { wait(10) { app.player.position in 39_000..60_000 && app.player.state == PlayState.PLAYING } }; delay(1500)
        val sound = app.player.audio.size; note({ "$sound sound track(s)" }) { sound > 0 }; shot("10-player"); app.stop()
        note({ "its place is kept" }) { app.config.places.values.any { it.at >= 39_000 } }
        app.closeDetail(); app.page = Page.SERIES; app.open(c.series.first()); note({ "a series' episodes load" }) { wait(15) { !app.showDetail?.episodes.isNullOrEmpty() } }; shot("11-series")
        app.showDetail!!.episodes[1].let { app.showFile(it.title, it.file, it.durationSecs, it.streamUrl) }; note({ "File Info of an episode, from the provider: ${said()}" }) { app.fileInfo?.reading == false && "3840 × 2160" in said() && "HDR10" in said() && "English, Dolby Digital Plus, 5.1" in said() }; shot("11a-file"); app.closeDetail()
        app.page = Page.MOVIES; app.movieCategory = CONTINUE; note({ "Continue Watching has ${app.moviesBegun().map { it.name }}" }) { app.moviesBegun().size == 1 }; shot("11b-continue"); app.movieCategory = ALL
        val show = c.series.first(); app.open(show); wait(15) { app.showDetail != null }; val e = app.showDetail!!.episodes; app.start(show, e, e[0], false)
        note({ "Skip Intro shows: ${app.skips.part}" }) { wait(20) { app.skips.part?.kind == org.imdtv.iptvtv.data.addons.SkipKind.INTRO } }; shot("11c-skip-intro"); app.skips.skip()
        note({ "the intro is skipped, now ${span(app.player.position)}" }) { wait(10) { app.player.position in 29_000..45_000 && app.skips.part == null } }
        wait(30) { app.player.length > 60_000 }; app.seek(app.player.length - 9_000); wait(10) { app.player.length - app.player.position < 10_000 }; shot("11c-up-next")
        note({ "the next episode follows: ${app.playing?.title}" }) { wait(25) { app.playing?.title?.endsWith("E2") == true && app.player.state == PlayState.PLAYING } }
        note({ "the show is marked ${app.markOf(show)}" }) { wait(10) { app.markOf(show) == "HD" } }; app.stop(); app.closeDetail()
        note({ "the show is under Continue Watching" }) { app.showsBegun().map { it.remoteId } == listOf(show.remoteId) }
        app.set { it.copy(skipIntro = "AUTO", tmdbKey = Vault.lock("goodkey")) }; app.page = Page.MOVIES; val lone = c.movies.first { it.name == "Copper Sky" }; app.open(lone); app.start(lone, false)
        note({ "a movie's number is found by name, and its intro goes by itself: ${span(app.player.position)}" }) { wait(30) { app.player.position in 29_000..60_000 } }; app.stop(); app.closeDetail(); app.set { it.copy(skipIntro = "BUTTON", places = it.places.filterKeys { k -> !k.endsWith("/movie/" + lone.remoteId) }) }
        app.choose.open(); val a = org.imdtv.iptvtv.ui.vod.Answers(); app.choose.answer(a); shot("11c-choose"); app.choose.answer(a.copy(mood = org.imdtv.iptvtv.ui.vod.Mood.DRAMA)); app.choose.answer(a); app.choose.answer(a.copy(mood = org.imdtv.iptvtv.ui.vod.Mood.DRAMA))
        note({ "Help Me Choose: ${app.choose.five?.map { it.name }}" }) { wait(20) { app.choose.five?.size == 5 } }; shot("11c-five")
        val five = app.choose.five!!; app.open(five[0]); note({ "one of them opens" }) { app.movie?.remoteId == five[0].id }; app.closeDetail(); app.choose.next(); note({ "then others: ${app.choose.five?.map { it.name }}" }) { wait(10) { !app.choose.looking } && (app.choose.over || app.choose.five!!.none { it in five }) }; val scary = a.copy(mood = org.imdtv.iptvtv.ui.vod.Mood.SCARY); app.choose.open(); app.choose.answer(a); app.choose.answer(scary); app.choose.answer(scary); app.choose.answer(scary)
        note({ "TMDB's own picks, only those in the playlist: ${app.choose.five?.map { it.name }}" }) { wait(20) { app.choose.five != null } && app.choose.five!!.map { it.name }.toSet() == setOf("Seven Bridges", "Copper Sky") }; app.choose.close(); app.set { it.copy(tmdbKey = "") }
        // Hidden, and back.
        app.page = Page.LIVE; val goal = c.channels.first { it.name == "Goal Zone HD" }; app.showCategories(listOf("1"), false); app.tap(goal); app.hiding = true; shot("11c-hide"); app.hiding = false
        note({ "a hidden category and channel are gone" }) { app.catalogue!!.channels.none { it.categoryRemoteId == "1" || it.remoteId == goal.remoteId } && app.catalogue!!.liveCategories.none { it.remoteId == "1" } }; shot("11c-hidden")
        val desk = c.channels.first { it.name == "Morning Desk" }; app.tap(desk); note({ "one comes back from a hidden category" }) { app.channelsIn("1").map { it.name } == listOf("Morning Desk") }
        app.showChannels("1", true); app.tap(goal); note({ "and all of them: ${app.catalogue!!.channels.size}" }) { app.catalogue!!.channels.size == c.channels.size }
        // Two people.
        val begun = app.moviesBegun().size; app.set { it.withMain().withProfile("Sam") }; val sam = app.config.profiles.last(); app.page = Page.SETTINGS; shot("11c-profiles"); app.watching(sam)
        note({ "a new profile begins empty" }) { app.config.profile == sam.id && app.moviesBegun().isEmpty() }; app.favourite(goal); app.askWho(); shot("11c-who"); app.watching(app.config.profiles.first())
        note({ "the first has its own again" }) { app.moviesBegun().size == begun && !app.isFavourite(goal) }; app.watching(app.config.profiles.last()); note({ "so has the second" }) { app.isFavourite(goal) }; app.watching(app.config.profiles.first()); app.set { it.withoutProfile(sam.id) }
        app.page = Page.RADIO; val station = c.channels.first { it.name == "Harbour FM" }; note({ "${app.stations.size} stations" }) { app.stations.size == 2 }; app.watch(station)
        note({ "a station plays \"${app.player.song}\"" }) { wait(20) { app.player.state == PlayState.PLAYING && app.player.song == "The Lamps - Low Tide" } }; shot("11d-radio")
        app.page = Page.MOVIES; shot("11e-radio-bar"); app.zap(1); note({ "the next station is ${app.playing?.channel?.name}" }) { app.playing?.channel?.name == "Night Jazz" }; app.stop()
        app.page = Page.LIVE; app.liveCategory = "6"; app.checkChannels(app.channelsIn("6")); note({ "Check Channels: ${app.channelsIn("6").map { app.markOf(it) }}" }) { wait(90) { app.checking == null } && app.channelsIn("6").map { app.markOf(it) } == listOf("OFF", "BLACK") }; shot("11f-marks")
        app.watch(c.channels.first { it.name == "Closed Channel" }, asked = true); note({ "a gone channel says so: ${app.player.trouble?.title}" }) { wait(60) { app.player.state == PlayState.FAILED && app.player.trouble?.title == "This is no longer there" } }; shot("11g-gone"); app.stop(); app.liveCategory = ALL
        app.add(Playlist("two", "Second address", PlaylistType.XTREAM, "http://127.0.0.1:9", "test", "pass", "", at))
        suspend fun plays() = wait(40) { app.library?.playlist?.id == "two" || app.library?.playlist?.id == "dns" } && run { val b = app.player.frames; app.watch(app.catalogue!!.channels[1]); wait(40) { app.player.state == PlayState.PLAYING && app.player.frames > b + 30 } }
        note({ "the backup address loads and plays: ${app.problem}" }) { plays() }; app.stop()
        if (System.getenv("GHOST_SELF_TEST_DNS") != null) { app.add(Playlist("dns", "Other lookup", PlaylistType.XTREAM, "http://panel.ghost-cable-test.example:" + java.net.URI(at).port, "test", "pass", ""))
            note({ "a server only another lookup knows loads and plays: ${app.problem}" }) { wait(30) { app.library?.playlist?.id == "dns" } && plays() }; app.stop() }
        // Several at once: the pretend login allows three.
        app.choose("test"); wait(20) { app.library?.playlist?.id == "test" && app.limit != null }; app.page = Page.LIVE; val four = app.catalogue!!.channels.filter { !isDivider(it) && !app.isStation(it) }.take(4)
        app.multi.open(four[0]); four.drop(1).forEach(app.multi::toggle); note({ "Multi-Watch: ${app.multi.tiles.size} channels, the login allows ${app.limit}" }) { app.multi.tiles.size == 3 && app.limit == 3 }
        note({ "all play: ${app.multi.tiles.map { it.player.picture }}" }) { wait(40) { app.multi.tiles.all { it.player.state == PlayState.PLAYING && it.player.frames > 60 } } }
        val each = app.multi.tiles.map { it.player.frames }; val cpu = busy(); delay(4000)
        note({ "${app.multi.tiles.mapIndexed { i, t -> (t.player.frames - each[i]) / 4 }} pictures a second, ${(busy() - cpu) / 40}% of one core" }) { app.multi.tiles.mapIndexed { i, t -> t.player.frames - each[i] }.all { it > 30 } }
        note({ "one is heard" }) { app.multi.tiles.map { it.player.silent } == listOf(false, true, true) }; app.multi.hear(app.multi.tiles[1]); delay(1200); note({ "then another" }) { app.multi.tiles.map { it.player.silent } == listOf(true, false, true) }; shot("11j-multi")
        app.set { it.copy(multiLarge = true) }; shot("11j-multi-large"); app.multi.picking = true; shot("11j-multi-picker"); app.multi.picking = false; app.set { it.copy(multiLarge = false) }; app.multi.remove(app.multi.tiles[2]); shot("11j-multi-two")
        val kept = app.multi.sound!!.channel; app.multi.leave(full = true); note({ "it goes on with the one that was heard: ${app.playing?.title}" }) { wait(20) { app.playing?.channel?.remoteId == kept.remoteId && app.theatre && app.player.state == PlayState.PLAYING } }; app.stop()
        app.multi.open(null); note({ "the last ones are there again" }) { app.multi.tiles.size == 2 }; app.stop(); note({ "stopping closes them" }) { !app.multi.on && app.multi.tiles.isEmpty() }
        System.getenv("GHOST_SELF_TEST_VPN")?.let { conf -> val v = addVpn(File(conf).readText(), "Test VPN")
            note({ "the VPN connects" }) { runCatching { vpns.check(v.id) }.isSuccess }; note({ "its key is not readable on disk" }) { "PrivateKey" !in File(dataDir, "vpns.json").readText() }
            app.add(Playlist("vpn", "Behind a VPN", PlaylistType.M3U, "http://tv.wg.test/playlist.m3u", "", "", "http://tv.wg.test/xmltv.xml", "", v.id))
            note({ "a playlist only the VPN reaches loads, and its guide: ${app.problem}" }) { wait(30) { app.library?.playlist?.id == "vpn" && (app.guide?.channels ?: 0) > 0 } }
            for (c in app.catalogue!!.channels) { val b = app.player.frames; app.watch(c); note({ "${c.name} plays: ${app.player.trouble?.title}" }) { wait(40) { app.player.state == PlayState.PLAYING && app.player.frames > b + 50 } } }; shot("11k-vpn")
            val c = app.catalogue!!.channels[0]; app.recordNow(c); note({ "and is recorded" }) { wait(20) { (app.recorder.running.firstOrNull()?.let { app.recorder.sizes[it.id] } ?: 0) > 100_000 } }; app.recordNow(c); app.stop()
            app.editing = app.library!!.playlist; app.choosingVpn = VpnChoice(v.id) {}; shot("11k-vpn-window"); app.choosingVpn = null; app.editing = null
            if (!OPENVPN) note({ "an OpenVPN file is refused, and why" }) { runCatching { addVpn("client\nremote a.example 1194\n<ca>\n</ca>\n", "") }.exceptionOrNull()?.message?.contains("WireGuard files") == true }
            vpns.remove(v.id); app.watch(c); note({ "without the VPN nothing goes out: ${app.player.trouble?.body}" }) { wait(60) { app.player.state == PlayState.FAILED } && app.player.trouble!!.body.contains("VPN") }; shot("11k-vpn-gone"); app.stop()
            app.recorder.delete(app.config.recordings.last().id) }
        app.set { it.copy(nameSize = 1.4f, twoLineNames = true) }; app.page = Page.LIVE; shot("11g-names"); app.page = Page.GUIDE; shot("11g-names-guide"); app.set { it.copy(nameSize = 1f, twoLineNames = false) }; app.page = Page.SETTINGS
        app.editing = app.config.playlists.first { it.id == "two" }.opened(); shot("11h-form"); app.editing = null
        // Night Mode, the phone as the remote, and a pretend Chromecast.
        app.choose("test"); wait(20) { app.library?.playlist?.id == "test" }; app.page = Page.LIVE; val seen = app.catalogue!!.channels.filter { !isDivider(it) && !app.isStation(it) }
        app.watch(seen[0]); wait(30) { app.player.state == PlayState.PLAYING && app.player.frames > 30 }; val before = app.player.frames; app.nightMode(true)
        note({ "Night Mode goes on with the channel" }) { wait(20) { app.player.state == PlayState.PLAYING && app.player.frames > before + 40 } }; app.nightMode(false)
        app.remote.turn(true); val page = app.remote.url; note({ "the phone's page is there" }) { page != null && withContext(Dispatchers.IO) { java.net.URL(page).readText() }.contains("data-k=CHANNEL_UP") }; shot("13-remote"); app.remote.showing = false
        suspend fun press(k: String) = withContext(Dispatchers.IO) { (java.net.URL("$page/key").openConnection() as java.net.HttpURLConnection).run { requestMethod = "POST"; doOutput = true; outputStream.write(k.toByteArray()); responseCode } }
        val first = app.playing?.title; note({ "the phone changes the channel: $first, then ${app.playing?.title}" }) { press("CHANNEL_UP") == 200 && wait(20) { app.playing?.title != first && app.player.state == PlayState.PLAYING } }
        note({ "a wrong address gets nothing" }) { withContext(Dispatchers.IO) { (java.net.URL(page!!.dropLast(1) + "!").openConnection() as java.net.HttpURLConnection).responseCode } == 404 }; app.remote.turn(false)
        System.getenv("GHOST_SELF_TEST_CAST")?.let { port -> val tv = org.imdtv.iptvtv.cast.CastDevice("1", "Living Room", "Chromecast", "127.0.0.1", port.toInt()); fun cast() = app.caster.now.value
            app.choosingCast = true; shot("13-cast-choose"); app.castTo(tv); note({ "the channel goes to the Chromecast: ${cast()?.play} ${cast()?.trouble ?: ""}" }) { wait(40) { cast()?.play == org.imdtv.iptvtv.cast.CastPlay.PLAYING } && app.playing == null }; shot("13-cast")
            app.caster.toggle(); note({ "it pauses there" }) { wait(10) { cast()?.play == org.imdtv.iptvtv.cast.CastPlay.PAUSED } }; app.caster.stop(); note({ "and stops" }) { cast() == null && !app.casting } }
        // Google Drive, a pretend one; and a recording made smaller.
        if (System.getenv("GHOST_SELF_TEST_DRIVE") != null) { app.page = Page.RECORDINGS; val mine = File(app.recordFolder(), "Harbour News.ts"); withContext(Dispatchers.IO) { java.net.URL("$at/hls/part.ts").openStream().use { i -> mine.outputStream().use(i::copyTo) } }; val whole = mine.length(); mine.setLastModified(1)
            app.set { c -> c.copy(recordings = c.recordings.map { it.copy(keep = true) } + Recording("small", "test", "1", "Harbour News HD", title = "Harbour News", start = now - 40_000, stop = now - 20_000, links = emptyList(), file = mine.path, state = RecState.DONE, size = whole)) }; fun it() = app.config.recordings.first { it.id == "small" }
            app.shrinkOld(7); app.set { it.copy(shrinkFrom = 1) }; val from = System.currentTimeMillis(); wait(60) { app.saved.doing != null }; shot("14-smaller")
            note({ "an old recording is smaller: ${whole / 1024} KB, now ${it().size / 1024}, ${(System.currentTimeMillis() - from) / 1000} s, kept its date" }) { wait(240) { it().small } && it().size < whole * 9 / 10 && File(it().file!!).run { length() == it().size && lastModified() < 10_000 } && app.recordFolder().list()!!.none { Shrink.PART in it } }
            val b = app.player.frames; app.play(it()); note({ "and plays" }) { wait(20) { app.player.state == PlayState.PLAYING && app.player.frames > b + 30 } }; app.stop()
            drive.client("badclient", "s"); note({ "wrong Google details are refused" }) { runCatching { drive.connect { } }.exceptionOrNull() is org.imdtv.iptvtv.data.backup.DriveException }
            drive.client("goodclient", "s"); note({ "Google Drive connects" }) { drive.connect { app.signIn = it } && drive.account.value == "someone@example.com" }; shot("14-sign-in"); app.signIn = null
            note({ "the Google details aren't readable on disk" }) { File(dataDir, "drive.json").readText().let { "goodclient" !in it && "someone@example" !in it } }
            app.set { it.copy(toDrive = true) }; val local = it().file!!; note({ "the recording goes to Google Drive, and frees the computer" }) { wait(40) { it().drive != null } && wait(5) { !File(local).exists() } && it().file == null }; shot("14-in-drive")
            wait(40) { app.config.recordings.all { it.drive != null } }; app.set { it.copy(toDrive = false) }
            val d = app.player.frames; app.play(it()); note({ "it plays from there, ${span(app.player.length)}" }) { wait(30) { app.player.state == PlayState.PLAYING && app.player.frames > d + 30 } }; app.seek(12_000); note({ "and jumps, now at ${span(app.player.position)}" }) { wait(20) { app.player.position in 11_000..19_000 && app.player.state == PlayState.PLAYING } }; app.stop()
            fun names(): String = java.net.URL("$at/drive-names").readText()
            app.recorder.delete("small"); note({ "deleted, it's gone from Google Drive too: ${names()}" }) { wait(10) { "Harbour News.ts" !in names() } }
            app.page = Page.SETTINGS; shot("14-settings"); app.sync.choosing = true; shot("14-sync"); app.sync.choosing = false; drive.disconnect(); app.shrinkOld(0) }
        if (app.config.recordings.any { it.drive != null }) app.set { c -> c.copy(recordings = c.recordings.map { r -> File(app.recordFolder(), "${r.id}.ts").also { it.writeBytes(ByteArray(1000)) }.let { f -> r.copy(drive = null, file = f.path, keep = false) } }) }
        val (past, last) = app.config.recordings; File(past.file!!).setLastModified(1); File(last.file!!).setLastModified(1); app.set { c -> c.copy(recordings = c.recordings.map { if (it.id == last.id) it.copy(keep = true) else it }) }
        app.page = Page.RECORDINGS; shot("11i-pinned"); app.deleteOld(30); delay(6000); note({ "an old recording has a day's grace" }) { File(past.file).exists() }
        app.page = Page.SETTINGS; shot("12-settings"); Robot().run { mouseMove(window.x + 600, window.y + 500); mouseWheel(30) }; shot("12b-settings")
        app.set { it.copy(deleteOldFrom = 1) }; note({ "then it goes, and the pinned one stays" }) { wait(10) { !File(past.file).exists() } && app.config.recordings.map { it.id } == listOf(last.id) && File(last.file).exists() }
        note({ "episodes keep places apart" }) { app.place(Kind.SERIES, "x") == null }
    } catch (e: Throwable) { note({ "stopped: ${e.stackTraceToString().take(1500)}" }) { false } }
    File(out, "result.txt").writeText((lines + if (ok) "ALL OK" else "FAILED").joinToString("\n") + "\n")
    app.close(); Runtime.getRuntime().halt(if (ok) 0 else 1)
}
