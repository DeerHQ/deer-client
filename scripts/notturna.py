"""Segnala le prove notturne fallite o interrotte, anche se la corsa è stata annullata.

avviso-notturna.yml gira su main. Se manca l'evento di fine corsa, il giro a
orario recupera i risultati recenti. Le issue e i commenti del bot conservano
il collegamento all'ultimo tentativo già segnalato per ciascuna prova.
"""

import json
import os
import re
import sys
from datetime import datetime, timedelta, timezone
from pathlib import Path
from urllib.parse import quote

sys.path.insert(0, str(Path(__file__).resolve().parent))
import presa  # noqa: E402

NIGHTLY = ".github/workflows/notturna.yml"
BENCH = ".github/workflows/prestazioni.yml"
LABEL = "notturna rossa"
BOT = "github-actions[bot]"
SUMMARY = "tutto / esito"
SKIP = "Notturna già coperta"
# Il banco leggero non può chiudere una segnalazione del banco completo.
PROFILES = {
    "Prestazioni complete": ("Prestazioni complete non riuscite", "prestazioni-notturno-linux-x64"),
    "Prestazioni leggere": ("Prestazioni leggere non riuscite", "prestazioni-linux-x64"),
}


def assess(gh, repo, run):
    """Titolo della segnalazione, controllo richiesto ed esito del tentativo."""
    if (run["status"] != "completed" or run["head_branch"] != "main"
            or (run.get("head_repository") or {}).get("full_name") != repo):
        return None
    if run["path"] == NIGHTLY and run["event"] in ("schedule", "workflow_dispatch"):
        title, required = "La prova notturna è rossa", SUMMARY
    elif run["path"] == BENCH and run["event"] == "schedule" and run["display_title"] in PROFILES:
        title, required = PROFILES[run["display_title"]]
    elif run["path"] == BENCH and run["event"] == "workflow_dispatch" and run["conclusion"] == "success":
        # A mano entrambi i profili si chiamano «Prestazioni». Solo il job riuscito
        # identifica il confronto che può chiudere un avviso già aperto.
        jobs = attempt_jobs(gh, run)
        passed = [(title, name) for title, name in PROFILES.values()
                  if jobs.get(name, {}).get("conclusion") == "success"]
        if len(passed) != 1:
            return None
        return (*passed[0], "success")
    else:
        return None
    return title, required, result(gh, run, required)


def attempt_jobs(gh, run):
    # Un nuovo tentativo può essere già partito quando arriva l'evento.
    path = f"/actions/runs/{run['id']}/attempts/{run['run_attempt']}/jobs?per_page=100"
    page = gh.chiama("GET", path)
    if len(page["jobs"]) != page["total_count"]:
        raise RuntimeError("Elenco dei job incompleto, non aggiorno la segnalazione.")
    return {job["name"]: job for job in page["jobs"]}


def result(gh, run, required):
    """None solo per una prova saltata di proposito, success solo con il controllo verde."""
    if run["conclusion"] not in ("success", "skipped"):
        return run["conclusion"] or "incompleta"
    jobs = attempt_jobs(gh, run)
    outcome = jobs.get(required, {}).get("conclusion")
    if outcome == "success" and run["conclusion"] == "success":
        return "success"
    if required == SUMMARY and outcome in (None, "skipped"):
        check = jobs.get("serve", {})
        if check.get("conclusion") == "success" and any(
                step["name"] == SKIP and step["conclusion"] == "success" for step in check.get("steps", [])):
            return None
        # Prima del passaggio all'osservatore, anche avviso saltava nella corsa duplicata.
        if (check.get("conclusion") == "success" and jobs.get("avviso", {}).get("conclusion") == "skipped"
                and jobs.get("tutto", {}).get("conclusion") == "skipped"):
            return None
    elif (required == "prestazioni-linux-x64" and outcome == "skipped"
          and jobs.get("prestazioni-serve", {}).get("conclusion") == "success"):
        return None
    return f"prova incompleta, manca il successo di {required}"


def latest(gh, issue, repo):
    """Legge solo i collegamenti del bot, anche quelli precedenti a /attempts/.

    Il proprietario può essere un altro: cambiando nome all'organizzazione i collegamenti già scritti
    restano con il vecchio, e lo stesso guasto si segnalerebbe di nuovo.
    """
    name = re.escape(repo.split("/")[1])
    link = re.compile(rf"https://github\.com/[\w.-]+/{name}/actions/runs/(\d+)(?:/attempts/(\d+))?")
    last = (0, 0)
    entries = [issue]
    for page in range(1, (issue["comments"] + 99) // 100 + 1):
        entries.extend(gh.chiama("GET", f"/issues/{issue['number']}/comments?per_page=100&page={page}"))
    for entry in entries:
        if (entry.get("user") or {}).get("login") == BOT:
            for number, attempt in link.findall(entry["body"] or ""):
                last = max(last, (int(number), int(attempt or 1)))
    return last


def find_issue(gh, title):
    """La più recente del bot, anche se chiusa. Un avviso in ritardo non deve riaprirla."""
    path = f"/issues?state=all&labels={quote(LABEL)}&sort=created&direction=desc&per_page=100"
    page = 1
    while True:
        issues = gh.chiama("GET", f"{path}&page={page}")
        for issue in issues:
            if ("pull_request" not in issue and issue["title"] == title
                    and (issue.get("user") or {}).get("login") == BOT):
                return issue
        if len(issues) < 100:
            return None
        page += 1


def report(gh, repo, run, created=None):
    """``created``: le segnalazioni aperte nello stesso giro, che l'elenco di GitHub può non dare ancora."""
    created = {} if created is None else created
    choice = assess(gh, repo, run)
    if not choice:
        return
    title, required, outcome = choice
    if outcome is None:
        print(f"Corsa {run['id']} già coperta.")
        return
    issue = gh.chiama("GET", f"/issues/{created[title]}") if title in created else find_issue(gh, title)
    opened = issue and issue["state"] == "open"
    if outcome == "success" and not opened:
        return
    prefix = f"https://github.com/{repo}/actions/runs/"
    previous = latest(gh, issue, repo) if issue else (0, 0)
    key = run["id"], run["run_attempt"]
    url = f"{prefix}{key[0]}/attempts/{key[1]}"
    print(f"{required} ({outcome}) {url}")
    if key < previous:
        return
    if outcome == "success":
        if key != previous:
            gh.commenta(issue["number"], f"✅ Prova superata sul commit {run['head_sha']}. {url}")
        # Se era fallita solo la chiusura, si riprova senza ripetere il commento.
        gh.chiama("PATCH", f"/issues/{issue['number']}", {"state": "closed"})
    elif key != previous:
        message = f"❌ Prova non riuscita sul commit {run['head_sha']} ({outcome}). {url}"
        if opened:
            gh.commenta(issue["number"], message)
        else:
            body = (message + "\n\nControllare i job interrotti o falliti e la scelta delle prove in coda."
                    "\n\nLe unioni proseguono. La segnalazione si chiude alla prima prova riuscita "
                    "dello stesso tipo.")
            created[title] = gh.chiama("POST", "/issues", {"title": title, "labels": [LABEL], "body": body})["number"]


def recover(gh, repo):
    """Rilegge due giorni per coprire anche una prova finita dopo il giro di riserva."""
    since = (datetime.now(timezone.utc) - timedelta(days=2)).strftime("%Y-%m-%dT%H:%M:%SZ")
    created = {}
    for path in (NIGHTLY, BENCH):
        query = f"/actions/workflows/{Path(path).name}/runs?branch=main&status=completed&created=%3E%3D{since}"
        # Sul banco le corse delle pull request potrebbero riempire la pagina.
        events = ("&event=schedule", "&event=workflow_dispatch") if path == BENCH else ("",)
        runs = [run for event in events
                for run in gh.chiama("GET", query + event + "&per_page=100")["workflow_runs"]]
        for run in sorted(runs, key=lambda item: item["id"]):
            report(gh, repo, run, created)


def main():
    repo = os.environ["GITHUB_REPOSITORY"]
    gh = presa.GitHub(repo, os.environ["GITHUB_TOKEN"])
    if os.environ["GITHUB_EVENT_NAME"] == "schedule":
        recover(gh, repo)
    elif os.environ["GITHUB_EVENT_NAME"] == "workflow_run":
        event = json.loads(Path(os.environ["GITHUB_EVENT_PATH"]).read_text(encoding="utf-8"))
        if event["action"] == "completed":
            report(gh, repo, event["workflow_run"])


if __name__ == "__main__":
    main()
