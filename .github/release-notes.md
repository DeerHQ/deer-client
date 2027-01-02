Preview of **Deer Client**, a desktop client for the databases you work with. Java is included: there is nothing else to install.

## What changed in 0.1.4

This is the largest update so far: more than 160 requests completed. The highlights:

**Tuning**

- **Measured plans next to the results.** On every engine that can measure a plan, switch it on and each query comes back with its real plan. On PostgreSQL and MySQL this runs the query twice, reads only, and the app says so.
- **Tune a whole group of queries.** See which indexes help the group as a whole, and what each one costs on writes.
- **Try an index on Oracle without other sessions using it.** The app creates an invisible index, compares the plans before and after, and removes it. It asks every time and refuses to run in production.
- **Load tests and workload replay**, memory, resource groups and a health page with history.

**Writing SQL**

- **T-SQL errors marked before you run**, with the line they are on.
- **Two groups of tabs side by side**, two views of one script, session settings for each tab, your own commands and macros.
- **Debugger for Oracle PL/SQL**, guided refactoring and utPLSQL suites.

**Administration**

- **SQL Server:** replication, availability groups, log shipping, policies, service broker queues, ledger tables, encrypted columns and database encryption.
- **Oracle:** instance start and stop, RMAN and point-in-time recovery, network files, ASM, editions, APEX and ORDS.
- **Backup and restore** that finds the missing log, and maintenance plans with backups.

**Data and schema**

- **Full schema scripts:** create if missing, snapshots, a copy of a database to another server, documentation.
- **Compare several tables at once**, editable linked grids, reports with preview and PDF, read-only forms.

> [!WARNING]
> **Most of the new administration windows have not been tried by hand yet**, and several have never run against a real server: Oracle start and stop, the PL/SQL debugger, replication, availability groups, ASM, APEX, cloud services and sign-in with a company identity. Try them on a test server first.

The full list, in Italian, is in the [changelog](https://github.com/DeerHQ/deer-client/blob/main/CHANGELOG.md).

> [!IMPORTANT]
> **This is an MVP, not a finished product.** We are sharing it early so that people can help us test it. Expect bugs, use it on test databases, not in production, and [tell us what you find](https://github.com/DeerHQ/deer-client/issues).

## Which file do I need?

| System | Installer | Portable (no installation) |
| --- | --- | --- |
| **macOS**, Apple silicon | `…-macos-arm64.dmg` | `…-macos-arm64-portable.zip` |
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
- Updates are not signed. `SHA256SUMS` tells you that a file is not damaged, not who published it.
- What has been tried on each system is in `PLATFORM-COMPATIBILITY.md`.

## Known issues

- **MySQL and MariaDB triggers and procedures that contain `END IF`** are cut at that point unless the script sets a delimiter: put `DELIMITER //` on the line before, `//` after the final `END`, then `DELIMITER ;`.

## Disclaimer

Deer Client can change and delete data in the databases you connect to. **Keep a backup, and check every statement before you run it**, above all on production systems and when it was written by the AI assistant.

The software is provided "as is", without warranties of any kind. To the extent permitted by applicable law, its authors and contributors are not liable for any damage arising from its use, including lost or corrupted data. The full terms are in sections 7 and 8 of the [Apache License 2.0](https://github.com/DeerHQ/deer-client/blob/main/LICENSE).
