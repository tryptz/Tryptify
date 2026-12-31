import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
    kotlin("plugin.serialization")
}

val repo = rootProject.projectDir.parentFile

/** The phone's Kotlin, made ready for iPhone: ios/port/port.py. */
abstract class PortTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val source: DirectoryProperty
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val tool: DirectoryProperty
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun run() {
        exec.exec { commandLine("python3", tool.file("port.py").get().asFile.path, out.get().asFile.path) }
    }
}

val port = tasks.register<PortTask>("port") {
    source.set(repo.resolve("app/src/main/java"))
    tool.set(rootProject.layout.projectDirectory.dir("port"))
    out.set(layout.buildDirectory.dir("ported"))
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
            dependencies {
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
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
