// Tryptify for iPhone (docs/ios-port.md). A build of its own, beside the
// Android one: a Mac that builds the app needs no Android SDK, and nothing
// here is configured when the Android app is built.
//
//   ./gradlew -p ios compileKotlinIosArm64     (any machine: type-checks it)
//   ios/build-ipa.sh                           (a Mac: the .ipa)
pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
    }
    versionCatalogs {
        create("libs") { from(files("../gradle/libs.versions.toml")) }
    }
}

rootProject.name = "tryptify-ios"

// The Java and Android classes the phone's code names, for iPhone. Each is
// one module, so each compiles by itself in seconds.
include(":java-base", ":java-io", ":resources", ":android-core", ":android-graphics", ":media")
project(":java-base").projectDir = file("standins/java-base")
project(":java-io").projectDir = file("standins/java-io")
project(":resources").projectDir = file("standins/resources")
project(":android-core").projectDir = file("standins/android-core")
project(":android-graphics").projectDir = file("standins/android-graphics")
project(":media").projectDir = file("standins/media")

// Hilt's words, and the processor that reads them (docs/ios-port.md, "The graph").
include(":dagger", ":di-processor")
project(":dagger").projectDir = file("standins/dagger")

// The app: the phone's own files (ios/port/port.py) and the iPhone's few.
include(":app")
