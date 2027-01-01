import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
}

android {
    namespace = "org.imdtv.iptvtv"
    compileSdk = 35
    // Two newer libraries each carry this OSGi manifest: unused at runtime.
    packaging {
        resources.excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        // Tables of smbj's encryption library for a signature method network shares never use.
        resources.excludes += "org/bouncycastle/pqc/**"
        // Packed in the APK: libmpv would make it some 40 MB larger to download otherwise.
        jniLibs.useLegacyPackaging = true
        // libmpv (25 MB per kind of processor) only for ARM, which TV boxes, sticks and phones have; -PmpvEverywhere for an emulator.
        if (!providers.gradleProperty("mpvEverywhere").isPresent) for (abi in listOf("x86", "x86_64"))
            for (lib in listOf("mpv", "player", "avcodec", "avdevice", "avfilter", "avformat", "avutil", "postproc", "swresample", "swscale", "c++_shared")) jniLibs.excludes += "lib/$abi/lib$lib.so"
    }

    defaultConfig {
        // Its own id, so it installs beside the app it is based on. Never change it once people have installed the app.
        applicationId = "io.github.ghostcabletv"
        // 25: Fire Stick 4K 1st gen (Fire OS 6 = Android 7.1) said "problem parsing the package" at 26 (#30).
        minSdk = 25
        targetSdk = 35
        // The app's own languages only: the libraries bring some 70 more, for texts the app never shows.
        resourceConfigurations += listOf("en", "de", "el", "es", "fr", "it", "ja", "nl", "pl", "pt", "ro", "sq", "sv", "tr")
        versionCode = 47
        versionName = "1.41.0"
        // The TMDB key everyone uses unless they override it: from the TMDB_KEY secret on GitHub, never in the code. Empty = users need their own.
        buildConfigField("String", "TMDB_KEY", "\"${providers.environmentVariable("TMDB_KEY").getOrElse("").filter { it.isLetterOrDigit() || it in "._-" }}\"")
        buildConfigField("String", "UPDATE_REPO", "\"${providers.gradleProperty("updateRepo").getOrElse("")}\"")
        // Google Drive (recordings, backup, sync): a "TVs and Limited Input devices" client from Google, from the GOOGLE_CLIENT_ID and
        // GOOGLE_CLIENT_SECRET secrets on GitHub, or its file kept outside the repo in ~/.config/ghost-cable-tv/google-client.json. Without it the app builds as before and leaves Google Drive out.
        val google = File(System.getProperty("user.home"), ".config/ghost-cable-tv/google-client.json").takeIf { it.isFile }
            ?.let { (groovy.json.JsonSlurper().parse(it) as Map<*, *>)["installed"] as Map<*, *> }
        buildConfigField("String", "GOOGLE_CLIENT_ID", "\"${(google?.get("client_id")?.toString() ?: providers.environmentVariable("GOOGLE_CLIENT_ID").getOrElse("")).filter { it.isLetterOrDigit() || it in "._-" }}\"")
        buildConfigField("String", "GOOGLE_CLIENT_SECRET", "\"${(google?.get("client_secret")?.toString() ?: providers.environmentVariable("GOOGLE_CLIENT_SECRET").getOrElse("")).filter { it.isLetterOrDigit() || it in "._-" }}\"")
        // Trakt: the id of this app's own registration there (trakt.tv/oauth/applications). Empty: Trakt is left out.
        buildConfigField("String", "TRAKT_CLIENT_ID", "\"${providers.environmentVariable("TRAKT_CLIENT_ID").getOrElse("").filter { it.isLetterOrDigit() || it in "_-" }}\"")
    }

    // -PsplitApks: besides the app for every device, one per kind of processor, for the app's own updates.
    if (providers.gradleProperty("splitApks").isPresent) splits.abi { isEnable = true; reset(); include("arm64-v8a", "armeabi-v7a"); isUniversalApk = true }

    // Release key, kept outside the repo: ~/.config/ghost-cable-tv/keystore.properties (storeFile, storePassword, keyAlias,
    // keyPassword), or the file named by the IPTV_KEYSTORE_PROPERTIES environment variable. Without it, release builds
    // are signed with the debug key so anyone can build; those can't update an install signed with the release key.
    val keystoreProps = File(System.getenv("IPTV_KEYSTORE_PROPERTIES")
        ?: "${System.getProperty("user.home")}/.config/ghost-cable-tv/keystore.properties")
    val releaseKey = if (keystoreProps.isFile) Properties().apply { keystoreProps.inputStream().use(::load) } else null
    signingConfigs {
        if (releaseKey != null) create("release") {
            storeFile = file(releaseKey.getProperty("storeFile"))
            storePassword = releaseKey.getProperty("storePassword")
            keyAlias = releaseKey.getProperty("keyAlias")
            keyPassword = releaseKey.getProperty("keyPassword")
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
        // TV testing only (assembleTvTest): release without R8, ~minutes instead of ~30. Same id and key, so install -r works over a release.
        // Never shipped: real releases and testers' APKs stay assembleRelease.
        create("tvTest") {
            initWith(getByName("release"))
            isMinifyEnabled = false
            isShrinkResources = false
            matchingFallbacks += "release"
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        isCoreLibraryDesugaringEnabled = true // java.time on Android 7.1
    }
    kotlinOptions {
        jvmTarget = "17"
    }

    testOptions {
        unitTests.isIncludeAndroidResources = true
        // All 1,200 run in one process; Gradle's own 512 MB runs out near the end.
        unitTests.all { it.maxHeapSize = "2g" }
        // The log on GitHub is all there is to see of a failure there.
        unitTests.all { it.testLogging.exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
    }
    sourceSets {
        // Robolectric only sees merged app assets, not test assets; debug-only so release ships without them.
        getByName("debug").assets.srcDir("$projectDir/schemas")
    }
}

/**
 * The WireGuard engine (wireguard/, a Go program) for each kind of processor, packed like a native library so Android puts it where it
 * can be started. Needs Go, and the NDK's compiler for 32-bit ARM. Without them the build fails: an app that lost its VPN must not ship.
 */
abstract class WireGuardEngine : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Input abstract val abis: ListProperty<String>
    @get:Internal abstract val root: DirectoryProperty
    @get:Internal abstract val sdk: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun build() {
        val go = listOf("go", "/usr/local/go/bin/go").firstOrNull { runCatching { ProcessBuilder(it, "version").start().waitFor() == 0 }.getOrDefault(false) }
            ?: throw GradleException("The WireGuard engine needs Go: https://go.dev/dl")
        val ndks = (sdk.get().dir("ndk").asFile.listFiles().orEmpty().sortedByDescending { it.name } + listOfNotNull(System.getenv("ANDROID_NDK_HOME")?.let(::File)))
        val clangs = ndks.flatMap { File(it, "toolchains/llvm/prebuilt").listFiles().orEmpty().map { h -> File(h, "bin") } }
        for (abi in abis.get()) {
            val (arch, cc) = mapOf("arm64-v8a" to ("arm64" to null), "armeabi-v7a" to ("arm" to "armv7a-linux-androideabi21-clang"),
                "x86_64" to ("amd64" to "x86_64-linux-android21-clang")).getValue(abi)
            val compiler = cc?.let { name -> clangs.map { File(it, name) }.firstOrNull { it.exists() } ?: throw GradleException("The WireGuard engine needs the Android NDK ($name)") }
            val file = out.get().file("$abi/libghost_wg.so").asFile.apply { parentFile.mkdirs() }
            val run = ProcessBuilder(go, "build", "-trimpath", "-buildvcs=false", "-ldflags=-s -w -buildid=", "-o", file.path, ".").directory(root.get().asFile).redirectErrorStream(true)
            run.environment() += mapOf("GOOS" to "android", "GOARCH" to arch, "GOARM" to "7", "GOFLAGS" to "-mod=readonly", "CGO_ENABLED" to if (compiler == null) "0" else "1")
            compiler?.let { run.environment()["CC"] = it.path }
            val p = run.start()
            val text = p.inputStream.bufferedReader().readText()
            if (p.waitFor() != 0) throw GradleException("The WireGuard engine for $abi didn't build:\n$text")
        }
    }
}

/** The OpenVPN client (openvpn/, C++ with OpenVPN's own core) for each kind of processor. Its script fetches and keeps the libraries it is made of. */
abstract class OpenVpnEngine : DefaultTask() {
    @get:InputFiles @get:PathSensitive(PathSensitivity.RELATIVE) abstract val sources: ConfigurableFileCollection
    @get:Input abstract val abis: ListProperty<String>
    @get:Internal abstract val script: RegularFileProperty
    @get:Internal abstract val sdk: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun build() {
        val ndk = (sdk.get().dir("ndk").asFile.listFiles().orEmpty().sortedByDescending { it.name } + listOfNotNull(System.getenv("ANDROID_NDK_HOME")?.let(::File)))
            .firstOrNull { File(it, "toolchains/llvm/prebuilt").exists() } ?: throw GradleException("The OpenVPN engine needs the Android NDK")
        for (abi in abis.get()) {
            val p = ProcessBuilder("bash", script.get().asFile.path, abi, out.get().file("$abi/libghost_ovpn.so").asFile.path, ndk.path).redirectErrorStream(true).start()
            val text = p.inputStream.bufferedReader().readText()
            if (p.waitFor() != 0) throw GradleException("The OpenVPN engine for $abi didn't build:\n${text.takeLast(8000)}")
        }
    }
}

androidComponents.onVariants { variant ->
    val arm = listOf("arm64-v8a", "armeabi-v7a") + if (providers.gradleProperty("mpvEverywhere").isPresent) listOf("x86_64") else emptyList()
    val openVpn = tasks.register<OpenVpnEngine>("openVpnEngine${variant.name.replaceFirstChar(Char::uppercase)}") {
        script = rootProject.layout.projectDirectory.file("openvpn/build.sh")
        sources.from(rootProject.fileTree("openvpn"))
        sdk = androidComponents.sdkComponents.sdkDirectory
        abis = arm
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(openVpn, OpenVpnEngine::out)
    val engine = tasks.register<WireGuardEngine>("wireGuardEngine${variant.name.replaceFirstChar(Char::uppercase)}") {
        root = rootProject.layout.projectDirectory.dir("wireguard")
        sources.from(rootProject.fileTree("wireguard") { include("*.go", "go.mod", "go.sum"); exclude("*_test.go") })
        sdk = androidComponents.sdkComponents.sdkDirectory
        // As libmpv: ARM only, unless it is for an emulator.
        abis = arm
    }
    variant.sources.jniLibs?.addGeneratedSourceDirectory(engine, WireGuardEngine::out)
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

// Building the tests and the release at once (GitHub): the two compiles share one process, which ran out of memory. One after the other.
tasks.matching { it.name == "compileReleaseKotlin" }.configureEach { mustRunAfter("compileDebugKotlin") }

dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.3")
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.foundation)
    implementation(libs.tv.material)
    implementation(libs.activity.compose)
    implementation(libs.lifecycle.runtime)
    implementation(libs.coroutines.android)
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)
    implementation(libs.okhttp)
    implementation(libs.serialization.json)
    implementation(libs.datastore.preferences)
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.hls)
    implementation(libs.media3.dash) // DASH (.mpd) streams: iptv-org's BBC channels and some providers
    implementation(libs.media3.okhttp) // streams of a playlist with a VPN
    implementation(libs.media3.ui)
    implementation(libs.media3.ffmpeg)
    implementation(libs.media3.transformer) // makes old recordings smaller
    implementation(libs.libmpv) // the second engine, for what ExoPlayer can't play. 1.x needs a newer Kotlin than this project has
    implementation(libs.work.runtime)
    implementation(libs.coil.compose)
    implementation(libs.smbj) // recordings on a network share
    implementation(libs.xz) // guides packed as .xz
    implementation(libs.zxing.core) // QR code for the log page

    testImplementation(libs.junit)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    testImplementation(libs.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.okhttp.tls)
    testImplementation(libs.room.testing)
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test) // touch gesture tests (Robolectric)
    debugImplementation(libs.compose.ui.test.manifest)
}
