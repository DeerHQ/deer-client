Preview of **Deer Client**, a desktop client for the databases you work with. Java is included: there is nothing else to install.

## What changed in 0.1.2

This version is all about fixes, several hundred of them. If you use 0.1.0 or 0.1.1, please update.

- **Safer saves.** Before saving, the grid rereads the rows and asks if someone else changed them. A failed export no longer damages the previous file, and a backup asks before replacing one.
- **Data grid.** Duplicated rows keep empty LOBs, JSON and intervals. Columns with the same name stay separate. "Load more rows" works with more kinds of keys and filters.
- **SQL editor and scripts.** Fewer false errors on PostgreSQL, Oracle and SQLite, and more precise completion. MySQL and MariaDB scripts understand `DELIMITER`, and a `CALL` shows all its results.
- **Closing and restoring.** On exit you can save changes left in the grids. After a crash, your latest edits come back too.
- **Schema and data comparison, ER diagrams, lineage.** Scripts create keys in the right order and warn before a change that can lose data.
- **Import, export and scheduling.** CSV files that are not UTF-8 open with the encoding you choose. Schedules stay correct when the clocks change.
- **Linux.** Emoji are now displayed.

The full list, in Italian, is in the [changelog](https://github.com/DeerHQ/deer-client/blob/main/CHANGELOG.md).

> [!IMPORTANT]
> **This is an MVP, not a finished product.** We are sharing it early so that people can help us test it. Expect bugs, use it on test databases, not in production, and [tell us what you find](https://github.com/DeerHQ/deer-client/issues).

## Which file do I need?

| System | Installer | Portable (no installation) |
| --- | --- | --- |
| **macOS**, Apple silicon | `…-macos-arm64.dmg` | `…-macos-arm64-portable.zip` |
| **macOS**, Intel | `…-macos-x64.dmg` | `…-macos-x64-portable.zip` |
| **Windows** x64 | `…-windows-x64.msi` | `…-windows-x64-portable.zip` |
| **Linux** x64 | `…-linux-x64.deb` or `.rpm` | `…-linux-x64-portable.zip` |
| **Linux** arm64 | `…-linux-arm64.deb` or `.rpm` | `…-linux-arm64-portable.zip` |

## Before you open it

These packages are **not signed** with an Apple or Microsoft certificate, so the system may warn you or block the app. Check the file against `SHA256SUMS` first.

- **macOS** — if the app is blocked, allow it in System Settings › Privacy & Security.
- **Windows** — SmartScreen may show a warning. With Smart App Control on, the app does not start.
- **Linux** — GTK 3 is required. The `.deb` targets Ubuntu 24.04 or later.

## Good to know

- This is a preview: keep a backup of the data you work on.
- DuckDB is not available on Intel Macs.
- What has been tried on each system is in `PLATFORM-COMPATIBILITY.md`.

## Known issues

- **MySQL and MariaDB triggers and procedures that contain `END IF`** are cut at that point unless the script sets a delimiter: put `DELIMITER //` on the line before, `//` after the final `END`, then `DELIMITER ;`.

## Disclaimer

Deer Client can change and delete data in the databases you connect to. **Keep a backup, and check every statement before you run it**, above all on production systems and when it was written by the AI assistant.

The software is provided "as is", without warranties of any kind. To the extent permitted by applicable law, its authors and contributors are not liable for any damage arising from its use, including lost or corrupted data. The full terms are in sections 7 and 8 of the [Apache License 2.0](https://github.com/DeerHQ/deer-client/blob/main/LICENSE).
