#!/usr/bin/env python3
"""Prepara una cartella per `./gradlew :app-desktop:uiSmoke`.

Crea <cartella>/negozio.db (SQLite, 3 clienti e 1000 ordini) e
<cartella>/home/config/connections.json con una connessione che lo apre.
Poi: DEER_CLIENT_HOME=<cartella>/home ./gradlew :app-desktop:uiSmoke
"""
import json
import pathlib
import sqlite3
import sys

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "build/smoke").resolve()
(root / "home" / "config").mkdir(parents=True, exist_ok=True)
db = root / "negozio.db"
db.unlink(missing_ok=True)
with sqlite3.connect(db) as c:
    c.executescript("""
        CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT NOT NULL, citta TEXT, credito REAL DEFAULT 0);
        CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER REFERENCES clienti(id), importo REAL, creato TEXT);
        CREATE INDEX ordini_cliente ON ordini(cliente_id);
        CREATE VIEW totali AS SELECT c.nome, SUM(o.importo) totale FROM clienti c JOIN ordini o ON o.cliente_id = c.id GROUP BY c.nome;
        INSERT INTO clienti (nome, citta, credito) VALUES ('Ada','Londra',12),('Grace','New York',30),('Alan','Manchester',NULL);
    """)
    c.executemany("INSERT INTO ordini (cliente_id, importo, creato) VALUES (?, ?, ?)",
                  [((i % 3) + 1, i * 1.5, f"2026-01-01T{i % 24:02d}:00") for i in range(1, 1001)])
connection = {
    "id": "smoke-sqlite", "name": "Negozio (SQLite)", "driverId": "sqlite", "host": "", "port": 0,
    "database": str(db), "user": "", "customUrl": "", "properties": {}, "environment": "DEV",
    "folder": "Prove", "readOnly": False, "autoCommit": False, "savePassword": False,
}
(root / "home" / "config" / "connections.json").write_text(
    json.dumps({"format": 1, "connections": [connection]}, indent=1), encoding="utf-8")
print(root / "home")
