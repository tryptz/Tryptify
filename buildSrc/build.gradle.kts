// Build logic both the phone's and the Windows build use: the task that
// packs MilkDrop's presets, so the two ship the same pack from one piece of
// code.
plugins {
    `kotlin-dsl`
}

repositories {
    mavenCentral()
    gradlePluginPortal()
}

dependencies {
    // The same library and version the apps read the pack with: `xz` in
    // gradle/libs.versions.toml.
    implementation("org.tukaani:xz:1.10")
}
