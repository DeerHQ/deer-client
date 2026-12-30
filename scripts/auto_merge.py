"""La coda prima di main: prova insieme le pull request pronte e unisce ciò che passa.

Ogni giro guarda tutto da capo, quindi un giro perso non fa danni:

1. Quali pull request sono pronte: controlli verdi, revisioni a posto, nessun
   conflitto.
2. Se il lotto provato sopra l'ultimo main è verde, le unisce nell'ordine provato.
3. Altrimenti ne sceglie uno nuovo, senza conflitti al suo interno, e lancia
   build.yml: main, più le pull request del lotto una sopra l'altra
   (scripts/lotto.sh).

Un lotto rosso si dimezza; una pull request rossa da sola esce dalla coda finché
non cambia. Lo stato non sta da nessuna parte: si legge dal titolo delle corse di
build.yml, «Coda <base>: #12@<commit> …». I rami delle pull request non si toccano.

Le regole, viste da chi lavora, sono in CONTRIBUTING.md («Merge automatico»).
"""

from __future__ import annotations

import base64
import os
import re
import subprocess
import sys
import time
from pathlib import Path
from urllib.error import HTTPError

sys.path.insert(0, str(Path(__file__).resolve().parent))
import presa  # noqa: E402

# Quante pull request si provano insieme.
LOT = 4
# Il job di build.yml che riassume gli altri.
OUTCOME = "esito"
WORKFLOW = "/actions/workflows/build.yml"
ENTRY = r"#\d+@[0-9a-f]{40}"
TITLE = re.compile(rf"Coda ([0-9a-f]{{40}}): ({ENTRY}(?: {ENTRY})*)")
# Quante volte si rilancia un lotto che finisce sempre annullato.
ATTEMPTS = 3
REPORTS: list[str] = []


def report(message):
    print(message)
    REPORTS.append(message)
    if os.getenv("GITHUB_STEP_SUMMARY"):
        with open(os.environ["GITHUB_STEP_SUMMARY"], "a", encoding="utf-8") as summary:
            print(f"- {message}", file=summary)


def labels(pr):
    return {label["name"] for label in pr["labels"]}


def candidate(pr, repo):
    return (pr["state"] == "open" and not pr["draft"]
            and pr["base"]["ref"] == "main" and pr["base"]["repo"]["full_name"] == repo
            and (pr["head"]["repo"] or {}).get("full_name") == repo and pr["head"]["ref"] != "main"
            and not pr["requested_reviewers"] and not pr["requested_teams"]
            and "no-auto-merge" not in labels(pr))


def reviewed(reviews):
    # Un commento non ritira una richiesta di modifiche.
    latest = {}
    for review in reviews:
        if review["state"] in ("CHANGES_REQUESTED", "APPROVED"):
            latest[review["user"]["id"]] = review["state"]
    return "CHANGES_REQUESTED" not in latest.values()


def checked(gh, pr):
    """I controlli dell'ultimo commit sono finiti e sono verdi."""
    sha = pr["head"]["sha"]
    page = gh.chiama("GET", f"/commits/{sha}/check-runs?per_page=100")
    if page["total_count"] != len(page["check_runs"]):
        return False
    # Di ogni controllo vale l'ultima corsa. Un'etichetta estranea ne produce una
    # saltata, che non deve prendere il posto di quella vera.
    latest = {}
    for check in sorted(page["check_runs"], key=lambda check: check["id"]):
        if check["conclusion"] != "skipped":
            latest[check["app"]["slug"], check["name"]] = check["conclusion"]
    passed = {name for (app, name), conclusion in latest.items()
              if app == "github-actions" and conclusion == "success"}
    required = {OUTCOME}
    if "motori" in labels(pr):
        required |= {"integrazione-oracle", "motore-oracle", "motore-mysql", "motore-postgresql-17"}
    if "prestazioni" in labels(pr):
        required.add("prestazioni-linux-x64")
    if not required <= passed or any(c not in ("success", "neutral") for c in latest.values()):
        return False
    status = gh.chiama("GET", f"/commits/{sha}/status")
    return not status["total_count"] or status["state"] == "success"


def ready(gh, repo, number, sha=None, listed=None):
    """La pull request, se può entrare in main così com'è adesso; altrimenti None.

    Le chiamate vanno dalla più economica: la maggior parte si ferma alla seconda.
    """
    path = f"/pulls/{number}"
    pr = listed or gh.chiama("GET", path)
    sha = sha or pr["head"]["sha"]
    if not candidate(pr, repo) or pr["head"]["sha"] != sha or not checked(gh, pr):
        return None
    reviews = gh.chiama("GET", path + "/reviews?per_page=100")
    if len(reviews) >= 100 or not reviewed(reviews):
        return None
    # GitHub calcola i conflitti in differita: la prima risposta può non dirlo.
    for attempt in range(4):
        current = gh.chiama("GET", path)
        if current["mergeable"] is not None or attempt == 3:
            break
        time.sleep(2)
    # «unstable» vuol dire che un controllo superato da uno più nuovo non è
    # verde: i controlli li abbiamo già guardati uno per uno.
    if (not candidate(current, repo) or current["head"]["sha"] != sha or labels(current) != labels(pr)
            or not current["mergeable"] or current["mergeable_state"] not in ("clean", "behind", "unstable")):
        return None
    return current


def ready_pulls(gh, repo):
    """Le pull request pronte, dalla più vecchia: {numero: pull request}."""
    found, page = {}, 1
    while True:
        pulls = gh.chiama("GET", f"/pulls?state=open&base=main&sort=created&direction=asc&per_page=100&page={page}")
        for pr in pulls:
            current = ready(gh, repo, pr["number"], listed=pr)
            if current:
                found[pr["number"]] = current
        if len(pulls) < 100:
            return found
        page += 1


class Git:
    """Il repository in cartella: dice quali pull request stanno una sopra l'altra.

    Unisce solo gli alberi: non tira fuori file e non esegue nulla di loro.
    """

    def __init__(self, folder, token=None):
        self.folder = folder
        self.env = dict(os.environ)
        if token:
            # Nell'ambiente: né su disco né negli argomenti del processo.
            secret = base64.b64encode(f"x-access-token:{token}".encode()).decode()
            self.env |= {"GIT_CONFIG_COUNT": "1", "GIT_CONFIG_KEY_0": "http.https://github.com/.extraheader",
                         "GIT_CONFIG_VALUE_0": f"AUTHORIZATION: basic {secret}"}
        for role in ("AUTHOR", "COMMITTER"):
            self.env |= {f"GIT_{role}_NAME": "deer bot", f"GIT_{role}_EMAIL": "bot@deer.invalid"}

    def run(self, *args, accept=(0,)):
        done = subprocess.run(["git", *args], cwd=self.folder, env=self.env, capture_output=True, text=True, check=False)
        if done.returncode not in accept:
            raise RuntimeError(f"git {args[0]}: {done.stderr.strip()}")
        return done.returncode, done.stdout.strip()

    def stack(self, base, entries, size):
        """Le prime `size` che si uniscono senza conflitti, nell'ordine, sopra `base`."""
        kept, tip = [], base
        for number, sha in entries:
            if len(kept) == size:
                break
            self.run("fetch", "--quiet", "--no-tags", "origin", sha)
            code, tree = self.run("merge-tree", "--write-tree", tip, sha, accept=(0, 1))
            if code:
                report(f"#{number}: in conflitto con chi la precede nel lotto, aspetta il prossimo.")
                continue
            tip = self.run("commit-tree", tree.splitlines()[0], "-p", tip, "-p", sha, "-m", f"Coda: #{number}")[1]
            kept.append((number, sha))
        return kept


class Lot:
    """Una corsa della coda, riletta dal suo titolo."""

    def __init__(self, run, title):
        self.id = run["id"]
        self.url = run["html_url"]
        self.base = title[1]
        self.entries = [(int(number), sha) for number, sha in
                        (entry[1:].split("@") for entry in title[2].split(" "))]
        self.run = run
        self.known = None

    def outcome(self, gh):
        """"verde", "rosso", "in corso" o "annullato"."""
        if self.known is None:
            jobs = gh.chiama("GET", f"/actions/runs/{self.id}/jobs?per_page=100")["jobs"]
            conclusion = next((job["conclusion"] for job in jobs if job["name"] == OUTCOME), None)
            if conclusion in ("success", "failure"):
                self.known = "verde" if conclusion == "success" else "rosso"
            else:
                self.known = "annullato" if self.run["status"] == "completed" else "in corso"
        return self.known

    def names(self):
        return ", ".join(f"#{number}" for number, _ in self.entries)


def lots(gh):
    """Le corse della coda, dalla più recente."""
    runs = gh.chiama("GET", f"{WORKFLOW}/runs?event=workflow_dispatch&branch=main&per_page=100")["workflow_runs"]
    titles = ((run, TITLE.fullmatch(run.get("display_title") or "")) for run in runs)
    return sorted((Lot(run, title) for run, title in titles if title), key=lambda lot: lot.id, reverse=True)


def main_sha(gh):
    return gh.chiama("GET", "/git/ref/heads/main")["object"]["sha"]


def main_is_red(gh, sha):
    """L'ultima prova di quel commit di main, fuori dalla coda, è fallita."""
    runs = gh.chiama("GET", f"{WORKFLOW}/runs?branch=main&head_sha={sha}&per_page=50")["workflow_runs"]
    done = [run for run in runs if run["status"] == "completed" and run["conclusion"] in ("success", "failure")
            and not TITLE.fullmatch(run.get("display_title") or "")]
    return bool(done) and max(done, key=lambda run: run["id"])["conclusion"] == "failure"


def ejected(gh, history, entry, main):
    """Il lotto che ha espulso quella pull request, o None. Vale finché non cambia commit.

    Se era main a essere rosso la colpa non è sua: vale solo finché main è quello.
    """
    alone = next((lot for lot in history if lot.entries == [entry]), None)
    if not alone or alone.outcome(gh) != "rosso":
        return None
    return alone if alone.base == main or not main_is_red(gh, alone.base) else None


def tell_ejected(gh, number, lot):
    """Lo dice sulla pull request, una volta per corsa."""
    mark = f"<!-- coda: {lot.id} -->"
    if any(mark in comment["body"] for comment in gh.chiama("GET", f"/issues/{number}/comments?per_page=100")):
        return
    gh.commenta(number, mark + f"""
Provata da sola sopra l'ultimo `main`, questa pull request è rossa: {lot.url}

Esce dalla coda finché non cambia. Se l'errore è suo, pubblica la correzione: con i controlli verdi rientra da sola. Se non c'entra (la rete, un'immagine che non si scarica), premi **Re-run failed jobs** in quella corsa.

---
_Scritto dal workflow `auto-merge`._""")


def launch(gh, inputs):
    gh.chiama("POST", f"{WORKFLOW}/dispatches", {"ref": "main", "inputs": {"piattaforme": False, "livello": "coda",
                                                                         **inputs}})


def start(gh, base, entries, history):
    """Lancia la prova di un lotto e aspetta di vederla, così il giro dopo non la lancia due volte."""
    before = {lot.id for lot in history}
    launch(gh, {"base": base, "lotto": " ".join(f"#{number}@{sha}" for number, sha in entries)})
    names = ", ".join(f"#{number}" for number, _ in entries)
    for _ in range(12):
        time.sleep(5)
        if any(lot.id not in before and lot.entries == entries for lot in lots(gh)):
            report(f"In prova sopra {base[:7]}: {names}.")
            return
    report(f"Prova chiesta per {names}, ma la corsa non si vede ancora.")


def merge(gh, repo, number, sha, tip):
    """Unisce, se nulla è cambiato. Restituisce il commit di main, o None."""
    delays = (0, 3, 10)
    for delay in delays:
        if delay:
            time.sleep(delay)
        pr = ready(gh, repo, number, sha)
        if not pr or main_sha(gh) != tip:
            return None
        try:
            result = gh.chiama("PUT", f"/pulls/{number}/merge", {"sha": sha, "merge_method": "merge"})
        except HTTPError as exc:
            exc.close()
            # GitHub sta ancora ricalcolando la pull request dopo l'unione di prima.
            if exc.code != 405 or delay == delays[-1]:
                raise
            continue
        if not result.get("merged"):
            raise RuntimeError(f"#{number}: merge non eseguito")
        report(f"#{number} unita in {result['sha'][:7]}.")
        try:
            # Il token di GitHub non sveglia il workflow presa.
            presa.su_pr_unita(gh, {"pull_request": dict(pr, merged=True)})
        except Exception as exc:  # L'unione c'è già: il resto del lotto non aspetta le issue.
            report(f"::error::#{number}: unita, ma la chiusura delle sue issue non è riuscita: {exc}")
        return result["sha"]
    return None


def land(gh, repo, lot):
    """Unisce un lotto verde. True se in main è entrato proprio ciò che è stato provato."""
    tip, whole = lot.base, True
    for number, sha in lot.entries:
        merged = merge(gh, repo, number, sha, tip)
        if not merged:
            report(f"#{number}: cambiata, o main è andato avanti. Il lotto si ferma qui.")
            whole = False
            break
        # Un'unione a mano, arrivata nello stesso istante, si vede dal primo genitore.
        parents = gh.chiama("GET", f"/git/commits/{merged}")["parents"]
        if parents[0]["sha"] != tip:
            report(f"#{number}: main è cambiato durante l'unione.")
            whole, tip = False, merged
            break
        tip = merged
    if not whole and tip != lot.base:
        # In main c'è una combinazione che nessuno ha provato: si prova adesso.
        launch(gh, {"base": lot.base})
        report("Lanciata la prova di main.")
    return whole


def choose(gh, git, waiting, history, main):
    """Il prossimo lotto: una lista di (numero, commit)."""
    free = []
    for number, pr in waiting.items():
        entry = (number, pr["head"]["sha"])
        lot = ejected(gh, history, entry, main)
        if not lot:
            free.append(entry)
        elif main_is_red(gh, lot.base):
            report(f"#{number}: aspetta che main torni verde, {lot.url}")
        else:
            report(f"#{number}: fuori dalla coda finché non cambia, {lot.url}")
            tell_ejected(gh, number, lot)
    last = next((lot for lot in history if lot.base == main and lot.outcome(gh) != "annullato"), None)
    if last and last.outcome(gh) == "rosso" and len(last.entries) > 1:
        half = [entry for entry in last.entries[:len(last.entries) // 2] if entry in free]
        if half:
            report(f"Il lotto {last.names()} è rosso: si prova la prima metà. {last.url}")
            return half
    return git.stack(main, free, LOT)


def advance(gh, repo, git):
    """Un giro della coda."""
    while True:
        main = main_sha(gh)
        waiting = ready_pulls(gh, repo)
        history = lots(gh)
        last = next((lot for lot in history if lot.base == main and lot.outcome(gh) != "annullato"), None)
        intact = last and all(number in waiting and waiting[number]["head"]["sha"] == sha
                              for number, sha in last.entries)
        if last and last.outcome(gh) == "in corso" and intact:
            report(f"In prova: {last.names()}. {last.url}")
            return
        if last and last.outcome(gh) == "verde" and intact:
            if not land(gh, repo, last):
                return
            # main è cambiato: si riparte, per provare subito chi aspetta.
            continue
        entries = choose(gh, git, waiting, history, main)
        if not entries:
            report("Nessuna pull request da provare.")
            return
        same = [lot for lot in history if lot.base == main and lot.entries == entries]
        if sum(lot.outcome(gh) == "annullato" for lot in same) >= ATTEMPTS:
            report(f"::error::Il lotto {same[0].names()} finisce sempre annullato: {same[0].url}")
            return
        # Un lotto nuovo annulla quello di prima, che prova qualcosa di superato.
        start(gh, main, entries, history)
        return


def main():
    repo = os.environ["GITHUB_REPOSITORY"]
    token = os.environ["GITHUB_TOKEN"]
    advance(presa.GitHub(repo, token), repo, Git(Path.cwd(), token))
    return 1 if any(message.startswith("::error::") for message in REPORTS) else 0


if __name__ == "__main__":
    sys.exit(main())
