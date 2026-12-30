package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.incedo.spacio.core.CheckFailed
import com.incedo.spacio.core.Explained
import com.incedo.spacio.core.Message
import com.incedo.spacio.core.joined
import com.incedo.spacio.core.msg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Voert uit wat de gebruiker vraagt, één taak tegelijk, en zegt hoe ver die is.
 *
 * [background] is werk dat voor de gebruiker opzij gaat. [whenDone] werkt bij wat een taak veranderd kan hebben.
 * [afterwards] volgt daarop, met true als het achtergrondwerk onderbroken is en opnieuw moet.
 */
class Tasks(
    private val scope: CoroutineScope,
    private val background: () -> Job?,
    private val whenDone: suspend () -> Unit,
    private val afterwards: (Boolean) -> Unit,
) {
    var progress by mutableStateOf<Message?>(null)
        internal set

    var message by mutableStateOf<Message?>(null)
        internal set

    var job: Job? = null
        private set

    val isBusy: Boolean get() = progress != null

    fun dismiss() {
        message = null
    }

    fun cancel() {
        job?.cancel()
    }

    fun report(text: Message) {
        scope.launch { if (progress != null) progress = text }
    }

    /** Eén mislukking houdt de rest niet tegen. Geeft terug wat er niet lukte, en waarom. */
    suspend fun <T> each(items: List<T>, action: suspend (T) -> Unit): Message? {
        val problems = ArrayList<Message>()
        for (item in items) {
            // Alleen tussen twee onderdelen stoppen, zodat er nooit iets half gebeurt.
            currentCoroutineContext().ensureActive()
            try {
                action(item)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (problem: Exception) {
                problems += if (problem is Explained) {
                    problem.explanation
                } else {
                    msg("task.one_failed", problem.message ?: problem::class.simpleName.orEmpty())
                }
            }
        }
        return joined(
            problems.take(4) + listOfNotNull(msg("task.more_problems", problems.size - 4).takeIf { problems.size > 4 }),
        )
    }

    /** Eén taak tegelijk, zodat een scan nooit door een verplaatsing heen loopt. */
    fun start(title: Message, block: suspend () -> Unit) {
        if (isBusy) return
        progress = title
        message = null
        val interrupted = background()?.takeIf { it.isActive }
        interrupted?.cancel()
        job = scope.launch {
            try {
                // Nooit twee tegelijk. Een aanroep naar macOS die blijft hangen mag de gebruiker niet ophouden.
                interrupted?.let { withTimeoutOrNull(3_000) { it.join() } }
                block()
            } catch (cancelled: CancellationException) {
                message = msg("task.stopped")
                throw cancelled
            } catch (failure: CheckFailed) {
                message = failure.explanation
            } catch (failure: Exception) {
                message = msg("task.failed_with", failure.message ?: failure::class.simpleName.orEmpty())
            } finally {
                withContext(NonCancellable) { whenDone() }
                progress = null
                afterwards(false)
            }
            if (interrupted != null) afterwards(true)
        }
    }

    companion object {
        const val DAY = 20 * 60 * 60_000L
    }
}
