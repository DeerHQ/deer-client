#!/usr/bin/env python3
"""Banco di prova delle prestazioni di deer client.

Prepara i dati, lancia N volte le misure dell'interfaccia vera
(`:app-desktop:uiSmoke -PsmokeArgs=perf`, una JVM nuova per prova) e una volta
quelle senza finestra (`:app-desktop:bench`, N prove nella stessa JVM), poi
scrive un rapporto JSON e Markdown con mediana e p95 di ogni misura, la
macchina, il sistema, il JDK e la versione. Con --confronta controlla le
mediane contro un file di base e finisce con codice 1 se una misura peggiora
oltre la soglia.

Uso:
  python3 -I scripts/bench.py                       # completo: 1 GB di CSV, 5 prove
  python3 -I scripts/bench.py --profilo ci          # leggero, come in CI
  python3 -I scripts/bench.py --profilo ci --confronta scripts/bench-base.json --chiave linux-x64-ci
  python3 -I scripts/bench.py --base-da build/bench/bench.json --chiave linux-x64-ci \\
      --confronta scripts/bench-base.json           # scrive la base da un rapporto già fatto
  python3 -I scripts/bench.py --base-da lavoro.log --corsa 123 --chiave linux-x64-ci \\
      --confronta scripts/bench-base.json           # lo stesso, dal log del lavoro della CI
  python3 -I scripts/bench.py --latenza             # scenari della latenza interattiva
  scripts/live-engine.sh postgresql-17 -- python3 -I scripts/bench.py --latenza   # su PostgreSQL 17
  python3 -I scripts/bench.py --confronta-latenza A/latenza.json B/latenza.json   # ripetibilità (±10%)
  python3 -I scripts/bench.py --profilo ci --alterna ../riferimento   # prima/dopo nella stessa corsa
  python3 -I scripts/bench.py --profilo ci --alterna ../riferimento --su-main     # lo stesso su main
  python3 -I scripts/bench.py --prepara-dati --motore postgresql --dimensione 1m
                                                    # dati sintetici, vedi sotto

Servono JDK 25 (JAVA_HOME) e un display per la finestra (sotto Linux senza
schermo: xvfb-run -a). Vedi BUILD.md.
"""
import argparse
import datetime
import random
import json
import math
import os
import pathlib
import platform
import re
import shutil
import subprocess
import sys

ROOT = pathlib.Path(__file__).resolve().parent.parent

PROFILES = {
    # Il profilo intero, per la notte.
    "completo": {"ui_tables": 10_000, "ui_rows": 1_000_000, "rows_wanted": 50_000, "csv_mb": 1024,
                 "schema_tables": 5_000, "runs": 5},
    # La variante della CI: stessi passi, dati più piccoli.
    "ci": {"ui_tables": 2_000, "ui_rows": 100_000, "rows_wanted": 10_000, "csv_mb": 32,
           "schema_tables": 1_000, "runs": 3},
}

# Descrizione e unità di ogni misura, nell'ordine del rapporto.
METRICS = {
    "avvio.finestra_ms": ("Avvio: dalla partenza della JVM alla finestra disegnata", "ms"),
    "memoria.riposo_heap_mb": ("Memoria a riposo: heap in uso", "MB"),
    "memoria.riposo_rss_mb": ("Memoria a riposo: memoria residente del processo", "MB"),
    "navigator.tabelle_ms": ("Navigator: cartella Tabelle aperta, {ui_tables} tabelle mostrate", "ms"),
    "tabella.prima_pagina_ms": ("Tabella da {ui_rows} righe aperta dal navigator: prima pagina mostrata", "ms"),
    "griglia.prima_pagina_ms": ("SELECT * sulla stessa tabella nell'editor: prima pagina mostrata", "ms"),
    "griglia.pagine_ms": ("Griglia: {rows_wanted} righe caricate una pagina alla volta", "ms"),
    "scorrimento.fotogramma_ms": ("Scorrimento della griglia: tempo tra due fotogrammi", "ms"),
    "scorrimento.fotogrammi_lenti": ("Scorrimento: fotogrammi sopra 33 ms su 600", "n"),
    "memoria.carico_heap_mb": ("Memoria sotto carico (navigator e griglia pieni): heap in uso", "MB"),
    "memoria.carico_rss_mb": ("Memoria sotto carico: memoria residente del processo", "MB"),
    "export.csv_ms": ("Export CSV di tutta la tabella ({csv_mb} MB circa)", "ms"),
    "export.csv_mb": ("Dimensione del CSV esportato", "MB"),
    "export.mb_s": ("Export CSV: velocità", "MB/s"),
    "import.csv_ms": ("Import dello stesso CSV in una tabella vuota", "ms"),
    "import.mb_s": ("Import CSV: velocità", "MB/s"),
    "completamento.catalogo_ms": ("Completamento: catalogo di {schema_tables} tabelle caricato", "ms"),
    "completamento.tabelle_ms": ("Completamento: proposte dei nomi di tabella dopo FROM", "ms"),
    "completamento.colonne_ms": ("Completamento: proposte delle colonne dopo «alias.»", "ms"),
}

# Le soglie della base: statistica confrontata, tolleranza relativa e margine
# assoluto. Una misura peggiora se supera base × (1 + tolleranza) + margine.
# Le velocità (MB/s) e la dimensione del CSV non si controllano: dipendono
# dai tempi già controllati. Le macchine della CI sono condivise: soglie larghe.
CHECKS = {
    "avvio.finestra_ms": ("mediana", 0.5, 300),
    "memoria.riposo_heap_mb": ("mediana", 0.25, 20),
    "memoria.riposo_rss_mb": ("mediana", 0.25, 60),
    "navigator.tabelle_ms": ("mediana", 0.5, 100),
    "tabella.prima_pagina_ms": ("mediana", 0.5, 100),
    "griglia.prima_pagina_ms": ("mediana", 0.5, 100),
    "griglia.pagine_ms": ("mediana", 0.5, 200),
    "scorrimento.fotogramma_ms": ("mediana", 1.0, 10),
    "scorrimento.fotogrammi_lenti": ("mediana", 0.0, 30),
    "memoria.carico_heap_mb": ("mediana", 0.25, 30),
    "memoria.carico_rss_mb": ("mediana", 0.25, 100),
    "export.csv_ms": ("mediana", 0.5, 500),
    "import.csv_ms": ("mediana", 0.5, 500),
    "completamento.catalogo_ms": ("mediana", 0.5, 200),
    "completamento.tabelle_ms": ("p95", 1.0, 5),
    "completamento.colonne_ms": ("p95", 1.0, 5),
}


def main():
    # La console di Windows è in cp1252: la tabella finale (con → e «») la farebbe fallire.
    for stream in (sys.stdout, sys.stderr):
        if hasattr(stream, "reconfigure"):
            stream.reconfigure(encoding="utf-8", errors="replace")
    ap = argparse.ArgumentParser(description="Banco di prova delle prestazioni di deer client")
    ap.add_argument("--profilo", choices=sorted(PROFILES), default="completo")
    ap.add_argument("--prove", type=int, help="prove per misura (predefinite: 5 completo, 3 ci)")
    ap.add_argument("--uscita", default=str(ROOT / "build" / "bench"), help="cartella del rapporto")
    ap.add_argument("--dati", help="cartella dei dati di prova (predefinita: <uscita>/dati)")
    ap.add_argument("--solo", choices=["interfaccia", "motore"], help="una sola delle due parti")
    ap.add_argument("--confronta", help="file di base con le soglie")
    ap.add_argument("--chiave", help="la macchina nel file di base, per esempio linux-x64-ci")
    ap.add_argument("--base-da", help="scrive nel file di base (--confronta) la chiave (--chiave) da questo "
                                      "rapporto: bench.json, oppure bench.md o il log del lavoro della CI")
    ap.add_argument("--corsa", help="con --base-da: l'identificatore della corsa della CI da cui viene il rapporto")
    ap.add_argument("--senza-base", choices=["fallisce", "avvisa"], default="fallisce",
                    help="che cosa fare se la chiave non è nel file di base (avvisa: esce con 0)")
    ap.add_argument("--prepara-confronto", action="store_true",
                    help="prepara soltanto i dati e li lascia in <dati>, per misurare un altro client")
    ap.add_argument("--alterna", metavar="CARTELLA",
                    help="un'altra copia del repository (per esempio il ramo base di una pull request), già "
                         "compilata: le prove si alternano tra le due copie e il rapporto le confronta")
    ap.add_argument("--con-latenza", action="store_true",
                    help="con --alterna: anche la prova di latenza, una corsa per copia (--misure, --riscaldamenti)")
    ap.add_argument("--su-main", action="store_true",
                    help="con --alterna: la copia misurata è main, non una pull request; dalle stesse prove scrive "
                         "anche bench.json e bench.md, il rapporto per lo storico")
    ap.add_argument("--latenza", action="store_true",
                    help="scenari della latenza interattiva (uiSmoke perf-latenza): il motore è "
                         "DEER_CLIENT_TEST_ENGINE, altrimenti SQLite")
    ap.add_argument("--misure", type=int, default=30, help="misure per scenario della latenza (predefinite: 30)")
    ap.add_argument("--riscaldamenti", type=int, default=5, help="giri di riscaldamento della latenza (5)")
    ap.add_argument("--confronta-latenza", nargs=2, metavar=("PRIMA", "SECONDA"),
                    help="confronta le mediane di due rapporti latenza.json (tolleranza ±10%%)")
    ap.add_argument("--prepara-dati", action="store_true",
                    help="crea soltanto i dati sintetici e esce")
    ap.add_argument("--motore", default="sqlite",
                    help="sqlite (file in <dati>/sintetici.db) oppure il motore di DEER_CLIENT_TEST_ENGINE, "
                         "_URL e _PASSWORD, già in ascolto")
    ap.add_argument("--dimensione", default="10k", help="righe della tabella a tipi misti: 10k,100k,1m,10m")
    ap.add_argument("--larghe", help="tabelle larghe, in colonne: 100,500")
    ap.add_argument("--righe-larghe", default="10k", help="righe di ogni tabella larga")
    ap.add_argument("--schema", help="tabelle vuote dello schema grande: 1000, 10000, 50000")
    ap.add_argument("--seme", help="il seme del generatore (stesso seme, stessi dati)")
    args = ap.parse_args()

    if args.prepara_dati:
        prepare_synthetic(args)
        return

    if args.confronta_latenza:
        a, b = (json.loads(pathlib.Path(x).read_text(encoding="utf-8")) for x in args.confronta_latenza)
        text, outside = compare_latency(a, b)
        print(text)
        sys.exit(1 if outside else 0)

    if args.latenza:
        sys.exit(run_latency(args))

    if args.base_da:
        if not args.confronta or not args.chiave:
            sys.exit("--base-da vuole --confronta e --chiave")
        write_base(pathlib.Path(args.base_da), pathlib.Path(args.confronta), args.chiave, args.corsa)
        return

    sizes = dict(PROFILES[args.profilo])
    runs = args.prove or sizes["runs"]
    out = pathlib.Path(args.uscita).resolve()
    data = pathlib.Path(args.dati).resolve() if args.dati else out / "dati"
    out.mkdir(parents=True, exist_ok=True)
    samples = {}
    info = {}

    if args.prepara_confronto:
        ui_dir = data / "interfaccia"
        shutil.rmtree(ui_dir, ignore_errors=True)
        subprocess.run([sys.executable, "-I", str(ROOT / "scripts" / "perf-home.py"), str(ui_dir),
                        str(sizes["ui_tables"]), str(sizes["ui_rows"])], check=True, capture_output=True)
        gradle([":app-desktop:bench", f"-PbenchArgs=--dir {data / 'motore'} --csv-mb {sizes['csv_mb']} "
                f"--tables {sizes['schema_tables']} --prepare-only true"], dict(os.environ))
        print(f"Dati pronti in {data}:\n"
              f"  interfaccia/perf.db  {sizes['ui_tables']} tabelle e la tabella righe ({sizes['ui_rows']} righe)\n"
              f"  motore/sorgente.db   la tabella vendite da esportare (CSV di {sizes['csv_mb']} MB circa)\n"
              f"  motore/catalogo.db   {sizes['schema_tables']} tabelle per il completamento")
        return

    if args.alterna:
        sys.exit(alternate(args, sizes, runs, out, data))

    if args.solo != "motore":
        ui_dir = data / "interfaccia"
        shutil.rmtree(ui_dir, ignore_errors=True)
        print(f"Preparo i dati dell'interfaccia: {sizes['ui_tables']} tabelle, {sizes['ui_rows']} righe", flush=True)
        home = subprocess.run([sys.executable, "-I", str(ROOT / "scripts" / "perf-home.py"), str(ui_dir),
                               str(sizes["ui_tables"]), str(sizes["ui_rows"])],
                              check=True, capture_output=True, text=True).stdout.strip()
        env = dict(os.environ, DEER_CLIENT_HOME=home, DEER_PERF_TABLES=str(sizes["ui_tables"]),
                   DEER_PERF_ROWS_WANTED=str(sizes["rows_wanted"]))
        for i in range(1, runs + 1):
            print(f"Interfaccia, prova {i} di {runs}", flush=True)
            text = gradle([":app-desktop:uiSmoke", "-PsmokeArgs=perf"], env)
            if "esito=OK" not in text:
                sys.exit("la prova dell'interfaccia non è finita bene:\n" + tail(text))
            collect(text, samples, info)

    if args.solo != "interfaccia":
        print(f"Motore: {sizes['csv_mb']} MB di CSV, {sizes['schema_tables']} tabelle, {runs} prove", flush=True)
        bench_args = (f"--dir {data / 'motore'} --csv-mb {sizes['csv_mb']} "
                      f"--tables {sizes['schema_tables']} --runs {runs}")
        text = gradle([":app-desktop:bench", "-PbenchArgs=" + bench_args], dict(os.environ))
        collect(text, samples, info)

    report = build_report(args.profilo, sizes, runs, samples, info)
    write_report(out, "bench", report, to_markdown(report))

    if args.confronta:
        summary = os.environ.get("GITHUB_STEP_SUMMARY")
        if not args.chiave:
            sys.exit("--confronta vuole --chiave")
        sys.exit(compare(report, pathlib.Path(args.confronta), args.chiave, summary, args.senza_base))


def write_report(out, name, report, markdown):
    """Il rapporto in <name>.json e <name>.md, nel log e nel riepilogo del lavoro."""
    (out / f"{name}.json").write_text(json.dumps(report, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    (out / f"{name}.md").write_text(markdown, encoding="utf-8")
    print(markdown)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(markdown + "\n")


def prepare_synthetic(args):
    """I dati sintetici dei banchi di prova, con il generatore di drivers/live-tests."""
    out = pathlib.Path(args.uscita).resolve()
    data = pathlib.Path(args.dati).resolve() if args.dati else out / "dati"
    parts = ["--dimensione", args.dimensione, "--righe-larghe", args.righe_larghe]
    if args.larghe:
        parts += ["--larghe", args.larghe]
    if args.schema:
        parts += ["--schema", args.schema]
    if args.seme:
        parts += ["--seme", args.seme]
    env = dict(os.environ)
    if args.motore == "sqlite":
        parts += ["--file", str(data / "sintetici.db")]
    else:
        engine = env.get("DEER_CLIENT_TEST_ENGINE", "")
        if not engine or not env.get("DEER_CLIENT_TEST_ENGINE_URL"):
            sys.exit("Per un motore in rete servono DEER_CLIENT_TEST_ENGINE e DEER_CLIENT_TEST_ENGINE_URL "
                     "(e DEER_CLIENT_TEST_ENGINE_PASSWORD), come per scripts/live-engine.sh")
        if not engine.startswith(args.motore) and not args.motore.startswith(engine):
            sys.exit(f"--motore {args.motore} ma DEER_CLIENT_TEST_ENGINE={engine}")
    text = gradle([":drivers:live-tests:syntheticData", "-PsyntheticArgs=" + " ".join(parts)], env)
    lines = [line for line in text.splitlines() if line.startswith("DATI ")]
    print("\n".join(lines))
    if args.motore == "sqlite":
        print(f"File: {data / 'sintetici.db'}")


def gradle(task_args, env, root=ROOT):
    wrapper = root / ("gradlew.bat" if os.name == "nt" else "gradlew")
    cmd = [str(wrapper), "-q", "--console=plain", *task_args]
    proc = subprocess.run(cmd, cwd=root, env=env, capture_output=True, text=True, encoding="utf-8",
                          errors="replace")
    text = proc.stdout + "\n" + proc.stderr
    if proc.returncode != 0:
        sys.exit(f"{' '.join(task_args)} è finito con codice {proc.returncode}:\n" + tail(text))
    return text


def tail(text, lines=60):
    return "\n".join(text.strip().splitlines()[-lines:])


def collect(text, samples, info):
    for line in text.splitlines():
        m = re.match(r"^BENCH (\S+) (-?[0-9.]+)$", line.strip())
        if m:
            samples.setdefault(m.group(1), []).append(float(m.group(2)))
            continue
        m = re.match(r"^BENCH-INFO (\S+) (.+)$", line.strip())
        if m:
            info[m.group(1)] = m.group(2).strip()


def percentile(sorted_values, p):
    """Il percentile al rango più vicino: un valore misurato, mai interpolato."""
    k = max(1, math.ceil(p / 100 * len(sorted_values)))
    return sorted_values[k - 1]


def median(sorted_values):
    n = len(sorted_values)
    mid = n // 2
    return sorted_values[mid] if n % 2 else (sorted_values[mid - 1] + sorted_values[mid]) / 2


def build_report(profile, sizes, runs, samples, info):
    metrics = {}
    for key in list(METRICS) + sorted(k for k in samples if k not in METRICS):
        values = samples.get(key)
        if not values:
            continue
        s = sorted(values)
        text, unit = METRICS.get(key, (key, ""))
        metrics[key] = {
            "descrizione": text.format(**sizes), "unita": unit, "mediana": round(median(s), 3),
            "p95": round(percentile(s, 95), 3), "min": round(s[0], 3), "max": round(s[-1], 3), "campioni": len(s),
        }
    return {
        "formato": 1,
        "data": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "versione": version(), "commit": commit(), "profilo": profile, "prove": runs, "dimensioni": sizes,
        "macchina": machine(), "sistema": operating_system(),
        "jdk": info.get("jdk", "?"), "javafx": info.get("javafx", "?"),
        "heap_massimo_motore_mb": info.get("heap_max_mb", "?"),
        "righe_csv": int(info["righe_csv"]) if "righe_csv" in info else None,
        "metriche": metrics,
    }


def version():
    props = ROOT / "gradle.properties"
    m = re.search(r"^deerClientVersion\s*=\s*(\S+)", props.read_text(encoding="utf-8"), re.M) if props.exists() \
        else None
    if m:
        return m.group(1)
    m = re.search(r'getOrElse\("([^"]+)"\)', (ROOT / "build.gradle.kts").read_text(encoding="utf-8"))
    return m.group(1) if m else "?"


def commit(root=ROOT):
    try:
        rev = subprocess.run(["git", "rev-parse", "--short", "HEAD"], cwd=root, capture_output=True, text=True,
                             check=True).stdout.strip()
        dirty = subprocess.run(["git", "status", "--porcelain", "--untracked-files=no"], cwd=root,
                               capture_output=True, text=True).stdout.strip()
        return rev + ("-modificato" if dirty else "")
    except (OSError, subprocess.CalledProcessError):
        return "?"


def machine():
    """Processore, core e memoria; niente nome della macchina né percorsi."""
    cpu = platform.processor() or "?"
    ram = None
    system = platform.system()
    try:
        if system == "Darwin":
            cpu = sysctl("machdep.cpu.brand_string") or cpu
            ram = int(sysctl("hw.memsize")) / 2**30
        elif system == "Linux":
            text = pathlib.Path("/proc/cpuinfo").read_text()
            m = re.search(r"^model name\s*:\s*(.+)$", text, re.M) or re.search(r"^Model\s*:\s*(.+)$", text, re.M)
            if m:
                cpu = m.group(1).strip()
            m = re.search(r"^MemTotal:\s*(\d+) kB", pathlib.Path("/proc/meminfo").read_text(), re.M)
            if m:
                ram = int(m.group(1)) / 2**20
        elif system == "Windows":
            import ctypes
            import winreg

            with winreg.OpenKey(winreg.HKEY_LOCAL_MACHINE, r"HARDWARE\DESCRIPTION\System\CentralProcessor\0") as key:
                cpu = str(winreg.QueryValueEx(key, "ProcessorNameString")[0]).strip() or cpu

            class MemoryStatus(ctypes.Structure):
                _fields_ = [("length", ctypes.c_ulong), ("load", ctypes.c_ulong),
                            ("total", ctypes.c_ulonglong), ("available", ctypes.c_ulonglong),
                            ("total_page", ctypes.c_ulonglong), ("available_page", ctypes.c_ulonglong),
                            ("total_virtual", ctypes.c_ulonglong), ("available_virtual", ctypes.c_ulonglong),
                            ("available_extended", ctypes.c_ulonglong)]

            status = MemoryStatus()
            status.length = ctypes.sizeof(MemoryStatus)
            if ctypes.windll.kernel32.GlobalMemoryStatusEx(ctypes.byref(status)):
                ram = status.total / 2**30
    except (OSError, ValueError):
        pass
    return {"processore": cpu, "core": os.cpu_count(), "memoria_gb": round(ram) if ram else None,
            "architettura": platform.machine()}


def sysctl(name):
    return subprocess.run(["sysctl", "-n", name], capture_output=True, text=True).stdout.strip()


def operating_system():
    system = platform.system()
    if system == "Darwin":
        v = subprocess.run(["sw_vers", "-productVersion"], capture_output=True, text=True).stdout.strip()
        return f"macOS {v} {platform.machine()}"
    if system == "Linux":
        try:
            m = re.search(r'^PRETTY_NAME="?([^"\n]+)', pathlib.Path("/etc/os-release").read_text(), re.M)
            if m:
                return f"{m.group(1)} {platform.machine()}"
        except OSError:
            pass
    return platform.platform()


def fmt(v):
    if abs(v) >= 100:
        return f"{v:.0f}"
    if abs(v) >= 10:
        return f"{v:.1f}"
    return f"{v:.2f}"


def to_markdown(report):
    m = report["macchina"]
    lines = [
        f"# Prestazioni di deer client ({report['profilo']})",
        "",
        f"- Data: {report['data']}",
        f"- Versione: {report['versione']} (commit {report['commit']})",
        f"- Macchina: {m['processore']}, {m['core']} core, "
        + (f"{m['memoria_gb']} GB" if m["memoria_gb"] else "memoria non letta") + f", {m['architettura']}",
        f"- Sistema: {report['sistema']}",
        f"- JDK: {report['jdk']}; JavaFX: {report['javafx']}",
        f"- Prove: {report['prove']} (interfaccia: una JVM nuova per prova; motore: le prove nella stessa JVM, "
        f"heap massimo {report['heap_massimo_motore_mb']} MB)",
        f"- Righe della tabella esportata e importata: {report['righe_csv']}",
        "",
        "| Misura | Mediana | p95 | Min | Max | Campioni |",
        "| --- | --- | --- | --- | --- | --- |",
    ]
    for key, x in report["metriche"].items():
        u = x["unita"]
        lines.append(f"| {x['descrizione']} (`{key}`) | {fmt(x['mediana'])} {u} | {fmt(x['p95'])} {u} | "
                     f"{fmt(x['min'])} {u} | {fmt(x['max'])} {u} | {x['campioni']} |")
    return "\n".join(lines) + "\n"


def load_base(path):
    if path.exists():
        return json.loads(path.read_text(encoding="utf-8"))
    return {"formato": 1, "chiavi": {}}


# Una riga del rapporto in Markdown: «| descrizione (`chiave`) | mediana | p95 | min | max | campioni |».
MARKDOWN_ROW = re.compile(r"^\| .*\(`([a-z_.]+)`\) \| (-?[0-9.]+) ?(\S*) \| (-?[0-9.]+) [^|]*\| (-?[0-9.]+) [^|]*"
                          r"\| (-?[0-9.]+) [^|]*\| (\d+) \|$")
# L'ora che GitHub mette davanti a ogni riga del log di un lavoro.
LOG_TIME = re.compile(r"^\d{4}-\d\d-\d\dT[0-9:.]+Z ")


def report_from_markdown(text):
    """Il rapporto riletto da bench.md, o dal log di un lavoro della CI che lo ha stampato.

    Serve quando l'artifact con bench.json non c'è (BUILD.md). I valori sono
    quelli stampati, con le cifre di fmt(): tre cifre significative o più. Se il testo
    contiene più rapporti vale il primo.
    """
    report, metrics = {}, {}
    patterns = {
        "profilo": r"^# Prestazioni di deer client \((\w+)\)$", "data": r"^- Data: (\S+)$",
        "versione": r"^- Versione: (\S+) \(commit (\S+)\)$", "sistema": r"^- Sistema: (.+)$",
        "jdk": r"^- JDK: ([^;]+); JavaFX: (.+)$", "prove": r"^- Prove: (\d+) ",
        "macchina": r"^- Macchina: (.+), (\d+) core, (?:(\d+) GB|memoria non letta), (\S+)$",
    }
    for line in text.splitlines():
        line = LOG_TIME.sub("", line.lstrip("\ufeff")).rstrip()
        if line.startswith("# Prestazioni di deer client") and "profilo" in report:
            break
        for name, pattern in patterns.items():
            m = re.match(pattern, line)
            if m and name not in report:
                report[name] = m.groups()
        m = MARKDOWN_ROW.match(line)
        if m and "profilo" in report:
            metrics[m.group(1)] = {"unita": m.group(3), "mediana": float(m.group(2)), "p95": float(m.group(4)),
                                   "min": float(m.group(5)), "max": float(m.group(6)), "campioni": int(m.group(7))}
    missing = [name for name in patterns if name not in report]
    if missing or not metrics:
        raise ValueError("nessun rapporto del banco di prova nel testo"
                         + (f" (manca: {', '.join(missing)})" if missing else ""))
    cpu, cores, ram, arch = report["macchina"]
    return {
        "formato": 1, "data": report["data"][0], "versione": report["versione"][0],
        "commit": report["versione"][1], "profilo": report["profilo"][0], "prove": int(report["prove"][0]),
        "macchina": {"processore": cpu, "core": int(cores), "memoria_gb": int(ram) if ram else None,
                     "architettura": arch},
        "sistema": report["sistema"][0], "jdk": report["jdk"][0], "javafx": report["jdk"][1], "metriche": metrics,
    }


def read_report(path):
    """Un rapporto da bench.json, da bench.md o dal log di un lavoro della CI."""
    text = path.read_text(encoding="utf-8", errors="replace")
    try:
        return json.loads(text)
    except ValueError:
        return report_from_markdown(text)


def write_base(report_path, base_path, key, run=None):
    report = read_report(report_path)
    base = load_base(base_path)
    entry = {
        "profilo": report["profilo"], "misurata": report["data"], "commit": report["commit"],
        "macchina": report["macchina"], "sistema": report["sistema"], "jdk": report["jdk"], "metriche": {},
    }
    if run:
        entry["corsa"] = str(run)
    for metric, (stat, tolerance, margin) in CHECKS.items():
        x = report["metriche"].get(metric)
        if x:
            entry["metriche"][metric] = {"statistica": stat, "valore": x[stat], "tolleranza": tolerance,
                                         "margine": margin}
    base.setdefault("chiavi", {})[key] = entry
    base_path.write_text(json.dumps(base, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    print(f"Base «{key}» scritta in {base_path.name}: {len(entry['metriche'])} misure")


def compare(report, base_path, key, summary, missing="fallisce"):
    base = load_base(base_path).get("chiavi", {}).get(key)
    if base is None:
        if missing == "avvisa":
            print(f"::warning::nessuna base «{key}» in {base_path.name}: nessun confronto. Scrivila con --base-da "
                  "dal bench.json di questo lavoro (BUILD.md)")
            return 0
        print(f"::error::nessuna base «{key}» in {base_path.name}: scrivila con --base-da")
        return 2
    if base.get("profilo") != report["profilo"]:
        print(f"::error::la base «{key}» è del profilo {base.get('profilo')}, il rapporto di {report['profilo']}")
        return 2
    rows = ["| Misura | Base | Ora | Soglia | Esito |", "| --- | --- | --- | --- | --- |"]
    worse = []
    for metric, b in base["metriche"].items():
        x = report["metriche"].get(metric)
        if x is None:
            worse.append(metric)
            rows.append(f"| `{metric}` | {fmt(b['valore'])} | mancante | | PEGGIORATA |")
            continue
        now = x[b["statistica"]]
        limit = b["valore"] * (1 + b["tolleranza"]) + b["margine"]
        ok = now <= limit
        if not ok:
            worse.append(metric)
        rows.append(f"| `{metric}` ({b['statistica']}) | {fmt(b['valore'])} | {fmt(now)} | {fmt(limit)} | "
                    f"{'ok' if ok else 'PEGGIORATA'} |")
    table = f"## Confronto con la base «{key}»\n\n" + "\n".join(rows) + "\n"
    print(table)
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(table + "\n")
    if worse:
        print(f"::error::prestazioni peggiorate oltre la soglia: {', '.join(worse)}")
        return 1
    print("Nessuna misura peggiorata oltre la soglia.")
    return 0


# ------------------------------------------------------------------ latenza

# I tratti di LatenzaSmoke, nell'ordine del rapporto, con la loro descrizione.
LATENCY_SEGMENTS = {
    "ingresso": "dall'evento di tastiera o di clic alla fase input",
    "preparazione": "input → in coda: divisione, variabili, sessione, controlli",
    "coda": "in coda → tolta dalla coda del thread della sessione",
    "cursore_precedente": "connessione → cursore precedente chiuso",
    "prima_dell_invio": "input → inviata al database",
    "database": "inviata → eseguita (database e rete)",
    "metadati": "eseguita → metadati del risultato letti (nomi, tipi, tabelle d'origine)",
    "driver": "metadati → pagina letta, senza la conversione",
    "conversione": "conversione dei valori",
    "ritorno_fx": "pagina letta → di nuovo sul thread JavaFX",
    "rendering": "di nuovo sul thread JavaFX → primo frame",
    "interattiva": "primo frame → interattiva",
    "totale": "dall'evento a interattiva",
    "gruppo_client": "client: ingresso, prima dell'invio, conversione, ritorno sul thread JavaFX",
    "gruppo_driver": "driver: metadati e lettura della pagina",
    "gruppo_database": "database: esecuzione",
    "gruppo_rendering": "rendering: dal ritorno sul thread JavaFX a interattiva",
}

# La ripetibilità: due corse sono uguali se la mediana cambia al più del 10%,
# o al più di LATENCY_MARGIN_MS (sotto il millisecondo il 10% è rumore).
LATENCY_TOLERANCE = 0.10
LATENCY_MARGIN_MS = 0.5
LATENCY_COMPARED = ("prima_dell_invio", "totale")


def run_latency(args):
    out = pathlib.Path(args.uscita).resolve()
    out.mkdir(parents=True, exist_ok=True)
    engine = os.environ.get("DEER_CLIENT_TEST_ENGINE") or "sqlite"
    home = subprocess.run([sys.executable, "-I", str(ROOT / "scripts" / "latency-home.py"), str(out / "dati-latenza")],
                          check=True, capture_output=True, text=True).stdout.strip()
    env = dict(os.environ, DEER_CLIENT_HOME=home)
    load_before = load_average()
    print(f"Latenza su {engine}: {args.misure} misure e {args.riscaldamenti} riscaldamenti per scenario", flush=True)
    text = gradle([":app-desktop:uiSmoke", f"-PsmokeArgs=perf-latenza {engine} {args.misure} {args.riscaldamenti}",
                   f"-PsmokePng={out / 'latenza.png'}"], env)
    load_after = load_average()
    (out / "latenza.log").write_text(text, encoding="utf-8")
    if "esito=OK" not in text:
        print("la prova perf-latenza non è finita bene:\n" + tail(text), file=sys.stderr)
        return 1
    info, samples = parse_latency(text)
    report = latency_report(info, samples, load_before, load_after)
    write_report(out, "latenza", report, latency_markdown(report))
    return 0


def load_average():
    try:
        return [round(x, 2) for x in os.getloadavg()]
    except (AttributeError, OSError):
        return None


def parse_latency(text):
    """Le righe LATENZA-INFO e LATENZA <scenario> <tratto> <ms> dell'uscita di perf-latenza."""
    info, samples = {}, {}
    for line in text.splitlines():
        line = line.strip()
        m = re.match(r"^LATENZA-INFO (\S+) (.+)$", line)
        if m:
            info[m.group(1)] = m.group(2).strip()
            continue
        m = re.match(r"^LATENZA (\S+) (\S+) (-?[0-9.]+)$", line)
        if m:
            samples.setdefault(m.group(1), {}).setdefault(m.group(2), []).append(float(m.group(3)))
    return info, samples


def stats(values):
    s = sorted(values)
    n = len(s)
    mean = sum(s) / n
    dev = math.sqrt(sum((x - mean) ** 2 for x in s) / (n - 1)) if n > 1 else 0.0
    return {"mediana": round(median(s), 3), "p95": round(percentile(s, 95), 3), "p99": round(percentile(s, 99), 3),
            "min": round(s[0], 3), "max": round(s[-1], 3), "devstd": round(dev, 3), "campioni": n}


def latency_report(info, samples, load_before, load_after):
    scenarios = {}
    for name, segments in sorted(samples.items(), key=lambda item: scenario_key(item[0])):
        scenarios[name] = {seg: stats(segments[seg]) for seg in LATENCY_SEGMENTS if seg in segments}
    return {
        "formato": 1, "tipo": "latenza",
        "data": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "versione": version(), "commit": commit(), "macchina": machine(), "sistema": operating_system(),
        "jdk": info.get("jdk", "?"), "javafx": info.get("javafx", "?"), "motore": info.get("motore", "?"),
        "misure": int(info.get("misure", 0)), "riscaldamenti": int(info.get("riscaldamenti", 0)),
        "pagina": int(info.get("pagina", 0)), "righe_misurate": int(info.get("righe-misurate", 0)),
        "durata_s": float(info.get("durata-s", 0)),
        "carico": {"prima": load_before, "dopo": load_after},
        "tratti": LATENCY_SEGMENTS, "scenari": scenarios,
    }


def scenario_key(name):
    """L'ordine del rapporto: prima l'editor, poi la scheda Dati; connessione; righe precedenti crescenti."""
    action, _, rest = name.partition("/")
    variant, _, prior = rest.rpartition("/")
    return (action != "editor", action, variant, -1 if prior == "vuota" else int(prior) if prior.isdigit() else 0)


def latency_verdict(report, threshold_ms=50.0):
    """Il criterio della latenza: ritardo ≥ 50 ms prima dell'invio con 200 righe precedenti."""
    rows = [(name, x["prima_dell_invio"]["mediana"]) for name, x in report["scenari"].items()
            if name.endswith("/200") and "prima_dell_invio" in x]
    if not rows:
        return "nessuno scenario con 200 righe precedenti"
    worst = max(rows, key=lambda r: r[1])
    found = worst[1] >= threshold_ms
    return (f"{'riprodotto' if found else 'non riprodotto'}: con 200 righe precedenti la mediana più alta di "
            f"«prima dell'invio» è {fmt(worst[1])} ms ({worst[0]}), soglia {threshold_ms:.0f} ms")


def latency_markdown(report):
    m = report["macchina"]
    load = report["carico"]
    lines = [
        f"# Latenza interattiva di deer client ({report['motore']})",
        "",
        f"- Data: {report['data']}",
        f"- Versione: {report['versione']} (commit {report['commit']})",
        f"- Macchina: {m['processore']}, {m['core']} core, "
        + (f"{m['memoria_gb']} GB" if m["memoria_gb"] else "memoria non letta") + f", {m['architettura']}",
        f"- Sistema: {report['sistema']}; JDK {report['jdk']}; JavaFX {report['javafx']}",
        f"- Misure per scenario: {report['misure']}, dopo {report['riscaldamenti']} giri di riscaldamento; "
        f"ordine degli scenari ruotato a ogni giro; pagina della griglia {report['pagina']} righe; "
        f"query misurata da {report['righe_misurate']} righe; durata {report['durata_s']:.0f} s",
        f"- Carico della macchina (1, 5, 15 min): prima {load['prima']}, dopo {load['dopo']}",
        f"- Criterio della latenza: {latency_verdict(report)}",
        "",
        "Mediana e p95 in ms. Lo scenario è azione/connessione/righe lasciate dalla query precedente "
        "(«vuota»: editor appena aperto).",
        "",
        "| Scenario | Prima dell'invio | Database | Driver | Client | Rendering | Totale |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    columns = ("prima_dell_invio", "gruppo_database", "gruppo_driver", "gruppo_client", "gruppo_rendering",
               "totale")
    for name, x in report["scenari"].items():
        cells = [f"{fmt(x[c]['mediana'])} / {fmt(x[c]['p95'])}" if c in x else "" for c in columns]
        lines.append(f"| {name} | " + " | ".join(cells) + " |")
    lines += ["", "Tratti: " + "; ".join(f"«{k}» {v}" for k, v in report["tratti"].items()) + "."]
    return "\n".join(lines) + "\n"


def compare_latency(a, b):
    """Le mediane di due corse: quali scenari escono da ±10% (o da 0,5 ms)."""
    rows = ["| Scenario | Tratto | Prima | Seconda | Differenza | Esito |", "| --- | --- | --- | --- | --- | --- |"]
    outside = []
    compared = 0
    for name, x in a["scenari"].items():
        y = b["scenari"].get(name)
        for seg in LATENCY_COMPARED:
            if seg not in x:
                continue
            first = x[seg]["mediana"]
            if y is None or seg not in y:
                outside.append((name, seg))
                rows.append(f"| {name} | {seg} | {fmt(first)} | mancante | | FUORI |")
                continue
            second = y[seg]["mediana"]
            compared += 1
            diff = second - first
            rel = diff / first if first else 0.0
            ok = abs(diff) <= LATENCY_MARGIN_MS or abs(rel) <= LATENCY_TOLERANCE
            if not ok:
                outside.append((name, seg))
            rows.append(f"| {name} | {seg} | {fmt(first)} | {fmt(second)} | {rel * 100:+.1f}% | "
                        f"{'ok' if ok else 'FUORI'} |")
    head = (f"## Ripetibilità: {compared} mediane confrontate, {len(outside)} fuori da ±"
            f"{LATENCY_TOLERANCE * 100:.0f}% (o {LATENCY_MARGIN_MS} ms)\n\n")
    return head + "\n".join(rows) + "\n", outside


# ------------------------------------------------- prima e dopo nella stessa corsa

# Quando una misura della pull request è peggiore di quella del riferimento:
# l'intervallo al 95% della differenza (bootstrap) sta tutto sopra la soglia,
# cioè il peggioramento è certo **e** più grande di un minimo pratico: il
# massimo fra la tolleranza relativa e il margine assoluto. La statistica è
# quella delle soglie assolute (CHECKS): mediana, o p95 dove conta la coda.
AB_TOLERANCE = 0.10
# Oltre alle misure di CHECKS, con --con-latenza, i tratti della prova di
# latenza, con i campioni di tutti gli scenari insieme: lo stesso
# insieme di scenari da tutte e due le parti.
AB_LATENCY = ("prima_dell_invio", "rendering", "totale")
AB_MARGIN = {"ms": 2.0, "MB": 5.0, "n": 2.0}
AB_RESAMPLES = 2000
AB_SEED = 126


def alternate(args, sizes, runs, out, data):
    """Le prove di questa copia (ROOT: la pull request, o main) e del riferimento si alternano; poi il confronto."""
    other = pathlib.Path(args.alterna).resolve()
    if not (other / "gradlew").exists():
        return f"--alterna: {other} non è una copia del repository"
    trees = {"pr": ROOT, "riferimento": other}
    samples = {name: {} for name in trees}
    info = {name: {} for name in trees}
    parts = {}
    if args.solo != "motore":
        ui_dir = data / "interfaccia"
        shutil.rmtree(ui_dir, ignore_errors=True)
        print(f"Preparo i dati dell'interfaccia: {sizes['ui_tables']} tabelle, {sizes['ui_rows']} righe", flush=True)
        home = subprocess.run([sys.executable, "-I", str(ROOT / "scripts" / "perf-home.py"), str(ui_dir),
                               str(sizes["ui_tables"]), str(sizes["ui_rows"])],
                              check=True, capture_output=True, text=True).stdout.strip()
        env = dict(os.environ, DEER_CLIENT_HOME=home, DEER_PERF_TABLES=str(sizes["ui_tables"]),
                   DEER_PERF_ROWS_WANTED=str(sizes["rows_wanted"]))

        def interface_trial(name):
            text = gradle([":app-desktop:uiSmoke", "-PsmokeArgs=perf"], env, trees[name])
            if "esito=OK" not in text:
                raise TrialFailed(f"la prova dell'interfaccia ({name}) non è finita bene:\n" + tail(text))
            return text
        parts["Interfaccia"] = interface_trial
    if args.solo != "interfaccia":
        # Una JVM per prova e per copia, alternate: il motore rifà i suoi dati ogni volta.
        def engine_trial(name):
            bench_args = (f"--dir {data / ('motore-' + name)} --csv-mb {sizes['csv_mb']} "
                          f"--tables {sizes['schema_tables']} --runs 1")
            return gradle([":app-desktop:bench", "-PbenchArgs=" + bench_args], dict(os.environ), trees[name])
        parts["Motore"] = engine_trial
    latency_in = other / "app-desktop/src/test/java/deer/client/app/editor/LatenzaSmoke.java"
    if args.con_latenza and not latency_in.exists():
        # Un ramo base più vecchio della prova di latenza: si confronta il resto.
        print("::warning::il riferimento non ha la prova di latenza: confronto senza latenza", flush=True)
    elif args.con_latenza:
        parts[LATENCY_PART] = latency_trial(args, data, trees)
    measured = {}
    for part, trial in parts.items():
        found = run_trials(part, trial, part_runs(part, runs), info)
        if isinstance(found, str):
            return found
        measured[part] = found
        for name in trees:
            samples[name].update(found[name])
    reports = {}
    for name in trees:
        reports[name] = build_report(args.profilo, sizes, runs, samples[name], info[name])
        reports[name]["commit"] = commit(trees[name])
        reports[name]["campioni"] = samples[name]
        (out / f"bench-{name}.json").write_text(json.dumps(reports[name], indent=1, ensure_ascii=False) + "\n",
                                                encoding="utf-8")
    if args.su_main:
        # Il rapporto di main per il riepilogo e lo storico, dalle prove già fatte: prima del giudizio,
        # così resta anche se una misura è peggiorata.
        report = main_report(reports["pr"])
        write_report(out, "bench", report, to_markdown(report))
    rows, worse = compare_ab(samples["pr"], samples["riferimento"])
    table = ab_markdown(rows, reports["riferimento"], runs, "main" if args.su_main else "pull request")
    (out / "confronto.md").write_text(table, encoding="utf-8")
    print(table)
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(table + "\n")
    if worse:
        worse, table = confirm(worse, parts, measured, runs, info, reports["riferimento"],
                               "main" if args.su_main else "pull request")
        if isinstance(worse, str):
            return worse
        with open(out / "confronto.md", "a", encoding="utf-8") as f:
            f.write("\n" + table)
        print(table)
        if summary:
            with open(summary, "a", encoding="utf-8") as f:
                f.write(table + "\n")
    if worse:
        print(f"::error::prestazioni peggiorate rispetto al riferimento: {', '.join(worse)}")
        return 1
    print("Nessuna misura peggiorata rispetto al riferimento.")
    return 0


class TrialFailed(Exception):
    """Una prova non è finita: il confronto non si può fare."""


# La parte della latenza: una prova (una JVM) per copia, con tutti gli scenari dentro.
LATENCY_PART = "Latenza"


def part_runs(part, runs):
    return 1 if part == LATENCY_PART else runs


def latency_trial(args, data, trees):
    """La prova di latenza di una copia, come le altre parti: restituisce i campioni di tutti gli
    scenari insieme, in righe BENCH. Appena ci sono tutte e due le copie controlla che abbiano
    misurato gli stessi scenari, con lo stesso numero di campioni."""
    engine = os.environ.get("DEER_CLIENT_TEST_ENGINE") or "sqlite"
    pair = {}

    def trial(name):
        print(f"Latenza su {engine}, {args.misure} misure per scenario", flush=True)
        home = subprocess.run([sys.executable, "-I", str(ROOT / "scripts" / "latency-home.py"),
                               str(data / ("latenza-" + name))],
                              check=True, capture_output=True, text=True).stdout.strip()
        text = gradle([":app-desktop:uiSmoke",
                       f"-PsmokeArgs=perf-latenza {engine} {args.misure} {args.riscaldamenti}"],
                      dict(os.environ, DEER_CLIENT_HOME=home), trees[name])
        if "esito=OK" not in text:
            raise TrialFailed(f"la prova di latenza ({name}) non è finita bene:\n" + tail(text))
        _, pair[name] = parse_latency(text)
        if len(pair) == len(trees):
            error = check_ab_latency(pair, args.misure)
            pair.clear()
            if error:
                raise TrialFailed(f"confronto di latenza incompleto: {error}")
        _, by_scenario = parse_latency(text)
        return "\n".join(f"BENCH latenza.{segment}_ms {value:.4f}" for segments in by_scenario.values()
                         for segment in AB_LATENCY for value in segments.get(segment, []))
    return trial


def run_trials(part, trial, runs, info, label="prova", first=1):
    """Le prove di una parte (interfaccia, motore o latenza), alternate tra le due copie: {copia:
    {misura: campioni}}, oppure il testo dell'errore. ``first`` dice da quale turno si comincia:
    con un numero pari parte per primo il riferimento."""
    samples = {name: {} for name in info}
    try:
        for i in range(1, runs + 1):
            for name in order(i + first - 1):
                print(f"{part}, {label} {i} di {runs}: {name}", flush=True)
                collect(trial(name), samples[name], info[name])
    except TrialFailed as exc:
        return str(exc)
    return samples


def confirm(suspects, parts, measured, runs, info, ref, subject="main"):
    """Le misure sospette si rimisurano: (peggiorate confermate, tabella), o (errore, "").

    Con sedici misure e poche prove per copia, un intervallo al 95% dà ogni tanto un falso allarme
    sullo stesso commit. Il secondo giudizio usa solo le prove nuove, con le stesse soglie:
    il caso deve ripetersi due volte sulla stessa misura, un peggioramento vero si ripete da sé.
    """
    after, before = {}, {}
    for part, trial in parts.items():
        wanted = [metric for metric in suspects if metric in measured[part]["pr"]]
        if not wanted:
            continue
        # La latenza ha una prova sola per copia: nella conferma parte per primo l'altra.
        found = run_trials(part, trial, part_runs(part, runs), info, "conferma",
                           2 if part == LATENCY_PART else 1)
        if isinstance(found, str):
            return found, ""
        for metric in wanted:
            if not found["pr"].get(metric) or not found["riferimento"].get(metric):
                return f"la conferma non ha misurato {metric}", ""
            after[metric], before[metric] = found["pr"][metric], found["riferimento"][metric]
    rows, worse = compare_ab(after, before)
    # Ciò che nessuna parte può rimisurare resta com'era: peggiorato.
    worse = [metric for metric in suspects if metric in worse or metric not in after]
    return worse, ab_markdown(rows, ref, runs, subject, "Conferma delle misure sospette, con prove nuove")


def main_report(report):
    """Il rapporto della copia misurata nel formato di sempre: senza i campioni grezzi e, se ci
    sono, senza i tratti della latenza."""
    report = {key: value for key, value in report.items() if key != "campioni"}
    report["metriche"] = {key: x for key, x in report["metriche"].items() if not key.startswith("latenza.")}
    return report


def check_ab_latency(latency, runs):
    """Prima del giudizio, verifica che ogni scenario abbia lo stesso peso nelle due copie."""
    for name, scenarios in latency.items():
        if not scenarios:
            return f"{name}: nessuno scenario"
        for scenario, segments in scenarios.items():
            for segment in AB_LATENCY:
                count = len(segments.get(segment, []))
                if count != runs:
                    return f"{name}, {scenario}, {segment}: {count} campioni invece di {runs}"
    for name, other in (("pr", "riferimento"), ("riferimento", "pr")):
        missing = latency[other].keys() - latency[name].keys()
        if missing:
            return f"{name}: scenari mancanti: {', '.join(sorted(missing))}"
    return None


def order(i):
    """Chi parte per primo cambia a ogni prova: il riscaldamento della macchina non favorisce nessuno."""
    return ("pr", "riferimento") if i % 2 else ("riferimento", "pr")


def statistic(values, stat):
    s = sorted(values)
    return median(s) if stat == "mediana" else percentile(s, 95)


def bootstrap_diff(after, before, stat, resamples=AB_RESAMPLES, seed=AB_SEED):
    """Intervallo al 95% di statistic(dopo) − statistic(prima), ricampionando i due gruppi."""
    rng = random.Random(seed)
    diffs = []
    for _ in range(resamples):
        a = [after[rng.randrange(len(after))] for _ in after]
        b = [before[rng.randrange(len(before))] for _ in before]
        diffs.append(statistic(a, stat) - statistic(b, stat))
    diffs.sort()
    return diffs[int(0.025 * resamples)], diffs[int(0.975 * resamples) - 1]


def compare_ab(after, before):
    """Una riga per misura controllata; le misure peggiorate oltre la soglia pratica."""
    rows, worse = [], []
    checked = {metric: stat for metric, (stat, _tolerance, _margin) in CHECKS.items()}
    checked.update({f"latenza.{segment}_ms": "mediana" for segment in AB_LATENCY})
    for metric, stat in checked.items():
        a, b = after.get(metric), before.get(metric)
        if not a or not b:
            continue
        unit = METRICS.get(metric, ("", "ms"))[1]
        base, now = statistic(b, stat), statistic(a, stat)
        low, high = bootstrap_diff(a, b, stat)
        threshold = max(AB_TOLERANCE * abs(base), AB_MARGIN.get(unit, 0.0))
        bad = low > threshold
        if bad:
            worse.append(metric)
        rows.append({"misura": metric, "statistica": stat, "unita": unit, "riferimento": base, "pr": now,
                     "basso": low, "alto": high, "soglia": threshold, "campioni": (len(a), len(b)),
                     "esito": "PEGGIORATA" if bad else ("migliorata" if high < -threshold else "ok")})
    return rows, worse


def ab_markdown(rows, ref, runs, subject="pull request", title="Prima e dopo nella stessa corsa"):
    of_subject = {"pull request": "della pull request", "main": "di main"}[subject]
    lines = [
        "## " + title,
        "",
        f"Le prove {of_subject} e del riferimento (commit {ref.get('commit', '?')}) si alternano sulla "
        f"stessa macchina, {runs} per parte. Una misura è peggiorata se tutto l'intervallo al 95% della "
        f"differenza (bootstrap, {AB_RESAMPLES} ricampionamenti) sta sopra la soglia: il {AB_TOLERANCE:.0%} del "
        "riferimento o il margine minimo, il più grande.",
        "",
        f"| Misura | Riferimento | {subject[0].upper() + subject[1:]} | Differenza, intervallo al 95% | "
        "Soglia | Campioni | Esito |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    for r in rows:
        u = r["unita"]
        lines.append(f"| `{r['misura']}` ({r['statistica']}) | {fmt(r['riferimento'])} {u} | {fmt(r['pr'])} {u} | "
                     f"{fmt(r['basso'])} … {fmt(r['alto'])} {u} | +{fmt(r['soglia'])} {u} | "
                     f"{r['campioni'][0]} / {r['campioni'][1]} | {r['esito']} |")
    return "\n".join(lines) + "\n"


if __name__ == "__main__":
    main()
