# Features

Everything Deer Client does, in detail. For a short overview see the [README](../README.md); for how to use each feature, the [user manual](MANUALE_en.md).

- [The essentials](#the-essentials)
- [Beyond DBeaver](#beyond-dbeaver)
- [More screenshots](#more-screenshots)
- [Keyboard shortcuts](#keyboard-shortcuts)
- [Good to know](#good-to-know)

## The essentials

- **Connections** — SQLite, PostgreSQL and H2 with bundled drivers; Oracle, MySQL, MariaDB, SQL Server and DuckDB with a driver downloaded from Maven Central only after you accept its license, and verified with SHA-256. DEV, TEST, UAT and PROD environments with a color; UAT and PROD ask before every change. Read-only connections, folders, import and export without passwords. SSH tunnel (password, private key with passphrase, or the keys in your SSH agent), SOCKS proxy, SSL settings, startup queries, default schema, keep-alive with automatic reconnect, isolation level, and a generic JDBC driver from your own JAR files. A driver manager lists, deletes and downloads drivers again. A connection that is slow to open can be cancelled from the status bar or the navigator, with a connect timeout per connection; optionally every SQL editor gets its own connection and transaction.
- **Passwords in the system store** — macOS Keychain, Secret Service on Linux, Credential Manager on Windows. Never on disk in clear text, never in process arguments where other users could read them, never in logs.
- **Navigator** — schemas, tables, views, procedures and functions, columns, keys and indexes, plus what each database adds: sequences, triggers, packages, synonyms, materialized views. Loaded lazily, on its own connection so it never waits for a running query. Context menus to open data or DDL, generate SELECT/INSERT/UPDATE/DELETE/MERGE and JOINs, export, import CSV and count rows. Multiple selection; create schemas, views, indexes and sequences; rename, drop (with CASCADE) and truncate with the SQL shown first; bookmarks; per-connection filters with wildcards; link with the editor.
- **SQL editor** — syntax highlighting per dialect, autocompletion of schemas, tables, columns and keywords, formatting, find and replace, toggle comment, upper/lower case, named parameters (`:name`, `?`) asked before running, SQL templates expanded with <kbd>Tab</kbd> (`sel`, `ins`, `join`…), several result tabs for a script. For PostgreSQL, Oracle and SQLite the completion reads the query with an ANTLR4 grammar, so it understands nested subqueries, CTEs and their columns, derived tables and procedural blocks. Matching brackets, the failing statement and error position marked in the editor, table hover with columns and Ctrl/⌘-click to open it, script outline, `@set` variables and `${name}`, JOIN completion from foreign keys, go to line, block comments, run in a new tab, from the cursor or as separate tabs, count rows of a query, active schema selector, maximize or hide results, auto-save. PL/SQL blocks, the `/` terminator and PostgreSQL dollar quotes are split correctly.
- **AI assistant (optional)** — generate SQL from a sentence or explain a query, with Anthropic or any OpenAI-compatible server, including a local one. It is off until you configure a provider and a key, which is kept in the system store. You tick the tables whose structure is sent and see the exact text first; rows are sent only if you ask, each time; a generated query lands in the editor and never runs by itself.
- **Execution plans** — `EXPLAIN` and `EXPLAIN ANALYZE`, as a tree and as text; ANALYZE of a statement that changes data is rolled back.
- **Object editor** — properties, columns, keys, indexes and DDL of every object; a data tab with `WHERE` and `ORDER BY`, inline editing, new and deleted rows, *Show SQL* before saving, and saving in one transaction where every `UPDATE`/`DELETE` must touch exactly one row. Clicking a column header sorts on the server. The result of a `SELECT` from a single table can be edited the same way in the SQL editor when its primary key is among the columns. Pages for references, triggers, dependencies, grants, statistics and a diagram of the neighbouring tables; editable source of views, procedures and functions.
- **Table designer** — create or alter tables: columns, types per database, primary key, indexes, foreign keys, comments; the `CREATE`/`ALTER` script is generated in the database's own dialect and shown before it runs.
- **Results** — sorting, quick filter, value panel (text, JSON, XML, hex), record view, *Calculate* panel (count, distinct, sum, average, min, max of the selection), text view, copy as TSV, JSON, Markdown or `INSERT`. Load all rows, filters from the cell menu (=, ≠, <, >, NULL, LIKE, IN), duplicate row, `DEFAULT` values, column metadata, grouping, hidden columns and row numbers, advanced copy and paste, SQL generated from the selection, go to the referenced row, auto-refresh, color rules, images and files in binary values.
- **Export and import** — CSV, TSV, JSON, JSON Lines, Excel (XLSX), SQL `INSERT`, Markdown, HTML and XML, of the loaded rows or of the whole query streamed to disk with progress and cancel; fixed-width text; several tables at once. CSV, XLSX and JSON import with column mapping, type conversion and a report of rejected rows. Copy tables between databases (creating the target), saved tasks you can run again, run a script file, backup and restore with the database's own tools.
- **ER diagrams** — tables, columns and foreign keys of a schema, automatic layout, zoom, search, notes and a hand-made layout saved per schema, export to PNG and SVG.
- **Database tools** — search objects by name across connections (`*` and `?` wildcards), schema compare between two connections with a migration script, server session monitor with cancel and terminate, lock monitor, server dashboard, full-text search in the data, query log.
- **Guard rails** — `DROP`, `TRUNCATE`, and `DELETE` or `UPDATE` without `WHERE` ask for confirmation; read-only connections refuse changes in the client too.
- **Transactions** — auto-commit, manual or smart mode, isolation level, the statements of the open transaction, pending transactions across connections, commit, rollback, and a prompt when you close a connection with an open transaction.
- **History and session** — every query in a searchable history; open editors, window and layout restored on the next start.
- **Plugins and updates** — more databases can be added with external plugins: signed JARs in a folder, loaded only if you trust the signer ([docs/PLUGINS.md](PLUGINS.md)). Updates are checked against a signed manifest and verified before installing; they stay off until a build is configured with a feed and a key.
- **Accessibility** — every control has a name for screen readers, <kbd>F6</kbd> moves between the regions, context menus and the ER diagram work from the keyboard, and both themes meet WCAG 2.1 AA contrast. Checked by automated tests and by a person with VoiceOver on macOS; Narrator and NVDA have not been tried; on Linux JavaFX does not expose the app to screen readers such as Orca: [docs/ACCESSIBILITA.md](ACCESSIBILITA.md).
- **Everywhere** — one codebase for Windows, macOS and Linux, packaged with its own Java runtime; a portable mode that keeps everything in one folder; light and dark theme with its own icon set; Italian, English, Spanish, French, German and Portuguese; command palette (<kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>P</kbd>). Full menus (File, Edit, Navigate, Search, SQL Editor, Database, Window, Help) with recent files, back and forward between tabs, a scripts folder, background tasks, tabbed preferences (editor font, SQL formatting, results), a searchable shortcut list and tips.

## Beyond DBeaver

What DBeaver keeps for its paid editions:

- **Analysis in the grid** — charts with server-side aggregation, pivot tables, column profiles, a map of geometries without any tile service, an editable JSON tree, conditional formatting.
- **Working with data** — filter history and completion, references panel, virtual foreign keys and lookup descriptions, bulk edit, multi-level undo, frozen columns, row and result comparison, find and replace, editors for arrays, enums, UUIDs and intervals.
- **Running SQL safely** — server output, `@include` and `@export`, continue on error, side-by-side or stacked results, row estimates and a proposed limit before running, *Try without saving*, a commit/rollback safety net on UAT and PROD, run N times with statistics, plan comparison.
- **Writing SQL** — semantic analysis and a linter while you type, snippets with placeholders, multiple cursors, Vim mode, code lens with the last run, script diff, favourite queries with parameters.
- **Tools** — visual query builder, data compare with a sync script, reproducible mock data, schema documentation, Markdown notes on databases, schemas, tables and columns shared through the project folder with Git (shown in the navigator, completion, documentation and AI context), an editable ER diagram, Flyway and Liquibase migrations from schema compare.
- **Files and other databases** — query CSV, Parquet, JSON and XLSX files as tables, federated queries across connections on dated local copies, Parquet and DbUnit export, tables pasted from Excel or the web.
- **Connections** — jump hosts, HTTP and SOCKS5 proxies with passwords, network profiles, passwords from 1Password, Vault or a cloud secret manager, imports from DBeaver, DataGrip, pgAdmin, `.pgpass` and `tnsnames.ora`, ClickHouse, Trino, Snowflake and CockroachDB, a master password, an admin `policy.json`, local database discovery.
- **Administration** — users, roles and a privilege matrix, maintenance, partitions, index analysis, slow queries, and a query advisor that reads the plan, explains what is slow, proposes indexes (tried without creating them where `hypopg` is installed) and rewrites shown as a diff.
- **Automation** — dashboards, table growth over time, a database map, join path finder, impact analysis, column lineage through views, procedures and scripts, a scheduler with OS jobs created on confirmation, and a command line ([docs/CLI.md](CLI.md)).
- **AI** — a chat panel with tools that always ask first, `-- @ai` in the editor, fix and describe, local models through Ollama or LM Studio, and a local read-only MCP server for agents such as Claude Code.
- **Interface** — follows the system theme, customizable toolbar and shortcuts, six languages, masked sensitive columns, presentation mode, workspaces, *Search everywhere* (double Shift), last results restored, a guided first run.

## More screenshots

<table>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/home-dark.png"><img src="assets/home-light.png" width="100%" alt="The start page with recent connections, quick actions, recent scripts and shortcuts"></picture><br><b>Start page.</b> Recent connections, scripts and favourites</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/editor-dark.png"><img src="assets/editor-light.png" width="100%" alt="The navigator beside an SQL editor with a join, and ten result rows with the type under each column name"></picture><br><b>Editor and results.</b> Each column shows its type</td>
</tr>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/error-dark.png"><img src="assets/error-light.png" width="100%" alt="An unknown column underlined in the editor, with the message Unknown column: surname"></picture><br><b>Errors before running.</b> Unknown tables and columns are underlined as you type</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/plan-dark.png"><img src="assets/plan-light.png" width="100%" alt="An execution plan as a tree, with its text below"></picture><br><b>Execution plan.</b> A tree, with the text below</td>
</tr>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/filter-dark.png"><img src="assets/filter-light.png" width="100%" alt="The orders table filtered from a cell, with the condition in the WHERE field"></picture><br><b>Filter from a cell.</b> The condition fills <code>WHERE</code> and the data is read again</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/transaction-dark.png"><img src="assets/transaction-light.png" width="100%" alt="The transaction window with the statements of the open transaction"></picture><br><b>Transactions.</b> The commit mode and the statements still open</td>
</tr>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/connection-ssh-dark.png"><img src="assets/connection-ssh-light.png" width="100%" alt="The SSH tab of the connection window"></picture><br><b>Connections.</b> SSH, proxy, SSL, startup queries, custom drivers</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/transfer-dark.png"><img src="assets/transfer-light.png" width="100%" alt="The window that copies tables between databases"></picture><br><b>Copy tables.</b> Between databases, creating what is missing</td>
</tr>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/preferences-dark.png"><img src="assets/preferences-light.png" width="100%" alt="The preferences window"></picture><br><b>Preferences.</b> Editor, formatting, results, scripts</td>
</tr>
<tr>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/ai-insert-dark.png"><img src="assets/ai-insert-light.png" width="100%" alt="A query written by the AI, inserted in the editor with a comment that says where it comes from, and its results"></picture><br><b>A query from the AI.</b> Marked with a comment, and run only by you</td>
<td width="50%" valign="top"><picture><source media="(prefers-color-scheme: dark)" srcset="assets/ai-fix-dark.png"><img src="assets/ai-fix-light.png" width="100%" alt="A failed query with the message no such column: nme, and the correction proposed by the AI as a diff to accept or reject"></picture><br><b>Fix with AI.</b> The correction is a diff to accept or reject</td>
</tr>
</table>

Every image comes from the real app on sample data, except the answers of the AI panel, which come from a local fake model. How they are made is in the [development guide](DEVELOPMENT.md#screenshots-and-video).

## Keyboard shortcuts

<kbd>⌘</kbd> on macOS, <kbd>Ctrl</kbd> on Windows and Linux.

| Keys | Where | Action |
| --- | --- | --- |
| <kbd>⌘</kbd> <kbd>Enter</kbd> | editor | Run the current statement, or the selection |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>Enter</kbd> | editor | Run the whole script |
| <kbd>⌘</kbd> <kbd>Alt</kbd> <kbd>Enter</kbd> | editor | Run the current statement in a new result tab |
| <kbd>Alt</kbd> <kbd>Shift</kbd> <kbd>Enter</kbd> | editor | Run from the cursor to the end |
| <kbd>⌘</kbd> <kbd>E</kbd>, <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>E</kbd> | editor | Execution plan, plan with `ANALYZE` |
| <kbd>Ctrl</kbd> <kbd>Space</kbd> | editor | Autocompletion |
| <kbd>⌘</kbd> <kbd>F</kbd>, <kbd>F3</kbd>, <kbd>Shift</kbd> <kbd>F3</kbd> | editor | Find, find next, find previous |
| <kbd>⌘</kbd> <kbd>L</kbd> | editor | Go to line |
| <kbd>⌘</kbd> <kbd>/</kbd>, <kbd>⌘</kbd> <kbd>Alt</kbd> <kbd>/</kbd> | editor | Line comment, block comment |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>F</kbd> | editor | Format SQL |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>R</kbd>, <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>M</kbd> | editor | Hide or maximize the results |
| <kbd>⌘</kbd> click | editor | Open the table under the mouse |
| <kbd>Tab</kbd> | editor | Expand a template (`sel`, `ins`, `join`…), or indent |
| <kbd>⌘</kbd> <kbd>C</kbd> | results | Copy the selected cells as TSV |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>P</kbd> | everywhere | Command palette |
| <kbd>⌘</kbd> <kbd>T</kbd>, <kbd>⌘</kbd> <kbd>Alt</kbd> <kbd>T</kbd> | everywhere | New SQL script, new SQL console |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>N</kbd> | everywhere | New connection |
| <kbd>⌘</kbd> <kbd>O</kbd>, <kbd>⌘</kbd> <kbd>S</kbd>, <kbd>⌘</kbd> <kbd>Alt</kbd> <kbd>S</kbd> | everywhere | Open, save, save all |
| <kbd>⌘</kbd> <kbd>W</kbd>, <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>W</kbd> | everywhere | Close the tab, close all tabs |
| <kbd>Ctrl</kbd> <kbd>Tab</kbd> | everywhere | Next tab |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>D</kbd> | everywhere | Search objects in the database |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>H</kbd>, <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>L</kbd> | everywhere | Query history, query log |
| <kbd>⌘</kbd> <kbd>B</kbd> | everywhere | Show or hide the navigator |
| <kbd>⌘</kbd> <kbd>,</kbd> | everywhere | Preferences |
| <kbd>⌘</kbd> <kbd>Shift</kbd> <kbd>/</kbd> | everywhere | The full, searchable list of shortcuts |
| Double click | navigator | Open the data of a table or view |

## Good to know

**Which platforms does it run on?**
It is built for Windows, macOS and Linux, x64 and ARM64, but so far it has been verified only on macOS arm64 and Windows x64 (with Smart App Control off). Windows on ARM64 runs the x64 build under emulation, because JavaFX has no native build for it. The current state of each platform and database is in [PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md).

**Why does the system warn me when I open the app?**
The packages are not signed yet, so Gatekeeper and SmartScreen ask for confirmation the first time.

**Which languages does it speak?**
Italian, English, Spanish, French, German and Portuguese (Preferences → Language). Code identifiers and the README are in English; code comments and most other documents are in Italian.

Also worth knowing:

- **Every declared engine has been tested against a real server.** MySQL, MariaDB, PostgreSQL 13–17, SQL Server, Oracle, ClickHouse, Trino and CockroachDB each ran the same suite in a throwaway container (`scripts/live-engine.sh`) covering plugin conformance, navigator, administration, export/import, special-type editors; SQLite, H2 and DuckDB pass the conformance suite on real files. What each engine does not support, and what is still untested there (the UI against those servers, native backup tools, SSL, the lock monitor and the server dashboard), is in [PLATFORM-COMPATIBILITY.md](../PLATFORM-COMPATIBILITY.md#motori-provati-in-container). Snowflake has no container image and is not tested against a real server.
- **Excel files** are written as standard XLSX but have not been opened in Excel itself yet.
- **Schema compare and the table designer** follow each database's `ALTER TABLE` limits: where SQLite or DuckDB cannot change something, the script carries a comment that says so.
- **DuckDB on Intel Macs.** The DuckDB 2.0 driver has no native library for macOS x64: the connection is refused with a message that says so.
