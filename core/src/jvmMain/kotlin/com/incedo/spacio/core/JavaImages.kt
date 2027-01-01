package com.incedo.spacio.core

import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import java.io.IOException
import javax.imageio.ImageIO

/** Verkleinde beelden zonder hulp van het systeem. HEIC, WebP en raw kan Java niet lezen, en die blijven buiten beeld. */
internal object JavaImages {
    fun read(path: String, maxPixels: Int): MacImages.Picture? = try {
        ImageIO.createImageInputStream(File(path))?.use { input ->
            val reader = ImageIO.getImageReaders(input).asSequence().firstOrNull() ?: return null
            try {
                reader.setInput(input, true, true)
                val width = reader.getWidth(0)
                val height = reader.getHeight(0)
                // Sla beeldpunten over bij het lezen, zodat een grote foto nooit helemaal in het geheugen komt.
                val step = (maxOf(width, height) / (maxPixels * 2)).coerceAtLeast(1)
                val settings = reader.defaultReadParam.apply { setSourceSubsampling(step, step, 0, 0) }
                MacImages.Picture(width, height, shrink(reader.read(0, settings), maxPixels))
            } finally {
                reader.dispose()
            }
        }
    } catch (_: IOException) {
        null
    } catch (_: RuntimeException) {
        // Een beschadigd beeld geeft in Java allerlei fouten.
        null
    }

    private fun shrink(image: BufferedImage, maxPixels: Int): BufferedImage {
        val scale = minOf(1.0, maxPixels.toDouble() / maxOf(image.width, image.height))
        val width = (image.width * scale).toInt().coerceAtLeast(1)
        val height = (image.height * scale).toInt().coerceAtLeast(1)
        val small = BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB_PRE)
        small.createGraphics().apply {
            setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BILINEAR)
            drawImage(image, 0, 0, width, height, null)
            dispose()
        }
        return small
    }
}
