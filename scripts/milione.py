#!/usr/bin/env python3
"""Lo scorrimento di un milione di righe e le tabelle larghe, su ogni motore.

    python3 -I scripts/milione.py                             # tutti i motori, uno alla volta
    python3 -I scripts/milione.py --motori mysql,oracle       # solo questi
    python3 -I scripts/milione.py --tabella                   # la tabella Markdown dai JSON già scritti
    python3 -I scripts/milione.py --tabella --scrivi BUILD.md   # la mette tra i suoi segni

Per ogni motore lancia scripts/live-engine.sh (container usa e getta) con il
banco `:drivers:live-tests:scrollBench` e scrive in <uscita>/<motore>.json le
misure e le loro statistiche. Un motore che fallisce non ferma gli altri: il
suo JSON ha l'errore e quello che era stato misurato fin lì, la tabella lo dice
e il comando finisce con codice 1. Se Docker Hub risponde 429 aspetta e riprova.

La definizione di «attesa» e che cosa si misura sono in BUILD.md,
«Un milione di righe e tabelle larghe per motore». Servono JDK 25 e docker.
"""
import argparse
import datetime
import json
import os
import pathlib
import re
import signal
import subprocess
import sys
import time

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import bench  # noqa: E402

ROOT = bench.ROOT
# Le altre versioni di PostgreSQL usano lo stesso driver e la stessa strategia: una basta.
ENGINES = ["mysql", "mariadb", "postgresql-17", "sqlserver", "oracle", "clickhouse", "trino", "cockroachdb",
           "h2-server"]
THRESHOLD_MS = 100.0
MILLION = 1_000_000
BEGIN = "<!-- milione: inizio della tabella scritta da scripts/milione.py -->"
END = "<!-- milione: fine -->"
RATE_LIMIT = re.compile(r"toomanyrequests|429 Too Many Requests|pull rate limit", re.I)


# ------------------------------------------------------------ statistiche

def summary(waits):
    """Mediana, percentili (al rango più vicino, valori misurati) e quante attese passano la soglia."""
    if not waits:
        return None
    s = bench.stats(waits)
    return {"pagine": s["campioni"], "mediana": s["mediana"], "p95": s["p95"], "p99": s["p99"], "max": s["max"],
            "oltre_soglia": sum(w > THRESHOLD_MS for w in waits), "senza_attesa": sum(w == 0 for w in waits)}


def with_statistics(report):
    for x in report.get("scenari", []):
        x["statistiche"] = summary(x.get("attese_ms", []))
    return report


# ------------------------------------------------------------ giro dei motori

def run_engine(engine, args, out):
    """Un motore dall'inizio alla fine; ritorna il rapporto, con «errore» se non è finito bene."""
    target = out / f"{engine}.json"
    target.unlink(missing_ok=True)
    scroll = ["--uscita", str(target), "--blocchi", str(args.blocchi), "--righe-larghe", str(args.righe_larghe),
              "--ritmo", str(args.ritmo), "--rtt", str(args.rtt), "--righe-rtt", str(args.righe_rtt),
              "--prove", str(args.prove)]
    command = [str(ROOT / "scripts" / "live-engine.sh"), engine, "--", "./gradlew", "--no-daemon", "--console=plain",
               ":drivers:live-tests:scrollBench", "-PscrollArgs=" + " ".join(scroll)]
    log = out / f"{engine}.log"
    start = time.monotonic()
    for attempt in range(1, args.tentativi + 1):
        code, error = run_once(command, log, engine, attempt, args.minuti * 60)
        text = log.read_text(encoding="utf-8", errors="replace")
        if code == 0 or target.exists() or not RATE_LIMIT.search(text) or attempt == args.tentativi:
            break
        print(f"{engine}: Docker Hub limita gli scaricamenti, riprovo tra {args.pausa} s", flush=True)
        time.sleep(args.pausa)
    report = read_json(target) or {"motore": engine, "scenari": [], "caricamenti": []}
    m = re.search(rf"^{re.escape(engine)} risponde: (\S+)$", text, re.M)
    report.update({
        "motore": engine, "immagine": m.group(1) if m else "?",
        "data": datetime.datetime.now(datetime.timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ"),
        "versione": bench.version(), "commit": bench.commit(), "macchina": bench.machine(),
        "sistema": bench.operating_system(), "durata_s": round(time.monotonic() - start),
    })
    partial = [x for x in report["caricamenti"] + report["scenari"] if x.get("errore")]
    if error:
        report["errore"] = error
    elif code != 0 and not partial and not any(wrong_rows(x) for x in report["scenari"]):
        report["errore"] = f"finito con codice {code}: {last_error(text)}"
    target.write_text(json.dumps(with_statistics(report), indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
    return report, code == 0


def run_once(command, log, engine, attempt, timeout):
    # live-engine.sh mette questi due valori nel nome del container: così, se va fermato, si toglie proprio il suo.
    run = f"milione{os.getpid()}"
    env = dict(os.environ, GITHUB_RUN_ID=run, GITHUB_RUN_ATTEMPT=str(attempt))
    # Con il tetto di 1 GB della CI Trino passa il tempo a raccogliere memoria: i dati sono tutti nel suo heap.
    env.setdefault("DEER_LIVE_TRINO_HEAP", "4g")
    # Con i 256 MB della CI CockroachDB non riesce a caricare la tabella da 500 colonne in una transazione.
    env.setdefault("DEER_LIVE_COCKROACHDB_SQL_MEMORY", "1GiB")
    with log.open("w", encoding="utf-8") as sink:
        proc = subprocess.Popen(command, cwd=ROOT, env=env, stdout=sink, stderr=subprocess.STDOUT,
                                start_new_session=True)
        try:
            return proc.wait(timeout=timeout), None
        except subprocess.TimeoutExpired:
            stop(proc)
            return 1, f"fermato dopo {timeout // 60} minuti"
        except KeyboardInterrupt:
            stop(proc)
            raise
        finally:
            subprocess.run(["docker", "rm", "-f", f"deer-client-live-{engine}-{run}-{attempt}"],
                           stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)


def stop(proc):
    os.killpg(proc.pid, signal.SIGTERM)
    try:
        proc.wait(timeout=20)
    except subprocess.TimeoutExpired:
        os.killpg(proc.pid, signal.SIGKILL)
        proc.wait()


def last_error(text):
    """La riga che dice perché, tra quelle dello script, di docker e di Gradle."""
    lines = [x.strip() for x in text.splitlines() if x.strip()]
    for pattern in (r"^Exception in thread", r"non risponde dopo|si è fermato", r"^docker: |Error response",
                    r"^\* What went wrong", r"rror"):
        for i, line in enumerate(lines):
            if re.search(pattern, line):
                return (lines[i + 1] if line.startswith("* What") and i + 1 < len(lines) else line)[:300]
    return lines[-1][:300] if lines else "nessuna uscita"


def read_json(path):
    try:
        return json.loads(path.read_text(encoding="utf-8"))
    except (OSError, ValueError):
        return None


# ------------------------------------------------------------ tabella

def wrong_rows(x):
    return any(x.get(k) for k in ("righe_perse", "righe_doppie", "righe_fuori_ordine"))


def number(v, digits=1):
    """Un numero all'italiana, senza zeri che non dicono niente."""
    text = f"{v:,.{digits}f}"
    return text.replace(",", "\0").replace(".", ",").replace("\0", ".")


def ms(v):
    return "0" if v == 0 else number(v, 0 if v >= 1000 else 1 if v >= 1 else 2)


def cell(text):
    return str(text).replace("|", "\\|").replace("\n", " ")


def rows_cell(x):
    read = x.get("righe_lette")
    if read is None:
        return "—"
    if wrong_rows(x):
        return (f"{number(read, 0)}: **{x['righe_perse']} perse, {x['righe_doppie']} doppie, "
                f"{x['righe_fuori_ordine']} fuori ordine**")
    if x.get("errore") or read != x["righe"]:
        return f"**{number(read, 0)} su {number(x['righe'], 0)}**"
    return number(read, 0)


def first_cell(x):
    v = sorted(x.get("prima_pagina_ms", []))
    return ms(bench.median(v)) if v else "—"


def waits_cells(x):
    s = x.get("statistiche") or summary(x.get("attese_ms", []))
    if not s:
        return ["—"] * 5
    over = str(s["oltre_soglia"])
    return [ms(s["mediana"]), ms(s["p95"]), ms(s["p99"]), ms(s["max"]), f"**{over}**" if over != "0" else over]


def verdict(report):
    """Il criterio della issue sul milione di righe in locale, detto solo da ciò che si è letto."""
    if report.get("errore"):
        return "non finito"
    loads = [x for x in report.get("caricamenti", []) if x["tabella"] == "dc_milione" and x.get("errore")]
    million = [x for x in report["scenari"] if x["tabella"] == "dc_milione" and x["rtt_ms"] == 0]
    if any(wrong_rows(x) for x in million):
        return "**righe sbagliate**"
    if loads or not million or any(x.get("errore") or x["righe"] < MILLION or x.get("righe_lette") != x["righe"]
                                   for x in million):
        return "non misurato per intero"
    late = []
    for x in million:
        s = x.get("statistiche") or summary(x["attese_ms"])
        if s["oltre_soglia"]:
            how = "a ritmo" if x["lettura"] == "ritmo" else "saltando in fondo"
            late.append((x["lettura"], f"{how}, auto-commit {commit_mode(x)}: {number(s['oltre_soglia'], 0)} "
                                       f"su {number(s['pagine'], 0)}, massima {ms(s['max'])} ms"))
    if not late:
        return "raggiunto"
    head = "**non raggiunto**" if any(k == "ritmo" for k, _ in late) else "raggiunto a ritmo"
    return head + "; oltre " + "; ".join(t for _, t in late)


def commit_mode(x):
    return "acceso" if x["autocommit"] else "spento"


def wide_key(report, x):
    return report["motore"], x["autocommit"], x["colonne"], x["rtt_ms"]


def markdown(reports):
    """La tabella per motore; un motore o uno scenario non finito resta, con il suo errore."""
    million = [(r, x) for r in reports for x in r.get("scenari", []) if x["tabella"] == "dc_milione"]
    wide = [(r, x) for r in reports for x in r.get("scenari", []) if x["tabella"] != "dc_milione"]
    out = []
    head = next((r for r in reports if r.get("macchina") and r.get("heap_massimo_mb")), None)
    if head:
        m = head["macchina"]
        days = sorted({r["data"][:10] for r in reports if r.get("data")})
        commits = sorted({r["commit"] for r in reports if r.get("commit")})
        out += [f"Misurato il {' e il '.join([days[0], days[-1]] if len(days) > 1 else days)} "
                f"({head['sistema']}, {m['processore']}, {m['core']} core, "
                f"{m['memoria_gb']} GB, docker sulla stessa macchina), JDK {head['jdk']}, heap massimo "
                f"{number(head['heap_massimo_mb'], 0)} MB, commit {', '.join(commits)}. Tempi in ms.", ""]
    out += ["Il criterio, un milione di righe senza latenza:", "",
            "| Motore | Nessuna attesa oltre 100 ms | Lettura a blocchi | Durata del giro |",
            "| --- | --- | --- | ---: |"]
    for r in reports:
        lasted = f"{number(r['durata_s'] / 60, 1)} min" if r.get("durata_s") is not None else "—"
        out.append(f"| {r['motore']} | {verdict(r)} | {'`' + r['lettura_a_blocchi'] + '`' if r.get('lettura_a_blocchi') else '—'} "
                   f"| {lasted} |")
    out += ["", "Lo scorrimento (`ritmo`: l'utente scende a velocità costante; `fondo`: salta in fondo a ogni pagina):", "",
            "| Motore | Auto-commit | RTT | Lettura | Righe lette | Prima pagina | Attesa mediana | p95 | p99 | massima "
            "| Oltre 100 ms |",
            "| --- | --- | ---: | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for r, x in million:
        out.append("| " + " | ".join([r["motore"], commit_mode(x), str(x["rtt_ms"]), x["lettura"], rows_cell(x),
                                      first_cell(x), *waits_cells(x)]) + " |")
    out += ["", "La memoria con un milione di righe, in MB, senza latenza, saltando in fondo:", "",
            "| Motore | Auto-commit | Heap vivo in più dopo la prima pagina | Righe caricate al limite di "
            "memoria | Attesa con «Carica comunque», una per lettura | Stima dell'app alla fine | Heap vivo in più alla fine "
            "| Heap usato, massimo visto |",
            "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: |"]
    for r, x in million:
        if x["rtt_ms"] or x["lettura"] != "fondo":
            continue
        limit = ", ".join(number(v, 0) for v in x.get("limite_a_righe", [])) or "mai raggiunto"
        asked = " / ".join(ms(v) for v in x.get("attese_al_limite_ms", [])) or "—"
        mem = [number(x[k]) if k in x else "—" for k in ("heap_dopo_prima_pagina_mb", "memoria_stimata_mb",
                                                         "heap_alla_fine_mb", "heap_massimo_usato_mb")]
        out.append("| " + " | ".join([r["motore"], commit_mode(x), mem[0], limit, asked, *mem[1:]]) + " |")
    out += ["", "Le tabelle larghe, saltando in fondo a ogni pagina; l'ultima colonna è la stessa lettura "
            "a ritmo:", "",
            "| Motore | Auto-commit | Colonne | RTT | Righe lette | Prima pagina | Pagina dopo, mediana | p95 | p99 "
            "| massima | Oltre 100 ms | Attesa massima a ritmo |",
            "| --- | --- | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: | ---: |"]
    paced = {wide_key(r, x): x for r, x in wide if x["lettura"] == "ritmo"}
    for r, x in wide:
        if x["lettura"] == "fondo":
            other = paced.get(wide_key(r, x))
            out.append("| " + " | ".join([r["motore"], commit_mode(x), str(x["colonne"]), str(x["rtt_ms"]),
                                          rows_cell(x), first_cell(x), *waits_cells(x),
                                          waits_cells(other)[3] if other else "—"]) + " |")
    notes = []
    for r in reports:
        if r.get("errore"):
            notes.append(f"- **{r['motore']}**: il giro non è finito: {cell(r['errore'])}")
        for x in r.get("caricamenti", []):
            if x.get("errore"):
                notes.append(f"- **{r['motore']}**: `{x['tabella']}` ({x['colonne']} colonne) non caricata: "
                             f"{cell(x['errore'])}")
        for x in r.get("scenari", []):
            slow = x.get("pagine_lente", [])
            if slow:
                pages = ", ".join(f"{number(p['pagina'], 0)} ({ms(p['ms'])} ms, di cui raccolta della memoria "
                                  f"{p['gc_ms']})" for p in slow[:3])
                notes.append(f"- **{r['motore']}**: `{x['tabella']}`, auto-commit {commit_mode(x)}, RTT {x['rtt_ms']}, "
                             f"{x['lettura']}: oltre 100 ms le pagine {pages}"
                             + (" e altre" if len(slow) > 3 else ""))
            if x.get("errore"):
                notes.append(f"- **{r['motore']}**: `{x['tabella']}`, auto-commit {commit_mode(x)}, RTT {x['rtt_ms']}, "
                             f"{x['lettura']}: {cell(x['errore'])}")
    if notes:
        out += ["", "Limiti, errori e pagine oltre 100 ms:", "", *notes]
    return "\n".join(out) + "\n"


def insert(document, table):
    """Il documento con la tabella tra i due segni; un errore se i segni non ci sono."""
    if document.count(BEGIN) != 1 or document.count(END) != 1 or document.index(BEGIN) > document.index(END):
        raise ValueError(f"nel documento servono una volta sola «{BEGIN}» e poi «{END}»")
    return document[:document.index(BEGIN)] + BEGIN + "\n\n" + table + "\n" + document[document.index(END):]


def load_reports(folder):
    found = {p.stem: read_json(p) for p in sorted(folder.glob("*.json"))}
    broken = [k for k, v in found.items() if v is None]
    if broken:
        print("JSON illeggibili: " + ", ".join(broken), file=sys.stderr)
    order = {e: i for i, e in enumerate(ENGINES)}
    return [found[k] for k in sorted(found, key=lambda k: (order.get(k, len(order)), k)) if found[k]]


def main():
    ap = argparse.ArgumentParser(description="Un milione di righe e tabelle larghe su ogni motore")
    ap.add_argument("--motori", default=",".join(ENGINES), help="motori di scripts/live-engine.sh, con le virgole")
    ap.add_argument("--uscita", default=str(ROOT / "build" / "milione"), help="cartella dei JSON e dei log")
    ap.add_argument("--blocchi", type=int, default=10, help="blocchi da 100.000 righe (10: un milione)")
    ap.add_argument("--righe-larghe", type=int, default=5000, help="righe di ogni tabella larga")
    ap.add_argument("--ritmo", type=int, default=20000, help="righe al secondo di chi scorre")
    ap.add_argument("--rtt", type=int, default=20, help="latenza della seconda parte, in ms; 0 per saltarla")
    ap.add_argument("--righe-rtt", type=int, default=40000, help="righe lette con quella latenza")
    ap.add_argument("--prove", type=int, default=3, help="misure della prima pagina e letture delle tabelle larghe")
    ap.add_argument("--minuti", type=int, default=30, help="tempo massimo per motore")
    ap.add_argument("--tentativi", type=int, default=4, help="tentativi se Docker Hub limita gli scaricamenti")
    ap.add_argument("--pausa", type=int, default=300, help="secondi tra due tentativi")
    ap.add_argument("--tabella", action="store_true", help="non misura: scrive la tabella dai JSON di --uscita")
    ap.add_argument("--scrivi", help="con --tabella: il documento in cui metterla, tra i suoi segni")
    args = ap.parse_args()
    out = pathlib.Path(args.uscita).resolve()
    if args.tabella:
        reports = load_reports(out)
        if not reports:
            sys.exit(f"nessun JSON in {out}")
        table = markdown(reports)
        if args.scrivi:
            path = pathlib.Path(args.scrivi)
            path.write_text(insert(path.read_text(encoding="utf-8"), table), encoding="utf-8")
        else:
            print(table)
        return 0
    if " " in str(out):
        sys.exit("la cartella di --uscita non può avere spazi")
    out.mkdir(parents=True, exist_ok=True)
    bad = []
    for engine in [e.strip() for e in args.motori.split(",") if e.strip()]:
        print(f"{engine}…", flush=True)
        try:
            report, ok = run_engine(engine, args, out)
        except OSError as e:
            print(f"{engine}: non partito: {e}", flush=True)
            bad.append(engine)
            continue
        problems = [x["errore"] for x in [report, *report["caricamenti"], *report["scenari"]] if x.get("errore")]
        print(f"{engine}: {verdict(report)}, {report['durata_s']} s"
              + "".join(f"\n  {p}" for p in problems), flush=True)
        if not ok:
            bad.append(engine)
    if bad:
        print("Non finiti bene: " + ", ".join(bad) + f" (log in {out})", flush=True)
    return 1 if bad else 0


if __name__ == "__main__":
    sys.exit(main())
