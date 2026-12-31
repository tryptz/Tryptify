package coil3.request

/** On Android: whether a picture may live in the GPU's memory alone. Here none does, so its pixels can always be read. */
fun ImageRequest.Builder.allowHardware(enable: Boolean): ImageRequest.Builder = this
