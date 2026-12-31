package javax.inject

// The dependency graph itself is under ios/app (docs/ios-port.md): on iPhone
// these say what they say on the phone and nothing reads them.

@Target(
    AnnotationTarget.CONSTRUCTOR, AnnotationTarget.FUNCTION, AnnotationTarget.FIELD, AnnotationTarget.PROPERTY,
    AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.PROPERTY_SETTER,
)
annotation class Inject

@Target(AnnotationTarget.ANNOTATION_CLASS)
annotation class Scope

@Target(AnnotationTarget.ANNOTATION_CLASS)
annotation class Qualifier

@Scope
annotation class Singleton

@Qualifier
annotation class Named(val value: String = "")

fun interface Provider<T> {
    fun get(): T
}
