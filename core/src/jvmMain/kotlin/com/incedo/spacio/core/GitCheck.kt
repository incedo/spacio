package com.incedo.spacio.core

import java.nio.file.Files
import java.nio.file.Path
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** Wat er van een project alleen op deze Mac staat. Git leest hiervoor alleen en maakt geen verbinding met internet. */
internal class GitState(
    /** Plek op internet zonder inloggegevens, zoals github.com/naam/project. Null als er geen is. */
    val online: String?,
    val cloneUrl: String?,
    val openFiles: Int,
    val stashes: Int,
    val unpushed: Int,
    /** Bestanden die git negeert en die niet vanzelf terugkomen, zoals .env. */
    val ignored: List<String>,
) {
    val complete: Boolean get() = online != null && openFiles == 0 && stashes == 0 && unpushed == 0
}

internal object GitCheck {
    /** Zonder de hulpmiddelen van Xcode opent /usr/bin/git een installatievenster. Dan blijft git buiten beeld. */
    val available: Boolean by lazy {
        runCatching {
            ProcessBuilder("/usr/bin/xcode-select", "-p").redirectErrorStream(true).start().run {
                inputStream.readAllBytes()
                waitFor() ==
                    0
            }
        }.getOrDefault(
            false,
        )
    }

    private val rebuildable = setOf(
        "node_modules", "dist", "build", "out", "target", "coverage", "bin", "obj", "__pycache__", "venv", ".venv", "Pods", "DerivedData", "tmp", "temp", "logs",
        ".DS_Store", ".next", ".nuxt", ".turbo", ".svelte-kit", ".parcel-cache", ".angular", ".expo", ".cache", ".gradle", ".kotlin", ".idea", ".vscode",
        ".pytest_cache", ".mypy_cache", ".ruff_cache", ".dart_tool", "next-env.d.ts",
    )
    private val rebuildableEndings = listOf(".log", ".pyc", ".tsbuildinfo", ".egg-info", ".iml")

    /** Null als git het project niet kan beoordelen. Dan zegt de app er niets geruststellends over. */
    fun of(repository: Path): GitState? {
        if (!available) return null
        val status = git(
            repository,
            "status",
            "--porcelain=v1",
            "-z",
            "--ignored",
            "--untracked-files=normal",
            "--no-renames",
        )?.split('\u0000')?.filter { it.length > 3 } ?: return null
        val remotes = remotes(repository)
        val unpushed = git(
            repository,
            "rev-list",
            "--count",
            "HEAD",
            "--branches",
            "--not",
            *remotes.map { "--remotes=${it.first}" }.toTypedArray(),
        )?.trim()?.toIntOrNull() ?: return null
        val stashes = git(repository, "stash", "list")?.lineSequence()?.count { it.isNotBlank() } ?: return null
        val main = remotes.find { it.first == "origin" } ?: remotes.firstOrNull()
        return GitState(
            online = main?.let { place(it.second) },
            cloneUrl = main?.second?.takeIf { url -> "@" !in url || url.startsWith("git@") }?.takeIf {
                it.matches(
                    Regex("[A-Za-z0-9][A-Za-z0-9._/:@~+-]*"),
                )
            },
            openFiles = status.count { !it.startsWith("!!") },
            stashes = stashes,
            unpushed = unpushed,
            ignored = status.filter { it.startsWith("!!") }.map { it.drop(3).trimEnd('/') }
                .filter { path ->
                    path.substringAfterLast('/').let { name ->
                        name !in rebuildable &&
                            rebuildableEndings.none(
                                name::endsWith,
                            )
                    }
                }
                .sortedBy { if (it.substringAfterLast('/').startsWith(".env")) 0 else 1 },
        )
    }

    /** Alleen adressen op een andere computer. Een map op deze Mac is geen tweede kopie. */
    private fun remotes(repository: Path): List<Pair<String, String>> =
        git(repository, "config", "--local", "--get-regexp", "^remote\\..*\\.url$").orEmpty().lines().mapNotNull { line ->
            val name = line.substringBefore(' ').removePrefix("remote.").removeSuffix(".url")
            val url = line.substringAfter(' ', "").trim()
            if (place(url) == null || !name.matches(Regex("[A-Za-z0-9._-]+"))) null else name to url
        }

    /** Van git@github.com:naam/project.git of https://sleutel@github.com/naam/project naar github.com/naam/project. */
    fun place(url: String): String? {
        val rest = when {
            url.startsWith("https://") || url.startsWith("http://") || url.startsWith("ssh://") || url.startsWith(
                "git://",
            ) -> url.substringAfter("://").let {
                it.substringBefore('/').substringAfterLast('@') + "/" +
                    it.substringAfter(
                        '/',
                        "",
                    )
            }

            Regex("^[A-Za-z0-9._-]+@[A-Za-z0-9.-]+:.+").matches(url) -> url.substringAfter('@').replaceFirst(':', '/')

            else -> return null
        }
        val host = rest.substringBefore('/').substringBefore(':')
        // Zonder punt is het een bijnaam uit de ssh-instellingen, of deze Mac zelf.
        val alias = "://" !in url && host != "localhost"
        return if ('.' !in host && !alias || host.startsWith("127.")) {
            null
        } else {
            rest.removeSuffix("/").removeSuffix(
                ".git",
            )
        }
    }

    private fun git(repository: Path, vararg arguments: String): String? {
        // Zonder fsmonitor en hooks, want die instellingen kunnen een programma uit de map zelf starten.
        val process = ProcessBuilder(
            "/usr/bin/git",
            "-c",
            "core.fsmonitor=false",
            "-c",
            "core.hooksPath=/dev/null",
            "-C",
            repository.toString(),
            *arguments,
        )
            .redirectError(ProcessBuilder.Redirect.DISCARD)
            .apply {
                environment() += mapOf(
                    "GIT_OPTIONAL_LOCKS" to "0",
                    "GIT_TERMINAL_PROMPT" to "0",
                    "GIT_NO_LAZY_FETCH" to "1",
                    "LC_ALL" to "C",
                )
            }
            .start()
        val limit = CompletableFuture.runAsync(
            { process.destroyForcibly() },
            CompletableFuture.delayedExecutor(20, TimeUnit.SECONDS),
        )
        return try {
            val text = process.inputStream.use { it.readAllBytes() }.decodeToString()
            if (process.waitFor() == 0) text else null
        } finally {
            limit.cancel(false)
        }
    }

    /** Wanneer hier voor het laatst iets is vastgelegd, opgehaald of gewisseld. */
    fun lastAction(repository: Path): Long = listOf(".git/logs/HEAD", ".git/HEAD").maxOf {
        runCatching { Files.getLastModifiedTime(repository.resolve(it)).toMillis() }.getOrDefault(
            0,
        )
    }
}
