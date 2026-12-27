#!/usr/bin/env python3
"""Prepara una cartella per le misure dell'interfaccia (UiPerf).

Crea <cartella>/perf.db (SQLite) con 10.000 tabelle e la tabella `righe` da
1.000.000 di righe, e <cartella>/home/config/connections.json con una
connessione che lo apre. Poi:
DEER_CLIENT_HOME=<cartella>/home ./gradlew :app-desktop:uiSmoke -PsmokeArgs=perf

Uso: perf-home.py <cartella> [tabelle] [righe]. Numeri più piccoli
danno una prova più leggera.
"""
import json
import pathlib
import sqlite3
import sys

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "build/perf").resolve()
tables = int(sys.argv[2]) if len(sys.argv) > 2 else 10_000
rows = int(sys.argv[3]) if len(sys.argv) > 3 else 1_000_000
(root / "home" / "config").mkdir(parents=True, exist_ok=True)
db = root / "perf.db"
db.unlink(missing_ok=True)
with sqlite3.connect(db) as c:
    for i in range(tables):
        c.execute(f"CREATE TABLE t{i:05d} (id INTEGER PRIMARY KEY, nome TEXT, valore REAL)")
    c.execute("CREATE TABLE righe (id INTEGER PRIMARY KEY, nome TEXT, importo REAL, creato TEXT)")
    c.executemany("INSERT INTO righe VALUES (?, ?, ?, ?)",
                  ((i, f"cliente {i % 5000}", (i % 10_000) / 100.0, f"2026-01-{1 + i % 28:02d}")
                   for i in range(1, rows + 1)))
connection = {
    "id": "perf-sqlite", "name": "Prestazioni (SQLite)", "driverId": "sqlite", "host": "", "port": 0,
    "database": str(db), "user": "", "customUrl": "", "properties": {}, "environment": "DEV",
    "folder": "Prove", "readOnly": True, "autoCommit": True, "savePassword": False,
}
(root / "home" / "config" / "connections.json").write_text(
    json.dumps({"format": 1, "connections": [connection]}, indent=1), encoding="utf-8")
print(root / "home")
