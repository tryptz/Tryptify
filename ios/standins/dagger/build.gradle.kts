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
            api(project(":java-base"))
            api(project(":android-core"))
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
