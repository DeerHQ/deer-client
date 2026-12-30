"""L'avviso dopo una notturna, con le risposte di GitHub simulate."""

import re
import sys
import unittest
from pathlib import Path
from unittest.mock import Mock, patch
from urllib.parse import parse_qs

sys.path.insert(0, str(Path(__file__).resolve().parent))
import notturna as alert  # noqa: E402

REPO = "team/client"
WORKFLOWS = Path(__file__).resolve().parent.parent / ".github/workflows"


def run(number, conclusion="failure", **changes):
    return dict(id=number, head_sha="a" * 40, head_branch="main", head_repository={"full_name": REPO},
                event="workflow_dispatch", path=alert.NIGHTLY, status="completed",
                conclusion=conclusion, run_attempt=1) | changes


def job(name, conclusion="success", **changes):
    return dict(name=name, conclusion=conclusion) | changes


class FakeGitHub:
    def __init__(self):
        self.issues = []
        self.comments = {}
        self.jobs = {}
        self.runs = []
        self.listed = None  # quante issue dà l'elenco, se è in ritardo
        self.writes = []

    def commenta(self, number, text):
        self.writes.append("commento")
        self.comments[number].append(dict(body=text, user={"login": alert.BOT}))
        self.issues[number - 1]["comments"] += 1

    def chiama(self, method, url, body=None):
        path, _, query = url.partition("?")
        if method != "GET":
            self.writes.append(method)
        if path == "/issues" and method == "POST":
            number = len(self.issues) + 1
            self.issues.append(dict(number=number, user={"login": alert.BOT}, state="open", comments=0) | body)
            self.comments[number] = []
            return self.issues[-1]
        elif path == "/issues" and method == "GET":
            return self.issues[:self.listed][::-1]
        elif method == "GET" and re.fullmatch(r"/issues/\d+", path):
            return self.issues[int(path.split("/")[2]) - 1]
        elif method == "PATCH" and re.fullmatch(r"/issues/\d+", path):
            self.issues[int(path.split("/")[2]) - 1].update(body)
        elif match := re.fullmatch(r"/issues/(\d+)/comments", path):
            return self.comments[int(match[1])]
        elif match := re.fullmatch(r"/actions/runs/(\d+)/attempts/(\d+)/jobs", path):
            jobs = self.jobs[int(match[1]), int(match[2])]
            return {"total_count": len(jobs), "jobs": jobs}
        elif match := re.fullmatch(r"/actions/workflows/([\w.]+)/runs", path):
            assert "branch=main" in query and "status=completed" in query
            events = parse_qs(query).get("event")
            return {"workflow_runs": [r for r in self.runs if r["path"].endswith(match[1])
                                      and (not events or r["event"] in events)]}
        else:
            raise AssertionError(f"Chiamata inattesa {method} {url}")


class NotturnaTest(unittest.TestCase):
    def setUp(self):
        self.gh = FakeGitHub()
        quiet = patch.object(alert, "print", create=True)
        quiet.start()
        self.addCleanup(quiet.stop)

    def test_solo_main_dello_stesso_repository_e_solo_i_due_workflow(self):
        for other in ({"head_branch": "prova"}, {"head_repository": {"full_name": "fork/client"}},
                      {"head_repository": None}, {"event": "pull_request"}, {"status": "in_progress"},
                      {"path": "altro.yml"}, {"path": alert.BENCH, "display_title": "Prestazioni complete"}):
            with self.subTest(other=other):
                gh = Mock()
                alert.report(gh, REPO, run(1, **other))
                self.assertEqual([], gh.mock_calls)

    def test_anche_annullata_scaduta_o_fallita_prima_delle_prove_avvisa_una_volta(self):
        for i, outcome in enumerate(("cancelled", "timed_out", "failure", "startup_failure"), start=1):
            for _ in range(2):
                alert.report(self.gh, REPO, run(i, outcome))
        self.assertEqual(["POST", "commento", "commento", "commento"], self.gh.writes)
        issue = self.gh.issues[0]
        self.assertEqual(["notturna rossa"], issue["labels"])
        self.assertIn("cancelled", issue["body"])
        self.assertIn("/actions/runs/1/attempts/1", issue["body"])
        self.assertIn("timed_out", self.gh.comments[1][0]["body"])

    def test_saltata_volutamente_non_apre_e_non_chiude_una_issue(self):
        self.gh.jobs[2, 1] = [job("serve", steps=[job(alert.SKIP)]), job("tutto", "skipped")]
        alert.report(self.gh, REPO, run(2, "success", event="schedule"))
        alert.report(self.gh, REPO, run(1))
        alert.report(self.gh, REPO, run(2, "success", event="schedule"))
        self.assertEqual(["POST"], self.gh.writes)

    def test_il_recupero_riconosce_anche_la_deduplica_precedente(self):
        # Come nella corsa 51926023742, quando avviso era ancora nella notturna.
        self.gh.jobs[2, 1] = [job("serve"), job("tutto", "skipped"), job("avviso", "skipped")]
        self.gh.runs = [run(2, "success", event="schedule"), run(1)]
        alert.recover(self.gh, REPO)
        self.assertEqual(["POST"], self.gh.writes)

    def test_una_corsa_senza_esito_non_e_verde(self):
        for jobs in ([], [job("serve", steps=[job(alert.SKIP, "skipped")])], [job(alert.SUMMARY, "skipped")]):
            with self.subTest(jobs=jobs):
                gh = FakeGitHub()
                gh.jobs[1, 1] = jobs
                alert.report(gh, REPO, run(1, "success"))
                self.assertIn("incompleta", gh.issues[0]["body"])

    def test_ripetere_un_avviso_non_ripete_il_commento_ne_riapre_la_issue(self):
        alert.report(self.gh, REPO, run(1))
        self.gh.jobs[1, 2] = [job(alert.SUMMARY)]
        self.gh.jobs[2, 1] = [job(alert.SUMMARY)]
        for _ in range(2):
            alert.report(self.gh, REPO, run(1, "success", run_attempt=2))
            alert.report(self.gh, REPO, run(1))
            alert.report(self.gh, REPO, run(2, "success"))
        self.assertEqual(["POST", "commento", "PATCH"], self.gh.writes)
        self.assertIn("/attempts/2", self.gh.comments[1][0]["body"])
        self.assertEqual("closed", self.gh.issues[0]["state"])
        alert.report(self.gh, REPO, run(3))
        self.assertEqual(2, len(self.gh.issues))

    def test_un_vecchio_verde_o_un_commento_estraneo_non_nascondono_un_guasto(self):
        alert.report(self.gh, REPO, run(5))
        self.gh.issues[0]["body"] = self.gh.issues[0]["body"].split("/attempts/")[0]
        self.gh.comments[1].append({"body": f"https://github.com/{REPO}/actions/runs/999", "user": {"login": "io"}})
        self.gh.issues[0]["comments"] = 1
        self.gh.jobs[4, 1] = [job(alert.SUMMARY)]
        alert.report(self.gh, REPO, run(4, "success"))
        alert.report(self.gh, REPO, run(5))
        alert.report(self.gh, REPO, run(6))
        self.assertEqual(["POST", "commento"], self.gh.writes)

    def test_non_tocca_una_pull_request_o_una_issue_omonima_di_una_persona(self):
        issue = dict(title="La prova notturna è rossa", state="open", user={"login": "io"})
        self.gh.issues.extend([issue, issue | {"user": {"login": alert.BOT}, "pull_request": {}}])
        self.gh.jobs[1, 1] = [job(alert.SUMMARY)]
        alert.report(self.gh, REPO, run(1, "success"))
        alert.report(self.gh, REPO, run(2))
        self.assertEqual(["POST"], self.gh.writes)
        self.assertEqual(3, len(self.gh.issues))

    def test_il_giro_di_riserva_recupera_anche_quella_del_bot_prima_del_duplicato(self):
        self.gh.runs = [run(2, "success", event="schedule"), run(1, "cancelled")]
        self.gh.jobs[2, 1] = [job("serve", steps=[job(alert.SKIP)])]
        alert.recover(self.gh, REPO)
        alert.recover(self.gh, REPO)
        self.assertEqual(["POST"], self.gh.writes)
        self.assertIn("cancelled", self.gh.issues[0]["body"])

    def test_i_due_banchi_e_la_build_chiudono_solo_la_propria_segnalazione(self):
        light = dict(path=alert.BENCH, event="schedule", display_title="Prestazioni leggere")
        full = dict(path=alert.BENCH, event="schedule", display_title="Prestazioni complete")
        for i, changes in enumerate(({}, light, full), start=1):
            alert.report(self.gh, REPO, run(i, "cancelled", **changes))
        self.assertEqual(3, len(self.gh.issues))
        self.gh.jobs[4, 1] = [job("prestazioni-serve"), job("prestazioni-linux-x64", "skipped")]
        alert.report(self.gh, REPO, run(4, "success", **light))
        self.assertEqual(["POST"] * 3, self.gh.writes)
        self.gh.jobs[5, 1] = [job("prestazioni-linux-x64")]
        alert.report(self.gh, REPO, run(5, "success", **light))
        self.assertEqual(["open", "closed", "open"], [i["state"] for i in self.gh.issues])
        self.gh.jobs[6, 1] = [job("prestazioni-notturno-linux-x64")]
        alert.report(self.gh, REPO, run(6, "success", **full))
        self.assertEqual(["open", "closed", "closed"], [i["state"] for i in self.gh.issues])

    def test_il_confronto_a_mano_chiude_solo_il_profilo_superato_nel_tentativo(self):
        manual = dict(path=alert.BENCH, display_title="Prestazioni")
        for i, title in enumerate(("Prestazioni leggere", "Prestazioni complete"), start=1):
            alert.report(self.gh, REPO, run(i, path=alert.BENCH, event="schedule", display_title=title))
        self.gh.jobs[3, 1] = [job("prestazioni-linux-x64", "failure")]
        self.gh.jobs[3, 2] = [job("prestazioni-linux-x64"), job("prestazioni-notturno-linux-x64", "skipped")]
        alert.report(self.gh, REPO, run(3, **manual))
        for _ in range(2):
            alert.report(self.gh, REPO, run(3, "success", run_attempt=2, **manual))
        self.assertEqual(["closed", "open"], [i["state"] for i in self.gh.issues])
        self.assertEqual(["POST", "POST", "commento", "PATCH"], self.gh.writes)
        self.assertIn("/actions/runs/3/attempts/2", self.gh.comments[1][0]["body"])
        self.gh.jobs[4, 1] = [job("prestazioni-notturno-linux-x64")]
        alert.report(self.gh, REPO, run(4, "success", **manual))
        self.assertEqual(["closed", "closed"], [i["state"] for i in self.gh.issues])

    def test_un_lancio_a_mano_senza_un_profilo_certo_non_cambia_gli_avvisi(self):
        manual = dict(path=alert.BENCH, display_title="Prestazioni")
        alert.report(self.gh, REPO, run(1, path=alert.BENCH, event="schedule", display_title="Prestazioni leggere"))
        for i, jobs in enumerate(([], [job("prestazioni-serve")], [job("prestazioni-linux-x64", "skipped")],
                                  [job("prestazioni-linux-x64", "failure")],
                                  [job("prestazioni-linux-x64"), job("prestazioni-notturno-linux-x64")]), start=2):
            self.gh.jobs[i, 1] = jobs
            alert.report(self.gh, REPO, run(i, "success", **manual))
        for outcome in ("cancelled", "failure", "skipped"):
            alert.report(self.gh, REPO, run(7, outcome, **manual))
        self.assertEqual(["POST"], self.gh.writes)

    def test_il_recupero_vede_anche_il_confronto_a_mano_ma_non_chiude_un_guasto_successivo(self):
        light = dict(path=alert.BENCH, event="schedule", display_title="Prestazioni leggere")
        manual = run(2, "success", path=alert.BENCH, display_title="Prestazioni")
        self.gh.jobs[2, 1] = [job("prestazioni-linux-x64")]
        self.gh.runs = [manual, run(1, **light)]
        alert.recover(self.gh, REPO)
        self.assertEqual(["POST", "commento", "PATCH"], self.gh.writes)
        self.gh.runs.insert(0, run(3, **light))
        alert.recover(self.gh, REPO)
        self.assertEqual(["closed", "open"], [i["state"] for i in self.gh.issues])

    def test_un_guasto_gia_segnalato_resta_chiuso_se_l_organizzazione_cambia_nome(self):
        # Una issue chiusa aveva il collegamento con il nome di prima, e il guasto si è segnalato di nuovo.
        light = dict(path=alert.BENCH, event="schedule", display_title="Prestazioni leggere")
        alert.report(self.gh, REPO, run(1, **light))
        self.gh.issues[0]["state"] = "closed"
        renamed = "altra-org/client"
        again = run(1, **light) | {"head_repository": {"full_name": renamed}}
        alert.report(self.gh, renamed, again)
        self.assertEqual(["POST"], self.gh.writes)
        alert.report(self.gh, renamed, again | {"id": 2})
        self.assertEqual(["POST", "POST"], self.gh.writes)

    def test_il_recupero_chiude_la_segnalazione_appena_aperta_che_l_elenco_non_da_ancora(self):
        light = dict(path=alert.BENCH, event="schedule", display_title="Prestazioni leggere")
        self.gh.listed = 0
        self.gh.jobs[2, 1] = [job("prestazioni-linux-x64")]
        self.gh.runs = [run(2, "success", **light), run(1, **light)]
        alert.recover(self.gh, REPO)
        self.assertEqual(["POST", "commento", "PATCH"], self.gh.writes)
        self.assertEqual("closed", self.gh.issues[0]["state"])

    def test_i_nomi_usati_dall_osservatore_corrispondono_ai_workflow(self):
        nightly = (WORKFLOWS / "notturna.yml").read_text(encoding="utf-8")
        self.assertIn(f"- name: {alert.SKIP}\n        if: steps.serve.outputs.serve == 'false'", nightly)
        self.assertIn(f"CONTROLLO: {alert.SUMMARY}", nightly)
        perf = (WORKFLOWS / "prestazioni.yml").read_text(encoding="utf-8")
        for title, (_, required) in alert.PROFILES.items():
            self.assertIn(title, perf)
            self.assertIn(f"name: {required}", perf)


if __name__ == "__main__":
    unittest.main()
