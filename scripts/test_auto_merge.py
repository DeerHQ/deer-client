"""Controlli della coda senza accesso a GitHub: un GitHub finto tiene lo stato, i giri lo cambiano."""

import pathlib
import re
import subprocess
import sys
import tempfile
import unittest
from io import BytesIO
from pathlib import Path
from unittest.mock import patch
from urllib.error import HTTPError

sys.path.insert(0, str(Path(__file__).resolve().parent))
import auto_merge as auto  # noqa: E402

REPO = "team/client"
ROOT = pathlib.Path(__file__).resolve().parent.parent


def sha(name):
    """Un commit finto, sempre lo stesso per lo stesso nome."""
    return name.encode().hex().ljust(40, "0")[:40]


class FakeGitHub:
    def __init__(self):
        self.main = sha("main0")
        self.parents = {self.main: sha("prima")}
        self.pulls = {}
        self.checks = {}
        self.statuses = {}
        self.reviews = {}
        self.comments = {}
        self.runs = []
        self.jobs = {}
        self.writes = []
        self.refusals = []
        self.on_merge = lambda number: None

    def pull(self, number, commit=None, **changes):
        commit = commit or sha(f"pr{number}")
        self.pulls[number] = dict(
            number=number, state="open", draft=False, labels=[], body="",
            base={"ref": "main", "sha": self.main, "repo": {"full_name": REPO}},
            head={"ref": f"ramo-{number}", "sha": commit, "repo": {"full_name": REPO}},
            requested_reviewers=[], requested_teams=[], mergeable=True, mergeable_state="clean") | changes
        self.checks[commit] = [self.check("esito")]
        return self.pulls[number]

    def check(self, name, conclusion="success", app="github-actions"):
        self.check_id = getattr(self, "check_id", 0) + 1
        return {"id": self.check_id, "name": name, "conclusion": conclusion, "app": {"slug": app}}

    def lots(self):
        return [[int(n) for n in re.findall(r"#(\d+)@", run["display_title"])]
                for run in self.runs if run["display_title"].startswith("Coda")]

    def finish(self, conclusion, run=None):
        """Finisce l'ultima corsa: il job «esito» è chiuso, la corsa intera non ancora."""
        run = run or self.runs[-1]
        self.jobs[run["id"]] = [{"name": "scelta", "conclusion": "success"},
                                {"name": "esito", "conclusion": conclusion}]
        return run

    def merged(self):
        return [int(path.split("/")[2]) for method, path, _ in self.writes if method == "PUT"]

    def commenta(self, number, text):
        self.writes.append(("COMMENTA", number, text))
        self.comments.setdefault(number, []).append({"body": text})

    def chiama(self, method, path, body=None, ok404=False):
        path, _, query = path.partition("?")
        if method != "GET":
            self.writes.append((method, path, body))
        if path == "/git/ref/heads/main":
            return {"object": {"sha": self.main}}
        if path == "/pulls":
            return [pr for pr in self.pulls.values() if pr["state"] == "open"]
        if path == "/actions/workflows/build.yml/runs":
            wanted = re.search(r"head_sha=(\w+)", query)
            runs = [r for r in self.runs if (r["head_sha"] == wanted[1] if wanted else r["event"] == "workflow_dispatch")]
            return {"workflow_runs": runs[::-1]}
        if path == "/actions/workflows/build.yml/dispatches":
            inputs = body["inputs"]
            title = f"Coda {inputs['base']}: {inputs['lotto']}" if "lotto" in inputs else "build"
            self.run(title, "workflow_dispatch")
            return None
        if found := re.fullmatch(r"/actions/runs/(\d+)/jobs", path):
            return {"jobs": self.jobs.get(int(found[1]), [])}
        if found := re.fullmatch(r"/git/commits/(\w+)", path):
            return {"parents": [{"sha": self.parents[found[1]]}]}
        if found := re.fullmatch(r"/commits/(\w+)/check-runs", path):
            return {"total_count": len(self.checks[found[1]]), "check_runs": self.checks[found[1]]}
        if found := re.fullmatch(r"/commits/(\w+)/status", path):
            return self.statuses.get(found[1], {"total_count": 0, "state": "pending"})
        if found := re.fullmatch(r"/issues/(\d+)/comments", path):
            return self.comments.get(int(found[1]), [])
        if found := re.fullmatch(r"/pulls/(\d+)(/reviews|/merge)?", path):
            number = int(found[1])
            if found[2] == "/reviews":
                return self.reviews.get(number, [])
            if found[2] == "/merge":
                return self.merge(number, body)
            return self.pulls[number]
        raise AssertionError(f"chiamata inattesa: {method} {path}")

    def run(self, title, event, **changes):
        self.runs.append(dict(id=100 + len(self.runs), html_url=f"corsa-{100 + len(self.runs)}", display_title=title,
                              event=event, status="in_progress", conclusion=None, head_sha=self.main) | changes)
        return self.runs[-1]

    def merge(self, number, body):
        if self.refusals:
            raise HTTPError("merge", self.refusals.pop(0), "errore simulato", {}, BytesIO())
        assert body["sha"] == self.pulls[number]["head"]["sha"]
        self.on_merge(number)
        merged = sha(f"unione{number}")
        self.parents[merged] = self.main
        self.main = merged
        self.pulls[number]["state"] = "closed"
        return {"merged": True, "sha": merged}


class FakeGit:
    def __init__(self):
        self.clashing = set()

    def stack(self, _base, entries, size):
        return [entry for entry in entries if entry[0] not in self.clashing][:size]


class CodaTest(unittest.TestCase):
    def setUp(self):
        for target, name in ((auto.time, "sleep"), (auto, "print")):
            patcher = patch.object(target, name, create=True)
            patcher.start()
            self.addCleanup(patcher.stop)
        self.addCleanup(patch.dict(auto.os.environ).stop)
        patch.dict(auto.os.environ).start()
        # Le prove in CI non devono scrivere esiti simulati nel riepilogo vero.
        auto.os.environ.pop("GITHUB_STEP_SUMMARY", None)
        auto.REPORTS.clear()
        self.gh = FakeGitHub()
        self.git = FakeGit()

    def turn(self):
        auto.advance(self.gh, REPO, self.git)

    def is_ready(self, number=1):
        return auto.ready(self.gh, REPO, number) is not None

    # Quali pull request sono pronte.

    def test_una_pull_request_verde_e_pronta(self):
        self.gh.pull(1)
        self.assertTrue(self.is_ready())

    def test_restano_fuori_quelle_che_non_vanno_unite(self):
        for changes in ({"draft": True}, {"state": "closed"}, {"labels": [{"name": "no-auto-merge"}]},
                        {"requested_reviewers": [{"login": "x"}]}, {"requested_teams": [{"slug": "x"}]},
                        {"mergeable": False}, {"mergeable": None}, {"mergeable_state": "blocked"},
                        {"base": {"ref": "altro", "repo": {"full_name": REPO}}},
                        {"head": {"ref": "x", "sha": sha("pr1"), "repo": {"full_name": "fork/client"}}},
                        {"head": {"ref": "x", "sha": sha("pr1"), "repo": None}}):
            with self.subTest(changes):
                self.gh.pull(1, **changes)
                self.assertFalse(self.is_ready())

    def test_ogni_controllo_deve_essere_verde(self):
        self.gh.pull(1)
        head = sha("pr1")
        for checks in ([], [self.gh.check("esito", None)], [self.gh.check("esito", "failure")],
                       [self.gh.check("esito", "skipped")], [self.gh.check("esito", app="altro")],
                       [self.gh.check("esito"), self.gh.check("altro", "failure")],
                       [self.gh.check("esito"), self.gh.check("altro", None)],
                       [self.gh.check("esito"), self.gh.check("esito", "failure")]):
            with self.subTest(checks):
                self.gh.checks[head] = checks
                self.assertFalse(self.is_ready())

    def test_di_un_controllo_conta_l_ultima_corsa_che_non_e_saltata(self):
        self.gh.pull(1, mergeable_state="unstable")
        self.gh.checks[sha("pr1")] = [self.gh.check("linux-x64", "cancelled"), self.gh.check("esito", "failure"),
                                      self.gh.check("linux-x64"), self.gh.check("esito"),
                                      self.gh.check("esito", "skipped")]
        self.assertTrue(self.is_ready())

    def test_le_etichette_chiedono_le_loro_prove(self):
        engines = ["integrazione-oracle", "motore-oracle", "motore-mysql", "motore-postgresql-17"]
        for label, names in (("motori", engines), ("prestazioni", ["prestazioni-linux-x64"])):
            self.gh.pull(1, labels=[{"name": label}])
            self.assertFalse(self.is_ready(), label)
            self.gh.checks[sha("pr1")] += [self.gh.check(name) for name in names]
            self.assertTrue(self.is_ready(), label)

    def test_uno_stato_rosso_o_una_richiesta_di_modifiche_fermano(self):
        self.gh.pull(1)
        self.gh.statuses[sha("pr1")] = {"total_count": 1, "state": "failure"}
        self.assertFalse(self.is_ready())
        self.gh.statuses.clear()
        review = lambda state: {"state": state, "user": {"id": 7}}  # noqa: E731
        self.gh.reviews[1] = [review("CHANGES_REQUESTED"), review("COMMENTED")]
        self.assertFalse(self.is_ready())
        self.gh.reviews[1].append(review("APPROVED"))
        self.assertTrue(self.is_ready())

    # La coda.

    def test_le_pronte_si_provano_insieme_sopra_main(self):
        for number in (1, 2, 3, 4, 5):
            self.gh.pull(number)
        self.gh.pull(3, draft=True)
        self.turn()
        self.assertEqual(self.gh.lots(), [[1, 2, 4, 5]])
        _, path, body = self.gh.writes[0]
        self.assertEqual(path, "/actions/workflows/build.yml/dispatches")
        self.assertEqual(body["ref"], "main")
        self.assertEqual(body["inputs"]["base"], self.gh.main)
        self.assertEqual(body["inputs"]["livello"], "coda")

    def test_chi_e_in_conflitto_dentro_il_lotto_aspetta(self):
        for number in (1, 2, 3):
            self.gh.pull(number)
        self.git.clashing = {2}
        self.turn()
        self.assertEqual(self.gh.lots(), [[1, 3]])

    def test_finche_un_lotto_e_in_prova_non_se_ne_lancia_un_altro(self):
        self.gh.pull(1)
        self.turn()
        self.gh.pull(2)
        self.turn()
        self.assertEqual(self.gh.lots(), [[1]])
        self.assertEqual(self.gh.merged(), [])

    def test_un_lotto_verde_entra_in_ordine_e_si_prova_chi_aspetta(self):
        for number in range(1, 7):
            self.gh.pull(number)
        self.turn()
        self.gh.finish("success")
        self.turn()
        self.assertEqual(self.gh.merged(), [1, 2, 3, 4])
        self.assertEqual(self.gh.lots(), [[1, 2, 3, 4], [5, 6]])
        self.assertIn(f"Coda {self.gh.main}: ", self.gh.runs[-1]["display_title"])

    def test_una_pull_request_cambiata_annulla_il_lotto(self):
        self.gh.pull(1)
        self.gh.pull(2)
        self.turn()
        self.gh.finish("success")
        self.gh.pull(2, commit=sha("nuovo"))
        self.turn()
        self.assertEqual(self.gh.merged(), [])
        self.assertEqual(self.gh.lots(), [[1, 2], [1, 2]])
        self.assertIn(sha("nuovo"), self.gh.runs[-1]["display_title"])

    def test_se_main_va_avanti_il_lotto_verde_non_vale_piu(self):
        self.gh.pull(1)
        self.turn()
        self.gh.finish("success")
        self.gh.main = sha("a mano")
        self.turn()
        self.assertEqual(self.gh.merged(), [])
        self.assertEqual(self.gh.lots(), [[1], [1]])

    def test_un_lotto_rosso_si_dimezza_finche_si_trova_chi_lo_rompe(self):
        for number in (1, 2, 3, 4):
            self.gh.pull(number)
        # Rompe la 2.
        for _ in range(12):
            self.turn()
            self.gh.finish("failure" if 2 in self.gh.lots()[-1] else "success")
        self.assertEqual(self.gh.merged(), [1, 3, 4])
        self.assertEqual(self.gh.lots(), [[1, 2, 3, 4], [1, 2], [1], [2, 3, 4], [2], [3, 4]])
        told = [write for write in self.gh.writes if write[0] == "COMMENTA"]
        self.assertEqual([number for _, number, _ in told], [2])

    def test_chi_e_uscito_rientra_con_un_commit_nuovo_o_rilanciando_la_corsa(self):
        self.gh.pull(1)
        self.turn()
        alone = self.gh.finish("failure")
        self.turn()
        self.gh.main = sha("a mano")
        self.turn()
        self.assertEqual(self.gh.lots(), [[1]])
        self.gh.finish("success", alone)
        self.turn()
        self.assertEqual(self.gh.lots(), [[1], [1]])
        self.gh.finish("failure")
        self.gh.pull(1, commit=sha("corretta"))
        self.turn()
        self.assertEqual(self.gh.lots(), [[1], [1], [1]])

    def test_se_e_main_a_essere_rosso_si_aspetta_che_cambi(self):
        self.gh.pull(1)
        self.gh.run("Merge pull request", "push", status="completed", conclusion="failure")
        self.turn()
        self.gh.finish("failure")
        self.turn()
        self.assertEqual(self.gh.lots(), [[1]])
        self.assertFalse([write for write in self.gh.writes if write[0] == "COMMENTA"])
        self.gh.main = sha("corretto")
        self.turn()
        self.assertEqual(self.gh.lots(), [[1], [1]])

    def test_un_lotto_annullato_si_riprova_ma_non_per_sempre(self):
        self.gh.pull(1)
        for _ in range(6):
            self.turn()
            self.gh.runs[-1].update(status="completed", conclusion="cancelled")
        self.assertEqual(self.gh.lots(), [[1]] * auto.ATTEMPTS)
        self.assertIn("::error::", auto.REPORTS[-1])

    def test_un_405_fa_ripetere_le_verifiche_e_gli_altri_errori_no(self):
        self.gh.pull(1)
        self.turn()
        self.gh.finish("success")
        self.gh.refusals = [405, 405]
        self.turn()
        self.assertEqual(self.gh.merged(), [1, 1, 1])
        self.assertEqual(self.gh.pulls[1]["state"], "closed")
        self.gh.pull(1)
        self.turn()
        self.gh.finish("success")
        for refusals in ([405, 405, 405], [409]):
            self.gh.refusals = refusals
            with self.assertRaises(HTTPError):
                self.turn()

    def test_un_unione_a_mano_nello_stesso_istante_fa_riprovare_main(self):
        self.gh.pull(1)
        self.gh.pull(2)
        self.turn()
        base = self.gh.main
        self.gh.finish("success")
        self.gh.on_merge = lambda number: setattr(self.gh, "main", sha("a mano"))
        self.turn()
        self.assertEqual(self.gh.merged(), [1])
        self.assertEqual(self.gh.runs[-1]["display_title"], "build")
        self.assertEqual(self.gh.writes[-1][2]["inputs"], {"piattaforme": False, "livello": "coda", "base": base})

    def test_le_issue_della_pull_request_si_chiudono_dopo_l_unione(self):
        self.gh.pull(1)
        self.turn()
        self.gh.finish("success")
        with patch.object(auto.presa, "su_pr_unita", side_effect=RuntimeError("no")) as closing:
            self.turn()
        self.assertTrue(closing.call_args.args[1]["pull_request"]["merged"])
        self.assertTrue(any(message.startswith("::error::#1") for message in auto.REPORTS))

    # I nomi che il bot riconosce sono scritti anche nei workflow.

    def test_i_nomi_sono_quelli_dei_workflow(self):
        build = (ROOT / ".github/workflows/build.yml").read_text(encoding="utf-8")
        self.assertIn(f"\n  {auto.OUTCOME}:\n    name: {auto.OUTCOME}\n", build)
        self.assertIn("format('Coda {0}: {1}', inputs.base, inputs.lotto)", build)
        self.assertIn("name: integrazione-oracle\n", build)
        self.assertIn("name: motore-${{ matrix.engine }}\n", build)
        bench = (ROOT / ".github/workflows/prestazioni.yml").read_text(encoding="utf-8")
        self.assertIn("name: prestazioni-linux-x64\n", bench)


class ConflittiTest(unittest.TestCase):
    """I conflitti dentro un lotto, con un repository vero."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.origin = Path(folder.name, "origin")
        self.work = Path(folder.name, "lavoro")
        self.origin.mkdir()
        self.run_git("init", "--quiet", "--initial-branch=main")
        self.run_git("config", "uploadpack.allowAnySHA1InWant", "true")
        self.base = self.commit("CHANGELOG.md", "# Changelog\n\nvecchia\n")
        patcher = patch.object(auto, "report")
        self.report = patcher.start()
        self.addCleanup(patcher.stop)

    def run_git(self, *args, where=None):
        return subprocess.run(["git", "-c", "user.name=Prova", "-c", "user.email=prova@example.com",
                               "-c", "commit.gpgsign=false", *args], cwd=where or self.origin,
                              capture_output=True, text=True, check=True).stdout.strip()

    def commit(self, path, text):
        (self.origin / path).write_text(text, encoding="utf-8")
        self.run_git("add", "--all")
        self.run_git("commit", "--quiet", "-m", path)
        return self.run_git("rev-parse", "HEAD")

    def pull(self, name, path, text):
        self.run_git("switch", "--quiet", "-c", name, self.base)
        return self.commit(path, text)

    def test_il_lotto_salta_chi_si_scontra_e_va_avanti(self):
        entries = [(1, self.pull("uno", "CHANGELOG.md", "# Changelog\n\nuno\n\nvecchia\n")),
                   (2, self.pull("due", "CHANGELOG.md", "# Changelog\n\ndue\n\nvecchia\n")),
                   (3, self.pull("tre", "tre.txt", "tre\n")),
                   (4, self.pull("quattro", "quattro.txt", "quattro\n"))]
        # Il runner ha solo main: i commit delle pull request si prendono quando servono.
        self.run_git("clone", "--quiet", "--branch", "main", "--single-branch", str(self.origin), str(self.work),
                     where=self.origin.parent)
        git = auto.Git(self.work)
        self.assertEqual(git.stack(self.base, entries, 4), [entries[0], entries[2], entries[3]])
        self.assertIn("#2", self.report.call_args.args[0])
        self.assertEqual(git.stack(self.base, entries, 2), [entries[0], entries[2]])
        self.assertEqual(self.run_git("status", "--short", where=self.work), "")

    def test_il_token_sta_solo_nell_ambiente(self):
        with patch.object(auto.subprocess, "run") as run:
            run.return_value.returncode, run.return_value.stdout = 0, ""
            auto.Git(self.work, "segreto").run("fetch", "origin")
        self.assertNotIn("segreto", " ".join(run.call_args.args[0]))
        self.assertIn("AUTHORIZATION", run.call_args.kwargs["env"]["GIT_CONFIG_VALUE_0"])


if __name__ == "__main__":
    unittest.main()
