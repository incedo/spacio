# Spacio

A native Mac app that shows where your disk space goes and helps you clean up, even if you know little about how macOS
works. For every item it explains what it is, whether it can go, and how to get it back. Built with Kotlin Multiplatform
and Compose. [Website](https://incedo.github.io/spacio/) · [Nederlandse versie](README.nl.md)

![The Spacio overview, with made-up files](docs/images/overview.jpg)

## What it does

- **Clean up**: packages and build output in projects, AI models, Xcode, Docker, package managers, editors, app caches
  and old git worktrees. A folder only counts as a project's `node_modules` if there is a `package.json` next to it, and
  likewise for every other type.
- **Quiet projects**: git projects nobody touched for three months, with what exists only on this Mac.
- **Disk space**: a map and a list of all folders, with an explanation for well-known ones.
- **Apps**: what each app takes up, including its data in Library. Remove an app, or park it as a checked package on a
  NAS and put it back later.
- **Duplicates**: identical files, photos and videos that look alike, and sharing space without deleting anything.
- **History**: which folders grew most since an earlier scan.
- **Archive**: move files to a NAS, with a check of the copy and of a second copy on another disk.
- **Low disk space**: optionally stays in the menu bar and warns you when less than 10% is free.

## Safety

- Spacio moves your files to the Trash and never empties it. Nothing is selected in advance.
- Every item is checked again right before it moves. If anything changed, or a program is using it, it stays.
- "Identical" means every byte was read. Both files are compared again right before one of them goes.
- Nothing is sent to the internet. Advice comes from fixed rules, or from a local Ollama model if you have one.

`ArchitectureTest` guards the first and last of these rules: it fails when code in a new place starts to move, delete or
connect. `TrustTest` replays the situations in which Spacio must refuse.

## Build and run

You need a Mac with Apple Silicon and JDK 21. Linux and Windows versions are being tested and are not ready for your own
files yet. See [ROADMAP.md](ROADMAP.md).

| Command | What it does |
| --- | --- |
| `./gradlew :app:run` | Starts the app from source |
| `scripts/build-app.sh` | Builds the app, signs it and puts it in `/Applications` |
| `scripts/try.sh` | Starts the built app with made-up files, away from your own |
| `scripts/site-screens.sh` | Makes the pictures for the website in `docs` again, with made-up files |
| `./gradlew :app:packageDeb` | On Linux: makes an installation package. Linux support is still being tested |
| `scripts/check.sh` | Runs every check: style, tests, coverage and a scan for leaked secrets |

Spacio asks for Full Disk Access when it starts. macOS ties that permission to the signature. With an Apple Development
certificate it survives a rebuild. Without one you have to grant it again after every build.

`SPACIO_HOME` makes the app use another home folder, and `SPACIO_DATA_DIR` another place for its own data.

## Languages

Spacio speaks all 24 official languages of the EU. It follows macOS, and you can choose another language in Settings.
Each language is one file, and a missing text falls back to English. Apart from Dutch, no
language has been reviewed by a native speaker yet, so corrections are very welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to improve or add a language.

## How the code is organised

| Part | Contents |
| --- | --- |
| `core/commonMain` | Rules, explanations and advice. Knows nothing about macOS, files or screens |
| `core/jvmMain` | Scanning, comparing, cleaning, archiving, the SQLite index and everything that talks to macOS |
| `app` | One model per part of the app, coordinated by `AppModel`, and one file per screen in `ui` |

Third-party components and their licences are in [THIRD_PARTY_NOTICES.md](THIRD_PARTY_NOTICES.md).

## What comes next

The plans are in [ROADMAP.md](ROADMAP.md).

## Licence

Spacio is available under the [Apache License 2.0](LICENSE).
