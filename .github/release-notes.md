First preview of **Deer Client**, a desktop client for the databases you work with. Java is included: there is nothing else to install.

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
