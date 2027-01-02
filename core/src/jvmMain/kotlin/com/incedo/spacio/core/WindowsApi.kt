package com.incedo.spacio.core

import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.WString
import com.sun.jna.ptr.IntByReference
import com.sun.jna.ptr.PointerByReference
import com.sun.jna.win32.StdCallLibrary

/** De paar functies van Windows die java.nio niet heeft. Alleen te gebruiken als de app op Windows draait. */
internal object WindowsApi {
    interface Kernel32 : StdCallLibrary {
        fun CreateFileW(
            path: WString,
            access: Int,
            share: Int,
            security: Pointer?,
            creation: Int,
            flags: Int,
            template: Pointer?,
        ): Pointer?

        fun CloseHandle(handle: Pointer): Boolean
        fun GetFileInformationByHandle(handle: Pointer, information: Pointer): Boolean
        fun GetFileInformationByHandleEx(handle: Pointer, kind: Int, information: Pointer, size: Int): Boolean
        fun GetCompressedFileSizeW(path: WString, high: IntByReference): Int
        fun GetDriveTypeW(root: WString): Int
    }

    interface Mpr : StdCallLibrary {
        fun WNetGetConnectionW(drive: WString, address: Pointer, length: IntByReference): Int
    }

    interface Shell32 : StdCallLibrary {
        fun SHCreateItemFromParsingName(path: WString, context: Pointer?, id: Pointer, item: PointerByReference): Int
        fun SHQueryRecycleBinW(root: WString?, information: Pointer): Int
        fun SHGetKnownFolderPath(id: Pointer, flags: Int, user: Pointer?, path: PointerByReference): Int
    }

    interface Ole32 : StdCallLibrary {
        fun CoInitializeEx(reserved: Pointer?, model: Int): Int
        fun CoUninitialize()
        fun CoCreateInstance(type: Pointer, outer: Pointer?, context: Int, id: Pointer, result: PointerByReference): Int
        fun CoTaskMemFree(memory: Pointer?)
    }

    interface RestartManager : StdCallLibrary {
        fun RmStartSession(session: IntByReference, flags: Int, key: Pointer): Int
        fun RmRegisterResources(
            session: Int,
            files: Int,
            paths: Pointer,
            applications: Int,
            processes: Pointer?,
            services: Int,
            names: Pointer?,
        ): Int

        fun RmGetList(
            session: Int,
            needed: IntByReference,
            count: IntByReference,
            processes: Pointer,
            reasons: IntByReference,
        ): Int

        fun RmEndSession(session: Int): Int
    }

    val kernel: Kernel32 by lazy { Native.load("kernel32", Kernel32::class.java) }
    val mpr: Mpr by lazy { Native.load("mpr", Mpr::class.java) }
    val shell: Shell32 by lazy { Native.load("shell32", Shell32::class.java) }
    val ole: Ole32 by lazy { Native.load("ole32", Ole32::class.java) }
    val restartManager: RestartManager by lazy { Native.load("rstrtmgr", RestartManager::class.java) }

    /** Opent een bestand of map zonder koppelingen te volgen en zonder iets uit de cloud op te halen. Null bij een fout. */
    fun <T> open(path: String, access: Int = READ_ATTRIBUTES, share: Int = SHARE_ALL, use: (Pointer) -> T): T? {
        val handle = kernel.CreateFileW(WString(extended(path)), access, share, null, OPEN_EXISTING, OPEN_FLAGS, null)
        if (handle == null || Pointer.nativeValue(handle) == -1L) return null
        return try {
            use(handle)
        } finally {
            kernel.CloseHandle(handle)
        }
    }

    /** Of Windows het openen weigert omdat een ander programma het onderdeel vasthoudt. */
    fun isHeld(path: String, access: Int, share: Int): Boolean =
        open(path, access, share) { true } == null && Native.getLastError() == SHARING_VIOLATION

    /** Met dit voorvoegsel geldt de grens van 260 tekens niet. */
    fun extended(path: String): String {
        val windows = path.replace('/', '\\')
        return when {
            windows.startsWith("\\\\?\\") -> windows
            windows.startsWith("\\\\") -> "\\\\?\\UNC\\" + windows.removePrefix("\\\\")
            else -> "\\\\?\\" + windows + if (windows.endsWith(":")) "\\" else ""
        }
    }

    /** Zet een kenmerk als 3AD05575-8857-4850-9277-11B85BDB8E09 om naar de 16 bytes die Windows verwacht. */
    fun id(text: String): Memory {
        val (a, b, c, d, e) = text.split('-')
        return Memory(16).apply {
            setInt(0, a.toLong(16).toInt())
            setShort(4, b.toInt(16).toShort())
            setShort(6, c.toInt(16).toShort())
            (d + e).chunked(2).forEachIndexed { i, byte -> setByte(8L + i, byte.toInt(16).toByte()) }
        }
    }

    const val READ_ATTRIBUTES = 0x80
    const val READ_DATA = 0x1
    const val LIST_FOLDER = 0x1
    const val DELETE = 0x10000
    const val SHARE_READ = 0x1
    const val SHARE_WRITE = 0x2
    const val SHARE_DELETE = 0x4
    const val SHARE_ALL = SHARE_READ or SHARE_WRITE or SHARE_DELETE
    private const val OPEN_EXISTING = 3

    // FILE_FLAG_BACKUP_SEMANTICS is nodig voor mappen, OPEN_REPARSE_POINT en OPEN_NO_RECALL laten alles zoals het is.
    private const val OPEN_FLAGS = 0x02000000 or 0x00200000 or 0x00100000
    private const val SHARING_VIOLATION = 32
}
