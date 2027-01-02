# Spacio

[English version](README.md)

Mac-app die laat zien waar je schijfruimte blijft en helpt opruimen, ook als je weinig van het systeem weet. Bij elk
onderdeel staat wat het is, of het weg kan en hoe je het terugkrijgt. Gemaakt met Kotlin Multiplatform en Compose.

De naam van de app staat op één plek: `app.name` in `gradle.properties`.

## Wat de app doet

- **Opruimen**: pakketten en bouwresultaten in projecten, AI-modellen, Xcode, Docker, pakketbeheerders, editors,
  caches van apps en oude git-werkkopieën. Een map telt pas als `node_modules` van een project als er ook een
  `package.json` naast staat, en zo voor elk type.
- **Stille projecten**: projecten met git waar al drie maanden niets gebeurde, met wat er alleen op deze Mac staat. De app
  maakt hiervoor geen verbinding en gaat af op het laatste contact dat git zelf had.
- **Schijfruimte**: kaart en lijst van alle mappen, met uitleg bij bekende mappen.
- **Dubbel**: exact gelijke bestanden, foto's en video's die op elkaar lijken, en ruimte delen zonder iets weg te gooien.
- **Bewaarkeuze**: je noemt hoeveel ruimte je wilt, de app zet op volgorde wat daarvoor weg kan.
- **Historie**: welke map sinds de vorige scan het meest groeide.
- **Volle schijf**: als je dat aanzet in Instellingen, blijft de app in de menubalk en waarschuwt hij onder de 10% vrij.
- **Archiveren en Terughalen**: naar een NAS, met controle van de kopie en van een tweede kopie op een andere schijf.

## Veiligheid

- De app verplaatst alleen naar de prullenmand en leegt die nooit. Er staat vooraf niets aangevinkt.
- Vlak voor het verplaatsen controleert de app elk onderdeel opnieuw.
- Exact gelijk betekent dat elke byte gelezen is. Vlak voor het opruimen vergelijkt de app beide bestanden nog een keer byte voor byte.
- Er gaat niets naar internet. Advies komt van een lokaal Ollama-model of van vaste regels.

## Bouwen en starten

Nodig: macOS op Apple Silicon en JDK 21.

- `scripts/build-app.sh` bouwt de app en zet hem als `Spacio.app` in `/Applications`.
- `./gradlew :app:run` start de app zonder te bouwen.
- `scripts/try.sh` start de gebouwde app met nagemaakte bestanden, los van je eigen bestanden.

## Talen

De app spreekt alle 24 officiële talen van de EU. Hij volgt de taal van macOS en je kunt zelf kiezen in Instellingen.

- Elke taal is één bestand in `core/src/jvmMain/resources/translations`, bijvoorbeeld `nl.xml`. In de code staan geen teksten.
- Ontbreekt een tekst in een taal, dan toont de app die in het Engels.
- Een taal toevoegen: kopieer `en.xml` naar de code van de nieuwe taal, vertaal de teksten en zet de code in
  `Translations.languages` in `Translation.kt`. Gebruik de meervoudsvormen die de taal nodig heeft.
- `TranslationTest` controleert of elke taal compleet is. `LanguagesTest` controleert per taal op 24 schermen of de teksten passen.
- Noem de prullenmand en "Zet terug" zoals de Finder dat in die taal doet. Heeft macOS de taal niet, laat dan "Put Back" staan
  met de vertaling erachter.

Nog niet nagelezen door iemand met die taal als moedertaal: Bulgaars, Deens, Duits, Engels, Ests, Fins, Frans, Grieks,
Hongaars, Iers, Italiaans, Kroatisch, Lets, Litouws, Maltees, Pools, Portugees, Roemeens, Sloveens, Slowaaks, Spaans,
Tsjechisch en Zweeds. Verbeteringen zijn welkom, vooral voor Iers en Maltees.

## Testen

- `./gradlew :app:packageDeb` maakt op Linux een installatiepakket. Linux wordt nog getest.
- `scripts/check.sh` doet alle controles: stijl, tests, hoeveel van de code de tests raken en een zoektocht naar sleutels.
- `./gradlew :core:jvmTest :app:test` draait alle tests op tijdelijke bestanden.
- `scripts/test-volumes.sh` test archiveren en een verbroken verbinding op drie tijdelijke schijfkopieën.
- `scripts/screens.sh` klikt alle schermen door en zet schermafdrukken in `testbestanden/beelden`.
- `python3 scripts/speed-files.py <map>` maakt 16 GB aan bestanden voor de snelheidsmeting.
- `SPACIO_SPEED=<map> ./gradlew :core:jvmTest --tests '*SpeedTest' -i` meet de snelheid op die map, zonder iets te wijzigen.

De test met video's maakt die met ffmpeg en slaat zichzelf over als dat ontbreekt. De app zelf heeft ffmpeg niet nodig.

`SPACIO_DATA_DIR` wijst een andere plek aan voor de index dan `~/Library/Application Support/com.incedo.spacio`.
`SPACIO_HOME` laat de app een nagebootste thuismap gebruiken.

## Opbouw

- `core/commonMain`: regels, tegels, uitleg en advies, zonder iets van macOS.
- `core/jvmMain`: scannen, vergelijken, opruimen, archiveren, de SQLite-index en de koppelingen met macOS en Ollama.
  Een nieuw soort opruimbare map toevoegen kan in `CleanupCatalog.kt`.
- `app`: één model per onderdeel van de app met `AppModel` als verbinding daartussen, en één bestand per scherm in `ui`.

## Vertrouwen

De app weigert in deze gevallen, en `TrustTest` bootst ze na:

- Een programma houdt een bestand open of draait in de map van het project.
- Nergens staat welke versies van pakketten terugkomen. Dan is het nooit "Veilig weg".
- Een bestand staat alleen in iCloud, of Documenten en Bureaublad lopen gelijk met iCloud.
- De app kan niet bewaren wat hij opruimde, bijvoorbeeld op een volle schijf. Dan gaat het onderdeel meteen terug.
- Mappen die macOS niet laat lezen, meldt de app in Opruimen.
- Een bestand dat 30 seconden geen antwoord geeft, slaat de app over. Het staat dan bij "Zelf beoordelen".

## Toegang tot de schijf

De app vraagt bij de start om Volledige schijftoegang en opent de juiste pagina. Een app kan dat niet zelf aanzetten.
macOS koppelt de toegang aan de handtekening. `scripts/build-app.sh` ondertekent met het Apple Development-certificaat op deze Mac,
zodat die bij een nieuwe build blijft staan. Zonder certificaat vervalt de toegang bij elke build.

## Licentie

Spacio valt onder de [Apache-licentie 2.0](LICENSE).
