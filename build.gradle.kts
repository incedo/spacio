plugins {
    base
    alias(libs.plugins.kotlin.multiplatform) apply false
    alias(libs.plugins.kotlin.jvm) apply false
    alias(libs.plugins.compose.multiplatform) apply false
    alias(libs.plugins.compose.compiler) apply false
    alias(libs.plugins.detekt)
    alias(libs.plugins.kover)
}

// Eén controle voor de hele code, ook de tests en de bouwbestanden. Regels en uitzonderingen: config/detekt.yml.
detekt {
    source.setFrom(
        files(
            "app/src",
            "core/src",
            "app/build.gradle.kts",
            "core/build.gradle.kts",
            "build.gradle.kts",
            "settings.gradle.kts",
        ),
    )
    config.setFrom(files("config/detekt.yml"))
    buildUponDefaultConfig = true
    parallel = true
}

dependencies {
    detektPlugins(libs.detekt.ktlint)
    // Eén rapport over hoeveel van de code de tests raken: ./gradlew koverHtmlReport
    kover(project(":core"))
    kover(project(":app"))
}
