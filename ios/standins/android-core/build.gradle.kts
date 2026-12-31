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
            api(project(":java-io"))
            api(project(":resources"))
            api("org.jetbrains.compose.runtime:runtime:1.13.0")
            api("org.jetbrains.compose.foundation:foundation:1.13.0")
            api("org.jetbrains.compose.ui:ui:1.13.0")
            api("org.jetbrains.compose.material3:material3:1.13.0")
            api("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
            api("org.jetbrains.androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
            api("org.jetbrains.androidx.navigation:navigation-compose:2.10.0")
            // androidx.activity's back handler, and preferencesDataStore.
            implementation("androidx.navigationevent:navigationevent-compose:1.1.1")
            api("androidx.datastore:datastore-preferences-core:1.3.0")
            implementation("com.squareup.okio:okio:3.19.0")
        }
        iosTest.dependencies { implementation(kotlin("test")) }
    }
}
