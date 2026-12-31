package org.junit

import kotlin.reflect.KClass

// JUnit 4, as much of it as the phone's tests use, over kotlin.test.
// port_tests.py takes the arguments of @Test away: an alias cannot carry them.

typealias Test = kotlin.test.Test
typealias Before = kotlin.test.BeforeTest
typealias After = kotlin.test.AfterTest
typealias BeforeClass = kotlin.test.BeforeClass
typealias AfterClass = kotlin.test.AfterClass
typealias Ignore = kotlin.test.Ignore

/** Only names what it is on: a [org.junit.rules.TemporaryFolder] looks after itself here. */
@Target(AnnotationTarget.PROPERTY, AnnotationTarget.PROPERTY_GETTER, AnnotationTarget.FUNCTION)
annotation class Rule

/** @Test(expected = type). */
internal fun expectThrown(type: KClass<out Throwable>, body: () -> Unit) {
    try {
        body()
    } catch (e: Throwable) {
        if (type.isInstance(e)) return
        throw AssertionError("Unexpected exception, expected<${type.qualifiedName}> but was<${e::class.qualifiedName}>", e)
    }
    throw AssertionError("Expected exception: ${type.qualifiedName}")
}
