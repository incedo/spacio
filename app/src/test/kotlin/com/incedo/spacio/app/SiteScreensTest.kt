package com.incedo.spacio.app

import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.runDesktopComposeUiTest
import androidx.compose.ui.unit.Density
import com.incedo.spacio.app.ui.AppScreen
import com.incedo.spacio.app.ui.DiskView
import com.incedo.spacio.app.ui.Screen
import com.incedo.spacio.app.ui.UiState
import com.incedo.spacio.core.AppFacts
import com.incedo.spacio.core.AppFinder
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.DiskSpace
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.Store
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
import javax.imageio.ImageIO
import kotlin.test.AfterTest
import kotlin.test.Test

/**
 * Maakt de beelden voor de site, met de nagemaakte thuismap van scripts/site-files.py. Draait alleen via
 * scripts/site-screens.sh. Ook de vrije ruimte is verzonnen, zodat er niets van een echte Mac op de site komt.
 */
@OptIn(ExperimentalTestApi::class)
class SiteScreensTest {
    private val home = System.getenv("SPACIO_SITE_HOME")?.let { Path.of(it).toRealPath() }
    private val shots = System.getenv("SPACIO_SITE_SCREENS")?.let(::File)
    private val base: Path = Files.createTempDirectory("spacio-site").toRealPath()
    private val store = Store(base.resolve("index.sqlite"))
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

    @AfterTest
    fun close() {
        runBlocking { withTimeoutOrNull(5_000) { work.cancelAndJoin() } }
        Language.show("nl")
        store.close()
        base.deleteTree()
    }

    private fun DesktopComposeUiTest.shot(name: String, show: () -> Unit) {
        runOnIdle(show)
        waitForIdle()
        ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", shots!!.resolve("$name.png"))
    }

    private fun model(home: Path) = AppModel(
        store,
        CoroutineScope(work + Dispatchers.Main),
        scanner = Scanner(home = home.slashed(), freeSpace = { FREE }),
        cleaner = Cleaner(store, home, Trash { null }, runningApps = { emptySet() }),
        findModel = { null },
        homeFolder = home.slashed(),
        nasLink = NasModel(store, home.slashed()) { emptyList() },
        appFinder = AppFinder(home, listOf(home.resolve("Applications")), facts),
        diskSpace = { DiskSpace(total = 494_000_000_000, free = FREE) },
    )

    @Test
    fun beeldenVoorDeSite() {
        if (home == null || shots == null) return
        shots.mkdirs()
        System.setProperty("user.home", home.slashed())
        Language.show("en")
        runDesktopComposeUiTest(width = 2400, height = 1560) {
            lateinit var model: AppModel
            val ui = UiState()
            var dark by mutableStateOf(false)
            runOnIdle { model = model(home) }
            setContent {
                CompositionLocalProvider(LocalDensity provides Density(2f)) { AppScreen(model, actions, ui, dark) }
            }
            for (start in listOf({ model.startScan() }, { model.cleaning.find() })) {
                runOnIdle(start)
                waitUntil(timeoutMillis = 120_000) { !model.isBusy }
            }
            runOnIdle { model.apps.count() }
            waitUntil(timeoutMillis = 60_000) { model.apps.result != null && !model.apps.isCounting }
            runOnIdle { model.tasks.dismiss() }

            for (night in listOf(false, true)) {
                val end = if (night) "-dark" else ""
                shot("overview$end") {
                    dark = night
                    ui.screen = Screen.Overview
                }
                shot("cleanup$end") {
                    ui.screen = Screen.Cleanup
                    ui.openGroups = setOf(CleanGroup.Projects)
                }
                shot("rings$end") {
                    ui.screen = Screen.Space
                    ui.view = DiskView.Rings
                }
                shot("duplicates$end") { ui.screen = Screen.Duplicates }
                shot("apps$end") {
                    ui.screen = Screen.Apps
                    ui.openApps = setOf(model.apps.result!!.apps.maxBy { it.bytes }.path)
                }
            }
        }
    }

    private companion object {
        const val FREE = 61_000_000_000
    }
}
