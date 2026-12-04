import org.gradle.internal.os.OperatingSystem
import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Tryptify for Windows (64-bit). What it is, what is in it and what is not
// yet: docs/windows-port.md.

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.jetbrains.compose)
}

// One version for the phone and the PC: the app's versionName, read from its
// build file as text. Reading it does not need the Android module to be
// configured, so this module builds on a machine with no Android SDK.
val appVersion: String = Regex("""versionName\s*=\s*"([^"]+)"""")
    .find(rootProject.file("app/build.gradle.kts").readText())
    ?.groupValues?.get(1)
    ?: error("app/build.gradle.kts has no versionName")

val isWindowsHost: Boolean = OperatingSystem.current().isWindows

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
    // The app's own code that has nothing of Android in it: one copy, compiled
    // by ":app" and by this module (docs/windows-port.md, "Shared code").
    sourceSets {
        main { kotlin.srcDir("../shared/src/main/kotlin") }
        test { kotlin.srcDir("../shared/src/test/kotlin") }
    }
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

dependencies {
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.kotlinx.serialization)
    // The phone's glass is drawn over Haze, and so is this one: the same
    // library, its desktop build.
    implementation(libs.haze)
    // Playing a file (audio/): decoders in pure Java, and the tag library
    // the phone's downloader already uses.
    implementation(libs.jflac)
    implementation(libs.jlayer)
    implementation(libs.jaudiotagger)
    // The shared lyric view collects its clock with the lifecycle, as on the phone.
    implementation(libs.lifecycle.runtime.compose.desktop)
    implementation(libs.kotlinx.coroutines.swing)
    // MilkDrop's preset pack is one xz stream (PackProjectMPresetsTask); the phone reads it with the same library.
    implementation(libs.xz)
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test.desktop)
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

// The version, where the running app can read it (pages/SettingsPage.kt, AppVersion).
val writeVersion by tasks.registering {
    val out = layout.buildDirectory.dir("generated/desktopVersion")
    val version = appVersion
    inputs.property("version", version)
    outputs.dir(out)
    doLast {
        val file = out.get().file("desktop/version.txt").asFile
        file.parentFile.mkdirs()
        file.writeText(version)
    }
}

// The phone's own translations, icons and typeface, read where they are:
// one string table, one set of glyphs, one Inter, on the phone and the PC.
// Only what is named here goes into the Windows build, not the phone's whole
// res folder. This module's own resources live under resources/desktop/.
// MilkDrop's presets, the phone's own pack made by the phone's own task
// (buildSrc): about 3 MB in the program, unpacked once on the listener's PC.
val packProjectMPresets by tasks.registering(PackProjectMPresetsTask::class) {
    presetDir.set(rootProject.layout.projectDirectory.dir("app/src/main/projectm-assets/presets"))
    outputDir.set(layout.buildDirectory.dir("generated/projectmPresets"))
}

sourceSets {
    main {
        resources {
            srcDir("../app/src/main/res")
            srcDir(writeVersion)
            srcDir(packProjectMPresets)
            include("values*/strings.xml", "drawable/ic_glass_*.xml", "font/inter_*.ttf", "desktop/**", "projectm/presets.zip.xz")
        }
    }
}

// ---------------------------------------------------------------------------
// The touch library (native/touch/tryptify_touch.cpp): a DLL, built with the
// machine's own Visual C++ through CMake. Only on Windows; elsewhere these
// tasks do nothing and the app runs without it, as it would on a Windows PC
// where the DLL will not load.
// ---------------------------------------------------------------------------

val nativeBuildDir = layout.buildDirectory.dir("native/cmake")
val nativeOutDir = layout.buildDirectory.dir("native/out")

// Where the packaged app's resources are put together: <os>-<arch>/ under it
// ends up beside the program, and NativeLibraries looks there.
val appResourcesDir = layout.buildDirectory.dir("appResources")

val configureTouchLibrary by tasks.registering(Exec::class) {
    onlyIf { isWindowsHost }
    inputs.file("native/CMakeLists.txt")
    outputs.file(nativeBuildDir.map { it.file("CMakeCache.txt") })
    // CMake reads a backslash as the start of an escape.
    fun cmakePath(path: String) = path.replace('\\', '/')
    val javaHome = cmakePath(System.getProperty("java.home"))
    commandLine(
        "cmake", "-S", file("native").absolutePath, "-B", nativeBuildDir.get().asFile.absolutePath,
        "-A", "x64",
        "-DJAVA_HOME=$javaHome",
        "-DTRYPTIFY_OUT=${cmakePath(nativeOutDir.get().asFile.absolutePath)}",
    )
}

val buildTouchLibrary by tasks.registering(Exec::class) {
    onlyIf { isWindowsHost }
    dependsOn(configureTouchLibrary)
    inputs.dir("native")
    outputs.dir(nativeOutDir)
    commandLine("cmake", "--build", nativeBuildDir.get().asFile.absolutePath, "--config", "Release")
}

// ---------------------------------------------------------------------------
// MilkDrop (native/visualizer): projectM with the phone's own bridge, and the
// off-screen OpenGL stage it draws on.
//
// On Windows it is built with Visual C++ and GLEW from vcpkg, into the same
// folder as the touch DLL, and ships. It needs the projectM submodule and a
// vcpkg with glew installed (`vcpkg install glew:x64-windows`; GitHub's
// Windows machine has vcpkg, and the workflow installs glew). Where either is
// missing these tasks do nothing and the app says MilkDrop is not in this
// build.
//
// On Linux it is built for the tests alone (OpenGL ES through EGL, on Mesa),
// where the submodule and the EGL headers are there; elsewhere the tests that
// need it say they were skipped.
// ---------------------------------------------------------------------------

val visualizerBuildDir = layout.buildDirectory.dir("native-visualizer")
val projectMCheckedOut = rootProject.file("third_party/projectm/vendor/projectm-eval/CMakeLists.txt").isFile
val vcpkgToolchain: File? = listOfNotNull(System.getenv("VCPKG_INSTALLATION_ROOT"), System.getenv("VCPKG_ROOT"))
    .map { File(it, "scripts/buildsystems/vcpkg.cmake") }
    .firstOrNull { it.isFile }
val visualizerOnWindows = isWindowsHost && projectMCheckedOut && vcpkgToolchain != null
val visualizerOnLinux = OperatingSystem.current().isLinux && projectMCheckedOut &&
    File("/usr/include/EGL/egl.h").isFile && File("/usr/include/GLES3/gl3.h").isFile
// What the library is built from, here and in the phone's tree.
val visualizerSources = files(
    "native/visualizer",
    rootProject.file("app/src/main/cpp/projectm_bridge.cpp"),
    rootProject.file("app/src/main/cpp/projectm_bridge.h"),
    rootProject.file("app/src/main/cpp/projectm_jni.cpp"),
    rootProject.file("app/src/main/cpp/audio_ring_buffer.cpp"),
    rootProject.file("app/src/main/cpp/audio_ring_buffer.h"),
    rootProject.file("app/src/main/cpp/projectm_patches"),
)

val configureVisualizerLibrary by tasks.registering(Exec::class) {
    onlyIf { visualizerOnWindows }
    inputs.file("native/visualizer/CMakeLists.txt")
    outputs.file(visualizerBuildDir.map { it.file("cmake/CMakeCache.txt") })
    fun cmakePath(path: String) = path.replace('\\', '/')
    commandLine(
        "cmake", "-S", file("native/visualizer").absolutePath, "-B", visualizerBuildDir.get().dir("cmake").asFile.absolutePath,
        "-A", "x64",
        "-DJAVA_HOME=${cmakePath(System.getProperty("java.home"))}",
        "-DTRYPTIFY_OUT=${cmakePath(nativeOutDir.get().asFile.absolutePath)}",
        "-DCMAKE_TOOLCHAIN_FILE=${cmakePath(vcpkgToolchain?.absolutePath.orEmpty())}",
        "-DVCPKG_TARGET_TRIPLET=x64-windows",
    )
}

val buildVisualizerLibrary by tasks.registering(Exec::class) {
    onlyIf { visualizerOnWindows }
    dependsOn(configureVisualizerLibrary)
    inputs.files(visualizerSources)
    outputs.dir(visualizerBuildDir.map { it.dir("cmake") })
    commandLine(
        "cmake", "--build", visualizerBuildDir.get().dir("cmake").asFile.absolutePath,
        "--config", "Release", "--target", "tryptify_visualizer", "--parallel",
    )
}

val buildVisualizerLibraryForTests by tasks.registering(Exec::class) {
    onlyIf { visualizerOnLinux }
    inputs.files(visualizerSources)
    outputs.dir(visualizerBuildDir.map { it.dir("out") })
    environment("JAVA_HOME", System.getProperty("java.home"))
    commandLine("bash", file("native/visualizer/build-linux.sh").absolutePath, visualizerBuildDir.get().asFile.absolutePath)
}

val stageNativeLibraries by tasks.registering(Sync::class) {
    dependsOn(buildTouchLibrary, buildVisualizerLibrary)
    from(nativeOutDir) { include("*.dll") }
    into(appResourcesDir.map { it.dir("windows-x64") })
}

// For the tests on Linux: never packed, there is no Linux app.
val stageTestLibraries by tasks.registering(Sync::class) {
    dependsOn(buildVisualizerLibraryForTests)
    from(visualizerBuildDir.map { it.dir("out") }) { include("*.so") }
    into(layout.buildDirectory.dir("testNative/linux-x64"))
}

tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(stageNativeLibraries) }

fun JavaForkOptions.useStagedNativeLibraries() {
    // -Ptryptify.testNativeDir=<folder>: another build of the libraries, for
    // one run. It is how MilkDrop built for desktop OpenGL on Linux
    // (native/visualizer, TRYPTIFY_DESKTOP_GL) is tried against the tests.
    val other = providers.gradleProperty("tryptify.testNativeDir").orNull?.takeIf { it.isNotBlank() }
    val dir = when {
        other != null -> file(other)
        isWindowsHost -> appResourcesDir.get().dir("windows-x64").asFile
        else -> layout.buildDirectory.dir("testNative/linux-x64").get().asFile
    }
    systemProperty("tryptify.native.dir", dir.absolutePath)
}

tasks.withType<Test>().configureEach {
    dependsOn(stageNativeLibraries, stageTestLibraries)
    useStagedNativeLibraries()
    // MilkDrop's own presets, for the tests that draw one: the phone's pack, where it is.
    systemProperty("tryptify.presets.dir", rootProject.file("app/src/main/projectm-assets/presets").absolutePath)
    // The window tests need a display: Windows has one; on a Linux server,
    // `xvfb-run -a ./gradlew :desktop:test`.
    testLogging {
        events("failed", "skipped")
        showStandardStreams = true
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

tasks.withType<JavaExec>().configureEach {
    dependsOn(stageNativeLibraries, stageTestLibraries)
    useStagedNativeLibraries()
}

compose.desktop {
    application {
        mainClass = "tf.tryptify.desktop.MainKt"

        // JetBrains' own Java turns touch into scroll-wheel events unless
        // told this; other Javas ignore it. The app is packaged with a
        // standard JDK 21 (docs/windows-port.md, "Which Java").
        jvmArgs += listOf("-Dcom.jetbrains.default.touchscreen.mode=true")

        nativeDistributions {
            targetFormats(TargetFormat.Msi)
            packageName = "Tryptify"
            packageVersion = appVersion
            description = "Tryptify"
            vendor = "tryptz"
            appResourcesRootDir.set(appResourcesDir)

            // What of Java the app needs. java.xml: the string tables.
            // jdk.unsupported: sun.misc.Unsafe, which Skia's binding and
            // coroutines reach for.
            modules("java.base", "java.desktop", "java.logging", "java.xml", "jdk.unsupported", "jdk.crypto.ec")

            windows {
                iconFile.set(project.file("icons/tryptify.ico"))
                menu = true
                menuGroup = "Tryptify"
                shortcut = true
                // Installs for the person installing, with no administrator prompt.
                perUserInstall = true
                dirChooser = true
                // What tells Windows that a newer installer replaces an older
                // install. Never change it: a different value installs a
                // second Tryptify beside the first.
                upgradeUuid = "c1a467fd-fa46-4244-9013-64a1b65f16c3"
            }
        }
    }
}

// The app as a folder zipped, for a PC nothing may be installed on: unzip,
// run Tryptify.exe. Same program, same bundled Java, as the installer's.
val packagePortableZip by tasks.registering(Zip::class) {
    dependsOn("createDistributable")
    from(layout.buildDirectory.dir("compose/binaries/main/app"))
    archiveFileName.set("Tryptify-$appVersion-windows-x64-portable.zip")
    destinationDirectory.set(layout.buildDirectory.dir("dist"))
}
