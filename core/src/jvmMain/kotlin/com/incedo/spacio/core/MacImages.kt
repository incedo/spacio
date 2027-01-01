package com.incedo.spacio.core

import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.IntByReference
import java.awt.image.BufferedImage

/**
 * Verkleinde beelden via macOS zelf. Daardoor werken ook HEIC en raw, en komt een grote foto nooit helemaal in het
 * geheugen.
 */
object MacImages {
    class Picture(val width: Int, val height: Int, val image: BufferedImage)

    private interface Frameworks : Library {
        fun CFURLCreateFromFileSystemRepresentation(
            allocator: Pointer?,
            path: ByteArray,
            length: Long,
            isDirectory: Byte,
        ): Pointer?
        fun CFDictionaryCreate(
            allocator: Pointer?,
            keys: Array<Pointer>,
            values: Array<Pointer>,
            count: Long,
            keyCalls: Pointer,
            valueCalls: Pointer,
        ): Pointer?
        fun CFDictionaryGetValue(dictionary: Pointer, key: Pointer): Pointer?
        fun CFNumberCreate(allocator: Pointer?, type: Long, value: IntByReference): Pointer
        fun CFNumberGetValue(number: Pointer, type: Long, value: IntByReference): Byte
        fun CFRelease(value: Pointer)
        fun CGImageSourceCreateWithURL(url: Pointer, options: Pointer?): Pointer?
        fun CGImageSourceCopyPropertiesAtIndex(source: Pointer, index: Long, options: Pointer?): Pointer?
        fun CGImageSourceCreateThumbnailAtIndex(source: Pointer, index: Long, options: Pointer): Pointer?
        fun CGImageGetWidth(image: Pointer): Long
        fun CGImageGetHeight(image: Pointer): Long
        fun CGColorSpaceCreateDeviceRGB(): Pointer
        fun CGBitmapContextCreate(
            data: Pointer,
            width: Long,
            height: Long,
            bits: Long,
            rowBytes: Long,
            space: Pointer,
            info: Int,
        ): Pointer?

        // Een CGRect bestaat uit vier doubles en gaat op Apple Silicon op dezelfde manier mee als vier losse doubles.
        fun CGContextDrawImage(context: Pointer, x: Double, y: Double, width: Double, height: Double, image: Pointer)
    }

    private const val PATH = "/System/Library/Frameworks/ImageIO.framework/ImageIO"
    private val library by lazy { NativeLibrary.getInstance(PATH) }
    private val api by lazy { Native.load(PATH, Frameworks::class.java) }
    private fun constant(name: String): Pointer = library.getGlobalVariableAddress(name).getPointer(0)

    /** Null als macOS dit bestand niet als beeld kent. Elke aanroep van macOS kan null geven. */
    @Suppress("ReturnCount")
    fun read(path: String, maxPixels: Int): Picture? {
        if (Os.current != Os.Mac) return JavaImages.read(path, maxPixels)
        val owned = ArrayList<Pointer>()
        fun Pointer?.own(): Pointer? = this?.also(owned::add)
        try {
            val bytes = path.toByteArray()
            val url =
                api.CFURLCreateFromFileSystemRepresentation(null, bytes, bytes.size.toLong(), 0).own() ?: return null
            val source = api.CGImageSourceCreateWithURL(url, null).own() ?: return null
            val properties = api.CGImageSourceCopyPropertiesAtIndex(source, 0, null).own() ?: return null
            val value = IntByReference()
            fun number(key: String): Int? = api.CFDictionaryGetValue(properties, constant(key))?.let {
                if (api.CFNumberGetValue(it, INT, value) !=
                    0.toByte()
                ) {
                    value.value
                } else {
                    null
                }
            }
            val width = number("kCGImagePropertyPixelWidth") ?: return null
            val height = number("kCGImagePropertyPixelHeight") ?: return null
            val turned = (number("kCGImagePropertyOrientation") ?: 1) > 4

            val size = api.CFNumberCreate(null, INT, IntByReference(maxPixels)).own()!!
            val yes = constant("kCFBooleanTrue")
            val options = api.CFDictionaryCreate(
                null,
                arrayOf(
                    constant("kCGImageSourceCreateThumbnailFromImageAlways"),
                    constant("kCGImageSourceCreateThumbnailWithTransform"),
                    constant("kCGImageSourceThumbnailMaxPixelSize"),
                ),
                arrayOf(yes, yes, size),
                3,
                library.getGlobalVariableAddress("kCFTypeDictionaryKeyCallBacks"),
                library.getGlobalVariableAddress("kCFTypeDictionaryValueCallBacks"),
            ).own() ?: return null
            val small = api.CGImageSourceCreateThumbnailAtIndex(source, 0, options).own() ?: return null
            val image = draw(small) ?: return null
            return Picture(if (turned) height else width, if (turned) width else height, image)
        } finally {
            owned.asReversed().forEach(api::CFRelease)
        }
    }

    /** Tekent een CGImage over naar een gewoon Java-beeld. */
    internal fun draw(small: Pointer): BufferedImage? {
        val w = api.CGImageGetWidth(small).toInt()
        val h = api.CGImageGetHeight(small).toInt()
        val data = Memory(w * h * 4L).apply { clear() }
        val space = api.CGColorSpaceCreateDeviceRGB()
        val context = api.CGBitmapContextCreate(
            data,
            w.toLong(),
            h.toLong(),
            8,
            w * 4L,
            space,
            ALPHA_FIRST_LITTLE_ENDIAN,
        )
        api.CFRelease(space)
        if (context == null) return null
        api.CGContextDrawImage(context, 0.0, 0.0, w.toDouble(), h.toDouble(), small)
        api.CFRelease(context)
        val image = BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB_PRE)
        image.raster.setDataElements(0, 0, w, h, data.getIntArray(0, w * h))
        return image
    }

    internal fun release(value: Pointer) = api.CFRelease(value)

    private const val INT = 9L // kCFNumberIntType
    private const val ALPHA_FIRST_LITTLE_ENDIAN = 2 or (2 shl 12)
}
