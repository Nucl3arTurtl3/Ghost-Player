import java.security.MessageDigest
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.1.21"
    kotlin("plugin.serialization") version "2.1.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.1.21"
    id("org.jetbrains.compose") version "1.8.2"
}

/** The Android app's version: all three systems share one number. */
val appVersion = Regex("versionName = \"([0-9.]+)\"").find(file("../app/build.gradle.kts").readText())!!.groupValues[1]
val appDir = file("../app/src/main")

/** Code shared with the Android app, compiled from where it is: playlists, guide and quality names behave the same in both. */
val sharedFiles = listOf(
    "data/model/Models.kt",
    "data/source/PlaylistSource.kt", "data/source/StreamHeaders.kt", "data/source/ServerZone.kt", "data/source/Drm.kt",
    "data/source/M3uParser.kt", "data/source/M3uSource.kt", "data/source/XtreamApi.kt", "data/source/XtreamSource.kt",
    "data/epg/XmltvParser.kt", "data/epg/NameNormaliser.kt", "data/epg/BuiltinRule.kt",
    "data/net/LenientTls.kt", "data/security/Secrets.kt", "ui/vod/VodVersions.kt",
    "data/source/CatchUp.kt", "data/source/M3uCatchUp.kt", "recording/StreamCapture.kt", "recording/HlsPlaylist.kt", "recording/RecordingNames.kt",
    "data/settings/AppZone.kt", "data/catalogue/RadioMarks.kt", "data/search/SearchMatch.kt", "data/net/Names.kt", "data/net/Backups.kt", "player/SongTitle.kt", "recording/TsAudioJoiner.kt",
    "data/sports/Espn.kt", "data/sports/CompetitionNames.kt", "data/sports/GuideSports.kt",
    "data/addons/IntroDb.kt", "data/addons/TmdbClient.kt", "data/source/TitleNames.kt", "data/parental/Pin.kt", "data/catalogue/HideRules.kt", "ui/vod/Moods.kt", "data/source/FileInfo.kt",
    "data/vpn/Vpns.kt", "data/vpn/WireGuardConfig.kt", "data/vpn/OpenVpnConfig.kt",
    "cast/Mdns.kt", "cast/CastLink.kt", "cast/TsCutter.kt", "cast/CastServer.kt", "cast/Caster.kt", "remote/RemoteServer.kt",
    "data/backup/GoogleDrive.kt", "data/sync/SyncProtocol.kt", "data/sync/SyncSnapshot.kt",
).map { "org/imdtv/iptvtv/$it" }

/** The few Android names the shared code mentions, R.string among them, come from src/shims and from here. */
val sharedNames = tasks.register("sharedNames") {
    val res = appDir.resolve("res/values"); val out = layout.buildDirectory.dir("generated/names")
    inputs.dir(res); outputs.dir(out); inputs.property("version", appVersion)
    doLast {
        val names = res.listFiles()!!.filter { it.name.startsWith("strings") }
            .flatMap { Regex("<string name=\"(\\w+)\"").findAll(it.readText()).map { m -> m.groupValues[1] } }.distinct().sorted()
        val dir = out.get().asFile.apply { mkdirs() }
        dir.resolve("R.kt").writeText("package org.imdtv.iptvtv\n\nobject R { object string {\n" + names.withIndex().joinToString("") { (i, n) -> "    const val `$n` = ${i + 1}\n" } + "} }\n")
        // The words of Help Me Choose, Skip Intro, the VPN, casting, the phone remote and Google Drive: the Android app's own, in English.
        val said = res.listFiles()!!.filter { it.name.startsWith("strings") }.flatMap { Regex("<string name=\"((?:discover|skip|vpn|cast|remote|night|drive)_\\w+|vod_ask)\"[^>]*>([^<]*)<").findAll(it.readText()).map { m -> m.groupValues[1] to m.groupValues[2] } }
        dir.resolve("Words.kt").writeText("package tv.ghostcable.desktop\n\nimport org.imdtv.iptvtv.R\n\nfun words(id: Int): String = when (id) {\n" + said.joinToString("") { (n, t) ->
            "    R.string.$n -> \"" + t.replace("\\'", "'").replace("&amp;", "&").replace("\"", "\\\"").replace("$", "\\$") + "\"\n" } + "    else -> \"\"\n}\n")
        dir.resolve("BuildConfig.kt").writeText("package org.imdtv.iptvtv\n\nobject BuildConfig { const val VERSION_NAME = \"$appVersion\" }\n")
        dir.resolve("Build.kt").writeText("package tv.ghostcable.desktop\n\nconst val VERSION = \"$appVersion\"\n")
    }
}

sourceSets.main {
    kotlin.srcDirs("src/shims/kotlin", sharedNames)
    kotlin.srcDir(appDir.resolve("java")).include { f -> !f.file.startsWith(appDir) || f.isDirectory || sharedFiles.any { f.file.invariantSeparatorsPath.endsWith(it) } }
}
tasks.processResources {
    from(appDir.resolve("res/font/inter.ttf")); from("../art/mark.png"); from("../art/icon.png"); from(appDir.resolve("assets/sports_teams.txt")); from("../LICENSE"); from("../NOTICE"); from(appDir.resolve("assets/licenses")) { into("licenses") }
}

/** The icons the app names in its code, out of a library of thousands (38 MB). Each kind of icon is a class of its own. */
val allIcons by configurations.creating { isTransitive = false }
val icons = tasks.register<Zip>("icons") {
    val code = layout.projectDirectory.dir("src/main/kotlin"); inputs.dir(code)
    val wanted = provider {
        code.asFile.walk().filter { it.extension == "kt" }.flatMap { Regex("""Icons\.((?:AutoMirrored\.)?\w+)\.(\w+)""").findAll(it.readText()) }
            .map { m -> "androidx/compose/material/icons/" + m.groupValues[1].lowercase().replace('.', '/') + "/" + m.groupValues[2] + "Kt.class" }.toSet()
    }
    from({ allIcons.map { zipTree(it) } }) { include { it.isDirectory || it.path in wanted.get() } }
    includeEmptyDirs = false; archiveFileName = "icons.jar"; destinationDirectory = layout.buildDirectory.dir("icons")
}
// The same classes under two names each.
configurations.configureEach { exclude(group = "net.java.dev.jna", module = "jna-jpms"); exclude(group = "net.java.dev.jna", module = "jna-platform-jpms") }

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation("org.jetbrains.compose.material:material-icons-core:1.7.3")
    allIcons("org.jetbrains.compose.material:material-icons-extended-desktop:1.7.3")
    compileOnly(compose.materialIconsExtended)
    runtimeOnly(files(icons))
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation("io.coil-kt.coil3:coil-compose:3.2.0")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.2.0")
    implementation("com.google.code.gson:gson:2.11.0") // its JsonReader is the one Android has
    implementation("net.sf.kxml:kxml2:2.3.0")
    implementation("com.google.zxing:core:3.5.3") // codes to scan with a phone
    implementation("uk.co.caprica:vlcj:4.8.3") // GPL-3.0, as this app is
    implementation("net.java.dev.jna:jna-platform:5.14.0") // Windows' own encryption for saved logins
    testImplementation(kotlin("test-junit"))
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
}
kotlin { compilerOptions { jvmTarget = org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17 } }
java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }

tasks.test { testLogging { exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }; environment("GHOST_DATA", layout.buildDirectory.dir("test-data").get().asFile.path) } // never the user's own

/** VideoLAN's own Windows build of VLC's engine, bundled so users needn't install VLC. */
val vlcVersion = "3.0.24"
/** Parts of VLC for what this app never does: sending streams out, making files, discs, music visuals, VLC's own windows. Everything that plays stays. */
val unusedVlc = listOf("access_output", "stream_out", "mux", "visualization", "gui", "control", "services_discovery").map { "**/plugins/$it/**" } +
    listOf("access/libdcp", "access/liblibbluray", "access/libbluray", "access/libdvd", "access/libcdda", "access/libvcd", "access/libvnc", "access/libscreen",
        "codec/libx26", "codec/libaom", "codec/libqsv", "codec/libt140", "codec/libtwolame", "codec/libedummy").map { "**/plugins/$it*" }
val vlc = tasks.register("vlc") {
    val out = layout.buildDirectory.dir("vlc/windows-x64/vlc"); val pkg = layout.buildDirectory.file("vlc-$vlcVersion.nupkg")
    inputs.property("version", vlcVersion); inputs.property("without", unusedVlc); outputs.dir(out)
    doLast {
        val file = pkg.get().asFile.apply { parentFile.mkdirs() }
        ant.withGroovyBuilder { "get"("src" to "https://api.nuget.org/v3-flatcontainer/videolan.libvlc.windows/$vlcVersion/videolan.libvlc.windows.$vlcVersion.nupkg", "dest" to file) }
        val sha = MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { b -> "%02x".format(b) }
        check(sha == "3da3f37ee2b2b10e5c788d830a3b513658c36521ea1b0f966ed86eb69f41ef3c") { "Unexpected VLC download: $sha" }
        project.sync { from(project.zipTree(file)) { include("build/x64/**"); exclude("**/*.lib", "**/include/**", "**/lua/**"); exclude(unusedVlc); eachFile { relativePath = RelativePath(true, *relativePath.segments.drop(2).toTypedArray()) }; includeEmptyDirs = false }; into(out) }
    }
}

compose.desktop.application {
    mainClass = "tv.ghostcable.desktop.MainKt"
    jvmArgs += listOf("-Xmx2g", "-XX:+UseG1GC", "-Dfile.encoding=UTF-8")
    buildTypes.release.proguard.isEnabled.set(false)
    nativeDistributions {
        targetFormats(TargetFormat.Exe, TargetFormat.Deb)
        packageName = "Ghost Cable TV"
        packageVersion = appVersion
        description = "IPTV player"; vendor = "Ghost Cable TV"
        licenseFile.set(file("../LICENSE"))
        modules("java.naming", "java.logging", "java.management", "java.instrument", "jdk.unsupported", "jdk.crypto.ec", "jdk.accessibility")
        appResourcesRootDir.set(layout.buildDirectory.dir("vlc"))
        linux {
            iconFile.set(file("../art/icon.png")); packageName = "ghost-cable-tv"; debMaintainer = "Nucl3arTurtl3@users.noreply.github.com"; menuGroup = "AudioVideo;Video;TV;"; appCategory = "video"; shortcut = true
        }
        windows {
            iconFile.set(file("icon.ico"))
            menu = true; shortcut = true; dirChooser = true; perUserInstall = true; menuGroup = "Ghost Cable TV"
            upgradeUuid = "6f0f6f2e-58f1-4b0b-9a43-2f4d5a0b7c11" // never change: a new version replaces the installed one by it
        }
    }
}

/** The VPN programs (../wireguard, and ../openvpn on Linux), beside VLC in what is installed. Needs Go, and for OpenVPN a C++ compiler. */
val windows = System.getProperty("os.name").startsWith("Windows")
val vpn = tasks.register("vpn") {
    val out = layout.buildDirectory.dir("vlc/" + (if (windows) "windows-x64" else "linux-x64") + "/vpn")
    val engine = file("../wireguard"); val client = file("../openvpn"); val root = projectDir
    inputs.files(fileTree(engine) { include("*.go", "go.*"); exclude("*_test.go") }, client); outputs.dir(out)
    doLast {
        val to = out.get().asFile.apply { mkdirs() }
        fun run(dir: File, vararg command: String) { val p = ProcessBuilder(*command).directory(dir).redirectErrorStream(true).also { it.environment()["CGO_ENABLED"] = "0" }.start()
            val said = p.inputStream.bufferedReader().readText(); check(p.waitFor() == 0) { "${command.first()} failed:\n$said" } }
        run(engine, "go", "build", "-trimpath", "-ldflags", "-s -w", "-o", File(to, if (windows) "ghost-vpn.exe" else "ghost-vpn").path, ".")
        if (!windows) run(root, "bash", File(client, "build.sh").path, "host", File(to, "ghost-openvpn").path)
    }
}
tasks.test { dependsOn(vpn); systemProperty("ghost.vpn", vpn.get().outputs.files.singleFile.path) }
afterEvaluate { tasks.named("prepareAppResources") { dependsOn(vpn); if (windows) dependsOn(vlc) } }
