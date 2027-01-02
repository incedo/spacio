import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import javax.xml.parsers.DocumentBuilderFactory

plugins {
    alias(libs.plugins.kover)
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

val appName = providers.gradleProperty("app.name").get()
val appVersion = providers.gradleProperty("app.version").get()

// macOS toont deze zin als het toegang tot een map vraagt.
val usageKeys =
    listOf("DesktopFolder", "DocumentsFolder", "DownloadsFolder", "NetworkVolumes", "RemovableVolumes").map {
        "NS${it}UsageDescription"
    }
val translations = rootProject.layout.projectDirectory.dir("core/src/jvmMain/resources/translations")

fun usageText(file: File): String {
    val texts = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
    return (0 until texts.length).map { texts.item(it) as org.w3c.dom.Element }.first {
        it.getAttribute("name") ==
            "access.usage"
    }.textContent.replace(
        "%1\$s",
        appName,
    )
}

kotlin {
    jvmToolchain(21)
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(libs.kotlinx.coroutines.swing)

    testImplementation(kotlin("test"))
    @OptIn(org.jetbrains.compose.ExperimentalComposeLibrary::class)
    testImplementation(compose.uiTest)
}

tasks.processResources {
    from("icon/icon.png")
    val properties = mapOf("appName" to appName, "appVersion" to appVersion)
    inputs.properties(properties)
    filesMatching("app.properties") { expand(properties) }
}

/** Zet per taal klaar wat macOS zelf van de app toont. Het bouwscript legt dit vóór het ondertekenen in de app. */
abstract class SystemTexts : DefaultTask() {
    @get:Input abstract val texts: MapProperty<String, String>

    @get:Input abstract val keys: ListProperty<String>

    @get:OutputDirectory abstract val output: DirectoryProperty

    @TaskAction
    fun write() {
        for ((language, text) in texts.get()) {
            val quoted = text.replace("\\", "\\\\").replace("\"", "\\\"")
            val folder = output.get().dir(
                if (language ==
                    "pt"
                ) {
                    "pt_PT.lproj"
                } else {
                    "$language.lproj"
                },
            ).asFile.apply { mkdirs() }
            folder.resolve("InfoPlist.strings").writeText(keys.get().joinToString("") { "\"$it\" = \"$quoted\";\n" })
        }
    }
}

tasks.register<SystemTexts>("systemTexts") {
    texts =
        translations.asFile.listFiles().orEmpty().filter { it.extension == "xml" }.associate {
            it.nameWithoutExtension to
                usageText(
                    it,
                )
        }
    keys = usageKeys
    output = layout.buildDirectory.dir("system-texts")
}

compose.desktop {
    application {
        mainClass = "com.incedo.spacio.app.MainKt"
        // De meegeleverde Java moet dezelfde zijn als waarvoor de code gebouwd is, welke Java er ook standaard op de
        // Mac staat.
        javaHome =
            javaToolchains.launcherFor {
                languageVersion.set(JavaLanguageVersion.of(21))
            }.get().metadata.installationPath.asFile.path
        jvmArgs += "-Dapple.awt.application.appearance=system"
        // Het icoon in de menubalk volgt zo de lichte of donkere balk.
        jvmArgs += "-Dapple.awt.enableTemplateImages=true"
        nativeDistributions {
            // Elk systeem bouwt alleen zijn eigen vorm.
            targetFormats(TargetFormat.Dmg, TargetFormat.Deb, TargetFormat.Msi)
            packageName = appName
            // Niet in de standaardmap: daar kan nog een exemplaar uit draaien, en dat mag niet onder de gebruiker
            // veranderen.
            outputBaseDir.set(layout.buildDirectory.dir("uitvoer"))
            packageVersion = appVersion
            modules("java.net.http", "java.sql", "jdk.unsupported", "jdk.localedata")
            macOS {
                bundleID = "com.incedo.spacio"
                dockName = appName
                infoPlist {
                    extraKeysRawXml = usageKeys.joinToString("") {
                        "<key>$it</key><string>${usageText(
                            translations.file("en.xml").asFile,
                        )}</string>"
                    }
                }
                iconFile.set(project.file("icon/icon.icns"))
            }
            linux {
                packageName = appName.lowercase()
                appCategory = "utils"
                menuGroup = "System;Utility"
                shortcut = true
                iconFile.set(project.file("icon/icon.png"))
            }
            windows {
                // Hieraan herkent Windows een nieuwere versie van dezelfde app, dus dit verandert nooit.
                upgradeUuid = "e4ea2f13-21d1-4b2b-ba15-698c54fef7ff"
                menu = true
                shortcut = true
                perUserInstall = true
                iconFile.set(project.file("icon/icon.ico"))
            }
        }
    }
}

tasks.test {
    // ArchitectureTest leest ook de broncode van core.
    inputs.dir(rootProject.layout.projectDirectory.dir("core/src")).withPathSensitivity(PathSensitivity.RELATIVE)
}
