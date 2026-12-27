#!/usr/bin/env python3
"""Prepara una cartella per gli scenari della latenza interattiva.

Crea <cartella>/latenza.db (SQLite, vuoto: la tabella dc_latenza la crea la
prova) e <cartella>/home/config/connections.json con una connessione SQLite
e, se è impostata DEER_CLIENT_TEST_ENGINE_URL (come per drivers/live-tests e
scripts/live-engine.sh), una al motore indicato. La password non passa di
qui: la prova la legge da DEER_CLIENT_TEST_ENGINE_PASSWORD e la tiene in
memoria. Poi:

DEER_CLIENT_HOME=<cartella>/home ./gradlew :app-desktop:uiSmoke -PsmokeArgs="perf-latenza sqlite"

Uso: latency-home.py <cartella>. Stampa la cartella home.
"""
import json
import os
import pathlib
import sqlite3
import sys
import urllib.parse

root = pathlib.Path(sys.argv[1] if len(sys.argv) > 1 else "build/latenza").resolve()
(root / "home" / "config").mkdir(parents=True, exist_ok=True)
db = root / "latenza.db"
db.unlink(missing_ok=True)
sqlite3.connect(db).close()


# Come drivers/live-tests (LiveEngine): il container di SQL Server ha un certificato autofirmato.
PROPERTIES = {"sqlserver": {"encrypt": "true", "trustServerCertificate": "true"}}


def connection(cid, name, driver, host="", port=0, database="", user=""):
    return {"id": cid, "name": name, "driverId": driver, "host": host, "port": port, "database": database,
            "user": user, "customUrl": "", "properties": PROPERTIES.get(driver, {}), "environment": "DEV", "folder": "Latenza",
            "readOnly": False, "autoCommit": True, "savePassword": False}


connections = [connection("latenza-sqlite", "Latenza (SQLite)", "sqlite", database=str(db))]
engine = os.environ.get("DEER_CLIENT_TEST_ENGINE", "")
url = os.environ.get("DEER_CLIENT_TEST_ENGINE_URL", "")
if engine and url:
    u = urllib.parse.urlsplit(url)
    if u.password:
        sys.exit("DEER_CLIENT_TEST_ENGINE_URL non deve contenere la password")
    connections.append(connection(f"latenza-{engine}", f"Latenza ({engine})", engine, u.hostname or "",
                                  u.port or 0, u.path.lstrip("/"), urllib.parse.unquote(u.username or "")))
(root / "home" / "config" / "connections.json").write_text(
    json.dumps({"format": 1, "connections": connections}, indent=1), encoding="utf-8")
print(root / "home")
