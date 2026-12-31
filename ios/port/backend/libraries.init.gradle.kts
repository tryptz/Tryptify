// Used by ios/port/backend.sh: compiles the app's klib and writes the list of
// klibs the Mac's link of the app reads, one path a line, the app's own first.
// They are the ones the app is compiled against: the link task has none on Linux.
gradle.projectsLoaded {
    rootProject.project(":app") {
        tasks.register("backendLibraries") {
            val out = rootProject.layout.buildDirectory.file("backend/libraries.txt")
            val own = layout.buildDirectory.dir("classes/kotlin/iosArm64/main/klib/app")
            val compile = tasks.named("compileKotlinIosArm64")
            val libraries = provider {
                compile.get().let { it.javaClass.getMethod("getLibraries").invoke(it) as FileCollection }
            }
            dependsOn(compile)
            doLast {
                out.get().asFile.apply { parentFile.mkdirs() }
                    .writeText((listOf(own.get().asFile) + libraries.get().files).joinToString("\n", postfix = "\n"))
            }
        }
    }
}
