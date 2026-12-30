"""Presa in carico delle issue: `/prendo` e `/lascio` nei commenti.

Lo lancia il workflow `presa` con l'evento di GitHub in `GITHUB_EVENT_PATH`.

- `/prendo` assegna la issue a chi scrive e mette l'etichetta `presa`. Se la
  issue è già assegnata o presa, non cambia nulla e risponde chi la tiene:
  così due persone, o due sessioni dello stesso account, non cominciano la
  stessa issue.
- `/lascio` toglie assegnatari ed etichetta. Lo può fare chi la tiene o un
  membro del repository.
- Una issue `diviso per sistema` non si prende: si prende una figlia.
- Quando una issue si chiude perde l'etichetta `presa`; se è l'ultima figlia
  aperta di una madre `diviso per sistema`, si chiude anche la madre.
- Quando una pull request si unisce, chiude le issue che il suo testo nomina
  con `Closes #n` o con la forma italiana `Chiude #n` (anche `Chiudi`,
  `Risolve`, `Fixes`, `Resolves`): GitHub da solo riconosce solo le parole
  inglesi, e una chiusura fatta dal workflow non fa partire altri workflow,
  quindi qui si toglie anche `presa` e si chiude la madre.

Il testo dei commenti non viene mai ripetuto nelle risposte: è scritto da
chiunque e qui si guarda solo la prima parola.
"""

from __future__ import annotations

import json
import os
import re
import sys
import urllib.error
import urllib.request

PRESA = "presa"
DIVISA = "diviso per sistema"
MEMBRI = {"OWNER", "MEMBER", "COLLABORATOR"}
FIRMA = "\n\n---\n_Scritto dal workflow `presa`._"


def comando(testo: str | None) -> str | None:
    """Il comando del commento: `prendo`, `lascio` o None.

    Conta solo la prima parola della prima riga non vuota, senza badare alle
    maiuscole: `/prendo` dentro una frase non prende nulla.
    """
    for riga in (testo or "").splitlines():
        riga = riga.strip()
        if not riga:
            continue
        parola = riga.split()[0].lower()
        return {"/prendo": "prendo", "/lascio": "lascio"}.get(parola)
    return None


# Una parola di chiusura e uno o più numeri: «Closes #12», «Chiude #12 e #13».
_CHIUSURA = re.compile(
    r"\b(?:chiude|chiudi|risolve|close[sd]?|fix(?:e[sd])?|resolve[sd]?)\b\s*:?\s*"
    r"(#\d+(?:\s*(?:,|\be\b|\band\b)\s*#\d+)*)",
    re.IGNORECASE)


def issue_chiuse(testo: str | None) -> list[int]:
    """I numeri delle issue che il testo di una pull request dice di chiudere, in ordine e senza doppioni.

    Solo `#n` dello stesso repository: un riferimento come `altro/repo#3` o
    `Refs #3` non chiude nulla.
    """
    numeri: list[int] = []
    for m in _CHIUSURA.finditer(testo or ""):
        for n in re.findall(r"#(\d+)", m.group(1)):
            if int(n) not in numeri:
                numeri.append(int(n))
    return numeri


def decidi(cmd: str, issue: dict, autore: str, associazione: str) -> dict:
    """Che cosa fare per un comando su una issue.

    Restituisce un dizionario con `azione` (`prendi`, `lascia` o `niente`) e
    `motivo` (una chiave che `risposta` trasforma in testo).
    """
    etichette = {e["name"] for e in issue.get("labels", [])}
    assegnati = [a["login"] for a in issue.get("assignees", [])]
    if "pull_request" in issue:
        return {"azione": "niente", "motivo": "pull_request"}
    if associazione not in MEMBRI:
        return {"azione": "niente", "motivo": "non_membro"}
    if issue.get("state") != "open":
        return {"azione": "niente", "motivo": "chiusa"}
    if cmd == "prendo":
        if DIVISA in etichette:
            return {"azione": "niente", "motivo": "divisa"}
        if assegnati or PRESA in etichette:
            return {"azione": "niente", "motivo": "gia_presa", "chi": assegnati}
        return {"azione": "prendi", "motivo": "presa"}
    if cmd == "lascio":
        if not assegnati and PRESA not in etichette:
            return {"azione": "niente", "motivo": "libera"}
        if assegnati and autore not in assegnati and associazione == "COLLABORATOR":
            return {"azione": "niente", "motivo": "non_tua", "chi": assegnati}
        return {"azione": "lascia", "motivo": "lasciata", "chi": assegnati}
    return {"azione": "niente", "motivo": "nessun_comando"}


def risposta(esito: dict, numero: int, autore: str, figlie: list[int] | None = None) -> str | None:
    """Il commento da scrivere, o None quando non serve rispondere."""
    chi = ", ".join(f"@{c}" for c in esito.get("chi", [])) or "qualcuno (etichetta `presa`)"
    testi = {
        "presa": (f"Presa da @{autore}. Ramo `{numero}-<descrizione>`, una pull request con "
                  f"`Closes #{numero}`. Se la lasci, scrivi `/lascio` con il motivo."),
        "gia_presa": (f"Non presa: la tiene già {chi}. Se è un'altra tua sessione, guarda il suo "
                      "commento di presa. Per subentrare, chiedi a chi la tiene di scrivere `/lascio`."),
        "divisa": "Questa issue è divisa per sistema: si prende una delle figlie, non questa.",
        "lasciata": "Lasciata: torna libera. Chi la riprende parte dal ramo pubblicato, se c'è.",
        "libera": "Non era presa da nessuno: non cambia nulla.",
        "non_tua": f"La tiene {chi}: può lasciarla solo chi la tiene o un membro del repository.",
        "non_membro": ("Solo chi lavora al repository può prendere una issue. Scrivi qui che ti "
                       "interessa e un membro te la assegna."),
        "chiusa": "La issue è chiusa: non c'è niente da prendere.",
    }
    testo = testi.get(esito["motivo"])
    if testo and esito["motivo"] == "divisa" and figlie:
        testo += " Figlie aperte: " + ", ".join(f"#{n}" for n in figlie) + "."
    return testo + FIRMA if testo else None


def madre_da_chiudere(madre: dict | None, figlie: list[dict]) -> bool:
    """True se la madre è aperta, divisa per sistema e senza figlie aperte."""
    if not madre or madre.get("state") != "open":
        return False
    if DIVISA not in {e["name"] for e in madre.get("labels", [])}:
        return False
    return bool(figlie) and all(f.get("state") == "closed" for f in figlie)


class GitHub:
    def __init__(self, repo: str, token: str):
        self.base = f"https://api.github.com/repos/{repo}"
        self.token = token

    def chiama(self, metodo: str, percorso: str, corpo: dict | None = None, ok404: bool = False):
        dati = json.dumps(corpo).encode() if corpo is not None else None
        req = urllib.request.Request(self.base + percorso, data=dati, method=metodo, headers={
            "Authorization": f"Bearer {self.token}",
            "Accept": "application/vnd.github+json",
            "X-GitHub-Api-Version": "2022-11-28",
        })
        try:
            with urllib.request.urlopen(req, timeout=30) as r:
                testo = r.read()
                return json.loads(testo) if testo else None
        except urllib.error.HTTPError as e:
            if ok404 and e.code == 404:
                return None
            raise

    def commenta(self, numero: int, testo: str):
        self.chiama("POST", f"/issues/{numero}/comments", {"body": testo})

    def figlie(self, numero: int) -> list[dict]:
        return self.chiama("GET", f"/issues/{numero}/sub_issues?per_page=100") or []


def su_commento(gh: GitHub, evento: dict):
    commento = evento["comment"]
    cmd = comando(commento.get("body"))
    if cmd is None:
        return
    numero = evento["issue"]["number"]
    # Lo stato di adesso, non quello dell'evento: due `/prendo` ravvicinati
    # vanno in fila (concurrency del workflow) e il secondo vede la presa.
    issue = gh.chiama("GET", f"/issues/{numero}")
    autore = commento["user"]["login"]
    esito = decidi(cmd, issue, autore, commento.get("author_association", ""))
    if esito["azione"] == "prendi":
        gh.chiama("POST", f"/issues/{numero}/assignees", {"assignees": [autore]})
        gh.chiama("POST", f"/issues/{numero}/labels", {"labels": [PRESA]})
    elif esito["azione"] == "lascia":
        if esito.get("chi"):
            gh.chiama("DELETE", f"/issues/{numero}/assignees", {"assignees": esito["chi"]})
        gh.chiama("DELETE", f"/issues/{numero}/labels/{urllib.request.quote(PRESA)}", ok404=True)
    figlie = None
    if esito["motivo"] == "divisa":
        figlie = [f["number"] for f in gh.figlie(numero) if f.get("state") == "open"]
    testo = risposta(esito, numero, autore, figlie)
    if testo:
        gh.commenta(numero, testo)


def su_chiusura(gh: GitHub, evento: dict):
    dopo_la_chiusura(gh, evento["issue"])


def su_pr_unita(gh: GitHub, evento: dict):
    pr = evento["pull_request"]
    if not pr.get("merged"):
        return
    for numero in issue_chiuse(pr.get("body")):
        issue = gh.chiama("GET", f"/issues/{numero}", ok404=True)
        if not issue or "pull_request" in issue:
            continue
        if issue.get("state") == "closed":
            # Con GITHUB_TOKEN la chiusura nativa può non emettere issues.closed.
            dopo_la_chiusura(gh, issue)
            continue
        gh.commenta(numero, f"Chiusa dalla pull request #{pr['number']}, unita." + FIRMA)
        issue = gh.chiama("PATCH", f"/issues/{numero}", {"state": "closed", "state_reason": "completed"})
        dopo_la_chiusura(gh, issue)


def dopo_la_chiusura(gh: GitHub, issue: dict):
    numero = issue["number"]
    if PRESA in {e["name"] for e in issue.get("labels", [])}:
        gh.chiama("DELETE", f"/issues/{numero}/labels/{urllib.request.quote(PRESA)}", ok404=True)
    madre = gh.chiama("GET", f"/issues/{numero}/parent", ok404=True)
    if not madre:
        return
    if madre_da_chiudere(madre, gh.figlie(madre["number"])):
        gh.commenta(madre["number"], f"Tutte le issue figlie sono chiuse (l'ultima è #{numero}): "
                                     "chiudo anche questa." + FIRMA)
        gh.chiama("PATCH", f"/issues/{madre['number']}", {"state": "closed", "state_reason": "completed"})


def main() -> int:
    with open(os.environ["GITHUB_EVENT_PATH"], encoding="utf-8") as f:
        evento = json.load(f)
    gh = GitHub(os.environ["GITHUB_REPOSITORY"], os.environ["GITHUB_TOKEN"])
    nome = os.environ.get("GITHUB_EVENT_NAME")
    if nome == "issue_comment" and evento.get("action") == "created":
        su_commento(gh, evento)
    elif nome == "issues" and evento.get("action") == "closed":
        su_chiusura(gh, evento)
    elif nome == "pull_request_target" and evento.get("action") == "closed":
        su_pr_unita(gh, evento)
    return 0


if __name__ == "__main__":
    sys.exit(main())
