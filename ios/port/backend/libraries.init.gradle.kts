// Used by ios/port/backend.sh: writes the list of klibs the Mac's link of the
// app reads, first the app's own, then what it depends on, one path a line.
// The link task itself is switched off on Linux, but it knows its libraries.
gradle.projectsLoaded {
    rootProject.project(":app") {
        tasks.register("backendLibraries") {
            val out = rootProject.layout.buildDirectory.file("backend/libraries.txt")
            val task = tasks.named("linkReleaseFrameworkIosArm64")
            fun files(getter: String) = provider {
                val it = task.get()
                (it.javaClass.methods.first { m -> m.name == getter && m.parameterCount == 0 }.invoke(it) as FileCollection)
            }
            val own = files("getSources")
            val libraries = files("getLibraries")
            dependsOn("compileKotlinIosArm64")
            doLast {
                out.get().asFile.apply { parentFile.mkdirs() }
                    .writeText((own.get().files + libraries.get().files).joinToString("\n", postfix = "\n"))
            }
        }
    }
}
