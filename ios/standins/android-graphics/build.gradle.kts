plugins {
    kotlin("multiplatform")
    kotlin("plugin.compose")
}

kotlin {
    iosArm64()
    iosSimulatorArm64()
    compilerOptions {
        optIn.addAll("kotlinx.cinterop.ExperimentalForeignApi", "kotlinx.cinterop.BetaInteropApi", "kotlin.experimental.ExperimentalNativeApi", "kotlin.time.ExperimentalTime")
        freeCompilerArgs.addAll("-Xexpect-actual-classes", "-nowarn")
    }
    sourceSets {
        iosMain.dependencies {
            api(project(":android-core"))
            api("io.coil-kt.coil3:coil-compose:3.6.3")
            api("dev.chrisbanes.haze:haze:2.2.0")
            api("dev.chrisbanes.haze:haze-blur:2.2.0")
            api("dev.chrisbanes.haze:haze-utils:2.2.0")
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
