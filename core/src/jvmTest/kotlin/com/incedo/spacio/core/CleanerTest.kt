package com.incedo.spacio.core

import kotlinx.coroutines.runBlocking
import java.nio.file.Files
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class CleanerTest {
    private val folders = TestFolders()
    private val home = folders.mac
    private val root = home.slashed()
    private var open = emptySet<String>()
    private val cleaner = Cleaner(folders.store, home, folders.trash, runningApps = { open })

    @AfterTest
    fun close() = folders.close()

    private fun file(path: String, content: String = "inhoud van $path", ageDays: Long = 100): Path = folders.file(
        home,
        path,
        content,
        ageDays,
    )
    private fun find() = runBlocking { cleaner.find(minimumBytes = 1) }
    private fun CleanupResult.at(path: String) = items.find { it.path == "$root/$path" }

    @Test
    fun herkentProjectmappenAlleenMetBewijs() {
        file("code/shop/package.json")
        file("code/shop/pnpm-lock.yaml")
        file("code/shop/node_modules/a/index.js")
        file("code/shop/node_modules/a/node_modules/b/index.js")
        file("code/shop/.next/cache.bin")
        file("documenten/build/scriptie.txt")
        file("documenten/target/brief.txt")
        file("documenten/node_modules/brief.txt")
        file("kotlin/build.gradle.kts")
        file("kotlin/build/app.jar")
        val result = find()
        assertEquals(
            setOf("code/shop/node_modules", "code/shop/.next", "kotlin/build"),
            result.items.map { it.path.removePrefix("$root/") }.toSet(),
        )
        assertEquals("pnpm install", result.at("code/shop/node_modules")!!.comeBack)
        assertEquals("shop: node_modules", result.at("code/shop/node_modules")!!.title.nl)
        assertEquals(result.items.size, result.easy.size)
    }

    @Test
    fun recentProjectIsNietMetEenKlikGekozen() {
        file("app/package.json", ageDays = 100)
        file("app/package-lock.json", ageDays = 100)
        file("app/src/a.js", ageDays = 1)
        file("app/node_modules/a.js", ageDays = 100)
        val result = find()
        assertEquals(Safety.Safe, result.items.single().safety)
        assertTrue(result.easy.isEmpty())
    }

    @Test
    fun pythonZonderPakketlijstVraagtAandacht() {
        file("bot/main.py")
        file("bot/.venv/pyvenv.cfg")
        file("bot/.venv/lib/a.py")
        file("ander/requirements.txt", "flask==3.1.0\n# uitleg\nrequests==2.32.3")
        file("ander/venv/pyvenv.cfg")
        file("foto's/venv/vakantie.jpg")
        val result = find()
        assertEquals(Safety.Check, result.at("bot/.venv")!!.safety)
        assertNotNull(result.at("bot/.venv")!!.caution)
        assertEquals(Safety.Safe, result.at("ander/venv")!!.safety)
        assertEquals(null, result.at("foto's/venv"))
    }

    @Test
    fun mapDieInGitStaatIsNietZomaarVeilig() {
        file("app/package.json")
        file("app/yarn.lock")
        file("app/node_modules/a.js")
        fun git(vararg arguments: String) = assertEquals(
            0,
            ProcessBuilder("git", "-C", "$root/app", *arguments).redirectErrorStream(true).start().apply {
                inputStream.readAllBytes()
            }.waitFor(),
        )
        git("init")
        assertEquals(Safety.Safe, find().items.single().safety)
        git("add", "-f", "node_modules/a.js")
        assertEquals(Safety.Check, find().items.single().safety)
    }

    @Test
    fun opruimenEnTerugzetten() = runBlocking {
        file("app/package.json")
        val module = file("app/node_modules/a.js", "module")
        cleaner.trash(find().items.single())
        assertTrue(!module.exists() && home.resolve("app/package.json").exists())
        val removal = cleaner.removals().single()
        cleaner.undo(removal)
        assertEquals("module", module.readText())
        assertTrue(cleaner.removals().isEmpty())
    }

    @Test
    fun terugzettenOverschrijftNooit() = runBlocking {
        file("app/package.json")
        file("app/node_modules/a.js", "oud")
        cleaner.trash(find().items.single())
        val new = file("app/node_modules/a.js", "nieuw")
        assertFailsWith<CheckFailed> { cleaner.undo(cleaner.removals().single()) }
        assertEquals("nieuw", new.readText())
        assertEquals(1, cleaner.removals().size)
    }

    @Test
    fun legePrullenmandVerdwijntUitHetOverzicht() = runBlocking {
        file("app/package.json")
        file("app/node_modules/a.js")
        cleaner.trash(find().items.single())
        folders.trashFolder.resolve("node_modules").deleteTree()
        assertTrue(cleaner.removals().isEmpty())
    }

    @Test
    fun weigertAlsDePlekVeranderdIs() = runBlocking {
        val marker = file("app/package.json")
        val module = file("app/node_modules/a.js")
        val item = find().items.single()
        assertFailsWith<CheckFailed> { cleaner.trash(item, pins = setOf("$root/app")) }
        Files.delete(marker)
        assertFailsWith<CheckFailed> { cleaner.trash(item) }
        assertTrue(module.exists())
        // Een koppeling naar een andere map mag die andere map nooit meenemen.
        marker.writeText("{}")
        val elsewhere = home.resolve("elders").createDirectories()
        Files.move(home.resolve("app/node_modules"), elsewhere.resolve("echt"))
        Files.createSymbolicLink(home.resolve("app/node_modules"), elsewhere.resolve("echt"))
        assertFailsWith<CheckFailed> { cleaner.trash(item) }
        assertTrue(elsewhere.resolve("echt/a.js").exists())
        assertFailsWith<CheckFailed> { cleaner.trash(item.copy(path = "$root")) }
        assertFailsWith<CheckFailed> { cleaner.trash(item.copy(path = "$root/elders")) }
        Unit
    }

    @Test
    fun geopendeAppHoudtOpruimenTegen() = runBlocking {
        onlyOn(Os.Mac)
        val build = file("Library/Developer/Xcode/DerivedData/Winkel-abcdef/a.o")
        val item = find().items.single()
        assertEquals("Xcode: Winkel", item.title.nl)
        open = setOf("Xcode")
        assertFailsWith<CheckFailed> { cleaner.trash(item) }
        assertTrue(build.exists())
        open = emptySet()
        cleaner.trash(item)
        assertTrue(!build.exists())
    }

    @Test
    fun modellenPerStukEnOllamaAlleenViaOllama() = runBlocking {
        file(".cache/huggingface/hub/models--openai--whisper-large/blobs/a")
        file(".lmstudio/models/qwen/Qwen3-8B/model.gguf")
        file(
            ".ollama/models/manifests/registry.ollama.ai/library/llama3.2/3b",
            """{"layers":[{"size":2000000000},{"size":100}]}""",
        )
        file(".ollama/models/blobs/sha256-a")
        val result = find()
        assertEquals(
            setOf("openai/whisper-large", "qwen/Qwen3-8B", "llama3.2:3b"),
            result.items.map { it.title.nl }.toSet(),
        )
        val llama = result.items.first()
        assertEquals("ollama rm llama3.2:3b", llama.toolCommand)
        assertEquals(2_000_000_100, llama.bytes)
        assertFailsWith<CheckFailed> { cleaner.trash(llama) }
        assertTrue(result.easy.isEmpty())
    }

    @Test
    fun bestandDatErgensAndersOokGekoppeldIsLevertNietsOp() {
        file("app/package.json")
        val module = file("app/node_modules/a.js", "x".repeat(50_000))
        val before = find().items.single().bytes
        Files.createLink(home.resolve("elders.js"), module)
        assertTrue(before > 0)
        assertTrue(find().items.isEmpty())
    }

    @Test
    fun werkkopieLooptViaGitEnZijnPakkettenApart() = runBlocking {
        fun git(vararg arguments: String) = assertEquals(
            0,
            ProcessBuilder("git", "-C", "$root/app", "-c", "user.name=t", "-c", "user.email=t@example.com", *arguments).redirectErrorStream(
                true,
            ).start().apply { inputStream.readAllBytes() }.waitFor(),
        )
        file("app/package.json")
        git("init")
        git("add", ".")
        git("commit", "-m", "begin")
        git("worktree", "add", "$root/app/.claude/worktrees/taak")
        file("app/.claude/worktrees/taak/node_modules/a.js")
        val result = find()
        val tree = result.items.single { it.group == CleanGroup.Worktrees }
        assertEquals("taak", tree.title.nl)
        val quote = if (Os.current == Os.Windows) '"' else '\''
        assertEquals(
            "git -C $quote$root/app$quote worktree remove $quote$root/app/.claude/worktrees/taak$quote",
            tree.toolCommand,
        )
        assertNotNull(result.at("app/.claude/worktrees/taak/node_modules"))
        assertTrue(".env" in tree.caution.nl && "branch" !in tree.caution.nl)
        git("-C", "$root/app/.claude/worktrees/taak", "checkout", "--detach")
        assertTrue("branch" in find().items.single { it.group == CleanGroup.Worktrees }.caution.nl)
        assertFailsWith<CheckFailed> { cleaner.trash(tree) }
        Unit
    }

    @Test
    fun cacheVanEenAppKrijgtEenLeesbareNaam() = runBlocking {
        onlyOn(Os.Mac)
        val big = "x".repeat(1_000_000)
        file("Library/Caches/com.apple.Safari/a", big)
        repeat(51) { file("Library/Caches/com.spotify.client/a$it", big) }
        val item = find().items.single()
        assertEquals("Cache van Spotify", item.title.nl)
        assertEquals(Safety.Check, item.safety)
        cleaner.trash(item)
        assertTrue(!home.resolve("Library/Caches/com.spotify.client").exists())
        assertFailsWith<CheckFailed> { cleaner.trash(item.copy(path = "$root/Library/Caches/com.apple.Safari")) }
        Unit
    }

    @Test
    fun stilProjectZegtWatNergensAndersStaat() = runBlocking {
        val later = Cleaner(
            folders.store,
            home,
            folders.trash,
            now = { System.currentTimeMillis() + 200 * DAY_MILLIS },
            runningApps = { emptySet() },
        )
        fun git(name: String, vararg arguments: String) = assertEquals(
            0,
            ProcessBuilder(
                "git",
                "-C",
                "$root/$name",
                "-c",
                "user.name=t",
                "-c",
                "user.email=t@example.com",
                *arguments,
            ).redirectErrorStream(true).start().apply { inputStream.readAllBytes() }.waitFor(),
            arguments.joinToString(" "),
        )
        for (name in listOf("online", "lokaal", "half")) {
            file("$name/package.json")
            file("$name/.gitignore", ".env\nnode_modules\n")
            file("$name/node_modules/a.js")
            git(name, "init", "-b", "main")
            git(name, "add", ".")
            git(name, "commit", "-m", "begin")
        }
        for (name in listOf("online", "half")) {
            git(name, "remote", "add", "origin", "https://sleutel@github.com/iemand/$name.git")
            // Bootst een push na zonder internet.
            git(name, "update-ref", "refs/remotes/origin/main", "HEAD")
        }
        file("online/.env")
        file("half/nieuw.js")
        git("half", "commit", "--allow-empty", "-m", "later")
        assertTrue(find().items.none { it.group == CleanGroup.QuietProjects })

        val quiet = later.find(minimumBytes = 1).items.filter { it.group == CleanGroup.QuietProjects }.associateBy {
            it.title.nl
        }
        assertEquals(setOf("online", "lokaal", "half"), quiet.keys)
        assertTrue(quiet.values.all { it.safety == Safety.Check })
        assertEquals("Je vastgelegde werk staat ook op github.com/iemand/online.", quiet.getValue("online").what.nl)
        assertTrue(
            ".env" in quiet.getValue("online").caution.nl && "node_modules" !in quiet.getValue("online").caution.nl,
        )
        assertEquals(null, quiet.getValue("online").comeBack, "Een adres met een sleutel erin hoort niet op het scherm")
        assertTrue("alleen op deze Mac" in quiet.getValue("lokaal").what.nl)
        assertEquals(
            "Alleen op deze Mac: 1 nieuw of gewijzigd bestand, 1 vastgelegde wijziging.",
            quiet.getValue("half").caution.nl,
        )
        assertTrue(quiet.values.none { "sleutel" in it.toString() })

        file("online/nog-iets.js")
        assertFailsWith<CheckFailed> { later.trash(quiet.getValue("online")) }
        later.trash(quiet.getValue("lokaal"))
        assertTrue(!home.resolve("lokaal").exists())
        later.undo(later.removals().single())
        assertTrue(home.resolve("lokaal/.git/HEAD").exists())
    }

    @Test
    fun adresVanProjectZonderSleutel() {
        assertEquals("github.com/a/b", GitCheck.place("git@github.com:a/b.git"))
        assertEquals("github.com/a/b", GitCheck.place("https://gebruiker:geheim@github.com/a/b.git"))
        assertEquals("github-werk/a/b", GitCheck.place("git@github-werk:a/b.git"))
        assertEquals("git.bedrijf.nl:2222/a/b", GitCheck.place("ssh://git@git.bedrijf.nl:2222/a/b"))
        for (local in listOf("/Volumes/usb/b.git", "../b", "file:///tmp/b", "http://localhost:3000/a/b")) {
            assertEquals(null, GitCheck.place(local))
        }
    }

    @Test
    fun losBestandKanWegEnTerug() = runBlocking {
        file("Pictures/a.jpg")
        val rules = Rules(emptySet(), ArchiveFilter(), 0)
        val entry = Scanner(home = home.slashed()).scan(home).files.single { it.name == "a.jpg" }
        assertFailsWith<CheckFailed> { cleaner.trashFile(entry, Rules(setOf(entry.path), ArchiveFilter(), 0)) }
        assertFailsWith<CheckFailed> { cleaner.trashFile(entry.copy(size = entry.size + 1), rules) }
        cleaner.trashFile(entry, rules)
        assertTrue(!home.resolve("Pictures/a.jpg").exists())
        cleaner.undo(cleaner.removals().single())
        assertTrue(home.resolve("Pictures/a.jpg").exists())
    }

    @Test
    fun vraagVoorDeAssistentNoemtDeThuismapNiet() {
        val item =
            CleanItem("$root/x", CleanGroup.Worktrees, plain("x"), plain("Een map."), plain("Weg is weg."), Safety.Tool, 5, 1, toolCommand = "git -C '$home/y' worktree remove '$home/x'")
        val question = item.question(home.slashed(), Translations.of("nl")::text)
        assertTrue(home.slashed() !in question && "~/x" in question && "verwijder niets" in question)
    }

    @Test
    fun waarschuwtEenKeerPerVolleSchijf() {
        val watch = SpaceWatch()
        assertEquals(
            listOf(false, true, false, false, false, true),
            listOf(20L, 9, 8, 11, 13, 9).map { watch.shouldWarn(DiskSpace(100, it)) },
        )
    }

    @Test
    fun alleVastePlekkenHebbenUitlegEnWijzenNietNaarEigenWerk() {
        for (place in Os.entries.flatMap(::knownPlacesOn)) {
            assertTrue(place.what.nl.endsWith('.') && place.effect.nl.endsWith('.'), place.path)
            assertEquals(place.safety == Safety.Tool, place.toolCommand != null, place.path)
            assertTrue(
                place.path.first() == '.' || place.path.startsWith("Library/") || place.path.startsWith("AppData/") ||
                    place.path == "go/pkg/mod" || place.path == "Android/Sdk/system-images",
                place.path,
            )
        }
        for (os in Os.entries) {
            val twice = knownPlacesOn(os).groupBy { it.path }.values.filter { it.size > 1 }
            assertEquals(emptyList(), twice, "$os")
        }
    }
}
