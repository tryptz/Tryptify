import java.io.ByteArrayOutputStream
import java.net.URI
import java.security.MessageDigest
import java.util.Properties
import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
    id("com.google.devtools.ksp") version "2.3.15"
}

val repo = rootProject.projectDir.parentFile

/** The phone's Kotlin, made ready for iPhone: ios/port/port.py, and port_tests.py for its tests. */
abstract class PortTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val source: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val tool: DirectoryProperty
    @get:Input abstract val script: Property<String>
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun run() {
        exec.exec { commandLine("python3", tool.file(script.get()).get().asFile.path, out.get().asFile.path) }
    }
}

val port = tasks.register<PortTask>("port") {
    source.set(repo.resolve("app/src/main/java"))
    tool.set(rootProject.layout.projectDirectory.dir("port"))
    script.set("port.py")
    out.set(layout.buildDirectory.dir("ported"))
}

// -Ptryptify.phoneTests=true: the phone's own unit tests beside the iPhone's
// (docs/ios-port.md, "Tests"). They take longer to compile than most of the app.
val phoneTests = providers.gradleProperty("tryptify.phoneTests").orNull == "true"
val portTests = tasks.register<PortTask>("portTests") {
    source.set(repo.resolve("app/src/test/java"))
    tool.set(rootProject.layout.projectDirectory.dir("port"))
    script.set("port_tests.py")
    out.set(layout.buildDirectory.dir("portedTests"))
}

/**
 * tf.monochrome.android.BuildConfig: the fields app/build.gradle.kts writes,
 * from the same places (local.properties, the environment). A value may be a
 * secret (the rooms server), so nothing here prints one.
 */
abstract class BuildConfigTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val phoneBuild: RegularFileProperty
    @get:Internal abstract val checkout: DirectoryProperty
    @get:Input abstract val given: MapProperty<String, String>
    @get:Input abstract val debug: Property<Boolean>
    @get:OutputDirectory abstract val out: DirectoryProperty

    init {
        // The commit is not an input Gradle sees; the task is quick.
        outputs.upToDateWhen { false }
    }

    @TaskAction
    fun run() {
        val build = phoneBuild.get().asFile.readText()
        fun phone(pattern: String) = Regex(pattern).find(build)?.groupValues?.get(1) ?: error("app/build.gradle.kts: no $pattern")
        val values = given.get()
        fun value(name: String, otherwise: String) = values[name] ?: otherwise
        // The addresses that are not secret are the phone's, read where they are written.
        fun url(name: String) = value(name, phone(Regex.escape("getProperty(\"$name\") ?: \"") + "(https://[^\"]+)\""))
        val commit = ByteArrayOutputStream().also { bytes ->
            exec.exec {
                commandLine("git", "-C", checkout.get().asFile.path, "rev-parse", "--short=8", "HEAD")
                standardOutput = bytes
                errorOutput = ByteArrayOutputStream()
                isIgnoreExitValue = true
            }
        }.toString().trim().ifEmpty { "unknown" }
        val cloud = url("tryptifyCloud.url")
        val retired = runCatching { URI(value("tryptmania.cpuServer", "").trim()).host }.getOrNull()
            ?.lowercase()?.takeIf { it.isNotBlank() }
            ?.let { h -> MessageDigest.getInstance("SHA-256").digest(h.toByteArray()).joinToString("") { "%02x".format(it) } }
        fun quoted(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("$", "\\$") + "\""
        val text = listOf(
            "// Written by ios/app/build.gradle.kts. Not to be committed: it can hold a secret.",
            "package tf.monochrome.android",
            "",
            "object BuildConfig {",
            "    const val DEBUG: Boolean = ${debug.get()}",
            "    const val APPLICATION_ID: String = ${quoted(phone("applicationId = \"([^\"]+)\""))}",
            "    const val BUILD_TYPE: String = ${quoted(if (debug.get()) "debug" else "release")}",
            "    const val VERSION_CODE: Int = ${phone("versionCode = (\\d+)")}",
            "    const val VERSION_NAME: String = ${quoted(phone("versionName = \"([^\"]+)\""))}",
            "    const val GIT_COMMIT: String = ${quoted(commit)}",
            "    const val THEME_STORE_URL: String = ${quoted(url("themeStore.url"))}",
            "    const val TRYPTIFY_CLOUD_URL: String = ${quoted(cloud)}",
            "    const val HIFI_PRO_URL: String = ${quoted(value("hifiPro.url", cloud))}",
            "    const val HIFI_PRO_TEST: Boolean = ${"hifiPro.url" in values}",
            "    const val SCXYT_URL: String = ${quoted(url("scxyt.url"))}",
            "    const val RETIRED_CPU_HOST_SHA256: String = ${quoted(retired ?: "")}",
            "    const val BUILT_IN_ROOMS_SERVER: String = ${quoted(value("tryptmania.roomsServer", "").trim())}",
            "    // Discord's SDK is an Android library here: docs/ios-port.md.",
            "    const val DISCORD_SOCIAL_SDK: Boolean = false",
            "    const val DISCORD_APPLICATION_ID: String = ${quoted(value("discord.applicationId", phone("DISCORD_APPLICATION_ID\"\\) \\?: \"(\\d+)\"")).trim())}",
            "}",
            "",
        ).joinToString("\n")
        val file = out.get().asFile.resolve("tf/monochrome/android/BuildConfig.kt")
        file.parentFile.mkdirs()
        if (!file.exists() || file.readText() != text) file.writeText(text)
    }
}

val buildConfig = tasks.register<BuildConfigTask>("buildConfig") {
    phoneBuild.set(repo.resolve("app/build.gradle.kts"))
    checkout.set(rootProject.layout.projectDirectory.dir(".."))
    debug.set(providers.gradleProperty("tryptify.debug").map { it == "true" }.orElse(false))
    out.set(layout.buildDirectory.dir("generated/buildConfig"))
    given.set(
        provider {
            val local = Properties()
            repo.resolve("local.properties").takeIf { it.exists() }?.inputStream()?.use(local::load)
            val environment = mapOf(
                "tryptmania.cpuServer" to "TRYPTMANIA_CPU_SERVER",
                "tryptmania.roomsServer" to "TRYPTMANIA_ROOMS_SERVER",
                "discord.applicationId" to "DISCORD_APPLICATION_ID",
            )
            listOf("themeStore.url", "tryptifyCloud.url", "hifiPro.url", "scxyt.url", "tryptmania.cpuServer", "tryptmania.roomsServer", "discord.applicationId")
                .mapNotNull { name -> (local.getProperty(name) ?: environment[name]?.let(System::getenv))?.let { name to it } }.toMap()
        },
    )
}

// -Ptryptify.shellOnly=true: the shell's own test app (ios/shell/hello) in the
// place of the ported one, to prove the entry point, the C++ and the packaging.
val shellOnly = providers.gradleProperty("tryptify.shellOnly").orNull == "true"
val javaBaseIsThere = rootProject.file("standins/java-base/src/iosMain/kotlin/tf/tryptify/jvm/Jni.kt").exists()

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach { target ->
        target.binaries.framework {
            baseName = "TryptifyKit"
            isStatic = true
            binaryOption("bundleId", "tf.tryptify.ios.kit")
            // A name one module has and another lacks is told here, not met as a crash on the phone.
            freeCompilerArgs += "-Xpartial-linkage-loglevel=WARNING"
            // The optimizer still works through every function. What is left out looks at the whole
            // program at once, takes 16 GB for an app of this size, and no free Mac has that.
            if (!debuggable) {
                freeCompilerArgs += "-Xdisable-phases=BuildDFG,DevirtualizationAnalysis,Devirtualization,PreCodegenInliner," +
                    "RemoveRedundantCallsToStaticInitializersPhase,DCEPhase,GHAPhase,EscapeAnalysis"
            }
        }
    }
    compilerOptions {
        optIn.addAll("kotlinx.cinterop.ExperimentalForeignApi", "kotlinx.cinterop.BetaInteropApi", "kotlin.experimental.ExperimentalNativeApi", "kotlin.time.ExperimentalTime")
        freeCompilerArgs.addAll("-Xexpect-actual-classes", "-nowarn")
    }
    sourceSets {
        if (shellOnly) iosMain {
            kotlin.setSrcDirs(listOfNotNull("../shell/hello/kotlin", "../shell/hello/jni".takeIf { !javaBaseIsThere }))
            dependencies {
                if (javaBaseIsThere) implementation(project(":java-base"))
                implementation("org.jetbrains.compose.foundation:foundation:1.13.0")
            }
        } else iosMain {
            kotlin.srcDir(port)
            kotlin.srcDir(buildConfig)
            dependencies {
                implementation(project(":dagger"))
                implementation(project(":java-base"))
                implementation(project(":java-io"))
                implementation(project(":resources"))
                implementation(project(":android-core"))
                implementation(project(":android-graphics"))
                implementation(project(":media"))
                implementation("org.jetbrains.compose.animation:animation:1.13.0")
                implementation("org.jetbrains.compose.material:material-icons-extended:1.7.3")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
                implementation("com.squareup.okio:okio:3.19.0")
                implementation("io.ktor:ktor-client-core:3.6.2")
                implementation("io.ktor:ktor-client-darwin:3.6.2")
                implementation("io.ktor:ktor-client-content-negotiation:3.6.2")
                implementation("io.ktor:ktor-serialization-kotlinx-json:3.6.2")
                implementation("io.ktor:ktor-client-logging:3.6.2")
                implementation("io.ktor:ktor-client-websockets:3.6.2")
                implementation("io.coil-kt.coil3:coil-network-ktor3:3.6.3")
                implementation("io.github.jan-tennert.supabase:auth-kt:3.9.0")
                implementation("io.github.jan-tennert.supabase:postgrest-kt:3.9.0")
                implementation("androidx.room:room-runtime:2.8.5")
                implementation("androidx.room:room-paging:2.8.5")
                implementation("androidx.sqlite:sqlite-bundled:2.6.2")
                implementation("androidx.datastore:datastore-preferences-core:1.3.0")
                implementation("androidx.paging:paging-common:3.5.3")
                implementation("androidx.paging:paging-compose:3.5.3")
            }
        }
        iosTest {
            // JUnit's stand-ins and the rest of what only the phone's tests need.
            if (phoneTests) {
                kotlin.srcDir(portTests)
                kotlin.srcDir("src/phoneTest/kotlin")
            }
            dependencies {
                implementation(kotlin("test"))
                implementation("io.ktor:ktor-client-mock:3.6.2")
                if (phoneTests) implementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.11.0")
            }
        }
    }
}

// The graph from the Hilt annotations, and Room's own code.
if (!shellOnly) dependencies {
    for (target in listOf("kspIosArm64", "kspIosSimulatorArm64")) {
        add(target, project(":di-processor"))
        add(target, "androidx.room:room-compiler:2.8.5")
    }
}
