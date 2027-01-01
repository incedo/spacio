@file:OptIn(androidx.compose.ui.test.ExperimentalTestApi::class)

package com.incedo.spacio.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toAwtImage
import androidx.compose.ui.test.DesktopComposeUiTest
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onAllNodesWithContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performMouseInput
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.runDesktopComposeUiTest
import com.incedo.spacio.app.ui.AccessHelper
import com.incedo.spacio.app.ui.AppScreen
import com.incedo.spacio.app.ui.Screen
import com.incedo.spacio.app.ui.UiState
import com.incedo.spacio.core.ArchiveFilter
import com.incedo.spacio.core.Archiver
import com.incedo.spacio.core.CleanGroup
import com.incedo.spacio.core.Cleaner
import com.incedo.spacio.core.Comparer
import com.incedo.spacio.core.DAY_MILLIS
import com.incedo.spacio.core.NasShare
import com.incedo.spacio.core.Os
import com.incedo.spacio.core.Scanner
import com.incedo.spacio.core.SimilarVideos
import com.incedo.spacio.core.Store
import com.incedo.spacio.core.TaskState
import com.incedo.spacio.core.Trash
import com.incedo.spacio.core.deleteTree
import com.incedo.spacio.core.slashed
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assume.assumeTrue
import java.io.File
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.attribute.FileTime
import javax.imageio.ImageIO
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.name
import kotlin.io.path.writeText
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Loopt met echte klikken door alle schermen.
 *
 * Met SPACIO_DEMO (de map van scripts/test-files.py) en SPACIO_SCREENS (een uitvoermap) werkt de test op een kopie van
 * die testbestanden en bewaart hij van elk scherm een beeld.
 */
class ScreensTest {
    private val base: Path = Files.createTempDirectory("spacio-screens").toRealPath()
    private val demo = System.getenv("SPACIO_DEMO")
    private val shots = System.getenv("SPACIO_SCREENS")?.let(::File)
    private val trash = base.resolve("trash").createDirectory()
    private val bin = Trash { Files.move(it, trash.resolve("${it.name}-${System.nanoTime()}")) }
    private val store = Store(base.resolve("db/index.sqlite"))
    private val opened = mutableListOf<String>()
    private val work = SupervisorJob()

    init {
        Language.show("nl")
        // Zo staan paden in de beelden net zo kort als bij een echte gebruiker.
        System.setProperty("user.home", base.resolve("mac").slashed())
        if (demo != null) {
            for (name in listOf("mac", "nas", "backup")) {
                check(ProcessBuilder("cp", "-pR", "$demo/$name", base.resolve(name).toString()).start().waitFor() == 0)
            }
        } else {
            file("mac/Movies/Exports/vakantie-noorwegen-definitief.mov", "noorwegen")
            file("mac/Movies/Exports/verjaardag-opa-1080p.mp4", "opa")
            file("mac/Downloads/vakantie-noorwegen-definitief.mov", "noorwegen")
            file("nas/Movies/Exports/vakantie-noorwegen-definitief.mov", "noorwegen")
            file("backup/Movies/Exports/vakantie-noorwegen-definitief.mov", "noorwegen")
            file("mac/Projecten/webshop/node_modules/next/bundle.js", "bundel".repeat(1_000_000))
            file("mac/Projecten/webshop/package.json", "{}")
            file("mac/Projecten/webshop/package-lock.json", "{}")
        }
        // Een map waar macOS de app niet in laat, zodat ook die melding in beeld komt.
        val closed = base.resolve("mac/Afgeschermd").createDirectory()
        if (Os.current != Os.Windows) Files.setPosixFilePermissions(closed, emptySet())
    }

    private fun file(path: String, text: String) = base.resolve(path).let {
        it.parent.createDirectories()
        it.writeText(text)
        val time = FileTime.fromMillis(System.currentTimeMillis() - 400 * DAY_MILLIS)
        // De Mac zet de aanmaakdatum zelf terug, maar Windows niet.
        Files.getFileAttributeView(it, java.nio.file.attribute.BasicFileAttributeView::class.java)
            .setTimes(time, null, if (Os.current == Os.Windows) time else null)
    }

    private val actions = object : FileActions {
        override fun chooseFolder(title: String): String? = when (title) {
            "Kies de Mac-map", "Kies de PC-map" -> base.resolve("mac").slashed()
            "Kies de NAS-map" -> base.resolve("nas").slashed()
            "Kies de Back-upmap" -> base.resolve("backup").slashed()
            else -> null
        }

        override fun preview(path: String) {
            opened += path
        }
        override fun reveal(path: String) {
            opened += path
        }
        override fun copy(text: String) {
            opened += text
        }
        override fun openTrash() {
            opened += "prullenmand"
        }
        override fun openTerminal() {
            opened += "terminal"
        }
        override fun connect(address: String) {
            opened += address
        }
        override fun openDiskAccess() {
            opened += "toegang"
        }
        override fun restart() {
            opened += "opnieuw"
        }
    }

    private fun DesktopComposeUiTest.shot(name: String) {
        waitForIdle()
        shots?.let {
            it.mkdirs()
            ImageIO.write(onRoot().captureToImage().toAwtImage(), "png", it.resolve("$name.png"))
        }
    }

    private fun DesktopComposeUiTest.press(text: String) = onAllNodesWithText(text).onLast().performClick()

    private fun DesktopComposeUiTest.await(model: AppModel) {
        waitUntil(timeoutMillis = 30_000) { !model.isBusy }
        waitForIdle()
    }

    @AfterTest
    fun close() {
        // Werk op de achtergrond mag de index niet meer nodig hebben als die dichtgaat.
        runBlocking { withTimeoutOrNull(5_000) { work.cancelAndJoin() } }
        store.close()
        if (Os.current != Os.Windows) {
            Files.setPosixFilePermissions(
                base.resolve("mac/Afgeschermd"),
                java.nio.file.attribute.PosixFilePermissions.fromString("rwx------"),
            )
        }
        base.deleteTree()
    }

    @Test
    fun alleSchermenVanInstellenTotTerughalen() = runDesktopComposeUiTest(width = 1280, height = 820) {
        val archiver = Archiver(store, bin, storageOf = { base.relativize(it).getName(0).toString() })
        lateinit var model: AppModel
        val ui = UiState()
        runOnIdle {
            model = AppModel(
                store,
                CoroutineScope(work + Dispatchers.Main),
                archiver,
                Scanner(
                    home = base.resolve("mac").slashed(),
                    smallFileBytes = if (demo != null) Scanner.SMALL_FILE_BYTES else 0,
                ),
                cleaner = Cleaner(store, base.resolve("mac"), bin, runningApps = { emptySet() }),
                findModel = { null },
                homeFolder = null,
                nasLink = NasModel(store, base.resolve("mac").slashed()) { emptyList() },
            )
        }
        var dark by mutableStateOf(false)
        setContent { AppScreen(model, actions, ui, dark) }
        shot("01-start")
        dark = true
        shot("30-donker-start")
        dark = false
        press("Instellingen")
        repeat(3) {
            onAllNodesWithText("Kies map").onFirst().performClick()
            waitForIdle()
        }
        runOnIdle {
            model.changeFilter(
                ArchiveFilter(
                    minBytes = if (demo !=
                        null
                    ) {
                        30_000_000
                    } else {
                        1
                    },
                    minAgeDays = 180,
                ),
            )
        }
        shot("02-instellingen")

        press("Schijfruimte")
        press("Scannen")
        await(model)
        assertEquals(null, model.tasks.message)
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithContentDescription("Selecteer Movies").fetchSemanticsNodes().isNotEmpty()
        }
        shot("03-kaart")
        onNodeWithContentDescription("Selecteer Movies").performClick()
        waitForIdle()
        assertTrue(model.selection.isNotEmpty())
        press("Lijst")
        press("Movies")
        shot("04-lijst")
        press("Bekijk selectie")
        shot("05-selectie")
        press("Terug naar overzicht")
        press("Wis selectie")
        assertTrue(model.selection.isEmpty())
        onNodeWithContentDescription("Zoek op naam").performTextInput("noorwegen")
        waitForIdle()
        press("Kaart")
        if (demo != null) {
            repeat(4) {
                Thread.sleep(100)
                waitForIdle()
            }
        }
        shot("06-filter")
        press("Wis filters")

        press("Bewaarkeuze")
        shot("07-doel")
        assertTrue(model.selection.isEmpty(), "Het voorstel mag niets aanvinken")

        press("AI-advies")
        onNodeWithContentDescription("Stel een vraag over je bestanden").performTextInput(
            "Welke video's kunnen naar de NAS?",
        )
        press("Vraag")
        await(model)
        shot("08-advies")
        press("Toon wat het model ziet")
        waitForIdle()
        assertEquals(0, onAllNodesWithText("verjaardag-opa-1080p.mp4").fetchSemanticsNodes().size)

        press("Dubbel")
        shot("09-dubbel")
        onNodeWithText("Zet klaar voor opruimen").assertIsNotEnabled()
        press("Kies overal het voorstel")
        press("Zet klaar voor opruimen")
        shot("10-dubbel-bevestigen")
        press("Annuleren")
        press("Wis keuzes")
        press("Zelf beoordelen, ${model.comparison.similar.size + model.comparison.uncertain.size}")
        if (demo != null) {
            repeat(10) {
                Thread.sleep(100)
                waitForIdle()
            }
        }
        shot("11-beoordelen")

        val old = base.resolve("mac/Movies/Exports/vakantie-noorwegen-definitief.mov")
        val copied = base.resolve("mac/Movies/Exports/verjaardag-opa-1080p.mp4")
        runOnIdle { model.replaceSelection(listOf(old.slashed(), copied.slashed())) }
        press("Archiveren")
        shot("12-naast-elkaar")
        press("Kopieer naar NAS")
        await(model)
        assertTrue(base.resolve("nas/Movies/Exports/verjaardag-opa-1080p.mp4").exists())
        assertEquals(setOf(TaskState.Ready, TaskState.WaitingForBackup), model.archive.list.map { it.state }.toSet())
        shot("13-bevestigen")
        onNodeWithText("Verplaats naar prullenmand").assertIsNotEnabled()
        press("Ik heb dit bestand onderweg niet nodig")
        onNodeWithText("Verplaats naar prullenmand").assertIsEnabled().performClick()
        await(model)
        assertTrue(!old.exists() && copied.exists())

        press("Terughalen")
        onNode(hasText("vakantie-noorwegen-definitief.mov") and hasClickAction()).performClick()
        shot("14-terughalen")
        press(if (Os.current == Os.Mac) "Haal terug naar de Mac" else "Haal terug naar de PC")
        await(model)
        assertTrue(old.exists())

        base.resolve("mac/Downloads/model").createDirectory().resolve("nieuwe-download.bin").writeText(
            "x".repeat(24_000_000),
        )
        press("Historie")
        press("Opnieuw scannen")
        await(model)
        waitUntil(timeoutMillis = 10_000) { !model.growth.isComparing && model.growth.result != null }
        assertEquals("Downloads/model", model.growth.result!!.folders.first { it.bytes > 0 }.key)
        shot("15-historie")
        press("Soorten")
        shot("53-historie-soorten")
        press("Mappen")
        press("model")
        waitForIdle()
        assertEquals(base.resolve("mac/Downloads/model").slashed(), ui.folder)
        assertEquals(Screen.Space, ui.screen)
        shot("54-van-historie-naar-kaart")
        runOnIdle { ui.folder = null }

        press("Overzicht")
        press("Kijk wat er weg kan")
        await(model)
        shot("16-overzicht")
        // De gewone weergave staat voorop, de andere zijn een klik verder.
        assertEquals(0, onAllNodesWithContentDescription("Kaart van je schijf").fetchSemanticsNodes().size)
        press("Kaart")
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithContentDescription("Kaart van je schijf").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithContentDescription("Kaart van je schijf").performScrollTo()
        waitForIdle()
        shot("35-overzicht-kaart")
        press("Ringen")
        waitForIdle()
        shot("42-overzicht-ringen")
        // Dezelfde weergave en map gelden ook in Schijfruimte.
        onNode(hasText("Movies ›") and hasClickAction()).performScrollTo().performClick()
        waitForIdle()
        press("Schijfruimte")
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithContentDescription("Ringen van Movies", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        shot("43-ringen-map")
        dark = true
        shot("44-donker-ringen")
        dark = false
        onNodeWithContentDescription("Ringen van Movies", substring = true).performMouseInput { click(center) }
        waitForIdle()
        assertEquals(null, ui.folder, "Een klik in het midden gaat een map terug")
        press("Overzicht")
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithContentDescription("Ringen van", substring = true).fetchSemanticsNodes().isNotEmpty()
        }
        press("Lijst")
        shot("45-overzicht-lijst")
        assertEquals("Tree", store.setting("view.overview"), "De app onthoudt de laatste weergave")
        press("Onderdelen")
        ui.view = com.incedo.spacio.app.ui.DiskView.Map
        press("Deel dit resultaat")
        assertTrue("veilig weg" in opened.last() && "webshop" !in opened.last(), "Delen noemt alleen totalen")
        val all = model.cleaning.result!!.items
        runOnIdle { model.cleaning.searching = all.take((all.size * .6).toInt().coerceAtLeast(1)) }
        mainClock.advanceTimeBy(1000)
        shot("28-zoeken")
        dark = true
        shot("29-donker-zoeken")
        dark = false
        runOnIdle { model.cleaning.searching = null }
        press("Bewaarkeuze")
        shot("26-doel-met-opruimen")
        onNodeWithText("Opruimen wat veilig weg kan").assertExists()
        press("Overzicht")
        dark = true
        shot("22-donker-overzicht")
        press("Schijfruimte")
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Downloads ›").fetchSemanticsNodes().isNotEmpty() }
        shot("23-donker-kaart")
        press("Downloads ›")
        shot("24-donker-map")
        press("Archiveren")
        shot("25-donker-archiveren")
        dark = false
        press("Overzicht")
        val modules = base.resolve("mac/Projecten/webshop/node_modules")
        press("Opruimen")
        assertTrue(model.cleaning.choice.isEmpty(), "Er mag niets vooraf gekozen zijn")
        runOnIdle { ui.openGroups = setOf(CleanGroup.Projects, CleanGroup.AiModels) }
        press("webshop: node_modules")
        // Op Windows maakt deze test geen afgeschermde map.
        if (Os.current != Os.Windows) {
            onNodeWithText(
                "${if (Os.current == Os.Mac) "macOS" else "Linux"} liet de app niet overal kijken",
                substring = true,
            ).assertExists()
        }
        shot("17-opruimen")
        press("Kopieer vraag voor je AI-assistent")
        assertTrue(opened.last().contains("node_modules"))
        if (demo != null) {
            press("Overzicht")
            onNodeWithText("Stille projecten ›").performScrollTo().performClick()
            press("recepten-app")
            press("portfolio-2025")
            shot("27-stille-projecten")
        }
        press("Kies alles wat veilig is")
        press("Bekijk en ruim op")
        shot("18-opruimen-bevestigen")
        onNode(hasText("Verplaats", substring = true) and hasClickAction()).performClick()
        await(model)
        assertEquals(null, model.tasks.message)
        assertTrue(!modules.exists() && base.resolve("mac/Projecten/webshop/package.json").exists())
        assertEquals(Screen.Overview, ui.screen)
        shot("19-opgeruimd")
        press("Zet alles terug")
        await(model)
        assertTrue(modules.exists() && model.cleaning.removals.isEmpty())

        press("Dubbel")
        press(
            "Exact gelijk, ${model.comparison.duplicates.size} ${if (model.comparison.duplicates.size == 1) "groep" else "groepen"}",
        )
        press("Kies overal het voorstel")
        // Ruimte delen kan alleen met het bestandssysteem van de Mac.
        if (!Os.current.sharesSpace) return@runDesktopComposeUiTest
        press("Houd alles, deel de ruimte")
        shot("20-delen")
        onNode(hasText("ruimte delen", substring = true) and hasClickAction()).performClick()
        await(model)
        assertTrue(old.exists() && base.resolve("mac/Downloads/vakantie-noorwegen-definitief.mov").exists())
        assertEquals(0, model.comparison.duplicates.sumOf { it.extraBytes })
        shot("21-gedeeld")
    }

    @Test
    fun toegangVragenOverslaanEnKrijgen() = runDesktopComposeUiTest(width = 1280, height = 820) {
        var granted = false
        var afterRestart = false
        fun access() = AccessModel(store, { granted }, { afterRestart })
        fun model(access: AccessModel) = AppModel(
            store,
            CoroutineScope(work + Dispatchers.Main),
            scanner = Scanner(home = base.resolve("mac").slashed()),
            cleaner = Cleaner(store, base.resolve("mac"), bin, runningApps = { emptySet() }),
            findModel = { null },
            access = access,
        )
        var model by mutableStateOf(model(access()))
        var help by mutableStateOf(false)
        val ui = UiState()
        setContent {
            if (help) {
                AccessHelper(File("/Applications/Spacio.app"), false) {}
            } else {
                AppScreen(
                    model,
                    actions,
                    ui,
                    false,
                )
            }
        }
        assertEquals(
            0,
            onAllNodesWithText("Kijk wat er weg kan").fetchSemanticsNodes().size,
            "Eerst de uitleg, dan pas zoeken",
        )
        press("Open de juiste pagina")
        assertEquals("toegang", opened.last())
        assertTrue(model.access.isHelping)
        shot("31-toegang")
        help = true
        shot("32-toegang-hulpvenster")
        help = false
        // Toegang die de draaiende app nog niet merkt, vraagt om opnieuw openen.
        kotlinx.coroutines.runBlocking {
            assertEquals(false, model.access.refresh())
            afterRestart = true
            assertEquals(true, model.access.refresh())
            afterRestart = false
        }
        waitForIdle()

        press("Nu niet")
        waitForIdle()
        onNodeWithText("Kijk wat er weg kan").assertExists()
        // Overslaan geldt ook bij de volgende start, en regelen kan daarna nog steeds.
        runOnIdle { model = model(access()) }
        waitForIdle()
        onNodeWithText("Kijk wat er weg kan").assertExists()
        press("Instellingen")
        onNodeWithText("Regel het in één keer").performScrollTo().performClick()
        waitForIdle()
        onNodeWithText("Open de juiste pagina").assertExists()
        granted = true
        kotlinx.coroutines.runBlocking { assertEquals(false, model.access.refresh()) }
        waitForIdle()
        onNodeWithText("Kijk wat er weg kan").assertExists()

        // Een nieuwe versie zonder toegang vraagt er opnieuw om, met uitleg wat er gebeurd is.
        granted = false
        runOnIdle { model = model(access()) }
        waitForIdle()
        onNodeWithText("Geef Spacio opnieuw toegang").assertExists()
        shot("33-toegang-vervallen")
    }

    /** Een video die blijft hangen: de exacte kopieën staan er al, en Stoppen werkt meteen. */
    @Test
    fun exacteKopieenStaanErVoorGelijkendeVideos() = runDesktopComposeUiTest(width = 1280, height = 820) {
        assumeTrue("Alleen op de Mac", Os.current == Os.Mac)
        val asked = java.util.concurrent.CountDownLatch(1)
        val stuck = object : SimilarVideos.Answer {
            override fun seconds(path: String): Double? {
                asked.countDown()
                while (true) {
                    try {
                        Thread.sleep(60_000)
                    } catch (_: InterruptedException) { }
                }
            }
            override fun frames(path: String): List<Long?>? = null
        }
        lateinit var model: AppModel
        val ui = UiState(Screen.Duplicates)
        runOnIdle {
            model = AppModel(
                store,
                CoroutineScope(work + Dispatchers.Main),
                scanner = Scanner(home = base.resolve("mac").slashed()),
                cleaner = Cleaner(store, base.resolve("mac"), bin, runningApps = { emptySet() }),
                findModel = { null },
                homeFolder = base.resolve("mac").slashed(),
                comparer = { Comparer(it, videos = stuck) },
            )
        }
        setContent { AppScreen(model, actions, ui, false) }
        press("Scannen")
        waitUntil(timeoutMillis = 30_000) { asked.count == 0L && model.comparison.exactDone }
        waitForIdle()
        assertTrue(model.isBusy)
        assertTrue(model.comparison.duplicates.isNotEmpty())
        shot("34-dubbel-tijdens-zoeken")
        press("Stoppen")
        waitUntil(timeoutMillis = 2_000) { !model.isBusy }
        waitForIdle()
        onNodeWithText("Kies overal het voorstel").assertExists()
        assertEquals(false, model.comparison.similarDone)
    }

    /** Van een eerste blik zonder NAS tot kopiëren: de kaart, het voorstel, koppelen en kiezen. */
    @Test
    fun voorstelZonderNasEnDaarnaKoppelen() = runDesktopComposeUiTest(width = 1280, height = 820) {
        val home = base.resolve("mac")
        file("mac/Documents/klant/opname.mov", "gelijk met qsync")
        home.resolve(".Qsync/NAS").createDirectories().resolve("qsNASPairListInfo").writeText(
            """<plist version="1.0"><array><string>$home/Documents/klant</string><string>/werk</string></array></plist>""",
        )
        val share = NasShare("nas.local", "Archief", base.resolve("nas").slashed(), "smb://nas.local/Archief")
        val synced = NasShare(
            "nas.local",
            "werk",
            base.resolve("werk").createDirectory().slashed(),
            "smb://nas.local/werk",
        )
        var connected by mutableStateOf(emptyList<NasShare>())
        val archiver = Archiver(store, bin, storageOf = { base.relativize(it).getName(0).toString() })
        lateinit var model: AppModel
        val ui = UiState()
        runOnIdle {
            model = AppModel(
                store,
                CoroutineScope(work + Dispatchers.Main),
                archiver,
                Scanner(home.slashed(), if (demo != null) Scanner.SMALL_FILE_BYTES else 0),
                cleaner = Cleaner(store, home, bin, runningApps = { emptySet() }),
                findModel = { null },
                homeFolder = home.slashed(),
                nasLink = NasModel(store, home.slashed()) { connected },
            )
            model.changeFilter(ArchiveFilter(minBytes = if (demo != null) 20_000_000 else 1, minAgeDays = 180))
        }
        var dark by mutableStateOf(false)
        setContent { AppScreen(model, actions, ui, dark) }
        // Het scherm vult zich nog en schuift de knop dan omlaag. Een klik op dat moment valt ernaast, dus klik tot het
        // zoeken begint.
        waitUntil(timeoutMillis = 10_000) { model.space.total > 0 }
        waitUntil(timeoutMillis = 10_000) {
            if (!model.isBusy && model.cleaning.result == null) press("Kijk wat er weg kan")
            model.isBusy || model.cleaning.result != null
        }
        await(model)
        // De kaart komt er vanzelf bij, zonder dat er al iets vergeleken is.
        waitUntil(timeoutMillis = 10_000) { model.proposal != null }
        press("Kaart")
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithContentDescription("Kaart van je schijf").fetchSemanticsNodes().isNotEmpty()
        }
        press("Voorstel")
        assertTrue(model.selection.isEmpty())
        assertTrue(model.proposal!!.items.isNotEmpty() && model.proposal!!.items.none { it.file.name == "opname.mov" })
        shot("36-voorstel-zonder-nas")
        onNodeWithContentDescription("bijvoorbeeld 192.168.1.20").performTextInput("nas.local")
        press("Verbind")
        assertEquals("smb://nas.local", opened.last())

        connected = listOf(synced, share)
        mainClock.advanceTimeBy(5_000)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Gebruik deze").fetchSemanticsNodes().isNotEmpty() }
        assertEquals(
            1,
            onAllNodesWithText("Gebruik deze").fetchSemanticsNodes().size,
            "Een map die Qsync gelijk houdt is niet te kiezen",
        )
        shot("37-nas-koppelen")
        press("Gebruik deze")
        waitUntil(timeoutMillis = 10_000) {
            model.settings.folders[Folder.Nas] != null &&
                model.nasLink.reachable == true
        }
        waitForIdle()
        assertTrue(base.resolve("nas/Spacio archive").exists())
        assertTrue(model.scan != null, "De scan blijft staan na het koppelen")
        onNode(hasText("Kies alles", substring = true) and hasClickAction()).performClick()
        onNodeWithText("Exports").performClick()
        mainClock.advanceTimeBy(1_000)
        shot("38-voorstel-gekozen")
        dark = true
        shot("39-donker-voorstel")
        press("Overzicht")
        waitUntil(timeoutMillis = 10_000) {
            onAllNodesWithContentDescription("Kaart van je schijf").fetchSemanticsNodes().isNotEmpty()
        }
        onNodeWithContentDescription("Kaart van je schijf").performScrollTo()
        shot("40-donker-overzicht-kaart")
        dark = false
        press("Voorstel")
        waitForIdle()
        onNode(hasText("Verder met", substring = true) and hasClickAction()).performClick()
        press("Kopieer naar NAS")
        await(model)
        assertTrue(base.resolve("nas/Spacio archive/Movies/Exports/verjaardag-opa-1080p.mp4").exists())
        assertTrue(
            home.resolve("Movies/Exports/verjaardag-opa-1080p.mp4").exists() &&
                model.archive.list.none { it.state == TaskState.Done },
        )

        base.resolve("nas/Spacio archive").toFile().renameTo(base.resolve("weg").toFile())
        press("Voorstel")
        mainClock.advanceTimeBy(5_000)
        waitUntil(timeoutMillis = 10_000) { onAllNodesWithText("Verbind opnieuw").fetchSemanticsNodes().isNotEmpty() }
        shot("41-nas-weg")
        press("Verbind opnieuw")
        assertEquals("smb://nas.local/Archief", opened.last())
    }

    /** Nagemaakte apps, want de apps van de gebruiker horen niet in een test. */
    @Test
    fun appsEnBibliotheek() = runDesktopComposeUiTest(1280, 820) {
        assumeTrue("Alleen op de Mac", Os.current == Os.Mac)
        val home = base.resolve("thuis").createDirectories()
        val now = System.currentTimeMillis()
        fun put(path: String, megabytes: Int, days: Long) = home.resolve(path).also { target ->
            target.parent.createDirectories()
            java.io.RandomAccessFile(target.toFile(), "rw").use { out ->
                repeat(megabytes) {
                    out.write(ByteArray(1_000_000) { 7 })
                }
            }
            Files.setLastModifiedTime(target, FileTime.fromMillis(now - days * DAY_MILLIS))
        }
        fun app(name: String, id: String, megabytes: Int) {
            put("Applications/$name.app/Contents/MacOS/$name", megabytes, 1)
            home.resolve("Applications/$name.app/Contents/Info.plist").writeText(
                "<?xml version=\"1.0\"?><plist version=\"1.0\"><dict><key>CFBundleIdentifier</key><string>$id</string></dict></plist>",
            )
        }
        app("Filmmaker", "nl.film.maker", 24)
        app("Notities", "nl.kladblok.notities", 6)
        app(
            "Muziekstudio",
            "nl.klank.studio",
            18,
        )
        app("Codehulp", "nl.code.hulp", 12)
        app("Kaartlezer", "nl.kaart.lezer", 5)
        put("Library/Application Support/Filmmaker/Projecten/a", 15, 420)
        put("Library/Caches/nl.film.maker/x", 9, 410)
        put("Library/Application Support/Muziekstudio/Klanken/a", 21, 250)
        put(
            "Library/Containers/nl.kladblok.notities/Data/Documents/a",
            3,
            2,
        )
        put("Library/Application Support/Codehulp/CachedData/x", 11, 0)
        put("Library/Caches/nl.weg.oud/x", 13, 600)
        put(
            "Library/Application Support/Raadsel/x",
            4,
            90,
        )
        put("Library/Mail/V10/x", 8, 1)
        put("Library/Group Containers/ABCDEFGHIJ.Samen/x", 6, 4)
        val facts = object : com.incedo.spacio.core.AppFacts {
            override fun lastOpened(apps: List<String>) = emptyMap<String, Long>()
            override fun team(app: String) = "ABCDEFGHIJ".takeIf { "Notities" in app || "Codehulp" in app }
            override fun openPrograms() = listOf("$home/Applications/Codehulp.app/Contents/MacOS/Codehulp")
            override fun registeredIds() = setOf("nl.film.maker")
        }
        lateinit var model: AppModel
        runOnIdle {
            model = AppModel(
                store, CoroutineScope(work + Dispatchers.Main), scanner = Scanner(home.slashed()),
                cleaner = Cleaner(
                    store,
                    home,
                    bin,
                    runningApps = { emptySet() },
                ),
                findModel = { null },
                homeFolder = home.slashed(), nasLink = NasModel(store, home.slashed()) { emptyList() },
                appFinder = com.incedo.spacio.core.AppFinder(home, listOf(home.resolve("Applications")), facts),
                freezer = com.incedo.spacio.core.Freezer(
                    store,
                    Archiver(
                        store,
                        bin,
                        storageOf = { if (it.startsWith(home)) "mac" else it.name },
                        home = home.slashed(),
                        shares = { emptyList() },
                    ),
                    home,
                    bin,
                    facts,
                    listOf(home.resolve("Applications")),
                    openFiles = { emptyList() },
                    serviceFolders = emptyList(),
                ),
            )
        }
        var dark by mutableStateOf(false)
        val ui = UiState()
        setContent { AppScreen(model, actions, ui, dark) }
        press("Apps")
        waitUntil(timeoutMillis = 20_000) { model.apps.result != null && !model.apps.isCounting }
        waitForIdle()
        assertEquals(
            listOf("Filmmaker", "Muziekstudio"),
            model.apps.result!!.apps(com.incedo.spacio.core.AppUse.Rare).map { it.name }.sorted(),
        )
        waitUntil(timeoutMillis = 20_000) { model.apps.limits.size == 5 }
        press("Filmmaker")
        shot("46-apps")

        // Twee apps tegelijk weg, van één ook de gegevens. En weer terug.
        press("Filmmaker")
        onNodeWithContentDescription("Kies Muziekstudio").performClick()
        onNodeWithContentDescription("Kies Kaartlezer").performClick()
        shot("55-apps-gekozen")
        press("Verwijder…")
        onNodeWithContentDescription("Gegevens en instellingen").performClick()
        shot("56-apps-verwijderen")
        assertTrue(home.resolve("Applications/Kaartlezer.app").exists(), "Eerst nog een vraag")
        press("Naar de prullenmand")
        waitUntil(timeoutMillis = 20_000) { !model.isBusy && !model.apps.isCounting && model.apps.deleted.size == 2 }
        for (path in listOf(
            "Applications/Muziekstudio.app",
            "Applications/Kaartlezer.app",
            "Library/Application Support/Muziekstudio",
        )) {
            assertTrue(!home.resolve(path).exists(), path)
        }
        shot("57-apps-verwijderd")
        repeat(2) {
            onAllNodesWithText("Zet terug").onFirst().performClick()
            waitUntil(timeoutMillis = 20_000) {
                !model.isBusy && !model.apps.isCounting &&
                    model.apps.deleted.size == 1 - it
            }
            waitForIdle()
        }
        assertTrue(
            home.resolve("Library/Application Support/Muziekstudio/Klanken/a").exists() && home.resolve(
                "Applications/Kaartlezer.app",
            ).exists(),
        )
        waitUntil(timeoutMillis = 20_000) { model.apps.result!!.apps.size == 5 && model.apps.limits.size == 5 }
        press("Grootste")
        shot("47-apps-grootste")
        press("Bibliotheek")
        press("Onbekend")
        shot("48-bibliotheek")
        dark = true
        shot("49-donker-bibliotheek")
        assertTrue(home.resolve("Library/Caches/nl.weg.oud/x").exists())

        dark = false
        // Zonder back-upmap, want bij apps is het gecontroleerde pakket op de NAS genoeg.
        runOnIdle { model.chooseFolder(Folder.Nas, base.resolve("nas").createDirectories().slashed()) }
        await(model)
        press("Apps, 5")
        press("Minst gebruikt")
        fun ready(text: String) = waitUntil(timeoutMillis = 20_000) {
            !model.isBusy &&
                onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()
        }
        ready("Parkeer op NAS")
        press("Filmmaker")
        waitForIdle()
        onAllNodesWithText("Parkeer op NAS").onFirst().performClick()
        shot("50-parkeren")
        press("Maak pakket")
        ready(if (Os.current == Os.Mac) "Haal van je Mac" else "Haal van je PC")
        assertTrue(home.resolve("Applications/Filmmaker.app").exists(), "Het pakket maken haalt niets weg")
        press(if (Os.current == Os.Mac) "Haal van je Mac" else "Haal van je PC")
        assertTrue(home.resolve("Applications/Filmmaker.app").exists(), "Eerst nog een vraag")
        shot("51-van-mac-halen")
        press(if (Os.current == Os.Mac) "Haal van je Mac" else "Haal van je PC")
        ready("Zet terug")
        waitUntil(timeoutMillis = 20_000) { !model.apps.isCounting }
        waitForIdle()
        assertTrue(
            !home.resolve("Applications/Filmmaker.app").exists() && !home.resolve(
                "Library/Application Support/Filmmaker",
            ).exists(),
        )
        shot("52-geparkeerd")
        press("Zet terug")
        waitUntil(timeoutMillis = 20_000) { !model.isBusy && home.resolve("Applications/Filmmaker.app").exists() }
        assertTrue(home.resolve("Library/Application Support/Filmmaker/Projecten/a").exists())
    }
}
