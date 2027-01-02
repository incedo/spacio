package com.incedo.spacio.core

import com.incedo.spacio.core.CleanGroup.AiModels
import com.incedo.spacio.core.CleanGroup.AppBuilding
import com.incedo.spacio.core.CleanGroup.Containers
import com.incedo.spacio.core.CleanGroup.Editors
import com.incedo.spacio.core.CleanGroup.Packages
import com.incedo.spacio.core.Safety.Check
import com.incedo.spacio.core.Safety.Safe
import com.incedo.spacio.core.Safety.Tool

/**
 * Een vaste plek waarvan bekend is wat er staat. Met [each] krijgt elke map daarbinnen een eigen regel, op die diepte.
 */
internal class KnownPlace(
    val path: String,
    val group: CleanGroup,
    val title: Message,
    val what: Message,
    val effect: Message,
    val safety: Safety = Safe,
    val comeBack: String? = null,
    val toolCommand: String? = null,
    val app: String? = null,
    val each: Int = 0,
    val name: (String) -> Message = ::plain,
)

private val sharing = setOf("pnpm", "uv", "Bun")

internal val knownPlaces: List<KnownPlace> = knownPlacesOn(Os.current)

internal fun knownPlacesOn(os: Os): List<KnownPlace> = with(KnownPlaces(os)) {
    packages()
    models()
    appBuilding()
    containers()
    editors()
    list
}

private class KnownPlaces(private val os: Os) {
    val list = mutableListOf<KnownPlace>()

    private fun add(place: KnownPlace) = list.add(place)

    /** De plek op dit systeem. Null als het programma er daar niet is, of als niet zeker is wat er staat. */
    private fun on(mac: String?, linux: String?, windows: String?): String? = when (os) {
        Os.Mac -> mac
        Os.Linux -> linux
        Os.Windows -> windows
    }

    private fun packages(path: String?, tool: String, title: Message = plain(tool)) {
        if (path == null) return
        val effect = joined(listOfNotNull(msg("packages.effect"), msg("packages.shared").takeIf { tool in sharing }))!!
        add(KnownPlace(path, Packages, title, msg("packages.what", tool), effect))
    }

    fun packages() {
        packages(on(".npm/_cacache", ".npm/_cacache", "AppData/Local/npm-cache/_cacache"), "npm")
        packages(on(".npm/_npx", ".npm/_npx", "AppData/Local/npm-cache/_npx"), "npx")
        packages(on("Library/Caches/Yarn", ".cache/yarn", "AppData/Local/Yarn/Cache"), "Yarn")
        packages(".bun/install/cache", "Bun")
        packages(on("Library/pnpm/store", ".local/share/pnpm/store", "AppData/Local/pnpm/store"), "pnpm")
        packages(on("Library/Caches/pip", ".cache/pip", "AppData/Local/pip/Cache"), "pip")
        packages(on(".cache/uv", ".cache/uv", "AppData/Local/uv/cache"), "uv")
        packages(on("Library/Caches/pypoetry", ".cache/pypoetry/cache", "AppData/Local/pypoetry/Cache/cache"), "Poetry")
        packages(".cargo/registry/cache", "Cargo")
        packages(".cargo/registry/src", "Cargo", msg("packages.unpacked", "Cargo"))
        packages("go/pkg/mod", "Go", msg("packages.modules", "Go"))
        packages(
            on("Library/Caches/go-build", ".cache/go-build", "AppData/Local/go-build"),
            "Go",
            msg("packages.built", "Go"),
        )
        packages(".gradle/caches", "Gradle")
        packages(".gradle/wrapper/dists", "Gradle", msg("packages.versions", "Gradle"))
        packages(on("Library/Caches/CocoaPods", null, null), "CocoaPods")
        packages(on("Library/Caches/Homebrew", ".cache/Homebrew", null), "Homebrew")
        packages(".pub-cache/hosted", "Flutter", msg("packages.dart"))
        packages(
            on("Library/Caches/ms-playwright", ".cache/ms-playwright", "AppData/Local/ms-playwright"),
            "Playwright",
        )
        packages(".cache/puppeteer", "Puppeteer")
        packages(on("Library/Caches/Cypress", ".cache/Cypress", "AppData/Local/Cypress/Cache"), "Cypress")
        packages(on("Library/Caches/electron", ".cache/electron", "AppData/Local/electron/Cache"), "Electron")
        packages(on("Library/Caches/node-gyp", ".cache/node-gyp", "AppData/Local/node-gyp/Cache"), "node-gyp")
        packages(on(".composer/cache", ".cache/composer", "AppData/Local/Composer"), "Composer")
        if (os != Os.Mac) packages(".nuget/packages", "NuGet")
        add(KnownPlace(".m2/repository", Packages, plain("Maven"), msg("maven.what"), msg("maven.effect"), Check))
        add(
            KnownPlace(
                ".nvm/versions/node",
                Packages,
                plain("Node.js"),
                msg("node.what"),
                msg("node.effect"),
                Check,
                each = 1,
                name = { plain("Node.js $it") },
            ),
        )
        add(KnownPlace(".konan", Packages, plain("Kotlin/Native"), msg("konan.what"), msg("konan.effect")))
    }

    fun models() {
        val again = msg("model.effect")
        add(
            KnownPlace(
                ".lmstudio/models",
                AiModels,
                plain("LM Studio"),
                msg("lmstudio.what"),
                again,
                Check,
                app = "LM Studio",
                each = 2,
            ),
        )
        add(
            KnownPlace(
                ".cache/lm-studio/models",
                AiModels,
                plain("LM Studio"),
                msg("lmstudio.what"),
                again,
                Check,
                app = "LM Studio",
                each = 2,
            ),
        )
        add(
            KnownPlace(
                ".cache/huggingface/hub",
                AiModels,
                plain("Hugging Face"),
                msg("huggingface.what"),
                again,
                Check,
                each = 1,
                name = { plain(it.removePrefix("models--").removePrefix("datasets--").replace("--", "/")) },
            ),
        )
        add(KnownPlace(".cache/whisper", AiModels, plain("Whisper"), msg("whisper.what"), msg("whisper.effect")))
        add(KnownPlace(".cache/torch/hub", AiModels, plain("PyTorch"), msg("torch.what"), msg("torch.effect"), Check))
    }

    fun appBuilding() {
        if (os == Os.Mac) list.addAll(xcodePlaces)
        add(
            KnownPlace(
                ".android/avd",
                AppBuilding,
                msg("emulator.title"),
                msg("emulator.what"),
                msg("emulator.effect"),
                Check,
                app = "Android Studio",
                each = 1,
                name = { msg("emulator.name", it.removeSuffix(".avd").replace('_', ' ')) },
            ),
        )
        add(
            KnownPlace(
                on(
                    "Library/Android/sdk/system-images",
                    "Android/Sdk/system-images",
                    "AppData/Local/Android/Sdk/system-images",
                )!!,
                AppBuilding,
                msg("system_images.title"),
                msg("system_images.what"),
                msg("system_images.effect"),
                Check,
                app = "Android Studio",
            ),
        )
    }

    private fun containers(path: String?, title: String, tool: String = "docker") {
        if (path == null) return
        val command = "$tool system prune"
        add(
            KnownPlace(
                path,
                Containers,
                plain(title),
                msg("docker.what"),
                msg("docker.effect"),
                Tool,
                toolCommand = command,
            ),
        )
    }

    fun containers() {
        containers(
            on(
                "Library/Containers/com.docker.docker/Data/vms/0/data",
                ".docker/desktop/vms/0/data",
                "AppData/Local/Docker/wsl",
            ),
            "Docker Desktop",
        )
        containers(on("Library/Group Containers/HUAQ24HBR6.dev.orbstack/data", null, null), "OrbStack")
        containers(
            on("Library/Application Support/rancher-desktop/lima", ".local/share/rancher-desktop/lima", null),
            "Rancher Desktop",
        )
        containers(on(".colima", ".colima", null), "Colima")
        containers(on(null, ".local/share/containers/storage", null), "Podman", "podman")
    }

    fun editors() {
        for ((folder, app) in listOf(
            "Cursor" to "Cursor",
            "Code" to "Visual Studio Code",
            "Windsurf" to "Windsurf",
            "Antigravity" to "Antigravity",
        )) {
            for ((part, title) in listOf(
                "CachedExtensionVSIXs" to "editor.extensions",
                "CachedData" to "editor.code",
                "Cache" to "editor.cache",
                "Code Cache" to "editor.code_cache",
            )) {
                add(
                    KnownPlace(
                        on("Library/Application Support", ".config", "AppData/Roaming") + "/$folder/$part",
                        Editors,
                        msg(title, app),
                        msg("editor.what", app),
                        msg("editor.effect", app),
                        app = app,
                    ),
                )
            }
        }
        // Op Windows staat hier ook JetBrains Toolbox met de programma's zelf, dus daar blijft deze plek buiten beeld.
        on("Library/Caches/JetBrains", ".cache/JetBrains", null)?.let { path ->
            add(
                KnownPlace(
                    path, Editors, plain("JetBrains"), msg("jetbrains.what"),
                    msg("jetbrains.effect"),
                    Check, app = "JetBrains", each = 1, name = { msg("jetbrains.name", it) },
                ),
            )
        }
        if (os == Os.Mac) {
            add(
                KnownPlace(
                    "Library/Caches/Google/AndroidStudio",
                    Editors,
                    plain("Android Studio"),
                    msg("android_studio.what"),
                    msg("android_studio.effect"),
                    Check,
                    app = "Android Studio",
                ),
            )
        }
    }
}

private val xcodePlaces: List<KnownPlace> get() = buildList {
    add(
        KnownPlace(
            "Library/Developer/Xcode/DerivedData",
            AppBuilding,
            msg("xcode.title"),
            msg("xcode.what"),
            msg("xcode.effect"),
            app = "Xcode",
            each = 1,
            name = { plain("Xcode: " + it.substringBeforeLast('-')) },
        ),
    )
    for (system in listOf("iOS", "watchOS", "tvOS")) {
        add(
            KnownPlace(
                "Library/Developer/Xcode/$system DeviceSupport",
                AppBuilding,
                msg("device_support.title", system),
                msg("device_support.what"),
                msg("device_support.effect"),
                app = "Xcode",
                each = 1,
                name = { msg("device_support.version", system, it) },
            ),
        )
    }
    add(
        KnownPlace(
            "Library/Developer/CoreSimulator/Caches",
            AppBuilding,
            msg("simulator_cache.title"),
            msg("simulator_cache.what"),
            msg("simulator_cache.effect"),
            app = "Simulator",
        ),
    )
    add(
        KnownPlace(
            "Library/Developer/CoreSimulator/Devices",
            AppBuilding,
            msg("simulators.title"),
            msg("simulators.what"),
            msg("simulators.effect"),
            Tool,
            toolCommand = "xcrun simctl delete unavailable",
        ),
    )
    add(
        KnownPlace(
            "Library/Developer/Xcode/Archives",
            AppBuilding,
            msg("xcode_archives.title"),
            msg("xcode_archives.what"),
            msg("xcode_archives.effect"),
            Check,
            app = "Xcode",
        ),
    )
}

/** Een map in een project die altijd opnieuw te maken is, mits het bewijs ernaast staat. */
internal class ProjectRule(
    val folder: String,
    val evidence: (siblings: Set<String>) -> Boolean,
    val title: Message,
    val what: Message,
    val comeBack: (siblings: Set<String>) -> String?,
)

private fun has(vararg names: String): (Set<String>) -> Boolean = { siblings -> names.any { it in siblings } }

internal val projectRules: List<ProjectRule> = buildList {
    add(
        ProjectRule("node_modules", has("package.json"), plain("node_modules"), msg("node_modules.what")) { siblings ->
            when {
                "pnpm-lock.yaml" in siblings -> "pnpm install"
                "yarn.lock" in siblings -> "yarn install"
                "bun.lock" in siblings || "bun.lockb" in siblings -> "bun install"
                else -> "npm install"
            }
        },
    )
    for (folder in listOf(".next", ".nuxt", ".turbo", ".svelte-kit", ".parcel-cache", ".angular", ".expo")) {
        add(ProjectRule(folder, has("package.json"), msg("built.title", folder), msg("built.what")) { "npm run dev" })
    }
    for (folder in listOf(".venv", "venv")) {
        add(
            ProjectRule(folder, { true }, msg("python.title"), msg("python.what")) { siblings ->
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
    add(ProjectRule("target", has("Cargo.toml"), msg("rust.title"), msg("rust.what")) { "cargo build" })
    add(
        ProjectRule("target", has("pom.xml"), msg("build_result", "Maven"), msg("build_result.what", "Maven")) {
            "mvn package"
        },
    )
    val gradle = has("build.gradle", "build.gradle.kts", "settings.gradle", "settings.gradle.kts")
    add(
        ProjectRule("build", gradle, msg("build_result", "Gradle"), msg("build_result.what", "Gradle")) {
            "./gradlew build"
        },
    )
    add(
        ProjectRule(".gradle", gradle, msg("project_cache", "Gradle"), msg("project_cache.what", "Gradle")) {
            "./gradlew build"
        },
    )
    add(
        ProjectRule("build", has("pubspec.yaml"), msg("build_result", "Flutter"), msg("build_result.what", "Flutter")) {
            "flutter build"
        },
    )
    add(
        ProjectRule(".dart_tool", has("pubspec.yaml"), msg("project_cache", "Dart"), msg("project_cache.what", "Dart")) {
            "flutter pub get"
        },
    )
    add(ProjectRule("Pods", has("Podfile"), plain("CocoaPods"), msg("pods.what")) { "pod install" })
    add(
        ProjectRule(".build", has("Package.swift"), msg("build_result", "Swift"), msg("build_result.what", "Swift")) {
            "swift build"
        },
    )
    add(
        ProjectRule(
            "DerivedData",
            { names -> names.any { it.endsWith(".xcodeproj") || it.endsWith(".xcworkspace") } },
            msg("build_result", "Xcode"),
            msg("derived_data.what"),
        ) { null },
    )
}
