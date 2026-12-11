package com.jumlo.app.data.pdf

/**
 * The image part of PDF compression, expressed in bytes.
 *
 * The seam is byte-oriented on purpose. An interface that mentioned
 * `android.graphics.Bitmap` could not be implemented off the device, and the
 * JPEG path has to be provable in host unit tests. The input is encoded image
 * bytes (JPEG or BMP/PNG); the output is a re-encoded JPEG.
 */
data class RecodedImage(
    val width: Int,
    val height: Int,
    val bytes: ByteArray,
    val isGrayscale: Boolean = false
)

fun interface PdfImageCodec {
    /**
     * Decode [source], scale it to fit [maxWidth] x [maxHeight] without enlarging
     * it, and re-encode it as JPEG at [quality].
     */
    fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int): RecodedImage?

    /**
     * Variant allowing codecs to preserve 1-channel grayscale JPEGs when [preferGrayscale] is true.
     * Existing SAM lambda implementations delegate to [recode].
     */
    fun recode(source: ByteArray, maxWidth: Int, maxHeight: Int, quality: Int, preferGrayscale: Boolean): RecodedImage? =
        recode(source, maxWidth, maxHeight, quality)
}
