package com.incedo.spacio.core

import com.incedo.spacio.core.CleanGroup.AiModels
import com.incedo.spacio.core.CleanGroup.AppBuilding
import com.incedo.spacio.core.CleanGroup.Containers
import com.incedo.spacio.core.CleanGroup.Editors
import com.incedo.spacio.core.CleanGroup.Packages
import com.incedo.spacio.core.Safety.Check
import com.incedo.spacio.core.Safety.Safe
import com.incedo.spacio.core.Safety.Tool

/** Een vaste plek waarvan bekend is wat er staat. Met [each] krijgt elke map daarbinnen een eigen regel, op die diepte. */
internal class KnownPlace(
    val path: String,
    val group: CleanGroup,
    val title: String,
    val what: String,
    val effect: String,
    val safety: Safety = Safe,
    val comeBack: String? = null,
    val toolCommand: String? = null,
    val app: String? = null,
    val each: Int = 0,
    val name: (String) -> String = { it },
)

private const val DOWNLOADS_AGAIN = "Een volgende installatie downloadt dit opnieuw en duurt dus even langer."

private const val SHARED = "Projecten delen bestanden met deze voorraad, dus er komt vaak minder vrij dan hier staat."
private val sharing = setOf("pnpm", "uv", "Bun")

internal val knownPlaces: List<KnownPlace> = buildList {
    fun packages(path: String, title: String, tool: String) =
        add(KnownPlace(path, Packages, title, "Kopieën van pakketten die $tool ooit heeft gedownload.", DOWNLOADS_AGAIN + if (tool in sharing) " $SHARED" else ""))

    packages(".npm/_cacache", "npm", "npm")
    packages(".npm/_npx", "npx", "npx")
    packages("Library/Caches/Yarn", "Yarn", "Yarn")
    packages(".bun/install/cache", "Bun", "Bun")
    packages("Library/pnpm/store", "pnpm", "pnpm")
    packages("Library/Caches/pip", "pip", "pip")
    packages(".cache/uv", "uv", "uv")
    packages("Library/Caches/pypoetry", "Poetry", "Poetry")
    packages(".cargo/registry/cache", "Cargo", "Cargo")
    packages(".cargo/registry/src", "Cargo, uitgepakt", "Cargo")
    packages("go/pkg/mod", "Go-modules", "Go")
    packages("Library/Caches/go-build", "Go, bouwresultaten", "Go")
    packages(".gradle/caches", "Gradle", "Gradle")
    packages(".gradle/wrapper/dists", "Gradle-versies", "Gradle")
    packages("Library/Caches/CocoaPods", "CocoaPods", "CocoaPods")
    packages("Library/Caches/Homebrew", "Homebrew", "Homebrew")
    packages(".pub-cache/hosted", "Dart en Flutter", "Flutter")
    packages("Library/Caches/ms-playwright", "Playwright", "Playwright")
    packages(".cache/puppeteer", "Puppeteer", "Puppeteer")
    packages("Library/Caches/Cypress", "Cypress", "Cypress")
    packages("Library/Caches/electron", "Electron", "Electron")
    packages("Library/Caches/node-gyp", "node-gyp", "node-gyp")
    packages(".composer/cache", "Composer", "Composer")
    add(KnownPlace(".m2/repository", Packages, "Maven", "Bibliotheken voor Java- en Kotlinprojecten.", "Wordt opnieuw gedownload. Bibliotheken die je zelf met 'mvn install' maakte, moet je opnieuw bouwen.", Check))
    add(KnownPlace(".nvm/versions/node", Packages, "Node.js", "Een versie van Node.js die je met nvm installeerde, met de losse hulpmiddelen die daarbij horen.", "Projecten die deze versie gebruiken, starten pas weer na een nieuwe installatie.", Check, each = 1, name = { "Node.js $it" }))
    add(KnownPlace(".konan", Packages, "Kotlin/Native", "Compilers en bibliotheken voor Kotlin-apps op iPhone en Mac.", "Wordt bij de volgende keer bouwen opnieuw gedownload."))

    val again = "Wil je dit model weer gebruiken, dan download je het opnieuw. Een model dat je zelf hebt getraind, komt niet terug."
    add(KnownPlace(".lmstudio/models", AiModels, "LM Studio", "Een AI-model dat je in LM Studio hebt gedownload.", again, Check, app = "LM Studio", each = 2))
    add(KnownPlace(".cache/lm-studio/models", AiModels, "LM Studio", "Een AI-model dat je in LM Studio hebt gedownload.", again, Check, app = "LM Studio", each = 2))
    add(
        KnownPlace(
            ".cache/huggingface/hub", AiModels, "Hugging Face", "Een model of dataset die een Python-programma heeft gedownload.", again, Check, each = 1,
            name = { it.removePrefix("models--").removePrefix("datasets--").replace("--", "/") },
        ),
    )
    add(KnownPlace(".cache/whisper", AiModels, "Whisper", "Modellen die spraak omzetten in tekst.", "Whisper downloadt een model opnieuw zodra je het gebruikt."))
    add(KnownPlace(".cache/torch/hub", AiModels, "PyTorch", "Modellen die PyTorch heeft gedownload.", "Een programma dat ze nodig heeft, downloadt ze opnieuw. Eigen modellen komen niet terug.", Check))

    add(KnownPlace("Library/Developer/Xcode/DerivedData", AppBuilding, "Xcode-bouwbestanden", "Tussenresultaten die Xcode maakt bij het bouwen van een app.", "De eerstvolgende keer bouwen duurt langer.", app = "Xcode", each = 1, name = { "Xcode: " + it.substringBeforeLast('-') }))
    for (system in listOf("iOS", "watchOS", "tvOS")) {
        add(KnownPlace("Library/Developer/Xcode/$system DeviceSupport", AppBuilding, "$system-ondersteuning", "Hulpbestanden om fouten te zoeken op een aangesloten apparaat, per systeemversie.", "Xcode haalt dit opnieuw op als je een apparaat met deze versie aansluit.", app = "Xcode", each = 1, name = { "$system-ondersteuning $it" }))
    }
    add(KnownPlace("Library/Developer/CoreSimulator/Caches", AppBuilding, "Simulatorcache", "Tijdelijke bestanden van nagebootste iPhones en iPads.", "De simulator start de eerste keer langzamer.", app = "Simulator"))
    add(
        KnownPlace(
            "Library/Developer/CoreSimulator/Devices", AppBuilding, "iPhone-simulators", "Nagebootste iPhones en iPads, met de apps en gegevens die je erop zette.",
            "De opdracht haalt alleen simulators weg waarvan de iOS-versie niet meer op je Mac staat.", Tool, toolCommand = "xcrun simctl delete unavailable",
        ),
    )
    add(KnownPlace("Library/Developer/Xcode/Archives", AppBuilding, "Xcode-archieven", "De versies van je apps die je hebt uitgebracht of klaargezet.", "Je kunt crashmeldingen van die versies niet meer lezen. Dit is niet opnieuw te maken.", Check, app = "Xcode"))
    add(KnownPlace(".android/avd", AppBuilding, "Android-emulator", "Een nagebootste Android-telefoon, met de apps en gegevens die je erop zette.", "De telefoon en alles erop is weg. Je kunt in Android Studio een nieuwe maken.", Check, app = "Android Studio", each = 1, name = { "Android-telefoon ${it.removeSuffix(".avd").replace('_', ' ')}" }))
    add(KnownPlace("Library/Android/sdk/system-images", AppBuilding, "Android-systeembeelden", "De Android-versies waarop nagebootste telefoons draaien.", "Nagebootste telefoons starten pas weer als je de versie opnieuw downloadt.", Check, app = "Android Studio"))

    val docker = "Alles wat Docker bewaart: images, containers en gegevens zoals databases."
    val dockerEffect = "Gooi dit bestand niet zelf weg, want dan ben je ook databases kwijt. De opdracht haalt gestopte containers en ongebruikte images weg en vraagt dat eerst nog na."
    add(KnownPlace("Library/Containers/com.docker.docker/Data/vms/0/data", Containers, "Docker Desktop", docker, dockerEffect, Tool, toolCommand = "docker system prune"))
    add(KnownPlace("Library/Group Containers/HUAQ24HBR6.dev.orbstack/data", Containers, "OrbStack", docker, dockerEffect, Tool, toolCommand = "docker system prune"))
    add(KnownPlace("Library/Application Support/rancher-desktop/lima", Containers, "Rancher Desktop", docker, dockerEffect, Tool, toolCommand = "docker system prune"))
    add(KnownPlace(".colima", Containers, "Colima", docker, dockerEffect, Tool, toolCommand = "docker system prune"))

    for ((folder, app) in listOf("Cursor" to "Cursor", "Code" to "Visual Studio Code", "Windsurf" to "Windsurf", "Antigravity" to "Antigravity")) {
        for ((part, title) in listOf("CachedExtensionVSIXs" to "uitbreidingen", "CachedData" to "opgeslagen code", "Cache" to "cache", "Code Cache" to "codecache")) {
            add(KnownPlace("Library/Application Support/$folder/$part", Editors, "$app, $title", "Tijdelijke bestanden van $app. Je instellingen en gesprekken staan ergens anders.", "$app maakt dit opnieuw en start één keer langzamer.", app = app))
        }
    }
    add(KnownPlace("Library/Caches/JetBrains", Editors, "JetBrains", "De index waarmee een JetBrains-programma snel door je code zoekt.", "Het programma bouwt de index opnieuw op. Dat duurt een paar minuten. De lokale geschiedenis van je bestanden verdwijnt ook.", Check, app = "JetBrains", each = 1, name = { "Index van $it" }))
    add(KnownPlace("Library/Caches/Google/AndroidStudio", Editors, "Android Studio", "De index van Android Studio.", "Android Studio bouwt de index opnieuw op.", Check, app = "Android Studio"))
}

/** Een map in een project die altijd opnieuw te maken is, mits het bewijs ernaast staat. */
internal class ProjectRule(
    val folder: String,
    val evidence: (siblings: Set<String>) -> Boolean,
    val title: String,
    val what: String,
    val comeBack: (siblings: Set<String>) -> String?,
)

private fun has(vararg names: String): (Set<String>) -> Boolean = { siblings -> names.any { it in siblings } }

internal val projectRules: List<ProjectRule> = buildList {
    add(
        ProjectRule("node_modules", has("package.json"), "node_modules", "Alle pakketten van anderen waar dit project op draait.") { siblings ->
            when {
                "pnpm-lock.yaml" in siblings -> "pnpm install"
                "yarn.lock" in siblings -> "yarn install"
                "bun.lock" in siblings || "bun.lockb" in siblings -> "bun install"
                else -> "npm install"
            }
        },
    )
    for (folder in listOf(".next", ".nuxt", ".turbo", ".svelte-kit", ".parcel-cache", ".angular", ".expo")) {
        add(ProjectRule(folder, has("package.json"), "bouwresultaat ($folder)", "Tussenresultaten die bij het starten of bouwen vanzelf ontstaan.") { "npm run dev" })
    }
    for (folder in listOf(".venv", "venv")) {
        add(
            ProjectRule(folder, { true }, "Python-pakketten", "Een eigen Python met alle pakketten voor dit project.") { siblings ->
                when {
                    "uv.lock" in siblings -> "uv sync"
                    "poetry.lock" in siblings -> "poetry install"
                    "requirements.txt" in siblings -> "python3 -m venv $folder && $folder/bin/pip install -r requirements.txt"
                    "pyproject.toml" in siblings -> "python3 -m venv $folder && $folder/bin/pip install ."
                    else -> null
                }
            },
        )
    }
    add(ProjectRule("target", has("Cargo.toml"), "Rust-bouwresultaat", "Alles wat Rust heeft gebouwd, ook oude versies.") { "cargo build" })
    add(ProjectRule("target", has("pom.xml"), "Maven-bouwresultaat", "Alles wat Maven heeft gebouwd.") { "mvn package" })
    val gradle = has("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")
    add(ProjectRule("build", gradle, "Gradle-bouwresultaat", "Alles wat Gradle heeft gebouwd.") { "./gradlew build" })
    add(ProjectRule(".gradle", gradle, "Gradle-cache van het project", "Tijdelijke bestanden van Gradle.") { "./gradlew build" })
    add(ProjectRule("build", has("pubspec.yaml"), "Flutter-bouwresultaat", "Alles wat Flutter heeft gebouwd.") { "flutter build" })
    add(ProjectRule(".dart_tool", has("pubspec.yaml"), "Dart-cache van het project", "Tijdelijke bestanden van Dart.") { "flutter pub get" })
    add(ProjectRule("Pods", has("Podfile"), "CocoaPods", "Pakketten van anderen voor een iPhone-app.") { "pod install" })
    add(ProjectRule(".build", has("Package.swift"), "Swift-bouwresultaat", "Alles wat Swift heeft gebouwd.") { "swift build" })
    add(ProjectRule("DerivedData", { names -> names.any { it.endsWith(".xcodeproj") || it.endsWith(".xcworkspace") } }, "Xcode-bouwresultaat", "Tussenresultaten van Xcode.") { null })
}
