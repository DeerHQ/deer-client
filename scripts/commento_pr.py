#!/usr/bin/env python3
"""Il rapporto prima/dopo come commento sulla pull request.

Un solo commento per pull request: si riconosce da un marcatore nascosto e a
ogni corsa si aggiorna (PATCH), non se ne aggiunge un altro. Se il token non
può scrivere (una pull request da un fork ha il token in sola lettura), lo
script avvisa e finisce con 0: il rapporto resta nel riepilogo del lavoro.

Il token arriva da GITHUB_TOKEN, nell'ambiente, mai negli argomenti.

Uso: commento_pr.py --repo PROPRIETARIO/NOME --pr N --rapporto confronto.md
         [--corsa URL] [--commit SHA] [--esito success|failure|...]
"""
import argparse
import json
import os
import pathlib
import sys
import urllib.error
import urllib.request

API = "https://api.github.com"
MARKER = "<!-- deer-client-prestazioni -->"
# Un commento di GitHub tiene 65.536 caratteri: il rapporto più lungo si taglia.
LIMIT = 60_000


def call(method, path, token, body=None):
    request = urllib.request.Request(
        API + path, method=method, data=json.dumps(body).encode("utf-8") if body is not None else None,
        headers={"Authorization": "Bearer " + token, "Accept": "application/vnd.github+json",
                 "X-GitHub-Api-Version": "2022-11-28", "Content-Type": "application/json"})
    with urllib.request.urlopen(request, timeout=30) as response:
        text = response.read()
    return json.loads(text) if text else None


def compose(report, run_url=None, commit=None, outcome=None):
    """Il testo del commento: marcatore, esito, rapporto e da dove viene."""
    lines = [MARKER]
    if report is None:
        lines += ["## Prima e dopo nella stessa corsa", "",
                  "Questa corsa non ha prodotto il confronto: è caduta prima (compilazione o prova non finita)."]
    else:
        if len(report) > LIMIT:
            report = report[:LIMIT] + "\n\n… (tagliato: il rapporto intero è nel riepilogo del lavoro)"
        lines.append(report.rstrip())
    notes = []
    if outcome:
        notes.append("Esito del confronto: " + {"success": "nessuna misura peggiorata",
                                                 "failure": "**fallito**", "skipped": "non eseguito"}.get(outcome, outcome)
                     + ".")
    if commit:
        notes.append(f"Commit {commit[:7]}.")
    if run_url:
        notes.append(f"[Riepilogo e log della corsa]({run_url}).")
    notes.append("Questo commento si aggiorna a ogni corsa (BUILD.md).")
    return "\n".join(lines) + "\n\n" + " ".join(notes) + "\n"


def find_comment(comments):
    """L'identificatore del commento con il marcatore, il più vecchio; None se non c'è."""
    for comment in comments:
        if MARKER in (comment.get("body") or ""):
            return comment["id"]
    return None


def publish(repo, pr, body, token, call=call):
    """Aggiorna il commento con il marcatore, o lo crea. Restituisce «aggiornato» o «creato»."""
    page = 1
    while True:
        comments = call("GET", f"/repos/{repo}/issues/{pr}/comments?per_page=100&page={page}", token) or []
        found = find_comment(comments)
        if found is not None:
            call("PATCH", f"/repos/{repo}/issues/comments/{found}", token, {"body": body})
            return "aggiornato"
        if len(comments) < 100:
            break
        page += 1
    call("POST", f"/repos/{repo}/issues/{pr}/comments", token, {"body": body})
    return "creato"


def run(repo, pr, report_path, token, run_url=None, commit=None, outcome=None, call=call):
    """Pubblica e dice com'è andata; non fa mai cadere il lavoro."""
    if not token:
        print("::warning::GITHUB_TOKEN non impostato: nessun commento sulla pull request")
        return 0
    path = pathlib.Path(report_path)
    report = path.read_text(encoding="utf-8") if path.exists() else None
    body = compose(report, run_url, commit, outcome)
    try:
        print(f"Commento sulla pull request #{pr}: {publish(repo, pr, body, token, call)}")
    except urllib.error.HTTPError as error:
        # 403 e 404: il token è in sola lettura (pull request da un fork) o non ha pull-requests: write.
        print(f"::warning::commento sulla pull request non scritto (HTTP {error.code}): "
              "il rapporto resta nel riepilogo del lavoro")
    except (urllib.error.URLError, OSError, ValueError) as error:
        print(f"::warning::commento sulla pull request non scritto ({type(error).__name__}): "
              "il rapporto resta nel riepilogo del lavoro")
    return 0


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", required=True)
    parser.add_argument("--pr", required=True, type=int)
    parser.add_argument("--rapporto", required=True)
    parser.add_argument("--corsa", help="l'indirizzo della corsa")
    parser.add_argument("--commit")
    parser.add_argument("--esito", help="l'esito del passo del confronto")
    args = parser.parse_args()
    sys.exit(run(args.repo, args.pr, args.rapporto, os.environ.get("GITHUB_TOKEN"), args.corsa, args.commit,
                 args.esito))


if __name__ == "__main__":
    main()
