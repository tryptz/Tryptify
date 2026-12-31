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
            api(project(":java-base"))
            // java.io.IOException is its IOException, the one Ktor throws.
            api("org.jetbrains.kotlinx:kotlinx-io-core:0.9.3")
            // For Json.decodeFromStream and encodeToStream.
            api("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
            // For the two bridges between Ktor's channels and Java's streams.
            api("io.ktor:ktor-io:3.6.2")
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
