package kotlinx.serialization.json

import java.io.InputStream
import java.io.OutputStream
import java.nio.charset.StandardCharsets
import kotlinx.serialization.DeserializationStrategy
import kotlinx.serialization.SerializationStrategy
import kotlinx.serialization.serializer

// What kotlinx.serialization has for Java's streams on the JVM only. The text
// is whole in memory here, where the JVM reads it in pieces. Neither closes
// the stream.

fun <T> Json.encodeToStream(serializer: SerializationStrategy<T>, value: T, stream: OutputStream) =
    stream.write(encodeToString(serializer, value).encodeToByteArray())

inline fun <reified T> Json.encodeToStream(value: T, stream: OutputStream) = encodeToStream(serializersModule.serializer<T>(), value, stream)

fun <T> Json.decodeFromStream(deserializer: DeserializationStrategy<T>, stream: InputStream): T {
    val bytes = stream.readAllBytes()
    return decodeFromString(deserializer, StandardCharsets.UTF_8.string(bytes, 0, bytes.size))
}

inline fun <reified T> Json.decodeFromStream(stream: InputStream): T = decodeFromStream(serializersModule.serializer<T>(), stream)
