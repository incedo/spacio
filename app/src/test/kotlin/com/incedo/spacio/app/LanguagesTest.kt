package com.incedo.spacio.app

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.dp
import com.incedo.spacio.app.ui.AccessHelper
import com.incedo.spacio.app.ui.AppScreen
import com.incedo.spacio.app.ui.DiskView
import com.incedo.spacio.app.ui.Screen
import com.incedo.spacio.app.ui.UiState
import com.incedo.spacio.core.AppFacts
import com.incedo.spacio.core.AppFinder
import com.incedo.spacio.core.ArchiveFilter
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Sizes
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.Translations
import com.incedo.spacio.core.Trash
import com.incedo.spacio.core.deleteTree
import com.incedo.spacio.core.slashed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import javax.imageio.ImageIO
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertTrue

/** Toont elk scherm in elke taal in het kleinste venster dat de app toestaat, en zoekt teksten die niet passen. */
@OptIn(ExperimentalTestApi::class)
class LanguagesTest {
    private val base: Path = Files.createTempDirectory("spacio-languages").toRealPath()
    private val home = base.resolve("mac").createDirectory()
    private val shots = System.getenv("SPACIO_LANGUAGE_SCREENS")?.let(::File)
    private val store = Store(base.resolve("db/index.sqlite"))
    private val work = SupervisorJob()

    private val actions = object : FileActions {
        override fun chooseFolder(title: String): String? = null
        override fun preview(path: String) = Unit
        override fun reveal(path: String) = Unit
        override fun copy(text: String) = Unit
        override fun openTrash() = Unit
        override fun openTerminal() = Unit
        override fun connect(address: String) = Unit
        override fun openDiskAccess() = Unit
        override fun restart() = Unit
    }

    private val facts = object : AppFacts {
        override fun lastOpened(apps: List<String>) = emptyMap<String, Long>()
        override fun team(app: String): String? = null
        override fun openPrograms() = emptyList<String>()
        override fun registeredIds() = emptySet<String>()
    }

    private fun file(path: String, text: String) = home.resolve(path).let {
        it.parent.createDirectories()
        it.writeText(text)
        Files.setLastModifiedTime(it, FileTime.fromMillis(System.currentTimeMillis() - 400 * DAY_MILLIS))
    }

    @AfterTest
    fun close() {
        runBlocking { withTimeoutOrNull(5_000) { work.cancelAndJoin() } }
        Language.show("nl")
        store.close()
        base.deleteTree()
    }

    private fun DesktopComposeUiTest.cutOff(): Set<String> {
        val found = LinkedHashSet<String>()
        fun visit(node: SemanticsNode) {
            val layouts = ArrayList<TextLayoutResult>()
            node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layouts)
            if (layouts.any {
                    it.multiParagraph.didExceedMaxLines ||
                        it.getLineEnd(it.lineCount - 1) < it.layoutInput.text.length ||
                        (0 until it.lineCount).any(it::isLineEllipsized)
                }
            ) {
                found += node.config[SemanticsProperties.Text].joinToString("")
            }
            node.children.forEach(::visit)
        }
        visit(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return found
    }

    @Test
    fun elkeTaalPastOpElkScherm() = runDesktopComposeUiTest(width = 1080, height = 680) {
        System.setProperty("user.home", home.slashed())
        file("Movies/a.mov", "zelfde inhoud")
        file("Downloads/a.mov", "zelfde inhoud")
        file("Downloads/b.dmg", "schijfkopie")
        file("code/webshop/package.json", "{}")
        file("code/webshop/package-lock.json", "{}")
        file("code/webshop/node_modules/x.js", "bundel".repeat(1_000_000))
        file("Applications/Filmmaker.app/Contents/MacOS/Filmmaker", "programma".repeat(1_000_000))
        file(
            "Applications/Filmmaker.app/Contents/Info.plist",
            """<?xml version="1.0"?><plist version="1.0"><dict><key>CFBundleIdentifier</key><string>nl.film.maker</string></dict></plist>""",
        )
        file("Library/Caches/nl.film.maker/x", "cache".repeat(500_000))
        lateinit var model: AppModel
        val ui = UiState()
        runOnIdle {
            model = AppModel(
                store, CoroutineScope(work + Dispatchers.Main), Archiver(store, Trash { null }),
                Scanner(home = home.slashed(), smallFileBytes = 0),
                cleaner = Cleaner(store, home, Trash { null }, runningApps = { emptySet() }), findModel = { null },
                homeFolder = home.slashed(), nasLink = NasModel(store, home.slashed()) { emptyList() },
                appFinder = AppFinder(
                    home,
                    listOf(home.resolve("Applications")),
                    facts,
                ),
                countsApps = true,
            )
            model.changeFilter(ArchiveFilter(minBytes = 1, minAgeDays = 180))
        }
        var shown by mutableStateOf(model)
        var helping by mutableStateOf(false)
        setContent {
            if (helping) {
                Box(Modifier.size(420.dp, 170.dp)) {
                    AccessHelper(File("/Applications/Spacio.app"), false) {}
                }
            } else {
                AppScreen(shown, actions, ui, false)
            }
        }
        for (start in listOf({ model.startScan() }, { model.cleaning.find() })) {
            runOnIdle(start)
            waitUntil(timeoutMillis = 30_000) { !model.isBusy }
        }
        runOnIdle { model.apps.count() }
        waitUntil(timeoutMillis = 30_000) { model.apps.result != null && !model.apps.isCounting }
        runOnIdle { ui.openGroups = CleanGroup.entries.toSet() }

        // Een meting van drie dagen terug, zodat Historie iets te vertellen heeft.
        val scan = model.scan!!
        store.saveSizes(
            home.slashed(),
            Sizes.of(scan, model.apps.result).let { it.copy(atMillis = it.atMillis - 3 * DAY_MILLIS) },
        )
        file("Downloads/nieuw.mov", "nieuw".repeat(3_000_000))
        runOnIdle { model.startScan() }
        waitUntil(timeoutMillis = 30_000) { !model.isBusy && model.growth.result != null }

        val app = model.apps.result!!.apps.single().path
        val asking = AppModel(
            store,
            CoroutineScope(work + Dispatchers.Main),
            homeFolder = home.slashed(),
            findModel = { null },
            access = AccessModel(store, { false }, { false }),
        )
        val views = Screen.entries.map { it.name to { ui.screen = it } } + listOf<Pair<String, () -> Unit>>(
            "Lijst" to {
                ui.screen = Screen.Space
                ui.view = DiskView.Tree
            },
            "Ringen" to { ui.view = DiskView.Rings },
            "Zelf beoordelen" to {
                ui.screen = Screen.Duplicates
                ui.duplicateTab = 1
            },
            "Historie van apps" to {
                ui.screen = Screen.History
                ui.historyTab = 1
            },
            "Historie per soort" to { ui.historyTab = 2 },
            "Bevestigen" to {
                ui.screen = Screen.Archive
                ui.archiveTab = 1
            },
            "Eén app" to {
                ui.screen = Screen.Apps
                ui.openApps = setOf(app)
                ui.chosenApps = setOf(app)
            },
            "App weghalen" to { ui.deleting = listOf(app) },
            "Bibliotheek" to {
                ui.deleting = null
                ui.appsTab = 1
            },
            "Opruimen bevestigen" to {
                ui.screen = Screen.Cleanup
                model.cleaning.choose(model.cleaning.result!!.items.map { it.id }, true)
                ui.cleanupConfirm = true
            },
            "Toegang" to { shown = asking },
            "Hulpvenster" to { helping = true },
        )

        fun look(language: String): Map<String, Set<String>> {
            runOnIdle {
                model.tasks.dismiss()
                Language.show(language)
                shown = model
                helping = false
                ui.view = DiskView.Map
                ui.duplicateTab = 0
                ui.historyTab = 0
                ui.archiveTab = 0
                ui.appsTab = 0
                ui.openApps = emptySet()
                ui.chosenApps = emptySet()
                ui.cleanupConfirm = false
            }
            return views.withIndex().associate { (i, view) ->
                runOnIdle(view.second)
                waitForIdle()
                shots?.let {
                    it.mkdirs()
                    ImageIO.write(
                        onRoot().captureToImage().toAwtImage(),
                        "png",
                        it.resolve("$language-$i-${view.first}.png"),
                    )
                }
                view.first to cutOff()
            }
        }
        // Lange bestandsnamen mogen afbreken. Die zijn in elke taal gelijk.
        val names = look("nl")
        // Deze schermen zijn er alleen op de Mac, dus ergens anders hoeven ze niet te passen.
        val onlyMac = setOf(
            "Apps",
            "Eén app",
            "App weghalen",
            "Bibliotheek",
            "Historie van apps",
            "Toegang",
            "Hulpvenster",
        )
        val skipped = if (Os.current == Os.Mac) emptySet() else onlyMac
        val problems = (Translations.languages - "nl").flatMap { language ->
            (look(language) - skipped).flatMap { (view, texts) ->
                (texts - names.getValue(view)).map { "$language, $view: $it" }
            }
        }
        println("Afgebroken in het Nederlands: ${names.filterValues { it.isNotEmpty() }}")
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
