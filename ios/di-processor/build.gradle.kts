// Writes the app's dependency graph from its Hilt annotations: Hilt itself
// makes Java and rewrites class files, and neither exists on an iPhone.
plugins {
    kotlin("jvm")
}

dependencies {
    implementation("com.google.devtools.ksp:symbol-processing-api:2.3.15")
}
