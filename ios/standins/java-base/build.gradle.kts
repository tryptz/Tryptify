plugins {
    kotlin("multiplatform")
}

kotlin {
    iosArm64()
    iosSimulatorArm64()
    compilerOptions {
        optIn.addAll(
            "kotlinx.cinterop.ExperimentalForeignApi", "kotlinx.cinterop.BetaInteropApi",
            "kotlin.experimental.ExperimentalNativeApi", "kotlin.time.ExperimentalTime",
            "kotlin.concurrent.atomics.ExperimentalAtomicApi", "kotlin.contracts.ExperimentalContracts",
        )
        // kotlin.concurrent.withLock is Kotlin's own on the JVM and is not on Native.
        freeCompilerArgs.addAll("-Xexpect-actual-classes", "-nowarn", "-Xallow-kotlin-package")
    }
    sourceSets {
        iosMain.dependencies {
            api("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.11.0")
            api("org.jetbrains.kotlinx:kotlinx-datetime:0.9.1")
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
