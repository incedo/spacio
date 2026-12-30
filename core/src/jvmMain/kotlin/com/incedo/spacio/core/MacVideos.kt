package com.incedo.spacio.core

import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import java.awt.image.BufferedImage

/** Lengte en losse beelden van video's, via AVFoundation van macOS. Het bestand wordt alleen gelezen. */
object MacVideos {
    /** De tijd zoals AVFoundation die kent: [value] gedeeld door [timescale] seconden. */
    @Structure.FieldOrder("value", "timescale", "flags", "epoch")
    open class Time : Structure() {
        @JvmField var value: Long = 0

        @JvmField var timescale: Int = 0

        @JvmField var flags: Int = 0

        @JvmField var epoch: Long = 0

        class ByValue :
            Time(),
            Structure.ByValue
    }

    class Clip(val seconds: Double, val frames: List<BufferedImage>)

    private val objc by lazy {
        NativeLibrary.getInstance("/System/Library/Frameworks/AVFoundation.framework/AVFoundation")
        NativeLibrary.getInstance("objc")
    }
    private val send: Function by lazy { objc.getFunction("objc_msgSend") }

    private fun kind(name: String): Pointer = objc.getFunction("objc_getClass").invokePointer(arrayOf(name))
    private fun selector(name: String): Pointer = objc.getFunction("sel_registerName").invokePointer(arrayOf(name))
    private fun Pointer.call(name: String, vararg arguments: Any?): Pointer? = send.invokePointer(
        arrayOf(this, selector(name), *arguments),
    )

    private inline fun <T> pooled(block: () -> T): T {
        val pool = objc.getFunction("objc_autoreleasePoolPush").invokePointer(emptyArray())
        try {
            return block()
        } finally {
            objc.getFunction("objc_autoreleasePoolPop").invokeVoid(arrayOf(pool))
        }
    }

    private fun asset(path: String): Pointer? {
        // UTF-8 met een nul aan het eind, zodat ook namen met accenten kloppen.
        val bytes = path.toByteArray()
        val memory = Memory(bytes.size + 1L).apply {
            write(0, bytes, 0, bytes.size)
            setByte(bytes.size.toLong(), 0)
        }
        val text = kind("NSString").call("stringWithUTF8String:", memory) ?: return null
        val url = kind("NSURL").call("fileURLWithPath:", text) ?: return null
        return kind("AVURLAsset").call("URLAssetWithURL:options:", url, null)
    }

    private fun Pointer.seconds(): Double? {
        val time = send.invoke(Time.ByValue::class.java, arrayOf(this, selector("duration"))) as Time.ByValue
        return if (time.flags and 1 == 0 || time.flags and 0b11100 != 0 ||
            time.timescale <= 0
        ) {
            null
        } else {
            time.value.toDouble() / time.timescale
        }
    }

    /** Lengte in seconden, of null als macOS dit niet als video kan lezen. */
    fun duration(path: String): Double? = pooled { asset(path)?.seconds()?.takeIf { it > 0 } }

    /** Beelden op de gevraagde [moments], als deel van de lengte. Null als er één niet lukt. */
    fun read(path: String, moments: List<Double>, maxPixels: Int): Clip? = pooled {
        val asset = asset(path) ?: return@pooled null
        val seconds = asset.seconds()?.takeIf { it > 0 } ?: return@pooled null
        val generator = kind("AVAssetImageGenerator").call("assetImageGeneratorWithAsset:", asset) ?: return@pooled null
        // Losse argumenten passen niet bij het patroon van call, want een vlak bestaat uit twee doubles.
        send.invokeVoid(arrayOf(generator, selector("setMaximumSize:"), maxPixels.toDouble(), maxPixels.toDouble()))
        send.invokeVoid(arrayOf(generator, selector("setAppliesPreferredTrackTransform:"), 1.toByte()))
        // Zonder speling, anders kiest elke codering een ander beeld in de buurt.
        send.invokeVoid(arrayOf(generator, selector("setRequestedTimeToleranceBefore:"), time(0.0)))
        send.invokeVoid(arrayOf(generator, selector("setRequestedTimeToleranceAfter:"), time(0.0)))
        val frames = moments.map { moment ->
            val image =
                generator.call("copyCGImageAtTime:actualTime:error:", time(seconds * moment), null, null)
                    ?: return@pooled null
            try {
                MacImages.draw(image) ?: return@pooled null
            } finally {
                MacImages.release(image)
            }
        }
        Clip(seconds, frames)
    }

    /** Een CMTime van 24 bytes gaat op Apple Silicon mee als adres van een kopie. */
    private fun time(seconds: Double): Memory = Memory(24).apply {
        setLong(0, (seconds * 600).toLong())
        setInt(8, 600)
        setInt(12, 1)
        setLong(16, 0)
    }
}
