package tf.tryptify.ksp

import com.google.devtools.ksp.getConstructors
import com.google.devtools.ksp.isAbstract
import com.google.devtools.ksp.processing.CodeGenerator
import com.google.devtools.ksp.processing.Dependencies
import com.google.devtools.ksp.processing.KSPLogger
import com.google.devtools.ksp.processing.Resolver
import com.google.devtools.ksp.processing.SymbolProcessor
import com.google.devtools.ksp.processing.SymbolProcessorEnvironment
import com.google.devtools.ksp.processing.SymbolProcessorProvider
import com.google.devtools.ksp.symbol.ClassKind
import com.google.devtools.ksp.symbol.FileLocation
import com.google.devtools.ksp.symbol.KSAnnotated
import com.google.devtools.ksp.symbol.KSAnnotation
import com.google.devtools.ksp.symbol.KSClassDeclaration
import com.google.devtools.ksp.symbol.KSFunctionDeclaration
import com.google.devtools.ksp.symbol.KSNode
import com.google.devtools.ksp.symbol.KSPropertyDeclaration
import com.google.devtools.ksp.symbol.KSType
import com.google.devtools.ksp.symbol.KSTypeAlias
import com.google.devtools.ksp.symbol.KSValueParameter
import com.google.devtools.ksp.symbol.Modifier
import com.google.devtools.ksp.symbol.Variance

/**
 * The app's Hilt annotations, read as Hilt reads them, into one class:
 * tf.tryptify.di.GeneratedGraph. What the app uses of Hilt is understood
 * (docs/ios-port.md, "The graph"); anything more stops the build and says so.
 */
class GraphProcessorProvider : SymbolProcessorProvider {
    override fun create(environment: SymbolProcessorEnvironment): SymbolProcessor =
        GraphProcessor(environment.codeGenerator, environment.logger)
}

private const val INJECT = "javax.inject.Inject"
private const val SINGLETON = "javax.inject.Singleton"
private const val QUALIFIER = "javax.inject.Qualifier"
private const val PROVIDER = "javax.inject.Provider"
private const val LAZY = "dagger.Lazy"
private const val APPLICATION_CONTEXT = "dagger.hilt.android.qualifiers.ApplicationContext"
private const val ASSISTED = "dagger.assisted.Assisted"
private const val SAVED_STATE = "androidx.lifecycle.SavedStateHandle"

/** What a constructor, a function or a field asks for. */
private class Need(val key: String, val how: How, val type: KSType, val where: String) {
    enum class How { NOW, LAZY, PROVIDER }
}

/** One thing the graph can make. [make] writes the call, given how each need is written. */
private class Binding(
    val key: String,
    val typeText: String,
    val single: Boolean,
    val needs: List<Need>,
    val where: String,
    val make: (List<String>) -> String,
) {
    var number = 0
    val name: String get() = "b${number}_" + typeText.substringBefore('<').substringAfterLast('.')
}

private class GraphProcessor(private val out: CodeGenerator, private val log: KSPLogger) : SymbolProcessor {
    private var done = false

    /** A type of another file does not compile yet: its own error says more than ours could. */
    private var unresolved = 0
    private val problems = ArrayList<String>()

    override fun process(resolver: Resolver): List<KSAnnotated> {
        if (done) return emptyList()
        done = true
        Round(resolver).write()
        return emptyList()
    }

    private fun problem(text: String) { if (text !in problems) problems += text }

    private inner class Round(private val resolver: Resolver) {
        private val given = LinkedHashMap<String, Binding>()
        private val used = LinkedHashMap<String, Binding>()

        private fun classes(annotation: String): List<KSClassDeclaration> =
            resolver.getSymbolsWithAnnotation(annotation).filterIsInstance<KSClassDeclaration>()
                .sortedBy { it.qualifiedName?.asString() }.toList()

        fun write() {
            classes("dagger.Module").forEach(::readModule)

            val entryPoints = classes("dagger.hilt.EntryPoint").map { type ->
                if (type.classKind != ClassKind.INTERFACE) problem("${type.at()}: @EntryPoint is for an interface")
                val members = type.getAllFunctions().filter { it.isAbstract }.map { f ->
                    f.simpleName.asString() to need(f.returnType!!.resolve(), f.annotations, f.at())
                }.toList()
                val values = type.getAllProperties().filter { it.isAbstract() }.map { p ->
                    p.simpleName.asString() to need(p.type.resolve(), p.annotations, p.at())
                }.toList()
                Triple(type, members, values)
            }
            val models = classes("dagger.hilt.android.lifecycle.HiltViewModel").mapNotNull { type ->
                if (type.annotation("dagger.hilt.android.lifecycle.HiltViewModel")!!.arguments.any { a ->
                        a.name?.asString() == "assistedFactory" && (a.value as? KSType)?.declaration?.qualifiedName?.asString() != "kotlin.Any"
                    }
                ) problem("${type.at()}: a view model with an assistedFactory is not understood (ios/di-processor)")
                injected(type)?.let { type to it.parameters.map { p -> need(p) } }
            }
            val workers = classes("androidx.hilt.work.HiltWorker").mapNotNull { type ->
                val made = type.getConstructors().firstOrNull { it.has("dagger.assisted.AssistedInject") }
                if (made == null) {
                    problem("${type.at()}: a @HiltWorker needs an @AssistedInject constructor")
                    return@mapNotNull null
                }
                type to made.parameters.map { p -> if (p.has(ASSISTED)) null to p else need(p) to p }
            }
            val targets = (classes("dagger.hilt.android.AndroidEntryPoint") + classes("dagger.hilt.android.HiltAndroidApp")).map { type ->
                type to type.getAllProperties().filter { it.has(INJECT) || it.setter?.has(INJECT) == true }
                    .map { it.simpleName.asString() to need(it.type.resolve(), it.annotations, it.at()) }.toList()
            }
            val services = resolver.getAllFiles().flatMap { it.declarations }.filterIsInstance<KSClassDeclaration>()
                .filter { it.classKind == ClassKind.CLASS && Modifier.ABSTRACT !in it.modifiers && it.extends("android.app.Service") }
                .sortedBy { it.qualifiedName?.asString() }.toList()

            // Everything asked for from outside, then everything that asks for in turn.
            val roots = entryPoints.flatMap { e -> (e.second + e.third).map { it.second } } +
                models.flatMap { it.second } + workers.flatMap { w -> w.second.mapNotNull { it.first } } +
                targets.flatMap { t -> t.second.map { it.second } }
            roots.forEach { if (it.key != SAVED_STATE) reach(it) }
            findCircles()

            val real = problems.isNotEmpty() && unresolved == 0
            problems.forEach { if (real) log.error("graph: $it") else log.warn("graph: $it") }
            if (unresolved > 0) log.warn("graph: $unresolved types are not there yet; what hangs on them is left out")
            if (real) return

            used.values.forEachIndexed { i, b -> b.number = i }
            val text = StringBuilder()
            text.append(
                """
                |// Written by ios/di-processor from the app's Hilt annotations.
                |@file:Suppress("UNCHECKED_CAST", "DEPRECATION", "OPT_IN_USAGE", "OPT_IN_USAGE_ERROR", "REDUNDANT_PROJECTION")
                |package tf.tryptify.di
                |
                |internal actual fun newGraph(): AppGraph = GeneratedGraph()
                |
                |internal class GeneratedGraph : AppGraph {
                |
                """.trimMargin(),
            )
            for (b in used.values) {
                val call = b.make(b.needs.map(::written))
                if (b.single) {
                    text.append("    private val ${b.name}_one = Single<${b.typeText}> { $call }\n")
                    text.append("    private fun ${b.name}(): ${b.typeText} = ${b.name}_one.get()\n")
                } else {
                    text.append("    private fun ${b.name}(): ${b.typeText} = $call\n")
                }
            }

            entryPoints.forEachIndexed { i, (type, functions, values) ->
                text.append("\n    private inner class Entry$i : ${type.qualifiedName!!.asString()} {\n")
                functions.forEach { (name, need) -> text.append("        override fun $name() = ${written(need)}\n") }
                values.forEach { (name, need) -> text.append("        override val $name get() = ${written(need)}\n") }
                text.append("    }\n")
            }
            text.append("\n    override fun entryPoint(type: kotlin.reflect.KClass<*>): Any? = when (type) {\n")
            entryPoints.forEachIndexed { i, (type) -> text.append("        ${type.qualifiedName!!.asString()}::class -> Entry$i()\n") }
            text.append("        else -> null\n    }\n")

            text.append("\n    private val models = HashMap<kotlin.reflect.KClass<*>, (androidx.lifecycle.SavedStateHandle) -> androidx.lifecycle.ViewModel>(${models.size * 2})\n\n    init {\n")
            models.forEachIndexed { i, (type) -> text.append("        models[${type.qualifiedName!!.asString()}::class] = ::model$i\n") }
            text.append("    }\n\n")
            models.forEachIndexed { i, (type, needs) ->
                text.append("    private fun model$i(state: androidx.lifecycle.SavedStateHandle): androidx.lifecycle.ViewModel = ${type.qualifiedName!!.asString()}(")
                text.append(needs.joinToString { if (it.key == SAVED_STATE) "state" else written(it) }).append(")\n")
            }
            text.append("\n    override fun viewModel(type: kotlin.reflect.KClass<*>, state: androidx.lifecycle.SavedStateHandle): androidx.lifecycle.ViewModel? =\n        models[type]?.invoke(state)\n")

            text.append("\n    override fun inject(target: Any): Boolean {\n        when (target) {\n")
            for ((type, fields) in targets) {
                text.append("            is ${type.qualifiedName!!.asString()} -> {\n")
                fields.forEach { (name, need) -> text.append("                target.$name = ${written(need)}\n") }
                text.append("            }\n")
            }
            text.append("            else -> return false\n        }\n        return true\n    }\n")

            text.append("\n    override fun registerServices() {\n")
            val injectedToo = targets.map { it.first.qualifiedName!!.asString() }.toSet()
            for (type in services) {
                val name = type.qualifiedName!!.asString()
                val made = if (name in injectedToo) "$name().also { inject(it) }" else "$name()"
                text.append("        android.app.ServiceHost.register($name::class) { $made }\n")
            }
            text.append("    }\n")

            text.append("\n    override fun registerWorkers() {\n")
            for ((type, parameters) in workers) {
                val name = type.qualifiedName!!.asString()
                val arguments = parameters.joinToString { (need, p) ->
                    if (need != null) written(need)
                    else when (val kind = p.type.resolve().declaration.qualifiedName?.asString()) {
                        "android.content.Context" -> "context"
                        "androidx.work.WorkerParameters" -> "parameters"
                        else -> "error(\"$kind\")".also { if (kind != null) problem("${type.at()}: @Assisted $kind is not one a worker gets") }
                    }
                }
                text.append("        tf.tryptify.android.WorkerRegistry.register($name::class) { context, parameters -> $name($arguments) }\n")
            }
            text.append("    }\n")

            text.append("\n    override fun singletons(): List<Pair<String, () -> Any?>> {\n        val all = ArrayList<Pair<String, () -> Any?>>()\n")
            used.values.filter { it.single }.forEach { b -> text.append("        all.add(\"${b.typeText.replace(Regex("[a-z_0-9]+\\."), "")}\" to { ${b.name}() })\n") }
            text.append("        return all\n    }\n\n    override fun viewModelTypes(): Set<kotlin.reflect.KClass<*>> = models.keys\n}\n")

            out.createNewFile(Dependencies(aggregating = true, *resolver.getAllFiles().toList().toTypedArray()), "tf.tryptify.di", "GeneratedGraph")
                .bufferedWriter().use { it.write(text.toString()) }
            log.info("graph: ${used.size} bindings, ${models.size} view models, ${workers.size} workers, ${services.size} services")
        }

        private fun written(need: Need): String {
            val b = used[need.key] ?: return "error(\"${need.key}\")"
            return when (need.how) {
                Need.How.NOW -> "${b.name}()"
                Need.How.PROVIDER -> "Later { ${b.name}() }"
                Need.How.LAZY -> "Once { ${b.name}() }"
            }
        }

        // --- What there is

        private fun readModule(type: KSClassDeclaration) {
            val owner = type.qualifiedName!!.asString()
            val isObject = type.classKind == ClassKind.OBJECT
            for (f in type.getDeclaredFunctions()) {
                val single = f.has(SINGLETON)
                val result = f.returnType!!.resolve()
                if (f.has("dagger.Provides")) {
                    if (!isObject) {
                        problem("${f.at()}: @Provides is read from an object only (ios/di-processor)")
                        continue
                    }
                    val name = f.simpleName.asString()
                    add(Binding(keyOf(result, f.annotations), text(result.makeNotNullable()), single, f.parameters.map { need(it) }, f.at()) { "$owner.$name(${it.joinToString()})" })
                } else if (f.has("dagger.Binds")) {
                    add(Binding(keyOf(result, f.annotations), text(result.makeNotNullable()), single, f.parameters.map { need(it) }, f.at()) { it.single() })
                }
                for (other in listOf("dagger.multibindings.IntoSet", "dagger.multibindings.IntoMap")) {
                    if (f.has(other)) problem("${f.at()}: @${other.substringAfterLast('.')} is not understood (ios/di-processor)")
                }
            }
        }

        private fun add(binding: Binding) {
            val before = given.put(binding.key, binding)
            if (before != null) problem("${binding.key} is bound twice: ${before.where} and ${binding.where}")
        }

        private fun reach(first: Need) {
            val queue = ArrayDeque(listOf(first))
            while (queue.isNotEmpty()) {
                val need = queue.removeFirst()
                if (need.key in used) continue
                val binding = given[need.key] ?: builtIn(need) ?: constructed(need) ?: continue
                used[need.key] = binding
                queue += binding.needs
            }
        }

        private fun builtIn(need: Need): Binding? = when (need.key) {
            "@$APPLICATION_CONTEXT android.content.Context" ->
                Binding(need.key, "android.content.Context", false, emptyList(), "the app") { "tf.tryptify.android.AppContext.current" }
            "android.app.Application" ->
                Binding(need.key, need.key, false, emptyList(), "the app") { "(tf.tryptify.android.AppContext.current as android.app.Application)" }
            else -> null
        }

        private fun constructed(need: Need): Binding? {
            if (need.type.isError) return null
            val type = need.type.declaration as? KSClassDeclaration
            val made = type?.let { c -> c.getConstructors().firstOrNull { it.has(INJECT) } }
            if (type == null || made == null || need.key.startsWith("@")) {
                problem("${need.where} asks for ${need.key}, and nothing makes one: no @Provides, no @Binds and no @Inject constructor")
                return null
            }
            if (type.typeParameters.isNotEmpty()) problem("${type.at()}: an @Inject class with type parameters is not understood (ios/di-processor)")
            return Binding(need.key, text(need.type), type.has(SINGLETON), made.parameters.map { need(it) }, type.at()) {
                "${type.qualifiedName!!.asString()}(${it.joinToString()})"
            }
        }

        private fun injected(type: KSClassDeclaration): KSFunctionDeclaration? =
            type.getConstructors().firstOrNull { it.has(INJECT) }
                .also { if (it == null) problem("${type.at()}: no @Inject constructor") }

        /** A needs B needs A, with neither through a Provider or a Lazy: it would never be made. */
        private fun findCircles() {
            val state = HashMap<String, Int>()
            val path = ArrayList<Binding>()
            fun visit(b: Binding) {
                when (state[b.key]) {
                    2 -> return
                    1 -> {
                        val round = path.subList(path.indexOf(b), path.size) + b
                        problem("a circle, which needs a Provider or a dagger.Lazy somewhere: " + round.joinToString(" -> ") { it.typeText.substringAfterLast('.') })
                        return
                    }
                }
                state[b.key] = 1
                path += b
                b.needs.forEach { n -> if (n.how == Need.How.NOW) used[n.key]?.let(::visit) }
                path.removeLast()
                state[b.key] = 2
            }
            used.values.forEach(::visit)
        }

        // --- Names

        private fun need(p: KSValueParameter): Need =
            need(p.type.resolve(), p.annotations, "${p.parent?.at() ?: "?"} (${p.name?.asString()})")

        private fun need(type: KSType, annotations: Sequence<KSAnnotation>, where: String): Need {
            val plain = expand(type)
            val how = when (plain.declaration.qualifiedName?.asString()) {
                PROVIDER -> Need.How.PROVIDER
                LAZY -> Need.How.LAZY
                else -> Need.How.NOW
            }
            val wanted = if (how == Need.How.NOW) plain else plain.arguments.single().type!!.resolve()
            return Need(keyOf(wanted, annotations), how, expand(wanted).makeNotNullable(), where)
        }

        private fun keyOf(type: KSType, annotations: Sequence<KSAnnotation>): String {
            val qualifier = annotations.firstOrNull { a -> a.annotationType.resolve().declaration.has(QUALIFIER) }
            val prefix = qualifier?.let { q ->
                val name = q.annotationType.resolve().declaration.qualifiedName!!.asString()
                val values = q.arguments.joinToString { "${it.value}" }
                "@$name" + (if (values.isEmpty()) "" else "($values)") + " "
            }.orEmpty()
            // As Dagger: "a crossfade, or null" is given the crossfade.
            return prefix + text(type.makeNotNullable())
        }

        private fun expand(type: KSType): KSType {
            var now = type
            while (true) now = (now.declaration as? KSTypeAlias)?.type?.resolve() ?: return now
        }

        private fun text(type: KSType): String {
            val plain = expand(type)
            if (plain.isError) {
                unresolved++
                return plain.toString()
            }
            val arguments = plain.arguments.joinToString { a ->
                val inner = a.type?.resolve()?.let(::text)
                when (a.variance) {
                    Variance.STAR -> "*"
                    Variance.COVARIANT -> "out $inner"
                    Variance.CONTRAVARIANT -> "in $inner"
                    else -> inner ?: "*"
                }
            }
            return plain.declaration.qualifiedName!!.asString() + (if (arguments.isEmpty()) "" else "<$arguments>") + (if (plain.isMarkedNullable) "?" else "")
        }

        private fun KSClassDeclaration.extends(name: String): Boolean =
            superTypes.any { s ->
                val up = expand(s.resolve()).declaration as? KSClassDeclaration
                up != null && (up.qualifiedName?.asString() == name || up.extends(name))
            }

        private fun KSClassDeclaration.getDeclaredFunctions() = declarations.filterIsInstance<KSFunctionDeclaration>()
    }

    private fun KSAnnotated.annotation(name: String): KSAnnotation? = annotations.firstOrNull {
        it.shortName.asString() == name.substringAfterLast('.') && it.annotationType.resolve().declaration.qualifiedName?.asString() == name
    }

    private fun KSAnnotated.has(name: String) = annotation(name) != null

    private fun KSNode.at(): String {
        val place = (location as? FileLocation)?.let { " (${it.filePath.substringAfterLast('/')}:${it.lineNumber})" }.orEmpty()
        val name = when (this) {
            is KSClassDeclaration -> simpleName.asString()
            is KSFunctionDeclaration -> (parentDeclaration?.simpleName?.asString()?.plus(".") ?: "") + simpleName.asString()
            is KSPropertyDeclaration -> (parentDeclaration?.simpleName?.asString()?.plus(".") ?: "") + simpleName.asString()
            else -> toString()
        }
        return name + place
    }
}
