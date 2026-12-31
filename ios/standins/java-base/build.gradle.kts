plugins {
    kotlin("multiplatform")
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
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.9.1")
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
