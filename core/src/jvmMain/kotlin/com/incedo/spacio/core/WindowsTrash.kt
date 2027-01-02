package com.incedo.spacio.core

import com.sun.jna.Callback
import com.sun.jna.CallbackReference
import com.sun.jna.Function
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.Callable
import java.util.concurrent.ExecutionException
import java.util.concurrent.Executors
import kotlin.io.path.Path

/**
 * De Prullenbak van Windows, via dezelfde weg als Verkenner. Windows verwijdert iets dat niet in de Prullenbak past
 * normaal meteen echt, bijvoorbeeld op een netwerkschijf. Daarom vraagt de app vlak voor elk onderdeel of het wel
 * bewaard blijft, en stopt hij als dat niet zo is.
 */
internal object WindowsTrash : Trash {
    // Windows wil dat alles rond één opdracht op dezelfde draad gebeurt.
    private val worker = Executors.newSingleThreadExecutor { Thread(it, "prullenbak").apply { isDaemon = true } }

    override fun move(path: Path): Path? = try {
        worker.submit(Callable { recycle(path) }).get()
    } catch (_: ExecutionException) {
        null
    }

    /** Bij $R… met de inhoud hoort $I… met de herkomst. Na het terugzetten wijst die nergens meer naar. */
    override fun restored(trashed: Path) {
        val name = trashed.fileName?.toString().orEmpty()
        if (!name.startsWith("\$R") || "\$Recycle.Bin" !in trashed.map { it.toString() }) return
        runCatching { Files.deleteIfExists(trashed.resolveSibling("\$I" + name.drop(2))) }
    }

    /** Wat er op alle schijven samen in de Prullenbak ligt. Null als Windows het niet zegt. */
    fun bytes(): Long? {
        val answer = Memory(24).apply {
            clear()
            setInt(0, 24)
        }
        return if (WindowsApi.shell.SHQueryRecycleBinW(null, answer) == 0) answer.getLong(8) else null
    }

    private fun recycle(path: Path): Path? {
        val started = WindowsApi.ole.CoInitializeEx(null, APARTMENT)
        if (started < 0) return null
        val open = ArrayList<Pointer>()
        val watcher = Watcher()
        try {
            val operation = PointerByReference().also {
                val type = WindowsApi.id("3AD05575-8857-4850-9277-11B85BDB8E09")
                val id = WindowsApi.id("947AAB5F-0A5C-4C13-B4D6-4BF7836FC9F8")
                check(WindowsApi.ole.CoCreateInstance(type, null, IN_PROCESS, id, it))
            }.value.also(open::add)
            val item = PointerByReference().also {
                val id = WindowsApi.id("43826D1E-E718-42EE-BC55-A1E261C37BFE")
                val name = WString(path.toAbsolutePath().toString())
                check(WindowsApi.shell.SHCreateItemFromParsingName(name, null, id, it))
            }.value.also(open::add)
            check(call(operation, SET_FLAGS, FLAGS))
            check(call(operation, DELETE_ITEM, item, watcher.pointer))
            val done = call(operation, PERFORM)
            val trashed = watcher.trashed
            // Alleen gelukt als het onderdeel hier weg is én in de Prullenbak ligt.
            return trashed?.takeIf {
                done >= 0 && Files.exists(it, LinkOption.NOFOLLOW_LINKS) && !Files.exists(
                    path,
                    LinkOption.NOFOLLOW_LINKS,
                )
            }
        } finally {
            open.asReversed().forEach { call(it, RELEASE) }
            WindowsApi.ole.CoUninitialize()
            // Windows gebruikt de ontvanger tot en met het loslaten van de opdracht.
            java.lang.ref.Reference.reachabilityFence(watcher)
        }
    }

    private fun check(result: Int) {
        if (result < 0) throw IOException("Windows gaf fout ${Integer.toHexString(result)}")
    }

    /** Roept functie [number] uit de tabel van een Windows-object aan. */
    private fun call(target: Pointer, number: Int, vararg arguments: Any?): Int =
        Function.getFunction(target.getPointer(0).getPointer(number * POINTER), Function.ALT_CONVENTION)
            .invokeInt(arrayOf(target, *arguments))

    internal interface Ask : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer, id: Pointer, result: Pointer): Int
    }

    internal interface Plain : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer): Int
    }

    internal interface Result : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer, number: Int): Int
    }

    internal interface BeforeDelete : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer, flags: Int, item: Pointer?): Int
    }

    internal interface AfterDelete : StdCallLibrary.StdCallCallback {
        fun invoke(self: Pointer, flags: Int, item: Pointer?, result: Int, trashed: Pointer?): Int
    }

    /**
     * Ontvangt van Windows wat er met het onderdeel gebeurt. De overige meldingen doen niets, en op een 64-bits systeem
     * maken argumenten die niemand leest niet uit.
     */
    private class Watcher {
        var trashed: Path? = null
            private set

        private val nothing = object : Plain {
            override fun invoke(self: Pointer) = 0
        }
        private val one = object : Plain {
            override fun invoke(self: Pointer) = 1
        }
        private val ask = object : Ask {
            override fun invoke(self: Pointer, id: Pointer, result: Pointer): Int {
                val known = id.getByteArray(0, 16).let { asked -> IDS.any { it.contentEquals(asked) } }
                result.setPointer(0, if (known) self else null)
                return if (known) 0 else NO_INTERFACE
            }
        }
        private val finished = object : Result {
            override fun invoke(self: Pointer, number: Int) = 0
        }
        private val before = object : BeforeDelete {
            override fun invoke(self: Pointer, flags: Int, item: Pointer?) =
                if (flags and STAYS_IN_TRASH != 0) 0 else STOP
        }
        private val after = object : AfterDelete {
            override fun invoke(self: Pointer, flags: Int, item: Pointer?, result: Int, trashed: Pointer?): Int {
                if (result >= 0 && trashed != null) this@Watcher.trashed = place(trashed)
                return 0
            }
        }
        private val table: List<Callback> = List(19) {
            when (it) {
                0 -> ask
                1, 2 -> one
                4 -> finished
                11 -> before
                12 -> after
                else -> nothing
            }
        }
        private val functions = Memory(table.size * POINTER).apply {
            table.forEachIndexed { i, function ->
                setPointer(i * POINTER, CallbackReference.getFunctionPointer(function))
            }
        }
        val pointer: Pointer = Memory(POINTER).apply { setPointer(0, functions) }

        private fun place(item: Pointer): Path? {
            val name = PointerByReference()
            if (call(item, DISPLAY_NAME, FILE_PATH, name) < 0) return null
            return try {
                Path(name.value.getWideString(0))
            } finally {
                WindowsApi.ole.CoTaskMemFree(name.value)
            }
        }
    }

    private val POINTER = Native.POINTER_SIZE.toLong()
    private val IDS = listOf("00000000-0000-0000-C000-000000000046", "04B0F1A7-9490-44BC-96E1-4296A31252E2")
        .map { WindowsApi.id(it).getByteArray(0, 16) }

    // COINIT_APARTMENTTHREADED en COINIT_DISABLE_OLE1DDE
    private const val APARTMENT = 0x2 or 0x4
    private const val IN_PROCESS = 1

    private const val RELEASE = 2
    private const val SET_FLAGS = 5
    private const val DELETE_ITEM = 18
    private const val PERFORM = 21
    private const val DISPLAY_NAME = 5
    private const val FILE_PATH = 0x80058000.toInt()

    // Zonder vensters en vragen, met de Prullenbak, en stoppen bij de eerste fout.
    private const val FLAGS = 0x4 or 0x10 or 0x40 or 0x400 or 0x00080000 or 0x00100000
    private const val STAYS_IN_TRASH = 0x80
    private const val STOP = 0x80004004.toInt()
    private const val NO_INTERFACE = 0x80004002.toInt()
}
