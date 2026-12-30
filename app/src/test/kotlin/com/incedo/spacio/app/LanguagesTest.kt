package com.incedo.spacio.app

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
import com.incedo.spacio.app.ui.AppScreen
import com.incedo.spacio.app.ui.Screen
import com.incedo.spacio.app.ui.UiState
import com.incedo.spacio.core.AppFinder
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.Translations
import com.incedo.spacio.core.Trash
import com.incedo.spacio.core.deleteTree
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
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull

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
            if (layouts.any { it.multiParagraph.didExceedMaxLines || (0 until it.lineCount).any(it::isLineEllipsized) }) found += node.config[SemanticsProperties.Text].joinToString("")
            node.children.forEach(::visit)
        }
        visit(onRoot(useUnmergedTree = true).fetchSemanticsNode())
        return found
    }

    @Test
    fun elkeTaalPastOpElkScherm() = runDesktopComposeUiTest(width = 1080, height = 680) {
        System.setProperty("user.home", home.toString())
        file("Movies/a.mov", "zelfde inhoud")
        file("Downloads/a.mov", "zelfde inhoud")
        file("Downloads/b.dmg", "schijfkopie")
        file("code/webshop/package.json", "{}")
        file("code/webshop/package-lock.json", "{}")
        file("code/webshop/node_modules/x.js", "bundel".repeat(1_000_000))
        lateinit var model: AppModel
        val ui = UiState()
        runOnIdle {
            model = AppModel(
                store, CoroutineScope(work + Dispatchers.Main), Archiver(store, Trash { null }), Scanner(home = home.toString(), smallFileBytes = 0),
                cleaner = Cleaner(store, home, Trash { null }, runningApps = { emptySet() }), findModel = { null },
                homeFolder = home.toString(), nasLink = NasModel(store, home.toString()) { emptyList() }, appFinder = AppFinder(home),
            )
            model.changeFilter(com.incedo.spacio.core.ArchiveFilter(minBytes = 1, minAgeDays = 180))
        }
        setContent { AppScreen(model, actions, ui, false) }
        for (start in listOf({ model.startScan() }, { model.findCleanup() })) {
            runOnIdle(start)
            waitUntil(timeoutMillis = 30_000) { !model.isBusy }
        }
        runOnIdle { ui.openGroups = CleanGroup.entries.toSet() }

        fun look(language: String): Map<String, Set<String>> {
            runOnIdle { model.dismissMessage(); Language.show(language) }
            return Screen.entries.associate { screen ->
                runOnIdle { ui.screen = screen }
                waitForIdle()
                shots?.let { it.mkdirs(); ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", it.resolve("$language-${screen.ordinal}-${screen.name}.png")) }
                screen.name to cutOff()
            }
        }
        // Lange bestandsnamen mogen afbreken. Die zijn in elke taal gelijk.
        val names = look("nl")
        val problems = (Translations.languages - "nl").flatMap { language ->
            look(language).flatMap { (screen, texts) -> (texts - names.getValue(screen)).map { "$language, $screen: $it" } }
        }
        assertEquals(12, Screen.entries.size)
        println("Afgebroken in het Nederlands: ${names.filterValues { it.isNotEmpty() }}")
        assertTrue(problems.isEmpty(), problems.joinToString("\n"))
    }
}
