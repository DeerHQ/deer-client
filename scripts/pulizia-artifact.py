#!/usr/bin/env python3
"""Pulizia degli artifact delle pull request quando superano una soglia.

Lo spazio di GitHub per gli artifact è poco: quando si riempie, ogni job che
carica un artifact fallisce. Questo script somma gli artifact non scaduti del
repository e, se il totale supera la soglia, cancella quelli delle pull
request, dal più vecchio, finché il totale scende sotto la soglia.

Non tocca mai un artifact di un run che non viene da una pull request: quelli
di main, dei tag, dei rilasci e dei lanci a mano restano. Un run che non si
riesce a leggere conta come da conservare.

Il token arriva da GITHUB_TOKEN, nell'ambiente, mai negli argomenti.

Uso: pulizia-artifact.py --repo PROPRIETARIO/NOME --soglia-mb N [--prova]
"""

import argparse
import json
import os
import sys
import urllib.error
import urllib.request

API = "https://api.github.com"
# Gli eventi dei run i cui artifact si possono cancellare.
EVENTI_PR = {"pull_request", "pull_request_target"}


def chiama(metodo, percorso, token):
    richiesta = urllib.request.Request(
        API + percorso,
        method=metodo,
        headers={
            "Authorization": "Bearer " + token,
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        },
    )
    with urllib.request.urlopen(richiesta, timeout=30) as risposta:
        corpo = risposta.read()
    return json.loads(corpo) if corpo else None


def artifact_vivi(repo, token):
    pagina, tutti = 1, []
    while True:
        dati = chiama("GET", f"/repos/{repo}/actions/artifacts?per_page=100&page={pagina}", token)
        lotto = dati.get("artifacts", [])
        tutti += [a for a in lotto if not a.get("expired")]
        if len(lotto) < 100:
            return tutti
        pagina += 1


def da_cancellare(artifact, eventi, soglia):
    """Gli artifact da cancellare, dal più vecchio, per scendere sotto la soglia.

    `eventi` dice l'evento di ogni run (None se sconosciuto). Si cancellano
    solo artifact di run di pull request.
    """
    totale = sum(a["size_in_bytes"] for a in artifact)
    scelti = []
    candidati = sorted(
        (a for a in artifact if eventi.get((a.get("workflow_run") or {}).get("id")) in EVENTI_PR),
        key=lambda a: a["created_at"],
    )
    for a in candidati:
        if totale <= soglia:
            break
        scelti.append(a)
        totale -= a["size_in_bytes"]
    return scelti, totale


def main():
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    parser.add_argument("--repo", required=True)
    parser.add_argument("--soglia-mb", type=int, required=True)
    parser.add_argument("--prova", action="store_true", help="elenca senza cancellare")
    opzioni = parser.parse_args()
    token = os.environ.get("GITHUB_TOKEN")
    if not token:
        sys.exit("GITHUB_TOKEN non impostato")
    soglia = opzioni.soglia_mb * 1_000_000

    artifact = artifact_vivi(opzioni.repo, token)
    totale = sum(a["size_in_bytes"] for a in artifact)
    print(f"Artifact non scaduti: {len(artifact)}, {totale / 1e6:.1f} MB; soglia {opzioni.soglia_mb} MB")
    if totale <= soglia:
        print("Sotto la soglia: nulla da cancellare.")
        return

    eventi = {}
    for run_id in {(a.get("workflow_run") or {}).get("id") for a in artifact}:
        if run_id is None:
            continue
        try:
            eventi[run_id] = chiama("GET", f"/repos/{opzioni.repo}/actions/runs/{run_id}", token).get("event")
        except urllib.error.HTTPError as errore:
            print(f"::warning::run {run_id} non leggibile ({errore.code}): i suoi artifact restano")
            eventi[run_id] = None

    scelti, resta = da_cancellare(artifact, eventi, soglia)
    for a in scelti:
        riga = f"{a['name']} ({a['size_in_bytes'] / 1e6:.1f} MB, {a['created_at']}, ramo {(a.get('workflow_run') or {}).get('head_branch')})"
        if opzioni.prova:
            print("da cancellare: " + riga)
        else:
            chiama("DELETE", f"/repos/{opzioni.repo}/actions/artifacts/{a['id']}", token)
            print("cancellato: " + riga)
    verbo = "si cancellerebbero" if opzioni.prova else "cancellati"
    print(f"{len(scelti)} artifact {verbo}; restano circa {resta / 1e6:.1f} MB")
    if resta > soglia:
        print(f"::warning::anche senza gli artifact delle pull request restano {resta / 1e6:.1f} MB, sopra la soglia di {opzioni.soglia_mb} MB")


if __name__ == "__main__":
    main()
