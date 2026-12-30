# Contributing to Spacio

Thank you for helping. Bug reports, translations and code are all welcome.

## Reporting a bug

Tell us what you did, what you expected and what happened, with your macOS version and the version of Spacio. Check
screenshots and paths for private information before you post them. If Spacio removed or changed something it should not
have, follow [SECURITY.md](SECURITY.md) instead.

## Changing code

1. Discuss a large change in an issue first.
2. Run `scripts/check.sh` before you open a pull request. It must pass.
3. Run `./gradlew detekt --auto-correct` to fix formatting.
4. Add a test for what you change. Tests only use temporary files, never the real home folder, Trash or NAS.

Comments, test names and commit messages in this project are in Dutch. English is fine in contributions.

### Rules that protect people's files

- User files only go to the Trash, through `Store.moveToTrash`, so they can be put back.
- Check again right before moving. Time passes between looking and acting.
- When in doubt, refuse and explain why with a `CheckFailed`.
- Follow no links out of the folder you are working in.
- Give every call to macOS a time limit. Use `Command` for programs.
- Make no internet connections.

If `ArchitectureTest` fails, explain in your pull request why the new place needs to move, delete, start or connect.

### Adding something that can be cleaned up

Known folders and project types are in `CleanupCatalog.kt`. Mark something as safe only if it comes back by itself or with
one command, and say which command.

## Improving or adding a language

- Each language is one file in `core/src/jvmMain/resources/translations`, such as `de.xml`. There are no texts in the code.
- To add one, copy `en.xml`, translate it, and add its code to `Translations.languages` in `Translation.kt`.
- Use the plural forms your language needs. `PluralRules.kt` lists them.
- For the Trash and "Put Back", use the words the Finder uses in your language. If macOS does not have your language, keep
  "Put Back" and add the translation after it.
- `TranslationTest` checks that a language is complete. `LanguagesTest` checks that the texts fit on every screen.

Not yet reviewed by a native speaker: every language except Dutch. Irish and Maltese need it most. Tell us in your pull
request if you are a native speaker, so we can update this list.

## Licence

Spacio is available under the [Apache License 2.0](LICENSE). By contributing, you agree that your contribution falls under
the same licence.
