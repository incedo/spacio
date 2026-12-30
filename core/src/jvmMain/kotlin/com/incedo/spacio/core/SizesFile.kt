package com.incedo.spacio.core

import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Een meting als ingepakte tekst. Paden lijken op elkaar, dus dat scheelt veel. */
internal object SizesFile {
    fun write(sizes: Sizes): ByteArray = ByteArrayOutputStream().also { bytes ->
        GZIPOutputStream(bytes).bufferedWriter().use { out ->
            out.write("${sizes.atMillis}\t${sizes.freeBytes ?: ""}\n")
            fun lines(kind: Char, values: Map<String, Long>) {
                for ((name, size) in values.entries.sortedBy { it.key }) {
                    if ('\n' !in
                        name
                    ) {
                        out.write(
                            "$kind$size\t$name\n",
                        )
                    }
                }
            }
            lines('m', sizes.folders)
            lines('s', sizes.sorts.mapKeys { it.key.name })
            lines('a', sizes.apps)
        }
    }.toByteArray()

    fun read(content: ByteArray): Sizes = GZIPInputStream(content.inputStream()).bufferedReader().use { input ->
        val (at, free) = input.readLine().split('\t')
        val maps = mapOf('m' to HashMap<String, Long>(), 's' to HashMap(), 'a' to HashMap())
        for (line in input.lineSequence()) {
            maps[line[0]]?.put(
                line.substringAfter('\t'),
                line.substring(1, line.indexOf('\t')).toLong(),
            )
        }
        Sizes(
            at.toLong(),
            maps.getValue('m'),
            maps.getValue('s').mapNotNull { (name, size) -> Sort.entries.find { it.name == name }?.to(size) }.toMap(),
            maps.getValue('a'),
            free.toLongOrNull(),
        )
    }
}
