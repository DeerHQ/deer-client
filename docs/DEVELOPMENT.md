# Development guide

How to build, test and find your way around Deer Client. Start from [CONTRIBUTING.md](../CONTRIBUTING.md) for the rules of the project.

## Run and package

```sh
./gradlew :app-desktop:run
```

To use a separate settings folder, with a small SQLite database and a connection to it:

```sh
export DEER_CLIENT_HOME=$(python3 scripts/smoke-home.py build/demo)
./gradlew :app-desktop:run
```

```sh
./gradlew :app-desktop:jpackageImage        # the app with its own Java runtime
./gradlew :app-desktop:jpackageInstaller    # dmg on macOS, msi on Windows, deb on Linux
./gradlew :app-desktop:portableArchive      # a zip that keeps its data next to the app
```

The output goes to `app-desktop/build/package/`. Packages are built on the platform they target. Details are in [BUILD.md](../BUILD.md).

## Architecture

```mermaid
flowchart LR
  UI["app-desktop<br/>JavaFX"]
  E["database-engine<br/>sessions, metadata"]
  P["drivers/*<br/>SQLite · PostgreSQL · Oracle · MySQL<br/>SQL Server · H2 · DuckDB · JDBC"]
  PL["platform/*<br/>folders · credential stores"]
  DB[("databases")]
  UI --> E --> P --> DB
  UI --> PL
```

- **Gradle modules** with dependencies in one direction only: the UI knows everything, the engine knows no UI, and nothing outside `drivers/` names a database. The full table is in [ARCHITECTURE.md](../ARCHITECTURE.md).
- **Threads.** The JavaFX thread never waits on a database, a process or the network. Every session has its own thread; the navigator has its own connection and thread.
- **Plugins.** Databases and credential stores are found with `ServiceLoader`; a new database implements `DatabasePlugin` and touches neither the engine nor the UI.
- **Decisions** and their reasons are in [docs/adr](adr/README.md).

## Test

```sh
./gradlew build                     # compile with -Werror and run the tests
./gradlew :app-desktop:uiSmoke      # the real window: a query, a screenshot, the session saved
./gradlew cyclonedxBom              # CycloneDX SBOM
```

Integration tests run against real systems when their variables are set, and are skipped otherwise:

| Variable | Enables |
| --- | --- |
| `DEER_CLIENT_TEST_PG`, `DEER_CLIENT_TEST_PG_PASSWORD` | PostgreSQL: queries, transactions, metadata (database from [docs/negozio.sql](negozio.sql)) |
| `DEER_CLIENT_TEST_KEYCHAIN=1` | the real macOS Keychain |

These variables are inputs of the test tasks, so changing them reruns the tests instead of reusing cached results.

Every text in the interface goes in all six `messages*.properties` files, and a test checks it.

## Project layout

```text
deer-client/
├── app-desktop/          JavaFX app, packaging (jlink, jpackage), UI smoke test
├── core/                 shared types: profiles, secrets, processes, JSON files
├── platform/             platform-api, platform-common, and one module per OS
├── sql-parser/           lexer, script splitter, statement classifier, ANTLR4 grammars for three dialects
├── sql-tools/            autocompletion, formatter, templates
├── data-transfer/        export and import formats: CSV, XLSX, JSON, fixed-width…
├── database-api/         DatabasePlugin SPI, metadata and result types
├── database-engine/      sessions, metadata service, plugin registry, external signed plugins
├── driver-manager/       bundled and downloaded JDBC drivers, verified
├── drivers/              sqlite, postgresql, oracle, mysql (and mariadb), sqlserver, h2, duckdb, clickhouse,
│                         trino, snowflake, mongodb, redis, generic, and live-tests
├── connection-manager/   connections.json and credentials
├── query-history/        history.db
├── ai-assistant/         AI providers over HTTP, prompt builder (no UI)
├── analysis/             key graph, lineage, dashboards, scheduling, data quality
├── simulation/           simulated results in an in-memory SQLite
├── updater/              signed update manifest, verified download and install
├── docs/                 user manual, ADRs, plugin guide, sample database, assets
├── scripts/              sample data for the smoke test, the benchmark, icon generation
└── .github/workflows/    build and tests on Linux
```

## Screenshots and video

The images and the video in the README come from the real app, driven by `UiTour` on an invented shop. A tour opens a window for about a minute and a half and closes it by itself.

```sh
for theme in light dark; do
  export DEER_CLIENT_HOME=$(python3 scripts/tour-home.py build/tour/$theme $theme)
  ./gradlew :app-desktop:uiSmoke -PsmokeArgs=tour \
    -PsmokePng=$PWD/build/tour/$theme/shots -PtourFrames=$PWD/build/tour/$theme/frames
done
```

The video needs Node.js, Chrome and ffmpeg. `monta.mjs` adds captions, camera moves and music to the recording:

```sh
ln -s ../light/shots build/tour/dark/light
node scripts/video/monta.mjs build/tour/dark docs/assets/deer-client.mp4
```

The music is original: `scripts/video/musica.mjs` composes and synthesises it, with no samples and no one else's work, so it has the same license as the project.
