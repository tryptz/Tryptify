package tf.tryptify.jvm

import android.content.Context
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader

/** The app's one image loader, asked with Android's context: Coil's own context here says nothing. */
fun SingletonImageLoader.get(context: Context): ImageLoader = get(PlatformContext.INSTANCE)
