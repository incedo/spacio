package com.incedo.spacio.core

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext

/** macOS of een netwerkschijf gaf te lang geen antwoord op één bestand. */
class NoAnswerException(path: String) :
    Exception(path),
    Explained {
    override val explanation = msg("no_answer", path.substringAfterLast('/'))
}

/**
 * Voert werk aan één bestand uit op een eigen thread. Komt daar niets meer uit, dan gaat de app verder zonder die
 * thread.
 * Een aanroep naar macOS is namelijk niet af te breken, en zou anders alles ophouden, ook het stoppen.
 */
object TimeLimit {
    private val number = AtomicInteger()
    private val threads = Executors.newCachedThreadPool { work ->
        Thread(work, "bestand-${number.incrementAndGet()}").apply {
            isDaemon =
                true
        }
    }

    /**
     * [progress] loopt op zolang er iets gebeurt, zodat een groot bestand alle tijd krijgt en alleen stilstand telt.
     */
    suspend fun <T> run(path: String, millis: Long, progress: () -> Long = { 0 }, block: () -> T): T {
        val answer = CompletableDeferred<Result<T>>()
        val work = threads.submit { answer.complete(runCatching(block)) }
        try {
            var before = progress()
            while (true) {
                withTimeoutOrNull(millis) { answer.await() }?.let { return it.getOrThrow() }
                val after = progress()
                if (after == before) throw NoAnswerException(path)
                before = after
            }
        } finally {
            // Lezen van schijf stopt hierdoor meteen. Een aanroep naar macOS loopt los door tot die zelf klaar is.
            if (!answer.isCompleted) work.cancel(true)
        }
    }
}

/**
 * Houdt bij of werk op een netwerkschijf nog vooruitgaat. Is het werk opgegeven, dan mag een aanroep die later alsnog
 * antwoord krijgt niets meer vastleggen of verplaatsen.
 */
internal class Pulse : AbstractCoroutineContextElement(Pulse) {
    companion object Key : CoroutineContext.Key<Pulse>

    @Volatile
    private var last = System.nanoTime()
    private var given = false
    private var committed = false

    fun beat() {
        last = System.nanoTime()
    }
    fun idleMillis() = (System.nanoTime() - last) / 1_000_000

    /** Legt iets vast zolang het werk niet is opgegeven. */
    @Synchronized
    fun <T> alive(block: () -> T): T {
        if (given) throw CancellationException("Opgegeven")
        return block()
    }

    /** De stap die niet halverwege opgegeven mag worden. */
    @Synchronized
    fun <T> commit(block: () -> T): T {
        if (given) throw CancellationException("Opgegeven")
        committed = true
        return block()
    }

    /** False als het werk al aan zijn laatste stap begonnen is. */
    @Synchronized
    fun giveUp(): Boolean {
        if (!committed) given = true
        return given
    }
}

/** Voert [block] uit en geeft het op als er [patience] milliseconden niets gebeurt of als de gebruiker stopt. */
internal suspend fun <T> watched(dispatcher: CoroutineDispatcher, patience: Long, block: suspend (Pulse) -> T): T {
    val pulse = Pulse()
    val work = CoroutineScope(dispatcher + SupervisorJob() + pulse).async { block(pulse) }
    try {
        while (withTimeoutOrNull(minOf(1000, patience)) { work.join() } == null) {
            if (pulse.idleMillis() >= patience && pulse.giveUp()) {
                work.cancel()
                throw CheckFailed(msg("nas_no_answer"))
            }
        }
        return work.await()
    } catch (cancelled: CancellationException) {
        if (!pulse.giveUp()) return withContext(NonCancellable) { work.await() }
        work.cancel()
        // Meestal is een half bestand zo opgeruimd. Bij een weggevallen NAS wacht de app daar niet op.
        withContext(NonCancellable) { withTimeoutOrNull(3000) { work.join() } }
        throw cancelled
    }
}
