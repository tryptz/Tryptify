package dagger.hilt.android.lifecycle

import kotlin.reflect.KClass

@Target(AnnotationTarget.CLASS)
annotation class HiltViewModel(val assistedFactory: KClass<*> = Any::class)
