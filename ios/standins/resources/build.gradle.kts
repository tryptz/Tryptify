import org.gradle.process.ExecOperations
import javax.inject.Inject

plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
}

val repo = rootProject.projectDir.parentFile

/** R and the tables behind it, from the phone's resources: generate.py --kotlin. */
abstract class ResourcesTask @Inject constructor(private val exec: ExecOperations) : DefaultTask() {
    @get:InputDirectory @get:PathSensitive(PathSensitivity.RELATIVE) abstract val res: DirectoryProperty
    @get:InputFile @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val tool: RegularFileProperty
    /** The iPhone's wording and the app's strings it is checked against. */
    @get:InputFiles @get:PathSensitive(PathSensitivity.NAME_ONLY) abstract val words: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction
    fun run() {
        exec.exec { commandLine("python3", tool.get().asFile.path, "--kotlin", out.get().asFile.path) }
    }
}

val generateResources = tasks.register<ResourcesTask>("generateResources") {
    res.set(repo.resolve("app/src/main/res"))
    tool.set(layout.projectDirectory.file("generate.py"))
    words.from(layout.projectDirectory.file("iphone-strings.tsv"), repo.resolve("app/l10n/strings.tsv"))
    out.set(layout.buildDirectory.dir("generated/resources"))
}

kotlin {
    iosArm64()
    iosSimulatorArm64()
    compilerOptions {
        optIn.addAll("kotlinx.cinterop.ExperimentalForeignApi", "kotlinx.cinterop.BetaInteropApi", "kotlin.experimental.ExperimentalNativeApi", "kotlin.time.ExperimentalTime")
        freeCompilerArgs.addAll("-Xexpect-actual-classes", "-nowarn")
    }
    sourceSets {
        iosMain {
            kotlin.srcDir(generateResources)
            dependencies {
                api(project(":java-base"))
                api(project(":java-io"))
                api("org.jetbrains.compose.runtime:runtime:1.13.0")
                api("org.jetbrains.compose.foundation:foundation:1.13.0")
                api("org.jetbrains.compose.ui:ui:1.13.0")
            }
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
