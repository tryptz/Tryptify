import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import org.tukaani.xz.LZMA2Options
import org.tukaani.xz.XZOutputStream

buildscript {
    dependencies {
        // Packs the MilkDrop presets (PackProjectMPresetsTask, below). The
        // same library and version the app reads them with: `xz` in
        // gradle/libs.versions.toml.
        classpath("org.tukaani:xz:1.12")
    }
}

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.hilt)
    alias(libs.plugins.ksp)
    alias(libs.plugins.baselineprofile)
}

val keystoreProperties = Properties()
val keystorePropertiesFile = rootProject.file("keystore.properties")
val requiredSigningKeys = listOf("storeFile", "storePassword", "keyAlias", "keyPassword")

if (keystorePropertiesFile.exists()) {
    keystorePropertiesFile.inputStream().use(keystoreProperties::load)
}

val localProperties = Properties()
val localPropertiesFile = rootProject.file("local.properties")
if (localPropertiesFile.exists()) {
    localPropertiesFile.inputStream().use(localProperties::load)
}

// Discord's Social SDK, for the presence through the Discord app on the phone.
// It is Discord's, from the Developer Portal's download (lib/release in the
// zip), and is never committed: put discord_partner_sdk.aar in app/libs-private/
// (gitignored). A build without it has no such option, and the presence works
// as it always has.
val discordSdkAar: File = file("libs-private/discord_partner_sdk.aar")
val hasDiscordSdk = discordSdkAar.exists()



val hasCompleteReleaseSigning = requiredSigningKeys.all { key ->
    !keystoreProperties.getProperty(key).isNullOrBlank()
}

// Release signing is opt-in — if keystore.properties is absent, `assembleRelease`
// falls back to unsigned output and every other task (assembleDebug, lint, tests,
// installDebug) still works because debug builds use the committed
// app/monotrypt-debug.keystore. The `--info` log keeps the signal available when
// someone does want to know but no longer shouts from every debug CI run.
if (!hasCompleteReleaseSigning) {
    logger.info(
        "Release signing disabled: missing or incomplete keystore.properties at {}",
        keystorePropertiesFile.path,
    )
}

android {
    namespace = "tf.monochrome.android"
    compileSdk = 37
    // 37.1: Compose 1.13 (BOM 2026.12.00) asks for it. targetSdk is apart.
    compileSdkMinor = 1
    ndkVersion = "29.0.14206865"

    defaultConfig {
        applicationId = "tf.monotrypt.android"
        minSdk = 26
        targetSdk = 36
        versionCode = 199
        versionName = "1.9.61"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // The Theme Store's API (tryptify-servers/theme-store, a Railway Function). It
        // holds no secret: every call carries the listener's Supabase session,
        // which the server checks against the project's public keys.
        // The commit the build was made from, for the About page: a screenshot
        // of it says which build is on a phone. "unknown" outside a checkout.
        val gitCommit = runCatching {
            providers.exec { commandLine("git", "rev-parse", "--short=8", "HEAD") }
                .standardOutput.asText.get().trim()
        }.getOrDefault("").ifEmpty { "unknown" }
        buildConfigField("String", "GIT_COMMIT", "\"$gitCommit\"")
        buildConfigField(
            "String",
            "THEME_STORE_URL",
            "\"${localProperties.getProperty("themeStore.url") ?: "https://theme-store-production-a3db.up.railway.app"}\"",
        )

        // Tryptify Cloud (tryptify-servers/cloud, a Cloudflare Worker): the paid personal
        // Subsonic-API music storage. Like the Theme Store it holds no secret;
        // calls carry the listener's Supabase session.
        buildConfigField(
            "String",
            "TRYPTIFY_CLOUD_URL",
            "\"${localProperties.getProperty("tryptifyCloud.url") ?: "https://cloud.tryptify.com"}\"",
        )

        // Tryptify Stream (tryptify-servers/cloud/src/hifi.ts): the Cloud that sells it
        // and hands out its passes. The live Cloud unless `hifiPro.url` names
        // another, as a test build does to try it with sandbox payments on the
        // test Worker while storage stays live. HIFI_PRO_TEST says so on screen.
        val hifiProUrl = localProperties.getProperty("hifiPro.url")
        buildConfigField(
            "String",
            "HIFI_PRO_URL",
            "\"${hifiProUrl ?: localProperties.getProperty("tryptifyCloud.url") ?: "https://cloud.tryptify.com"}\"",
        )
        buildConfigField("boolean", "HIFI_PRO_TEST", (hifiProUrl != null).toString())

        // The YouTube and SoundCloud source (trypt-hifi-scxyt, on Railway): it
        // searches and fetches through yt-dlp on the server. Like the Theme Store
        // it holds no secret; calls carry the listener's Supabase session.
        buildConfigField(
            "String",
            "SCXYT_URL",
            "\"${localProperties.getProperty("scxyt.url") ?: "https://trypt-hifi-scxyt-production.up.railway.app"}\"",
        )

        // Last.fm application key, shared by every install — CHARTS ONLY.
        //
        // Genre charts call tag.getTopTracks: unauthenticated, read-only, public
        // data that belongs to nobody in particular. There is nothing here to
        // attribute to a person or to spend on their behalf, so one key for
        // everyone is the right shape, and making each listener register an
        // application before a chart will draw would be friction for no gain.
        // Last.fm's terms are silent on embedding or sharing a key; the standing
        // guidance is to be reasonable and not make several calls per second,
        // which the 24h per-genre cache in ChartsRepository already guarantees.
        //
        // Deliberately no bundled *secret*. The secret signs scrobbles, which are
        // writes attributed to a named person's listening history, and a secret
        // shipped in an APK is extractable by anyone who cares to look. Scrobbling
        // therefore takes each listener's own key and secret from
        // Settings › Connections and never falls back to this one.
        buildConfigField(
            "String",
            "LASTFM_API_KEY",
            "\"${localProperties.getProperty("lastfm.apiKey") ?: "153452aaeaa3e666645274b3a9e5bb0a"}\"",
        )

        // The TryptMania Parser chart server is never built in (the owner's
        // rule): no build puts it under Settings › Connections. Charting
        // waits for a server the listener adds there. Builds before this one
        // did put it there, so the app takes that entry out once, by its
        // host: only the host's SHA-256 goes in, never the address. From
        // local.properties (`tryptmania.cpuServer`) or TRYPTMANIA_CPU_SERVER;
        // empty without either.
        val retiredCpuHost = runCatching {
            URI((localProperties.getProperty("tryptmania.cpuServer") ?: System.getenv("TRYPTMANIA_CPU_SERVER") ?: "").trim()).host
        }.getOrNull()?.lowercase()?.takeIf { it.isNotBlank() }
        buildConfigField(
            "String",
            "RETIRED_CPU_HOST_SHA256",
            "\"${retiredCpuHost?.let { h -> MessageDigest.getInstance("SHA-256").digest(h.toByteArray()).joinToString("") { "%02x".format(it) } } ?: ""}\"",
        )
        // The rooms server for Trypt Mania's multiplayer and the listening
        // parties (tryptify-servers/rooms, on Cloudflare), built in whenever
        // local.properties `tryptmania.roomsServer` or TRYPTMANIA_ROOMS_SERVER
        // is set.
        val roomsServer = (localProperties.getProperty("tryptmania.roomsServer") ?: System.getenv("TRYPTMANIA_ROOMS_SERVER") ?: "").trim()
        buildConfigField("String", "BUILT_IN_ROOMS_SERVER", "\"$roomsServer\"")
        buildConfigField("boolean", "DISCORD_SOCIAL_SDK", "$hasDiscordSdk")
        // Tryptify's own Discord application, for the presence through the
        // Discord app (the "Tryptify" application, which bot2 is too). Public,
        // not a secret: Discord shows it with every presence it sets. An ID the
        // listener types under Settings > Discord wins over it.
        buildConfigField(
            "String",
            "DISCORD_APPLICATION_ID",
            "\"${(localProperties.getProperty("discord.applicationId") ?: System.getenv("DISCORD_APPLICATION_ID") ?: "1526420694047653918").trim()}\"",
        )
        // Listening party invites are tryptify.com/party/<code> (the manifest
        // claims that host itself); an older app's invite pointed at the rooms
        // server, so the manifest claims its host too, and that server's
        // /.well-known/assetlinks.json vouches for the app. Only the host goes
        // in, never a path. Without a built-in server it claims a host that
        // cannot exist.
        manifestPlaceholders["partyLinkHost"] =
            runCatching { URI(roomsServer).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "party.invalid"

        externalNativeBuild {
            cmake {
                cppFlags += "-std=c++17"
                arguments += "-DANDROID_STL=c++_shared"
                if (hasDiscordSdk) arguments += "-DTRYPTIFY_DISCORD_SDK=ON"
                abiFilters += listOf("arm64-v8a", "armeabi-v7a", "x86_64")
            }
        }
    }

    signingConfigs {
        // Project-local debug keystore — committed so every machine and every
        // `installDebug` signs with the same key. Without this, a fresh checkout
        // or a CI build would use ~/.android/debug.keystore, whose key varies
        // across machines, and the device would reject the install as a
        // signature-mismatch update (forcing an uninstall/reinstall).
        getByName("debug") {
            storeFile = file("monotrypt-debug.keystore")
            storePassword = "monotrypt"
            keyAlias = "monotrypt-debug"
            keyPassword = "monotrypt"
        }
        if (hasCompleteReleaseSigning) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        debug {
            // Always the committed project-local debug keystore. Same signature
            // on every machine and every CI run — so `./gradlew installDebug`
            // over a CI-produced APK (or vice versa) upgrades in place.
            signingConfig = signingConfigs.getByName("debug")
        }
        // Macrobenchmark and profile generation need a build that is shaped
        // like release — minified, not debuggable — but signed with the debug
        // key so it installs anywhere. Measuring a debug build measures the
        // debugger.
        create("benchmark") {
            initWith(getByName("release"))
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("release")
            isDebuggable = false
        }
        release {
            if (hasCompleteReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            // Phones only: ARM, 64 and 32 bit. The x86 and x86_64 copies of
            // every native library were 22 MB of a 112 MB APK, for emulators
            // and Intel Chromebooks (the 32-bit x86 one never had the app's own
            // libraries and could not have run). Debug builds keep x86_64 for
            // the emulator; -Ptryptify.x86_64=true puts it back in a release
            // (an emulator generating the baseline profile needs it).
            ndk {
                abiFilters += listOf("arm64-v8a", "armeabi-v7a")
                if (project.findProperty("tryptify.x86_64") == "true") abiFilters += "x86_64"
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // NewPipeExtractor calls Java APIs Android only has from 13 on
        // (URLEncoder/URLDecoder with a Charset, Collectors.
        // toUnmodifiableList), in every search and extraction; without this,
        // YouTube would crash on Android 8 to 12. D8 backports the rest.
        isCoreLibraryDesugaringEnabled = true
    }


    buildFeatures {
        compose = true
        buildConfig = true
        // The Shizuku system-wide equalizer's service is another process:
        // ISystemPeqService.aidl is how the app talks to it.
        aidl = true
        // The Discord SDK's native library and headers come as a prefab package.
        prefab = hasDiscordSdk
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            version = "3.22.1"
        }
    }

    testOptions {
        unitTests {
            // Robolectric needs the merged resources and the manifest to
            // inflate anything; without this a Compose test fails on the first
            // theme lookup rather than on an assertion.
            isIncludeAndroidResources = true
        }
    }

    androidResources {
        // Lists the app's languages for the system, from the values-* folders,
        // so Android 13+ offers it under Settings › App languages. Needs
        // src/main/res/resources.properties to name the default folder's locale.
        generateLocaleConfig = true
        // Stored as-is in the APK: it is xz already, and AAPT's deflate
        // would only cost time at build and at extraction.
        noCompress += "presets.zip.xz"
    }

    testOptions {
        unitTests.all {
            // Name the failures in the log.
            //
            // By default Gradle prints "There were failing tests. See the
            // report at ..." and nothing else, which on CI means the one thing
            // needed to fix the build is the one thing not in the build output
            // — it is inside an HTML artifact you have to download and unzip.
            // Printing the test name and the assertion turns a ten-minute
            // round trip into reading the log.
            it.testLogging {
                events("failed")
                exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
                showStackTraces = true
                showCauses = true
            }
        }
    }
}

// Compose compiler metrics and reports, off by default.
//
// `-Pcompose.metrics` on any build writes, per module, which composables are
// skippable and restartable and — the half that matters here — which
// parameters the compiler inferred as unstable and why. That is the evidence
// for a stability change; annotating a model @Immutable because it "looks
// immutable" is how a wrong annotation gets shipped, and @Immutable is a
// promise the compiler does not verify.
//
// Off by default because it adds a compiler pass and a pile of files to every
// build. Run it when a stability question comes up:
//
//   ./gradlew :app:compileDebugKotlin -Pcompose.metrics
//   app/build/compose_reports/app_debug-composables.txt
composeCompiler {
    // What the compiler cannot infer but the report proves. See the file.
    stabilityConfigurationFiles.add(
        layout.projectDirectory.file("compose_stability.conf")
    )

    if (project.hasProperty("compose.metrics")) {
        metricsDestination = layout.buildDirectory.dir("compose_metrics")
        reportsDestination = layout.buildDirectory.dir("compose_reports")
    }
}


// Packs the ~9.8k raw .milk presets in src/main/projectm-assets/presets into a
// single assets/projectm/presets.zip.xz. Shipping one archive instead of individual
// asset entries lets first-run installation extract everything in a single
// ZipInputStream pass rather than ~10k separate AssetManager opens, which used
// to freeze the app for the whole first launch.
//
// The zip's entries are stored, and the whole zip is compressed as one xz
// stream. The presets are 117 MB of text that repeat each other: deflated one
// by one (each from scratch) they were 29 MB of the APK; compressed together
// they are about 3 MB. The dictionary is 8 MiB, which is what the phone holds
// in memory while it unpacks (ProjectMAssetInstaller allows 16 MiB); a larger
// one gains a few hundred KB.
@CacheableTask
abstract class PackProjectMPresetsTask : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val presetDir: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDir: DirectoryProperty

    @TaskAction
    fun pack() {
        val root = presetDir.get().asFile
        // Emptied first: Gradle leaves what an earlier version of this task
        // wrote, and the old 32 MB presets.zip went into the APK beside the
        // new pack.
        outputDir.get().asFile.deleteRecursively()
        val outFile = outputDir.get().asFile.resolve("projectm/presets.zip.xz")
        outFile.parentFile.mkdirs()
        val xzOptions = LZMA2Options(LZMA2Options.PRESET_MAX).apply { dictSize = 8 shl 20 }
        ZipOutputStream(XZOutputStream(outFile.outputStream().buffered(), xzOptions).buffered(1 shl 16)).use { zip ->
            root.walkTopDown()
                .filter { it.isFile }
                // Lexicographic order keeps the archive reproducible and matches
                // the ordering the runtime catalog generator relies on for
                // stable preset ids.
                .sortedBy { it.relativeTo(root).invariantSeparatorsPath }
                .forEach { file ->
                    val bytes = file.readBytes()
                    val entry = ZipEntry(file.relativeTo(root).invariantSeparatorsPath)
                    entry.time = 0L
                    entry.method = ZipEntry.STORED
                    entry.size = bytes.size.toLong()
                    entry.compressedSize = bytes.size.toLong()
                    entry.crc = CRC32().apply { update(bytes) }.value
                    zip.putNextEntry(entry)
                    zip.write(bytes)
                    zip.closeEntry()
                }
        }
    }
}

androidComponents {
    onVariants { variant ->
        val pack = project.tasks.register<PackProjectMPresetsTask>(
            "pack${variant.name.replaceFirstChar { it.uppercase() }}ProjectMPresets"
        ) {
            presetDir.set(layout.projectDirectory.dir("src/main/projectm-assets/presets"))
        }
        variant.sources.assets?.addGeneratedSourceDirectory(pack, PackProjectMPresetsTask::outputDir)
    }
}

dependencies {
    if (hasDiscordSdk) implementation(files(discordSdkAar))

    // Compose
    implementation(platform(libs.compose.bom))
    implementation(libs.compose.ui)
    implementation(libs.compose.ui.graphics)
    implementation(libs.compose.ui.tooling.preview)
    implementation(libs.compose.material3)
    implementation(libs.compose.material.icons)
    implementation(libs.compose.activity)
    debugImplementation(libs.compose.ui.tooling)

    // Lifecycle
    implementation(libs.lifecycle.runtime)
    implementation(libs.lifecycle.viewmodel)
    implementation(libs.lifecycle.process)

    // Navigation
    implementation(libs.navigation.compose)

    // Media3
    implementation(libs.media3.exoplayer)
    implementation(libs.media3.exoplayer.dash)
    implementation(libs.media3.exoplayer.hls)
    implementation(libs.media3.session)
    // Turns a song too big for the rooms server into Opus before it is shared.
    implementation(libs.media3.transformer)
    // Its MP4 muxer: the only one of Media3's that writes Opus into an .m4a.
    implementation(libs.media3.muxer)
    // Prebuilt FFmpeg audio decoder wired as FfmpegAudioRenderer: TrueHD/MLP,
    // DTS, AC-3, E-AC-3 and the other codecs the platform MediaCodec can't
    // handle. Its versions start with the Media3 version it is built for, and
    // its group is io.github.anilbeesetti from 1.9 on.
    implementation(libs.nextlib.media3ext)

    // JAudioTagger — write Vorbis comments into downloaded FLACs (THX designation)
    // and read them back on rescan. Pure JVM; only text tags are touched.
    implementation(libs.jaudiotagger)
    // QR codes for the Nothing Ear EQ export
    implementation(libs.zxing.core)

    // Hilt
    implementation(libs.hilt.android)
    ksp(libs.hilt.compiler)
    implementation(libs.hilt.lifecycle.viewmodel.compose)
    implementation(libs.hilt.work)
    ksp(libs.hilt.work.compiler)

    // Room
    implementation(libs.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.room.compiler)

    // Ktor
    implementation(libs.ktor.client.core)
    implementation(libs.ktor.client.okhttp)
    // OkHttp itself: the app builds clients and requests of its own.
    implementation(libs.okhttp)
    implementation(libs.ktor.client.content.negotiation)
    implementation(libs.ktor.serialization.json)
    implementation(libs.ktor.client.logging)
    implementation(libs.ktor.client.websockets)

    // Coil
    implementation(libs.coil.compose)
    implementation(libs.coil.network.okhttp)

    // DataStore
    implementation(libs.datastore.preferences)

    // WorkManager
    implementation(libs.work.runtime)

    // Kotlin
    implementation(libs.kotlinx.coroutines)
    implementation(libs.kotlinx.serialization)

    // Supabase
    implementation(platform(libs.supabase.bom))
    implementation(libs.supabase.auth)
    implementation(libs.supabase.compose.auth)
    implementation(libs.supabase.compose.auth.ui)
    implementation(libs.supabase.postgrest)

    // Glance Widgets
    implementation(libs.glance.appwidget)
    implementation(libs.glance.material3)

    // Palette
    implementation(libs.palette)

    // AndroidX Core
    implementation(libs.core.ktx)
    implementation(libs.core.splashscreen)
    implementation(libs.browser)
    // Exportify inside the app: a web message listener only exportify.net can post to.
    implementation(libs.webkit)
    // DocumentFile: downloads written to a folder the listener picked
    // (TrackDownloader, LrcSidecar). It used to come in through another
    // library; declared here now that it no longer does.
    implementation(libs.documentfile)

    // Media (Android Auto)
    implementation(libs.media)

    // Security (Keystore for collection encryption keys)
    implementation(libs.security.crypto)

    // Google Sign-In (Credential Manager)
    implementation(libs.credentials)
    implementation(libs.credentials.play.services)
    implementation(libs.googleid)

    // Accompanist
    implementation(libs.accompanist.permissions)

    // Haze (Glassmorphism blur)
    implementation(libs.haze)
    implementation(libs.haze.blur)
    implementation(libs.haze.utils)

    // Bundles app/src/main/baseline-prof.txt into the APK so ProfileInstaller
    // AOT-compiles hot Compose code paths on first launch.
    implementation(libs.androidx.paging.runtime)
    implementation(libs.androidx.paging.compose)
    implementation(libs.room.paging)
    implementation(libs.profileinstaller)
    // Trypt Mania's StepMania styles (noteskins, themes, announcers) packed as 7z.
    implementation(libs.commons.compress)
    implementation(libs.xz)
    // YouTube on the phone (data/youtube): YouTube turns data-centre
    // addresses away, so the search and the audio are fetched from the
    // listener's own network. Brings jsoup, Rhino, protobuf-lite and
    // nanojson, none of which the app had already.
    implementation(libs.newpipe.extractor)
    // Shizuku (Apache-2.0), for the opt-in system-wide parametric equalizer
    // (audio/eq/shizuku): it starts that equalizer's service with the
    // shell's identity. Unused, and never loaded, unless the listener turns
    // the option on with the Shizuku app installed and running.
    implementation(libs.shizuku.api)
    implementation(libs.shizuku.provider)
    coreLibraryDesugaring(libs.desugar.jdk.libs.nio)
    // Where the generated profile comes from. profileinstaller above is the
    // runtime half — it installs a profile at first launch — and until this
    // existed the only profiles it had to install were the ones the AndroidX
    // libraries ship. Nothing described this app's own startup or its lists.
    baselineProfile(project(":baselineprofile"))

    // Testing
    testImplementation(libs.junit)
    // Compose tests run on the JVM under Robolectric so `testDebugUnitTest`
    // covers them. A separate instrumented suite would need a device and would
    // therefore not run on most changes.
    testImplementation(platform(libs.compose.bom))
    testImplementation(libs.compose.ui.test.junit4)
    testImplementation(libs.robolectric)
    testImplementation(libs.androidx.test.core)
    debugImplementation(libs.compose.ui.test.manifest)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
