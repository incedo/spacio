package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.DiskSpace
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.NasShare
import com.incedo.spacio.core.NasShares
import com.incedo.spacio.core.NoAnswerException
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.TimeLimit
import com.incedo.spacio.core.isWithin
import com.incedo.spacio.core.msg
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption
import kotlin.io.path.Path

/** Welke NAS-mappen macOS verbonden heeft. Verbinden en het wachtwoord bewaren laat de app aan macOS over. */
class NasModel(
    private val store: Store,
    private val home: String,
    private val connected: () -> List<NasShare> = NasShares::connected,
) {
    var shares by mutableStateOf<List<NasShare>>(emptyList())
        private set

    /** Of de gekozen NAS-map nu bereikbaar is. Null zolang dat niet bekend is. */
    var reachable by mutableStateOf<Boolean?>(null)
        private set
    var space by mutableStateOf<DiskSpace?>(null)
        private set

    /** Het adres waarmee macOS de gekozen map opnieuw kan verbinden. */
    var address by mutableStateOf(store.setting(ADDRESS))
        private set

    suspend fun refresh(folder: String?) {
        shares = withContext(Dispatchers.IO) { connected() }
        if (folder == null) {
            reachable = null
            space = null
            return
        }
        shareOf(folder)?.let { if (it.address != address) remember(it.address) }
        val answer = ask(folder) {
            if (Files.isDirectory(Path(folder))) {
                File(folder).let {
                    DiskSpace(
                        it.totalSpace,
                        it.usableSpace,
                    )
                }
            } else {
                null
            }
        }
        reachable = answer != null
        space = answer
    }

    /** Waarom deze gedeelde map niet kan, bijvoorbeeld omdat Qsync hem gelijk houdt met deze Mac. */
    fun problem(share: NasShare): Message? = NasShares.syncProblem(Path(share.path), home, shares)

    /** Maakt op verzoek van de gebruiker een eigen map op de gedeelde map en geeft het pad terug. */
    suspend fun prepareFolder(share: NasShare): String {
        withContext(Dispatchers.IO) { problem(share) }?.let { throw CheckFailed(it) }
        val folder = ask(share.path) { NasShares.archiveFolder(Path(share.path)).toString() } ?: throw CheckFailed(
            msg("link.no_folder", share.share),
        )
        val made = ask(folder) {
            val path = Path(folder)
            // Is de verbinding net weg, dan mag er geen lege map op de Mac zelf ontstaan.
            if (connected().none { it.path == share.path }) {
                false
            } else {
                runCatching { if (!Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) Files.createDirectory(path) }.isSuccess
            }
        }
        if (made != true) throw CheckFailed(msg("link.no_folder", share.share))
        remember(share.address)
        return folder
    }

    private fun remember(value: String) {
        store.saveSetting(ADDRESS, value)
        address = value
    }

    private fun shareOf(folder: String) = shares.filter { isWithin(folder, it.path) }.maxByOrNull { it.path.length }

    private suspend fun <T> ask(path: String, block: () -> T): T? = try {
        TimeLimit.run(path, 8_000, block = block)
    } catch (_: NoAnswerException) {
        null
    }

    private companion object {
        const val ADDRESS = "nas-address"
    }
}
