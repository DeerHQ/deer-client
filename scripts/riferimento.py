#!/usr/bin/env python3
"""Il commit con cui confrontare main nel banco di prova.

Il riferimento è il commit più vicino, tra gli antenati di HEAD, su cui il
lavoro del banco (`prestazioni-linux-x64`) è già riuscito su main: lo dicono
le corse del workflow, lette dall'API di GitHub. Così un peggioramento non
sfugge se GitHub salta delle corse, e una corsa rossa non diventa mai il
riferimento della successiva.

- Se HEAD stesso ha già una corsa riuscita (lancio ripetuto), o se nessun
  antenato ne ha una: il primo genitore di HEAD, con un avviso.
- Se l'ultimo riuscito è a più di MAX_DISTANCE unioni, o se l'API non
  risponde: errore. Ripiegare sul genitore farebbe sparire il rosso.
- Con --commit vale quello, anche HEAD stesso, purché sia nella sua storia.

Con --notturno il lavoro che conta è quello del profilo completo
(`prestazioni-notturno-linux-x64`), nelle corse a orario o lanciate a mano.

Sull'uscita va solo lo SHA, i messaggi vanno sull'errore. Il token arriva da
GITHUB_TOKEN, nell'ambiente, mai negli argomenti (basta actions: read).

Con --da-misurare risponde solo «true» o «false»: false se HEAD ha già una
corsa riuscita. Lo chiede il workflow prima di occupare un runner per il banco.

Uso: riferimento.py --repo PROPRIETARIO/NOME [--commit SHA] [--notturno] [--da-misurare]
"""
import argparse
import json
import os
import pathlib
import subprocess
import sys
import time
import urllib.request

ROOT = pathlib.Path(__file__).resolve().parent.parent
API = "https://api.github.com"
WORKFLOW = "prestazioni.yml"
JOB = "prestazioni-linux-x64"
NIGHTLY_JOB = "prestazioni-notturno-linux-x64"
# Gli eventi che misurano main: una pull request da un fork può avere un ramo che
# si chiama main. «push» è delle corse di prima, che contano ancora.
EVENTS = ("push", "schedule", "workflow_dispatch")
NIGHTLY_EVENTS = ("schedule", "workflow_dispatch")
# Unioni tra il riferimento e HEAD. Oltre, la differenza somma troppe modifiche
# per dire quale ha peggiorato, e la copia vecchia rischia di non compilare più.
MAX_DISTANCE = 100
ATTEMPTS = 3


class NoReference(Exception):
    """Nessun riferimento di cui fidarsi: il lavoro deve fallire e dire perché."""


def call(path, token, attempts=ATTEMPTS, wait=5):
    headers = {"Accept": "application/vnd.github+json", "X-GitHub-Api-Version": "2022-11-28"}
    if token:
        headers["Authorization"] = "Bearer " + token
    for attempt in range(1, attempts + 1):
        try:
            with urllib.request.urlopen(urllib.request.Request(API + path, headers=headers), timeout=30) as response:
                return json.loads(response.read())
        except (OSError, ValueError) as exc:
            if attempt == attempts:
                raise NoReference(f"le corse di main non si leggono dall'API di GitHub: {exc}") from exc
            time.sleep(wait * attempt)


def git(repo, *args):
    done = subprocess.run(["git", *args], cwd=repo, capture_output=True, text=True)
    return done.stdout.strip() if done.returncode == 0 else None


def is_ancestor(repo, commit, head):
    return git(repo, "merge-base", "--is-ancestor", commit, head) is not None


def distance(repo, commit, head):
    return int(git(repo, "rev-list", "--count", "--first-parent", f"{commit}..{head}"))


def bench_passed(repository, run, token, call, job_name=JOB):
    """La corsa può essere riuscita senza quel lavoro (il banco leggero o il notturno): conta il
    lavoro, non la corsa."""
    jobs = call(f"/repos/{repository}/actions/runs/{run['id']}/jobs?per_page=100", token)["jobs"]
    return any(job["name"] == job_name and job["conclusion"] == "success" for job in jobs)


def successful_runs(repository, token, call, nightly=False):
    """Le ultime 100 corse riuscite su main: bastano, perché oltre MAX_DISTANCE unioni non si guarda.

    Di notte si chiedono evento per evento: le corse delle unioni sono molte di più e, tutte insieme,
    spingerebbero l'ultimo notturno riuscito fuori dalle 100, facendo ripiegare sul genitore.
    """
    path = f"/repos/{repository}/actions/workflows/{WORKFLOW}/runs?branch=main&status=success&per_page=100"
    if not nightly:
        return [run for run in call(path, token)["workflow_runs"] if run["event"] in EVENTS]
    return [run for event in NIGHTLY_EVENTS for run in call(f"{path}&event={event}", token)["workflow_runs"]
            if run["event"] == event]


def choose(repo, repository, token=None, call=call, nightly=False):
    """(commit, avviso o None): il riferimento per HEAD."""
    head = git(repo, "rev-parse", "HEAD")
    runs = successful_runs(repository, token, call, nightly)
    candidates = [run for run in runs if is_ancestor(repo, run["head_sha"], head)]
    candidates.sort(key=lambda run: distance(repo, run["head_sha"], head))
    for run in candidates:
        sha = run["head_sha"]
        if not bench_passed(repository, run, token, call, NIGHTLY_JOB if nightly else JOB):
            continue
        if sha == head:
            return first_parent(repo), "HEAD ha già una corsa riuscita: il riferimento è il suo primo genitore"
        far = distance(repo, sha, head)
        if far > MAX_DISTANCE:
            raise NoReference(f"l'ultimo commit riuscito ({sha[:7]}) è a {far} unioni da HEAD, il limite è "
                                  f"{MAX_DISTANCE}: scegli tu il riferimento con l'ingresso «riferimento» del "
                                  "workflow (BUILD.md)")
        return sha, None
    return first_parent(repo), "nessuna corsa riuscita nella storia di HEAD: il riferimento è il suo primo genitore"


def measured(repo, repository, token=None, call=call):
    """Se HEAD ha già una corsa riuscita del banco leggero."""
    head = git(repo, "rev-parse", "HEAD")
    return any(run["head_sha"] == head and bench_passed(repository, run, token, call)
               for run in successful_runs(repository, token, call))


def first_parent(repo):
    parent = git(repo, "rev-parse", "-q", "--verify", "HEAD^1")
    if not parent:
        raise NoReference("HEAD non ha un genitore: nessun riferimento")
    return parent


def explicit(repo, commit):
    """Il commit chiesto a mano: deve stare nella storia di HEAD (HEAD compreso)."""
    sha = git(repo, "rev-parse", "-q", "--verify", "--end-of-options", commit + "^{commit}")
    if not sha or not is_ancestor(repo, sha, "HEAD"):
        raise NoReference("il riferimento chiesto non è un commit della storia di HEAD")
    return sha


def main():
    ap = argparse.ArgumentParser(description="Il commit con cui confrontare main nel banco di prova")
    ap.add_argument("--repo", required=True, help="PROPRIETARIO/NOME")
    ap.add_argument("--commit", default="", help="il riferimento scelto a mano (vuoto: lo sceglie lo script)")
    ap.add_argument("--notturno", action="store_true", help="il riferimento del profilo completo notturno")
    ap.add_argument("--da-misurare", action="store_true", help="dice solo se HEAD è ancora da misurare")
    args = ap.parse_args()
    try:
        if args.da_misurare:
            print(str(not measured(ROOT, args.repo, os.environ.get("GITHUB_TOKEN"))).lower())
            return 0
        if args.commit.strip():
            sha, warning = explicit(ROOT, args.commit.strip()), "riferimento scelto a mano"
        else:
            sha, warning = choose(ROOT, args.repo, os.environ.get("GITHUB_TOKEN"), nightly=args.notturno)
    except NoReference as exc:
        print(f"::error::{exc}", file=sys.stderr)
        return 1
    if warning:
        print(f"::warning::{warning} ({sha[:7]})", file=sys.stderr)
    print(f"Riferimento: {sha}, a {distance(ROOT, sha, 'HEAD')} unioni da HEAD", file=sys.stderr)
    print(sha)
    return 0


if __name__ == "__main__":
    sys.exit(main())
