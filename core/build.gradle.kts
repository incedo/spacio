plugins {
    alias(libs.plugins.kover)
    alias(libs.plugins.kotlin.multiplatform)
}

kotlin {
    jvmToolchain(21)
    jvm()

    sourceSets {
        commonMain.dependencies {
            api(libs.kotlinx.coroutines.core)
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
            implementation(libs.kotlinx.coroutines.test)
        }
        jvmTest.dependencies {
            implementation(libs.icu4j)
        }
        jvmMain.dependencies {
            implementation(libs.jna)
            implementation(libs.sqlite.jdbc)
            implementation(libs.kotlinx.serialization.json)
        }
    }
}

tasks.withType<Test>().configureEach {
    maxHeapSize = "4g"
    // Elke testklasse heeft eigen tijdelijke mappen, dus ze kunnen naast elkaar. De testschijven zijn wel gedeeld, en één
    // test koppelt er een los.
    maxParallelForks = if (System.getenv("SPACIO_TEST_VOLUMES") == null) 3 else 1
}
