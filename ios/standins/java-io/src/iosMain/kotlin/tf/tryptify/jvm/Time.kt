package tf.tryptify.jvm

import java.time.Instant
import java.util.Date

// java.util.Date is in java-base and java.time here, so the two that join them are extensions.

fun Date.Companion.from(instant: Instant): Date = Date(instant.toEpochMilli())
fun Date.toInstant(): Instant = Instant.ofEpochMilli(time)
