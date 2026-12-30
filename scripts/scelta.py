#!/usr/bin/env python3
"""Che cosa deve provare la CI, a partire dai file che una modifica cambia.

Sulle PR e in coda si compilano e si provano i moduli modificati e chi li
usa. In coda si aggiungono le prove reali essenziali, sul risultato del merge.
Il livello completo ignora la selezione. --esteso conserva le prove della
coda tradizionale per i push diretti e le verifiche manuali.

    scelta.py --livello pull|coda|completo [--base <commit>] [--motori] [--esteso] [--uscita <file>]
"""
import argparse
import json
import os
import pathlib
import re
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

ENGINES = ["mysql", "mariadb", "postgresql-13", "postgresql-14", "postgresql-15", "postgresql-16", "postgresql-17",
           "sqlserver", "oracle", "clickhouse", "trino", "cockroachdb", "h2-server"]
# I motori di ogni driver. Un driver che non è qui non ha un motore da provare.
OF_DRIVER = {
    "drivers:postgresql": ["postgresql-17", "cockroachdb"],
    "drivers:mysql": ["mysql", "mariadb"],
    "drivers:sqlserver": ["sqlserver"],
    "drivers:oracle": ["oracle"],
    "drivers:clickhouse": ["clickhouse"],
    "drivers:trino": ["trino"],
    "drivers:h2": ["h2-server"],
}
# Per il codice comune a tutti i driver bastano due motori di riferimento.
REFERENCE = ["postgresql-17", "mysql"]
COMMON = {"database-api", "database-engine", "driver-manager", "data-transfer", "drivers:live-tests"}

APP = "app-desktop"
# I moduli i cui test chiedono il PostgreSQL di integrazione-postgresql.
INTEGRATION = {"drivers:postgresql"}

# Ciò da cui dipendono tutti i moduli, e la CI stessa.
EVERYTHING = ("settings.gradle.kts", "build.gradle.kts", "gradle.properties", "gradle/", "gradlew", "buildSrc/",
              ".github/workflows/build.yml", ".github/actions/java/", ".github/actions/pacchetti/",
              "scripts/scelta.py", "scripts/lotto.sh", "scripts/finestre-rapide.sh", "scripts/motori-rapidi.py")
# Ciò che non si compila e non si prova.
NOTHING = ("docs/", ".gitignore", ".gitattributes", ".editorconfig", ".github/", ".claude/")
# I file fuori da un modulo che un modulo legge: (inizio del percorso, modulo).
READS = (("LICENSE", APP), ("NOTICE", APP), ("docs/MANUALE", APP), ("docs/assets/", APP),
         ("docs/GLOSSARIO.md", APP), ("THIRD-PARTY-NOTICES.md", APP))
# Gli script che entrano in una prova, e in quale.
SCRIPTS = {
    "scripts/live-engine.sh": "motori",
    "scripts/live-results.py": "motori",
    "scripts/smoke-home.py": "finestra",
    "scripts/app_installata.py": "immagine",
    "docs/negozio.sql": "postgres",
    "scripts/repo_linux.py": "pacchetti",
    "scripts/test_repo_linux.py": "pacchetti",
}
PACKAGING = ("app-desktop/build.gradle.kts", "LICENSE", "NOTICE", "THIRD-PARTY-NOTICES.md",
             "app-desktop/src/packaging/", "app-desktop/src/portable/")


# Ordine in build.yml. Le prove brevi di chiusura e recupero precedono la griglia.
ESSENTIAL = ("cambio-workspace", "chiusura", "transazione-scheda", "riapertura")
# Le prove più costose rimangono in coda quando cambia direttamente la funzione.
# Il confronto è sul percorso relativo, senza distinguere maiuscole e minuscole.
EXTRA = {
    "griglia": r"/grid/|/editor/|/objects/|/sqleditor/|resultsview|griglia|dataeditor|resultset|/cell|/column",
    "salvataggi": r"save|saving|salvat|/session(manager|tabs|store)\.java|/workspacestate|/settings\.java|writebehind|fileturns|/notebookfile|scriptstore|fileutentefinestre",
    "finestre-ferme": r"finestreferme|pannellofermo|processrunner|dashboard|preferencesdialog|simulationprefs|/settings\.java",
    "spazi-fermi": r"/workspace|profile|/spazifermi",
    "export-fermi": r"data-transfer/|export|import|/transfer/",
    "attesa-completamento": r"complet|sql-tools/",
    "assistente-fermo": r"ai-assistant/|/ai/|/mcp/|assist[ae]nt",
    "connessione-in-uso": r"connection|connessioneinuso|navigator|/menu|backup|restore",
    "finestre-sql": r"finestresql|/objects/|/ddl/|/schema/|/sql/|sql-parser/",
    "simulazione-interna": r"simulation/|/simula|localai",
    "bottoni": r"/(i18n|language|locale|button|javafxtexts|messages[_.])|/dialogs?/",
}
SCENARIOS = (*ESSENTIAL, *EXTRA)


def scenarios(changed, extended):
    if extended or any("/filerule/" in path
                       or path.endswith(("/UiSmoke.java", "/UiSmokeMain.java", "/Fx.java"))
                       or path.endswith("/file-sul-thread-grafico.txt") or path == "scripts/smoke-home.py" for path in changed):
        return list(SCENARIOS)
    # Il namespace Java deer/client è comune a tutta l'applicazione.
    paths = [path.replace("/deer/client/", "/") for path in changed if not path.endswith(".md")]
    return [*ESSENTIAL, *(mode for mode, pattern in EXTRA.items()
                           if any(re.search(pattern, path, re.I) for path in paths))]


class Module:
    def __init__(self, name, uses, tests_use):
        self.name = name
        self.folder = name.replace(":", "/") + "/"
        # Chi usa nel programma, e chi usa solo nei suoi test.
        self.uses = uses
        self.tests_use = tests_use


def modules(root=ROOT):
    """I moduli e le loro dipendenze, letti dai file di Gradle."""
    settings = (root / "settings.gradle.kts").read_text(encoding="utf-8")
    listed = re.search(r"^include\((.*?)^\)", settings, re.S | re.M)
    names = re.findall(r'"([^"]+)"', listed[1]) if listed else []
    if not names:
        raise SystemExit("settings.gradle.kts: non trovo i moduli dentro include(…)")
    found = {}
    for name in names:
        build = (root / name.replace(":", "/") / "build.gradle.kts").read_text(encoding="utf-8")
        uses, tests_use = set(), set()
        for line in build.splitlines():
            if line.lstrip().startswith("//") or "project(" not in line:
                continue
            # Anche testFixtures(project(...)) e la dipendenza di benchTest da app-desktop.
            names_used = re.findall(r'project\(":([^"]+)"\)', line)
            if len(names_used) != line.count("project(") or not set(names_used) <= set(names):
                raise SystemExit(f"{name}: dipendenza Gradle non riconosciuta: {line.strip()}")
            target = tests_use if line.lstrip().startswith("test") or "add(bench." in line else uses
            target.update(names_used)
        found[name] = Module(name, uses, tests_use)
    return found


def under(patterns, path):
    return any(path == p or (p.endswith("/") and path.startswith(p)) for p in patterns)


def reached(graph, start):
    """`start` e chi lo usa nel programma, anche di seconda mano."""
    seen, waiting = set(start), list(start)
    while waiting:
        name = waiting.pop()
        for module in graph.values():
            if name in module.uses and module.name not in seen:
                seen.add(module.name)
                waiting.append(module.name)
    return seen


def choose(graph, changed, level, all_engines=False, extended=False):
    """Che cosa provare: un dizionario con le uscite del job «scelta»."""
    everything = level == "completo"
    main, tests, wants = set(), set(), set()
    packaging = tools = False
    for path in changed:
        packaging = packaging or under(PACKAGING, path)
        tools = tools or path.startswith((".github/", "scripts/"))
        if path in SCRIPTS:
            wants.add(SCRIPTS[path])
            continue
        owner = max((m for m in graph.values() if path.startswith(m.folder)), key=lambda m: len(m.folder), default=None)
        reader = next((module for prefix, module in READS if path.startswith(prefix)), None)
        if owner and path.endswith(".md") and not under(PACKAGING, path):
            continue
        if owner:
            (tests if path.startswith(owner.folder + "src/test/") else main).add(owner.name)
        elif reader:
            main.add(reader)
        elif under(EVERYTHING, path):
            everything = True
        elif not (under(NOTHING, path) or path.startswith("scripts/") or path.endswith(".md")):
            print(f"{path}: nessuna regola lo riconosce, si prova tutto", file=sys.stderr)
            everything = True
    if everything:
        main, packaging, tools = set(graph), True, True
        wants |= {"finestra", "postgres", "pacchetti"}
    touched = main | tests
    program = reached(graph, main)

    queue = level != "pull"
    broad = everything or extended
    # Se cambia una libreria vanno provati anche i suoi consumatori di solo test.
    # Un test cambiato da solo non cambia invece il prodotto.
    check = program | tests | {name for name, m in graph.items() if m.tests_use & program}
    tasks = ["build"] if broad and check else [f":{name}:build" for name in sorted(check)]

    engines = set()
    # Una classe modificata si aggiunge ai cinque controlli fissi. Se cambia
    # l'infrastruttura, o se una classe sparisce, non si filtra la suite.
    extra = set()
    full_engines = broad or all_engines or "motori" in wants
    for path in changed:
        if path.startswith("drivers/live-tests/") and not path.endswith(".md"):
            name = pathlib.PurePosixPath(path).name
            if (path.startswith("drivers/live-tests/src/test/java/") and
                    re.fullmatch(r"Live[A-Za-z0-9_]+Test\.java", name) and (ROOT / path).is_file()):
                extra.add(name[:-5])
            else:
                full_engines = True
    if level == "completo" or all_engines:
        engines.update(ENGINES)
    elif queue or broad or "motori" in wants:
        # Motore principale del driver. Le varianti si aggiungono anche di giorno
        # quando è proprio il loro codice a cambiare.
        direct = {name for name in OF_DRIVER if any(p.startswith(graph[name].folder) for p in changed)}
        for name in direct:
            family = OF_DRIVER.get(name, ())
            engines.update(family if extended else family[:1])
        for path in changed:
            if path.startswith("drivers/live-tests/src/"):
                # Le classi specifiche possono saltare ogni test sui due motori di riferimento.
                for prefix, engine in (("LiveSqlServer", "sqlserver"), ("LiveOracle", "oracle")):
                    if pathlib.PurePosixPath(path).name.startswith(prefix):
                        engines.add(engine)
            if path.startswith("drivers/live-tests/engines/"):
                engine = path.split("/")[3]
                if engine in ENGINES:
                    engines.add(engine)
                else:
                    engines.update(REFERENCE)
            if "mariadb" in path.lower() and "drivers:mysql" in direct:
                engines.add("mariadb")
            if "cockroach" in path.lower() and "drivers:postgresql" in direct:
                engines.add("cockroachdb")
        outside = [p for p in changed if not p.startswith("drivers/live-tests/engines/")]
        common = any(p.startswith(graph[name].folder) for name in touched & COMMON for p in outside)
        if everything or "motori" in wants or (common and queue):
            engines.update(REFERENCE)

    image = "immagine" in wants or packaging or any(
        p.endswith(("/Launcher.java", "/StartupArchive.java", "/DeerClientApp.java", "/DirectoryResolver.java",
                    "/build.gradle.kts")) for p in changed)
    window = "finestra" in wants or image or APP in program or APP in tests
    modes = scenarios(changed, broad) if window and queue else []
    # integrazione-postgresql gira se cambiano i suoi test. Per il solo driver o
    # una libreria comune basta il motore di live-engine.sh.
    postgres = ("postgres" in wants or (broad and bool((program | touched) & INTEGRATION))
                or (queue and bool(tests & INTEGRATION)))
    if queue and not postgres and program & INTEGRATION and not engines:
        engines.add("postgresql-17")
    oracle = "oracle" in engines and (full_engines or any(
        p.startswith("drivers/oracle/src/test/") for p in changed))
    packages = queue and (image or (broad and window))
    repository = queue and "pacchetti" in wants
    # Quando servono due o più motori, conviene eseguirli in parallelo
    # fra loro e con il lavoro della finestra.
    quick = (bool(touched or window) and not full_engines and not postgres and not oracle
             and not packages and not repository and len(engines) <= 1)
    return {
        "percorso": "rapido" if quick else "esteso",
        "classi": [] if full_engines else sorted(extra),
        "codice": bool(touched),
        "gradle": tasks,
        "finestra": window,
        # Anche il vecchio workflow sul ramo di base deve capire il primo lotto.
        "finestre": bool(modes),
        "scenari": modes,
        "pacchetti": packages,
        "sessione": level == "completo",
        "installer": queue and packaging,
        "repository": repository,
        "postgres": postgres,
        "oracle": oracle,
        "strumenti": tools,
        "motori": [name for name in ENGINES if name in engines],
        "suite": "completa" if full_engines else "rapida",
    }


def git(*args):
    done = subprocess.run(["git", *args], cwd=ROOT, capture_output=True, text=True, check=False)
    if done.returncode:
        raise SystemExit(f"git {' '.join(args)}: {done.stderr.strip()}")
    return done.stdout


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--livello", choices=("pull", "coda", "completo"), required=True)
    parser.add_argument("--base", help="il commit con cui confrontare HEAD; senza, si prova tutto")
    parser.add_argument("--esteso", action="store_true", help="prove estese per main e per la coda manuale")
    parser.add_argument("--motori", action="store_true", help="tutti i motori, qualunque cosa cambi")
    parser.add_argument("--uscita", help="dove scrivere le righe chiave=valore")
    options = parser.parse_args()
    level = options.livello
    changed = []
    if level != "completo":
        # Senza una base da cui guardare non si sa che cosa cambia.
        known = options.base and subprocess.run(
            ["git", "cat-file", "-e", options.base + "^{commit}"], cwd=ROOT, stderr=subprocess.DEVNULL,
            check=False).returncode == 0
        if known and level == "coda":
            known = subprocess.run(["git", "merge-base", "--is-ancestor", options.base, "HEAD"],
                                   cwd=ROOT, check=False).returncode == 0
        if known:
            # Senza rinomine: un sorgente spostato in docs/ è un sorgente che sparisce.
            changed = git("diff", "--name-only", "--no-renames", "-z", options.base, "HEAD").split("\0")[:-1]
        else:
            print("Non trovo il commit di partenza: si prova tutto.")
            changed = ["build.gradle.kts"]
    choice = choose(modules(), changed, level, options.motori, options.esteso)
    # Le stringhe sono già valori di GITHUB_OUTPUT. Solo gli array vanno
    # letti con fromJSON e i booleani devono comparire in minuscolo.
    lines = [f"{key}={value if isinstance(value, str) else json.dumps(value, separators=(',', ':'))}"
             for key, value in choice.items()]
    if options.uscita:
        with open(options.uscita, "a", encoding="utf-8") as out:
            print(*lines, sep="\n", file=out)
    summary = [f"Livello: {level}. File cambiati: {len(changed)}."]
    summary += [f"- {key}: {', '.join(value) or 'nessuno' if isinstance(value, list) else value if isinstance(value, str) else 'sì' if value else 'no'}"
                for key, value in choice.items()]
    print(*summary, sep="\n")
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as out:
            print(*summary, sep="\n", file=out)


if __name__ == "__main__":
    main()
