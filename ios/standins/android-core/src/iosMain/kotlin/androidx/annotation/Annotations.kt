package androidx.annotation

import kotlin.reflect.KClass

// Those of androidx.annotation that its iPhone version leaves out.

/** AndroidX's own opt-in, which only its checker reads. */
@Retention(AnnotationRetention.SOURCE)
annotation class OptIn(vararg val markerClass: KClass<out Annotation>)

@Retention(AnnotationRetention.SOURCE)
annotation class StringRes

@Retention(AnnotationRetention.SOURCE)
annotation class DrawableRes

@Retention(AnnotationRetention.SOURCE)
annotation class PluralsRes

@Retention(AnnotationRetention.SOURCE)
annotation class ColorRes

@Retention(AnnotationRetention.SOURCE)
annotation class RawRes

@Retention(AnnotationRetention.SOURCE)
annotation class FontRes

@Retention(AnnotationRetention.SOURCE)
annotation class DimenRes

@Retention(AnnotationRetention.SOURCE)
annotation class Keep

@Retention(AnnotationRetention.SOURCE)
annotation class WorkerThread

@Retention(AnnotationRetention.SOURCE)
annotation class NonNull

@Retention(AnnotationRetention.SOURCE)
annotation class Nullable

@Retention(AnnotationRetention.SOURCE)
annotation class RequiresPermission(val value: String = "")
