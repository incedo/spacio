package com.incedo.spacio.core

import java.io.IOException
import java.io.InputStream
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/**
 * Voert een opdracht van macOS uit. Dit is de enige plek die dat doet voor opdrachten waar de app het antwoord van
 * leest, zodat ze allemaal een tijdslimiet hebben. Zonder limiet zou één opdracht die blijft hangen de app ophouden.
 */
internal object Command {
    class Answer<T>(val exitCode: Int, val output: T) {
        val succeeded: Boolean get() = exitCode == 0
    }

    /** De hele uitvoer, of null als de opdracht niet start of niet binnen [seconds] klaar is. */
    fun run(
        vararg command: String,
        seconds: Long = 20,
        withErrors: Boolean = false,
        environment: Map<String, String> = emptyMap(),
    ): Answer<ByteArray>? = read(command.toList(), seconds, withErrors, environment) { it.readAllBytes() }

    /** Als [run], maar geeft de uitvoer door terwijl die binnenkomt. */
    fun <T> read(
        command: List<String>,
        seconds: Long,
        withErrors: Boolean = false,
        environment: Map<String, String> = emptyMap(),
        output: (InputStream) -> T,
    ): Answer<T>? {
        val builder = ProcessBuilder(command)
        if (withErrors) builder.redirectErrorStream(true) else builder.redirectError(ProcessBuilder.Redirect.DISCARD)
        builder.environment() += environment
        val process = try {
            builder.start()
        } catch (_: IOException) {
            return null
        }
        val stopped = CompletableFuture<Unit>()
        val limit = CompletableFuture.runAsync(
            {
                stopped.complete(Unit)
                process.destroyForcibly()
            },
            CompletableFuture.delayedExecutor(seconds, TimeUnit.SECONDS),
        )
        return try {
            process.outputStream.close()
            val result = process.inputStream.use(output)
            val exitCode = process.waitFor()
            if (stopped.isDone) null else Answer(exitCode, result)
        } catch (_: IOException) {
            null
        } finally {
            limit.cancel(false)
            process.destroyForcibly()
        }
    }
}
