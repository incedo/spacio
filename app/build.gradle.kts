import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
}

val appName = providers.gradleProperty("app.name").get()
val appVersion = providers.gradleProperty("app.version").get()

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

compose.desktop {
    application {
        mainClass = "com.incedo.spacio.app.MainKt"
        // De meegeleverde Java moet dezelfde zijn als waarvoor de code gebouwd is, welke Java er ook standaard op de Mac staat.
        javaHome = javaToolchains.launcherFor { languageVersion.set(JavaLanguageVersion.of(21)) }.get().metadata.installationPath.asFile.path
        jvmArgs += "-Dapple.awt.application.appearance=system"
        // Het icoon in de menubalk volgt zo de lichte of donkere balk.
        jvmArgs += "-Dapple.awt.enableTemplateImages=true"
        nativeDistributions {
            targetFormats(TargetFormat.Dmg)
            packageName = appName
            // Niet in de standaardmap: daar kan nog een exemplaar uit draaien, en dat mag niet onder de gebruiker veranderen.
            outputBaseDir.set(layout.buildDirectory.dir("uitvoer"))
            packageVersion = appVersion
            modules("java.net.http", "java.sql", "jdk.unsupported", "jdk.localedata")
            macOS {
                bundleID = "com.incedo.spacio"
                dockName = appName
                infoPlist {
                    extraKeysRawXml = listOf("Desktop", "Documents", "Downloads", "NetworkVolumes", "RemovableVolumes").joinToString("") {
                        val key = if (it.endsWith("Volumes")) "NS${it}UsageDescription" else "NS${it}FolderUsageDescription"
                        "<key>$key</key><string>$appName kijkt hier hoeveel ruimte je bestanden innemen. Er verandert niets zonder jouw akkoord.</string>"
                    }
                }
                iconFile.set(project.file("icon/icon.icns"))
            }
        }
    }
}
