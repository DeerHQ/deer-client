#!/usr/bin/env python3
"""Storico delle prestazioni di deer client.

Ogni corsa del banco di prova su main lascia il suo bench.json in un ramo di
soli dati (`prestazioni-storico`), un file per corsa: così lo storico non
dipende dallo spazio degli artifact di GitHub e si legge con git. Lo stesso
ramo porta la tendenza già disegnata (README.md e un SVG per serie).

Uso:
  python3 -I scripts/storico.py aggiungi --rapporto bench.json --serie corse --corsa 123
      # aggiunge <serie>/<data>-<commit>.json al ramo, rifà la tendenza e pubblica
  python3 -I scripts/storico.py tendenza <cartella dello storico> [--serie corse] [--ultime 30]
      # scrive tendenza-<serie>.md e tendenza-<serie>.svg (in --uscita, o nella cartella)

Per leggerlo: git fetch origin prestazioni-storico, poi
git worktree add ../storico origin/prestazioni-storico. Vedi BUILD.md.
Niente dipendenze oltre a Python e git.
"""
import argparse
import html
import json
import os
import pathlib
import re
import shutil
import subprocess
import sys
import tempfile

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import bench  # noqa: E402

BRANCH = "prestazioni-storico"
# Le serie: le corse su main (profilo ci) e il profilo completo notturno.
SERIES = {"corse": "Corse su main (profilo ci)", "notturno": "Profilo completo notturno"}
AUTHOR = ["-c", "user.name=github-actions[bot]",
          "-c", "user.email=41898282+github-actions[bot]@users.noreply.github.com"]
PUSH_ATTEMPTS = 3

# I colori del grafico: una sola serie, testo e griglia neutri.
INK, MUTED, GRID, LINE, SURFACE = "#191919", "#666666", "#e7e7e7", "#257de0", "#ffffff"


def main():
    ap = argparse.ArgumentParser(description="Storico delle prestazioni di deer client")
    sub = ap.add_subparsers(dest="comando", required=True)
    add = sub.add_parser("aggiungi", help="aggiunge un rapporto al ramo dello storico e lo pubblica")
    add.add_argument("--rapporto", help="il bench.json della corsa")
    add.add_argument("--da-ambiente", metavar="NOME",
                     help="il rapporto sta in questa variabile d'ambiente (l'uscita di un altro lavoro)")
    add.add_argument("--serie", choices=sorted(SERIES), default="corse")
    add.add_argument("--corsa", help="l'identificatore della corsa della CI")
    add.add_argument("--ramo", default=BRANCH)
    add.add_argument("--remoto", default="origin")
    add.add_argument("--ultime", type=int, default=30, help="corse nella tendenza (30)")
    trend = sub.add_parser("tendenza", help="scrive la tabella e il grafico della tendenza")
    trend.add_argument("cartella", help="una copia del ramo dello storico")
    trend.add_argument("--serie", choices=sorted(SERIES), default="corse")
    trend.add_argument("--ultime", type=int, default=30)
    trend.add_argument("--uscita", help="dove scrivere (predefinita: la cartella dello storico)")
    give = sub.add_parser("uscita", help="scrive il rapporto, su una riga, tra le uscite del lavoro della CI")
    give.add_argument("--rapporto", required=True)
    give.add_argument("--nome", default="bench")
    args = ap.parse_args()

    if args.comando == "tendenza":
        root = pathlib.Path(args.cartella)
        out = pathlib.Path(args.uscita) if args.uscita else root
        out.mkdir(parents=True, exist_ok=True)
        reports = load_series(root, args.serie)
        if not reports:
            sys.exit(f"nessun rapporto in {root / args.serie}")
        table = trend_markdown(reports, args.serie, args.ultime)
        (out / f"tendenza-{args.serie}.md").write_text(table, encoding="utf-8")
        (out / f"tendenza-{args.serie}.svg").write_text(trend_svg(reports, args.serie, args.ultime),
                                                        encoding="utf-8")
        print(table)
        return

    if args.comando == "uscita":
        line = job_output(pathlib.Path(args.rapporto), args.nome)
        if line and os.environ.get("GITHUB_OUTPUT"):
            with open(os.environ["GITHUB_OUTPUT"], "a", encoding="utf-8") as f:
                f.write(line + "\n")
        print(f"Rapporto tra le uscite del lavoro: {len(line)} caratteri" if line
              else "::warning::nessun rapporto da passare allo storico")
        return

    if bool(args.rapporto) == bool(args.da_ambiente):
        sys.exit("aggiungi vuole --rapporto oppure --da-ambiente")
    if args.da_ambiente:
        text = os.environ.get(args.da_ambiente, "").strip()
    else:
        path = pathlib.Path(args.rapporto)
        text = path.read_text(encoding="utf-8") if path.exists() else ""
    if not text:
        # La corsa è caduta prima del rapporto: niente da conservare, e non è un errore dello storico.
        print("::warning::nessun rapporto da aggiungere allo storico: la corsa non lo ha prodotto")
        return
    report = json.loads(text)
    name = add_report(bench.ROOT, args.remoto, args.ramo, args.serie, report, args.corsa, args.ultime)
    print(f"Storico: {name} aggiunto al ramo {args.ramo}")
    summary = os.environ.get("GITHUB_STEP_SUMMARY")
    if summary:
        with open(summary, "a", encoding="utf-8") as f:
            f.write(f"Storico: `{name}` aggiunto al ramo `{args.ramo}`.\n")


def job_output(path, name="bench"):
    """«nome=<rapporto su una riga>» per GITHUB_OUTPUT: così il rapporto passa al lavoro dello
    storico senza un artifact. Vuoto se il rapporto non c'è. I campioni grezzi non passano."""
    if not path.exists():
        return ""
    report = json.loads(path.read_text(encoding="utf-8"))
    report.pop("campioni", None)
    return f"{name}=" + json.dumps(report, ensure_ascii=False, separators=(",", ":"))


# ------------------------------------------------------------------ il ramo dei dati

def git(args, cwd, check=True):
    # In CI la copia del repository è parziale (sparse-checkout) e la copia di lavoro del ramo dei
    # dati erediterebbe la regola: i rapporti già scritti non si vedrebbero, e «git add» si
    # rifiuterebbe di aggiungere quelli nuovi. Qui la regola non vale.
    return subprocess.run(["git", "-c", "core.sparseCheckout=false", *args], cwd=cwd, capture_output=True, text=True, check=check)


def file_name(report):
    """<data>-<commit>.json: l'ordine dei nomi è l'ordine del tempo."""
    date = re.sub(r"[^0-9TZ-]", "", report["data"])
    commit = re.sub(r"[^0-9a-zA-Z-]", "", str(report.get("commit", ""))) or "senza-commit"
    return f"{date}-{commit}.json"


def add_report(repo, remote, branch, series, report, run=None, last=30):
    """Aggiunge il rapporto al ramo dei dati con un commit e lo pubblica; il nome del file aggiunto.

    Lavora in una copia di lavoro a parte, senza toccare quella del repository. Se nel
    frattempo un'altra corsa ha pubblicato, rilegge il ramo e riprova.
    """
    if run:
        report = dict(report, corsa=str(run))
    name = f"{series}/{file_name(report)}"
    error = ""
    for _ in range(PUSH_ATTEMPTS):
        work = pathlib.Path(tempfile.mkdtemp(prefix="deer-storico-"))
        try:
            parent = checkout_data_branch(repo, remote, branch, work)
            target = work / name
            target.parent.mkdir(parents=True, exist_ok=True)
            target.write_text(json.dumps(report, indent=1, ensure_ascii=False) + "\n", encoding="utf-8")
            write_trends(work, last)
            git(["add", "-A"], work)
            tree = git(["write-tree"], work).stdout.strip()
            made = git([*AUTHOR, "commit-tree", tree, *(["-p", parent] if parent else []),
                        "-m", f"Storico: {name}"], work).stdout.strip()
            push = git(["push", "-q", remote, f"{made}:refs/heads/{branch}"], work, check=False)
            if push.returncode == 0:
                return name
            error = push.stderr.strip()
        finally:
            git(["worktree", "remove", "--force", str(work)], repo, check=False)
            shutil.rmtree(work, ignore_errors=True)
            git(["worktree", "prune"], repo, check=False)
    raise RuntimeError(f"il ramo {branch} non si è potuto pubblicare su {remote}: {error}")


def checkout_data_branch(repo, remote, branch, work):
    """La punta del ramo dei dati in `work`, e il suo commit; se il ramo non c'è ancora, una
    cartella vuota e None: il primo commit nasce senza storia, staccato dal codice."""
    found = git(["ls-remote", "--exit-code", "--heads", remote, f"refs/heads/{branch}"], repo, check=False)
    if found.returncode == 0:
        git(["fetch", "-q", "--no-tags", remote, f"refs/heads/{branch}"], repo)
        tip = git(["rev-parse", "FETCH_HEAD"], repo).stdout.strip()
        git(["worktree", "add", "-q", "--detach", "--force", str(work), tip], repo)
        return tip
    if found.returncode == 2:
        git(["worktree", "add", "-q", "--detach", "--force", "--no-checkout", str(work), "HEAD"], repo)
        git(["read-tree", "--empty"], work)
        return None
    raise RuntimeError(f"{remote} non risponde: {found.stderr.strip()}")


def write_trends(root, last):
    """README.md e un SVG per serie, dentro il ramo: lo storico si guarda da GitHub senza strumenti."""
    parts = ["# Storico delle prestazioni di deer client", "",
             "Un file per corsa del banco di prova, scritto dal workflow `prestazioni` "
             "(`scripts/storico.py`, BUILD.md nel ramo `main`). Questo ramo porta solo dati: "
             "non si unisce a `main`.", ""]
    for series in SERIES:
        reports = load_series(root, series)
        if not reports:
            continue
        (root / f"tendenza-{series}.svg").write_text(trend_svg(reports, series, last), encoding="utf-8")
        parts += [f"![{SERIES[series]}](tendenza-{series}.svg)", "", trend_markdown(reports, series, last)]
    (root / "README.md").write_text("\n".join(parts), encoding="utf-8")


# ------------------------------------------------------------------ la tendenza

def load_series(root, series):
    """I rapporti di una serie, dal più vecchio; un file che non si legge si salta con un avviso."""
    reports = []
    for path in sorted((pathlib.Path(root) / series).glob("*.json")):
        try:
            report = json.loads(path.read_text(encoding="utf-8"))
            report["metriche"], report["data"]
        except (ValueError, KeyError, TypeError):
            print(f"::warning::{path.name} non è un rapporto del banco di prova: saltato", file=sys.stderr)
            continue
        reports.append(report)
    return sorted(reports, key=lambda r: r["data"])


def series_values(reports, metric, stat):
    """La statistica controllata della misura, corsa per corsa (None dove manca)."""
    return [r["metriche"].get(metric, {}).get(stat) for r in reports]


def trend_markdown(reports, series, last=30):
    reports = reports[-last:]
    first, latest = reports[0], reports[-1]
    lines = [
        f"## {SERIES.get(series, series)}: tendenza",
        "",
        f"{len(reports)} corse, dal {first['data']} (commit {first.get('commit', '?')}) al {latest['data']} "
        f"(commit {latest.get('commit', '?')}). «Prima» è la mediana delle corse precedenti all'ultima.",
        "",
        "| Misura | Ultima | Prima | Differenza | Minimo | Massimo | Corse |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    for metric, (stat, _tolerance, _margin) in bench.CHECKS.items():
        values = [v for v in series_values(reports, metric, stat) if v is not None]
        now = series_values(reports[-1:], metric, stat)[0]
        if not values or now is None:
            continue
        unit = bench.METRICS.get(metric, ("", ""))[1]
        before = sorted(v for v in series_values(reports[:-1], metric, stat) if v is not None)
        if before:
            base = bench.median(before)
            change = f"{(now - base) / base * 100:+.1f}%" if base else f"{bench.fmt(now - base)} {unit}"
            base_text = f"{bench.fmt(base)} {unit}"
        else:
            change, base_text = "", ""
        lines.append(f"| `{metric}` ({stat}) | {bench.fmt(now)} {unit} | {base_text} | {change} | "
                     f"{bench.fmt(min(values))} {unit} | {bench.fmt(max(values))} {unit} | {len(values)} |")
    return "\n".join(lines) + "\n"


def trend_svg(reports, series, last=30):
    """Un riquadro per misura: una linea, la scala scritta (minimo e massimo), l'ultimo valore in chiaro."""
    reports = reports[-last:]
    metrics = [(m, stat) for m, (stat, _t, _m) in bench.CHECKS.items()
               if any(v is not None for v in series_values(reports, m, stat))]
    columns, cell_w, cell_h, top = 4, 250, 120, 56
    rows = max(1, -(-len(metrics) // columns))
    width, height = columns * cell_w + 20, top + rows * cell_h + 10
    first, latest = reports[0], reports[-1]
    out = [
        f'<svg xmlns="http://www.w3.org/2000/svg" width="{width}" height="{height}" '
        f'viewBox="0 0 {width} {height}" font-family="system-ui, sans-serif" role="img">',
        f"<title>{html.escape(SERIES.get(series, series))}: tendenza</title>",
        f'<rect width="{width}" height="{height}" fill="{SURFACE}"/>',
        f'<text x="14" y="24" font-size="15" font-weight="600" fill="{INK}">'
        f"{html.escape(SERIES.get(series, series))}: tendenza</text>",
        f'<text x="14" y="42" font-size="11" fill="{MUTED}">{len(reports)} corse, dal '
        f"{html.escape(first['data'])} al {html.escape(latest['data'])} (commit "
        f"{html.escape(str(latest.get('commit', '?')))}). Ogni riquadro ha la sua scala: minimo e massimo "
        "a sinistra, ultimo valore a destra.</text>",
    ]
    for i, (metric, stat) in enumerate(metrics):
        x0, y0 = 10 + (i % columns) * cell_w, top + (i // columns) * cell_h
        out += panel(x0, y0, cell_w, cell_h, metric, stat, series_values(reports, metric, stat))
    out.append("</svg>")
    return "\n".join(out) + "\n"


def panel(x0, y0, w, h, metric, stat, values):
    unit = bench.METRICS.get(metric, ("", ""))[1]
    present = [v for v in values if v is not None]
    low, high = min(present), max(present)
    left, right, plot_top, plot_bottom = x0 + 48, x0 + w - 62, y0 + 30, y0 + h - 18
    span = (high - low) or 1.0

    def px(index):
        return left + (right - left) * (index / (len(values) - 1) if len(values) > 1 else 0.5)

    def py(value):
        return plot_bottom - (plot_bottom - plot_top) * ((value - low) / span if high > low else 0.5)

    out = [
        f'<text x="{x0 + 4}" y="{y0 + 16}" font-size="11" font-weight="600" fill="{INK}">'
        f"{html.escape(metric)} <tspan font-weight=\"400\" fill=\"{MUTED}\">{stat}, {html.escape(unit)}</tspan></text>",
        f'<line x1="{left}" y1="{plot_top}" x2="{right}" y2="{plot_top}" stroke="{GRID}"/>',
        f'<line x1="{left}" y1="{plot_bottom}" x2="{right}" y2="{plot_bottom}" stroke="{GRID}"/>',
        f'<text x="{left - 6}" y="{plot_top + 4}" font-size="10" text-anchor="end" fill="{MUTED}">'
        f"{bench.fmt(high)}</text>",
        f'<text x="{left - 6}" y="{plot_bottom + 4}" font-size="10" text-anchor="end" fill="{MUTED}">'
        f"{bench.fmt(low)}</text>",
    ]
    # Una corsa senza la misura spezza la linea: niente tratti inventati.
    segment = []
    for index, value in enumerate([*values, None]):
        if value is not None:
            segment.append(f"{px(index):.1f},{py(value):.1f}")
            continue
        if len(segment) > 1:
            out.append(f'<polyline points="{" ".join(segment)}" fill="none" stroke="{LINE}" stroke-width="2" '
                       'stroke-linejoin="round" stroke-linecap="round"/>')
        segment = []
    last_index = max(i for i, v in enumerate(values) if v is not None)
    cx, cy = px(last_index), py(values[last_index])
    out += [
        f'<circle cx="{cx:.1f}" cy="{cy:.1f}" r="4" fill="{LINE}" stroke="{SURFACE}" stroke-width="2"/>',
        f'<text x="{right + 8}" y="{cy + 4:.1f}" font-size="11" font-weight="600" fill="{INK}">'
        f"{bench.fmt(values[last_index])}</text>",
    ]
    return out


if __name__ == "__main__":
    main()
