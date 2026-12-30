package com.incedo.spacio.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import kotlin.io.path.Path

/** Vindt pakketten, bouwresultaten en extra werkkopieën in projecten, en hoe die terugkomen. */
internal class ProjectFinder(private val home: String, private val meter: FolderMeter) {
    class Project(val path: String) {
        val newest = AtomicLong()
        val ownBytes = AtomicLong()

        /** De map met de hoofdkopie, als dit een extra werkkopie van git is. */
        @Volatile
        var worktreeOf: String? = null
        fun touch(millis: Long) = newest.accumulateAndGet(millis, ::maxOf)

        fun count(file: Item) {
            ownBytes.addAndGet(file.allocated)
            if (!file.name.startsWith(".")) touch(file.modifiedMillis)
        }
    }

    class Found(val path: String, val rule: ProjectRule, val siblings: Set<String>, val project: Project)

    class Walk(val onProgress: (Message) -> Unit) {
        val found = ConcurrentLinkedQueue<Found>()
        val worktrees = ConcurrentLinkedQueue<Project>()
        val repositories = ConcurrentLinkedQueue<Project>()
        val count = AtomicInteger()

        /** Mappen met pakketten waar een ander project via een koppeling naar verwijst, met de naam van dat project. */
        val links = ConcurrentHashMap<String, String>()
    }

    /** Loopt door alle gewone mappen in de thuismap. */
    suspend fun walk(onProgress: (Message) -> Unit): Walk = Walk(onProgress).also { walk ->
        coroutineScope { visit(home, null, walk) }
    }

    /** Kijkt in één map en onthoudt per project wanneer er voor het laatst aan gewerkt is. */
    private fun CoroutineScope.visit(folder: String, outer: Project?, walk: Walk) {
        launch {
            ensureActive()
            val items = meter.list(folder)
            val names = items.mapTo(HashSet()) { it.name }
            walk.count.incrementAndGet().let { if (it % 500 == 0) walk.onProgress(msg("clean.folders_seen", it)) }
            // Een los pakket in een grotere map hoort bij het project eromheen, tenzij het een eigen .git heeft.
            val startsHere = folder != home && names.any(::isProjectFile) && (outer == null || ".git" in names)
            val project = if (startsHere) Project(folder).also { noteGit(it, items, walk) } else outer
            for (item in items) {
                val path = "$folder/${item.name}"
                when (item.type) {
                    Item.Type.File -> project?.count(item)

                    Item.Type.Folder -> if (!item.cloudOnly) {
                        val rule = projectRules.find { it.folder == item.name && it.evidence(names) }
                        if (rule != null) {
                            walk.found += Found(path, rule, names, project ?: Project(folder))
                        } else {
                            deeper(folder, item.name)?.let { visit(it, project, walk) }
                        }
                    }

                    Item.Type.Link -> if (projectRules.any { it.folder == item.name }) noteLink(path, folder, walk)

                    Item.Type.Other -> Unit
                }
            }
        }
    }

    /** Onthoudt of een project een eigen git-map heeft, of een extra werkkopie van een ander project is. */
    private fun noteGit(project: Project, items: List<Item>, walk: Walk) {
        when (items.find { it.name == ".git" }?.type) {
            Item.Type.Folder -> walk.repositories += project

            Item.Type.File -> {
                project.worktreeOf = mainOfWorktree(project.path)
                if (project.worktreeOf != null) walk.worktrees += project
            }

            else -> Unit
        }
    }

    private fun noteLink(path: String, folder: String, walk: Walk) {
        val target = runCatching { Path(path).toRealPath().toString() }.getOrNull() ?: return
        walk.links[target] = folder.substringAfterLast('/')
    }

    /** De map om verder in te kijken, of null als [name] geen gewone map met eigen werk is. */
    private fun deeper(folder: String, name: String): String? {
        val path = "$folder/$name"
        return when {
            folder == home && name == "Library" -> null

            // Hier zetten Claude Code en andere assistenten hun extra werkkopieën neer.
            name == ".claude" && folder != home -> "$path/worktrees"

            name == ".worktrees" -> path

            name.startsWith(".") || name == "node_modules" || PathProtection.of("/_/$name", home) != null -> null

            else -> path
        }
    }

    private fun mainOfWorktree(folder: String): String? = try {
        Files.readString(Path(folder, ".git")).lineSequence().first().removePrefix("gitdir:").trim()
            .takeIf { "/.git/worktrees/" in it }?.substringBefore("/.git/worktrees/")
    } catch (_: IOException) {
        null
    }

    private fun hasBranch(worktree: String): Boolean = try {
        val folder = Files.readString(Path(worktree, ".git")).removePrefix("gitdir:").trim()
        Files.readString(Path(worktree).resolve(folder).resolve("HEAD")).startsWith("ref:")
    } catch (_: IOException) {
        false
    }

    /**
     * Een werkkopie kan werk bevatten dat nergens anders staat. Git haalt hem daarom weg en weigert als er iets
     * openstaat.
     */
    fun worktreeItem(project: Project): CleanItem {
        fun quote(path: String) = "'" + path.replace("'", "'\\''") + "'"
        val main = project.worktreeOf!!
        return CleanItem(
            path = project.path, group = CleanGroup.Worktrees, title = plain(project.path.substringAfterLast('/')),
            what = msg("worktree.what", main.substringAfterLast('/')),
            effect = msg("worktree.effect"),
            caution = joined(
                listOfNotNull(msg("worktree.ignored"), msg("worktree.no_branch").takeIf { !hasBranch(project.path) }),
            ),
            safety = Safety.Tool, bytes = project.ownBytes.get(), fileCount = 0,
            lastUsedMillis = project.newest.get().takeIf {
                it >
                    0
            },
            toolCommand = "git -C ${quote(main)} worktree remove ${quote(project.path)}",
        )
    }

    private fun isProjectFile(name: String) = name in setOf(
        ".git", "package.json", "Cargo.toml", "pom.xml", "build.gradle", "build.gradle.kts", "settings.gradle",
        "settings.gradle.kts",
        "pyproject.toml", "requirements.txt", "pubspec.yaml", "Package.swift", "Podfile", "go.mod",
    )

    /** Beoordeelt een map met pakketten of bouwresultaten opnieuw. Null als het project eromheen veranderd is. */
    suspend fun recognize(item: CleanItem): CleanItem? {
        val path = Path(item.path)
        val siblings = FolderReader.read(path.parent.toString()).mapTo(HashSet()) { it.name }
        val rule = projectRules.find { it.folder == path.fileName.toString() && it.evidence(siblings) } ?: return null
        val project = Project(path.parent.toString()).apply { touch(item.lastUsedMillis ?: 0) }
        return item(Found(item.path, rule, siblings, project))
    }

    suspend fun item(found: Found, linkedBy: String? = null): CleanItem? {
        val rule = found.rule
        val isPython = rule.folder.endsWith("venv")
        if (isPython && !Files.isRegularFile(Path(found.path, "pyvenv.cfg"))) return null
        val size = meter.measure(found.path)
        val comeBack = rule.comeBack(found.siblings)
        val caution = doubt(found, size, comeBack, linkedBy)
        val projectName = found.project.path.substringAfterLast('/')
        val inside = Path(found.path).parent.toString().removePrefix(found.project.path).trim('/')
        return CleanItem(
            path = found.path, group = CleanGroup.Projects,
            title = joined(listOf(plain(projectName + if (inside.isEmpty()) "" else "/$inside"), rule.title), ": ")!!,
            what = rule.what,
            effect = when {
                comeBack == null && rule.folder != "DerivedData" -> msg("clean.effect.rebuild")
                rule.folder in setOf("node_modules", ".venv", "venv", "Pods") -> msg("clean.effect.packages")
                else -> msg("clean.effect.automatic")
            },
            safety = if (caution == null) Safety.Safe else Safety.Check, bytes = size.bytes, fileCount = size.files,
            lastUsedMillis = found.project.newest.get().takeIf { it > 0 }, comeBack = comeBack, caution = caution,
        )
    }

    /** Waarom deze map niet zonder nadenken weg kan. Null als er precies hetzelfde terugkomt. */
    private fun doubt(found: Found, size: FolderMeter.Size, comeBack: String?, linkedBy: String?): Message? {
        val folder = found.rule.folder
        return when {
            size.inCloud -> msg("partly_in_cloud")
            !size.complete -> msg("clean.partly_unreadable")
            folder.endsWith("venv") && comeBack == null -> msg("clean.no_package_list")
            linkedBy != null -> msg("clean.linked", linkedBy)
            !versionsKnown(folder, Path(found.path).parent, found) -> msg("clean.no_versions")
            folder == "build" && releases.any { Files.exists(Path(found.path, it)) } -> msg("clean.release")
            size.bytes > 0 && trackedByGit(found.path) -> msg("clean.tracked")
            else -> null
        }
    }

    /** Of een lockbestand of een lijst met vaste versies zegt wat er precies terugkomt. */
    private fun versionsKnown(folder: String, project: Path, found: Found): Boolean = when (folder) {
        "node_modules" -> generateSequence(project) { it.parent }.takeWhile {
            it.toString() != home && isWithin(it.toString(), home)
        }
            .any { parent ->
                listOf(
                    "package-lock.json",
                    "npm-shrinkwrap.json",
                    "yarn.lock",
                    "pnpm-lock.yaml",
                    "bun.lock",
                    "bun.lockb",
                ).any { Files.exists(parent.resolve(it)) }
            }

        "Pods" -> "Podfile.lock" in found.siblings

        ".venv", "venv" -> "uv.lock" in found.siblings || "poetry.lock" in found.siblings || fixedRequirements(
            project.resolve("requirements.txt"),
        )

        else -> true
    }

    private fun fixedRequirements(file: Path): Boolean = try {
        Files.readAllLines(file).map { it.substringBefore(" #").trim() }.filter {
            it.isNotEmpty() && !it.startsWith("#") &&
                !it.startsWith("--hash")
        }
            .let { lines -> lines.isNotEmpty() && lines.all { "==" in it || " @ " in it } }
    } catch (_: IOException) {
        false
    }

    private fun trackedByGit(path: String): Boolean {
        if (!GitCheck.available) return true
        var folder: Path? = Path(path).parent
        while (folder != null && isWithin(folder.toString(), home)) {
            if (Files.exists(folder.resolve(".git"), LinkOption.NOFOLLOW_LINKS)) {
                // Zonder fsmonitor, want die instelling kan een programma uit de map zelf starten.
                val process = ProcessBuilder(
                    "/usr/bin/git",
                    "-c",
                    "core.fsmonitor=false",
                    "-C",
                    folder.toString(),
                    "ls-files",
                    "--",
                    path,
                )
                    .redirectError(ProcessBuilder.Redirect.DISCARD).start()
                return process.inputStream.use { stream ->
                    val tracked = stream.read() != -1
                    process.destroy()
                    process.waitFor(2, TimeUnit.SECONDS)
                    tracked
                }
            }
            folder = folder.parent
        }
        return false
    }

    private companion object {
        val releases = listOf(
            "outputs/bundle",
            "outputs/mapping",
            "app/outputs/bundle",
            "app/outputs/mapping",
            "ios/ipa",
        )
    }
}
