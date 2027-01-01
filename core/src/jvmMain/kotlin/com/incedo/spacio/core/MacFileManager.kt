package com.incedo.spacio.core

import com.sun.jna.Function
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.ptr.PointerByReference
import java.nio.file.Path
import kotlin.io.path.Path

/**
 * NSFileManager verplaatst naar de prullenmand en vertelt waar het bestand terechtkwam. Dat laatste kan java.awt niet.
 */
internal object MacTrash {
    private val objc: NativeLibrary by lazy {
        NativeLibrary.getInstance("/System/Library/Frameworks/Foundation.framework/Foundation")
        NativeLibrary.getInstance("objc")
    }
    private val send: Function by lazy { objc.getFunction("objc_msgSend") }

    private fun type(name: String) = objc.getFunction("objc_getClass").invokePointer(arrayOf(name))
    private fun Pointer.call(name: String, vararg arguments: Any?): Pointer? =
        send.invokePointer(arrayOf(this, objc.getFunction("sel_registerName").invokePointer(arrayOf(name)), *arguments))

    /** De vrije ruimte die Finder toont, inclusief wat macOS zelf kan opruimen. */
    fun shownAsFree(path: String): Long? {
        val pool = type("NSAutoreleasePool").call("new")
        try {
            fun text(value: String) = type("NSString").call(
                "stringWithUTF8String:",
                Memory(value.toByteArray().size + 1L).apply { setString(0, value, "UTF-8") },
            )
            val url = type("NSURL").call("fileURLWithPath:", text(path) ?: return null) ?: return null
            val result = PointerByReference()
            val selector = objc.getFunction("sel_registerName").invokePointer(arrayOf("getResourceValue:forKey:error:"))
            if (send.invokeInt(
                    arrayOf(
                        url,
                        selector,
                        result,
                        text("NSURLVolumeAvailableCapacityForImportantUsageKey"),
                        Pointer.NULL,
                    ),
                ) and 0xff == 0
            ) {
                return null
            }
            val number = result.value ?: return null
            return send.invokeLong(
                arrayOf(number, objc.getFunction("sel_registerName").invokePointer(arrayOf("longLongValue"))),
            )
        } finally {
            pool?.call("drain")
        }
    }

    fun move(path: Path): Path? {
        val pool = type("NSAutoreleasePool").call("new")
        try {
            val text = Memory(path.toString().toByteArray().size + 1L).apply { setString(0, path.toString(), "UTF-8") }
            val string = type("NSString").call("stringWithUTF8String:", text) ?: return null
            val url = type("NSURL").call("fileURLWithPath:", string) ?: return null
            val result = PointerByReference()
            val manager = type("NSFileManager").call("defaultManager") ?: return null
            val selector = objc.getFunction("sel_registerName").invokePointer(
                arrayOf("trashItemAtURL:resultingItemURL:error:"),
            )
            val moved = send.invokeInt(arrayOf(manager, selector, url, result, Pointer.NULL)) and 0xff
            if (moved == 0) return null
            return result.value?.call("path")?.call("UTF8String")?.getString(0, "UTF-8")?.let(::Path)
        } finally {
            pool?.call("drain")
        }
    }
}

/** Bestanden die hun inhoud op de schijf delen, een eigenschap van APFS die Finder nergens toont. */
internal object MacClone {
    private interface LibC : Library {
        fun clonefile(source: String, target: String, flags: Int): Int
        fun getattrlist(path: String, attributes: Pointer, buffer: Pointer, size: Long, options: Int): Int
    }

    private val libC: LibC by lazy {
        Native.load(
            "c",
            LibC::class.java,
            mapOf(Library.OPTION_STRING_ENCODING to "UTF-8"),
        )
    }

    fun clone(source: Path, target: Path): Boolean = libC.clonefile(source.toString(), target.toString(), 0) == 0

    /**
     * De bytes die alleen dit bestand gebruikt en die dus vrijkomen als het weggaat. Null als het bestandssysteem dit
     * niet weet.
     */
    fun privateBytes(path: String): Long? {
        if (Os.current != Os.Mac) return null
        val wanted = Memory(24).apply {
            clear()
            setShort(0, 5)
            setInt(4, 1 shl 31)
            setInt(20, PRIVATE_SIZE)
        }
        val buffer = Memory(64)
        if (libC.getattrlist(path, wanted, buffer, buffer.size(), NO_FOLLOW or EXTENDED) != 0) return null
        return if (buffer.getInt(20) and PRIVATE_SIZE != 0) buffer.getLong(24) else null
    }

    private const val PRIVATE_SIZE = 0x8
    private const val NO_FOLLOW = 0x1
    private const val EXTENDED = 0x20
}
