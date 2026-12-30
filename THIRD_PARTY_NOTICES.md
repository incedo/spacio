# Third-party software

Spacio uses the components below. The versions are listed in [gradle/libs.versions.toml](gradle/libs.versions.toml).

## Part of the app

| Component | Licence |
| --- | --- |
| Kotlin standard library, kotlinx.coroutines, kotlinx.serialization, kotlinx-datetime, atomicfu | Apache 2.0 |
| Compose Multiplatform and the AndroidX libraries it builds on | Apache 2.0 |
| Skiko, which contains the Skia graphics library | Apache 2.0, Skia: BSD 3-Clause |
| JNA | Apache 2.0 or LGPL 2.1 or later, used here under Apache 2.0 |
| sqlite-jdbc by Xerial, which contains SQLite | Apache 2.0, SQLite: public domain |
| Java runtime (OpenJDK), only in the packaged app | GPL 2 with Classpath Exception |

The packaged app keeps the licence files of the Java runtime in `Contents/runtime/Contents/Home/legal`.

## Only used to build and test

| Component | Licence |
| --- | --- |
| Gradle, detekt, Kover | Apache 2.0 |
| ktlint | MIT |
| ICU4J | Unicode License |

Spacio starts programs that are part of macOS, and reads what they print. It can talk to a local
[Ollama](https://ollama.com) if you have it. Neither is distributed with Spacio.
