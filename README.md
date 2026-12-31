<div align="center">

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/mark-dark.svg"><img src="docs/assets/mark-light.svg" width="130" alt="A deer rising out of a database cylinder"></picture>

# Deer Client

**A calm desktop client for the databases you work with.**<br>
Write SQL, explore data and change it safely, on macOS, Windows and Linux.

[![License: Apache 2.0](https://img.shields.io/badge/license-Apache%202.0-f26b21)](LICENSE)
![Status: MVP](https://img.shields.io/badge/status-MVP-6e7781)
![Java 25](https://img.shields.io/badge/Java-25-6e7781)

[Features](#what-you-can-do) · [Databases](#databases) · [Download](#download) · [User manual](docs/MANUALE_en.md) · [Contributing](#contributing)

<a href="docs/assets/deer-client.mp4"><img src="docs/assets/deer-client.gif" width="100%" alt="Deer Client in use: a query typed with completion, run, then a question to the AI assistant and its query run from the editor"></a>

<a href="docs/assets/deer-client.mp4"><b>▶ Watch the full video, with music (1:26)</b></a>

</div>

Deer Client is an open source desktop app for people who work with databases every day. It connects to SQLite, PostgreSQL, MySQL, Oracle, SQL Server and [many others](#databases), and covers the whole job: browse the schema, write and run SQL, edit rows, compare, export and administer.

It keeps you in control. You can review the SQL of your changes before saving them, production connections look different from the others, passwords live in your system's keychain, and there is no telemetry.

> [!IMPORTANT]
> **Deer Client is an MVP, not a finished product.** We are sharing it early so that people can help us test it. Expect bugs and missing pieces, and use it on test databases, not in production. See the [known issues](#known-issues), and [tell us what you find](https://github.com/DeerHQ/deer-client/issues).

> [!NOTE]
> The current preview, 0.1.3, is ready to [download](#download). Version 0.1.0 was verified by hand on macOS (Apple silicon) and Windows x64. The 0.1.3 packages have been installed or opened automatically on each system, not used by hand yet.

## What you can do

### Write SQL that knows your schema

Tables, columns and joins complete as you type, and mistakes are underlined before you run. Formatting, snippets, parameters, multiple cursors, Vim mode and execution plans are built in.

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/completion-dark.png"><img src="docs/assets/completion-light.png" width="100%" alt="The completion list under the cursor, with the columns of the orders table and their types"></picture>

### Explore and edit data

Filter from a cell, sort, group, pivot, chart and colour the rows that matter. Edit in place, review the SQL, then save everything in one transaction.

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/grid-dark.png"><img src="docs/assets/grid-light.png" width="100%" alt="The orders table with row numbers, larger amounts in green and the rows grouped by status in a side panel"></picture>

### Follow the relationships

See every row that points to the one you selected, and jump to it. Add virtual foreign keys where the database has none.

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/references-dark.png"><img src="docs/assets/references-light.png" width="100%" alt="The customers table with a side panel listing the 82 orders of the selected customer"></picture>

### See the whole schema

ER diagrams with automatic layout, notes and export. Compare two schemas and get the migration script.

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/er-dark.png"><img src="docs/assets/er-light.png" width="100%" alt="An ER diagram of five linked tables with a note below"></picture>

### Work safely in production

UAT and PROD connections ask before every change. `DROP`, `TRUNCATE`, and `DELETE` or `UPDATE` without `WHERE` always need a confirmation, and read-only connections refuse changes.

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/prod-dark.png"><img src="docs/assets/prod-light.png" width="100%" alt="An SQL editor on a production connection, with a red stripe and a PROD chip"></picture>

### Use AI on your terms

Ask in plain words and get a query, have one explained, or let it fix the one that just failed. It works with Anthropic, any OpenAI-compatible service or a local model. It is off until you set it up, you see what is sent, and generated SQL never runs by itself: you insert it, review it and run it.

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/ai-dark.png"><img src="docs/assets/ai-light.png" width="100%" alt="The AI panel answering a question with a query and the buttons Insert into editor and Copy"></picture>

When a query fails, **Fix with AI** shows the correction as a diff to accept or reject:

<picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/ai-fix-dark.png"><img src="docs/assets/ai-fix-light.png" width="100%" alt="A failed query with the message no such column: nme, and the correction proposed by the AI as a diff to accept or reject"></picture>

### And also

<table>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/chart-dark.png"><img src="docs/assets/chart-light.png" width="100%" alt="Query results with a bar chart of the total for each customer"></picture><br><b>Charts</b> beside the rows they come from</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/dashboard-dark.png"><img src="docs/assets/dashboard-light.png" width="100%" alt="A dashboard with a number, a gauge, a pie chart, a bar chart and a table"></picture><br><b>Dashboards</b> built from your own queries</td>
</tr>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/builder-dark.png"><img src="docs/assets/builder-light.png" width="100%" alt="The visual query builder with two joined tables and the SQL it generates"></picture><br><b>Visual query builder</b>, with joins taken from the keys</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="docs/assets/search-dark.png"><img src="docs/assets/search-light.png" width="100%" alt="The Search everywhere window with tables, favourite queries and history that match customers"></picture><br><b>Search everywhere</b>, with double <kbd>Shift</kbd></td>
</tr>
</table>

Import and export, SSH tunnels, transactions, backup, user administration, a scheduler, a command line, light and dark themes, six languages: the [full feature list](docs/FEATURES.md) has everything, with more screenshots and the keyboard shortcuts.

## Databases

| | Driver | Tested against |
| --- | --- | --- |
| **SQLite**, **H2** | included | real files |
| **PostgreSQL** | included | servers 13 to 17 |
| **CockroachDB** | included | a real server |
| **DuckDB** | downloaded when you accept its license | real files |
| **MySQL**, **MariaDB**, **SQL Server**, **Oracle** | downloaded when you accept its license | real servers |
| **ClickHouse**, **Trino** | downloaded when you accept its license | real servers, with fewer features |
| **Snowflake** | downloaded when you accept its license | not tested on a real server |
| **MongoDB**, **Redis** | included | tests run on request |
| **Any other JDBC database** | your own JAR | |

What each one supports, and what has not been tested, is in [PLATFORM-COMPATIBILITY.md](PLATFORM-COMPATIBILITY.md).

## Download

Java is included: there is nothing else to install. All the files are on the [0.1.3 release page](https://github.com/DeerHQ/deer-client/releases/tag/v0.1.3).

| System | Installer | Portable |
| --- | --- | --- |
| **macOS**, Apple silicon | [`.dmg`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-macos-arm64.dmg) | [`.zip`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-macos-arm64-portable.zip) |
| **Windows** x64 | [`.msi`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-windows-x64.msi) | [`.zip`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-windows-x64-portable.zip) |
| **Linux** x64 | [`.deb`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-linux-x64.deb) or [`.rpm`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-linux-x64.rpm) | [`.zip`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-linux-x64-portable.zip) |
| **Linux** arm64 | [`.deb`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-linux-arm64.deb) or [`.rpm`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-linux-arm64.rpm) | [`.zip`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/deer-client-0.1.3-linux-arm64-portable.zip) |

The packages are not signed yet, so macOS and Windows may warn you or block the app the first time. Check your file against [`SHA256SUMS`](https://github.com/DeerHQ/deer-client/releases/download/v0.1.3/SHA256SUMS), then allow it: on macOS in System Settings › Privacy & Security. Linux needs GTK 3, and the `.deb` targets Ubuntu 24.04 or later.

To look around without a database of your own, choose **Try the sample database** on the start page.

## Build from source

You need a **JDK 25**, for example [Temurin](https://adoptium.net) or Homebrew's `openjdk@25`. If Gradle does not find it, set `JAVA_HOME`.

```sh
git clone https://github.com/DeerHQ/deer-client.git
cd deer-client
./gradlew :app-desktop:run
```

To build an installer for the system you are on:

```sh
./gradlew :app-desktop:jpackageInstaller
```

The result is in `app-desktop/build/package/`. More in [BUILD.md](BUILD.md) and [INSTALLATION.md](INSTALLATION.md).

## Documentation

- **[User manual](docs/MANUALE_en.md)**, also in [Italian](docs/MANUALE.md), [German](docs/MANUALE_de.md), [Spanish](docs/MANUALE_es.md), [French](docs/MANUALE_fr.md) and [Portuguese](docs/MANUALE_pt.md)
- **[Features, screenshots and shortcuts](docs/FEATURES.md)**
- **[Development guide](docs/DEVELOPMENT.md)** and [architecture](ARCHITECTURE.md)
- **[Command line](docs/CLI.md)** and [plugins](docs/PLUGINS.md)
- **[Privacy](PRIVACY.md)**, [security](SECURITY.md) and [accessibility](docs/ACCESSIBILITA.md)
- **[Roadmap](ROADMAP.md)** and [changelog](CHANGELOG.md)

Most documents other than the manual are in Italian.

## Contributing

Issues and pull requests are welcome. [CONTRIBUTING.md](CONTRIBUTING.md) explains how to pick an issue and what to run before you open a pull request; the [development guide](docs/DEVELOPMENT.md) explains how the project is built. Please report security problems privately, as described in [SECURITY.md](SECURITY.md).

## Known issues

- **Version 0.1.0 only: blank lines end a statement.** In `DELETE FROM orders`, a blank line, then `WHERE id = 1`, version 0.1.0 sees two statements, and the first one has no `WHERE`. This is fixed in 0.1.1: if you still use 0.1.0, please update.
- **MySQL and MariaDB triggers and procedures that contain `END IF`** are cut at that point. Put a `DELIMITER //` line before them, as in the `mysql` client: from 0.1.2 the editor understands it.

Found something else? [Open an issue](https://github.com/DeerHQ/deer-client/issues) with your system, your database and the steps to repeat it. Leave out passwords and real data. For a security problem, follow [SECURITY.md](SECURITY.md) instead.

## Disclaimer

Deer Client can change and delete data in the databases you connect to. **Keep a backup, and check every statement before you run it**, above all on production systems and when it was written by the AI assistant.

The software is provided "as is", without warranties of any kind. To the extent permitted by applicable law, its authors and contributors are not liable for any damage arising from its use, including lost or corrupted data. The full terms are in sections 7 and 8 of the [Apache License 2.0](LICENSE).

## License

[Apache License 2.0](LICENSE). Third-party components keep their own licenses, listed in [THIRD-PARTY-NOTICES.md](THIRD-PARTY-NOTICES.md). The project's names are covered by the [trademark policy](TRADEMARK_POLICY.md).
