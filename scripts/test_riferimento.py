#!/usr/bin/env python3
"""Prove della scelta del riferimento di main (scripts/riferimento.py).

python3 -I -m unittest discover -s scripts -p 'test_*.py'
"""
import pathlib
import subprocess
import sys
import tempfile
import unittest
from unittest import mock

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import riferimento  # noqa: E402

IDENTITY = ["-c", "user.name=prova", "-c", "user.email=prova@example.invalid", "-c", "commit.gpgsign=false"]


class SceltaDelRiferimento(unittest.TestCase):
    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.repo = pathlib.Path(folder.name)
        self.git("init", "-q", "-b", "main")
        self.commits = [self.commit(f"c{i}") for i in range(5)]
        self.head = self.commits[-1]

    def git(self, *args):
        return subprocess.run(["git", *IDENTITY, *args], cwd=self.repo, capture_output=True, text=True,
                              check=True).stdout.strip()

    def commit(self, message):
        self.git("commit", "-q", "--allow-empty", "-m", message)
        return self.git("rev-parse", "HEAD")

    def choose(self, runs):
        """runs: (commit, evento, esito del lavoro del banco) delle corse riuscite, dalla più recente."""
        def fake_call(path, _token):
            if "/jobs" in path:
                index = int(path.split("/runs/")[1].split("/")[0])
                return {"jobs": [{"name": "prestazioni-storico", "conclusion": "success"},
                                 {"name": riferimento.JOB, "conclusion": runs[index][2]}]}
            self.assertIn("branch=main&status=success", path)
            return {"workflow_runs": [{"id": i, "head_sha": sha, "event": event}
                                      for i, (sha, event, _) in enumerate(runs)]}
        return riferimento.choose(self.repo, "org/repo", call=fake_call)

    def test_vale_l_ultimo_commit_riuscito_non_il_genitore(self):
        # c2 e c3 sono rossi o saltati: non compaiono tra le corse riuscite.
        sha, warning = self.choose([(self.commits[1], "push", "success"), (self.commits[0], "push", "success")])
        self.assertEqual((self.commits[1], None), (sha, warning))

    def test_vale_il_piu_vicino_a_head_non_la_corsa_piu_recente(self):
        # Un vecchio commit rilanciato dopo: la sua corsa è la prima dell'elenco.
        sha, _ = self.choose([(self.commits[0], "workflow_dispatch", "success"),
                              (self.commits[2], "workflow_dispatch", "success")])
        self.assertEqual(self.commits[2], sha)

    def test_una_corsa_riuscita_senza_il_banco_non_conta(self):
        sha, _ = self.choose([(self.commits[3], "workflow_dispatch", "skipped"),
                              # Di notte gira un altro lavoro, e questo si salta.
                              (self.commits[2], "schedule", "skipped"),
                              (self.commits[2], "pull_request", "success"),
                              (self.commits[1], "push", "success")])
        self.assertEqual(self.commits[1], sha)

    def test_vale_anche_il_banco_a_orario_di_giorno(self):
        sha, _ = self.choose([(self.commits[2], "schedule", "success"), (self.commits[1], "push", "success")])
        self.assertEqual(self.commits[2], sha)

    def test_un_commit_fuori_dalla_storia_di_head_non_conta(self):
        self.git("checkout", "-q", "-b", "altro", self.commits[0])
        other = self.commit("altro")
        self.git("checkout", "-q", "main")
        sha, _ = self.choose([(other, "push", "success"), ("f" * 40, "push", "success"),
                              (self.commits[1], "push", "success")])
        self.assertEqual(self.commits[1], sha)

    def test_se_head_e_gia_riuscito_vale_il_primo_genitore(self):
        sha, warning = self.choose([(self.head, "push", "success"), (self.commits[1], "push", "success")])
        self.assertEqual(self.commits[3], sha)
        self.assertIn("HEAD ha già una corsa riuscita", warning)

    def test_di_giorno_si_misura_solo_se_main_e_cambiato(self):
        for outcome, expected in (("success", True), ("skipped", False)):
            jobs = {"jobs": [{"name": riferimento.JOB, "conclusion": outcome}]}
            runs = {"workflow_runs": [{"id": 1, "head_sha": self.head, "event": "schedule"}]}
            call = lambda path, _token: jobs if "/jobs" in path else runs  # noqa: B023, E731
            self.assertEqual(expected, riferimento.measured(self.repo, "org/repo", call=call))
            runs["workflow_runs"][0]["head_sha"] = self.commits[1]
            self.assertFalse(riferimento.measured(self.repo, "org/repo", call=call))

    def test_senza_corse_riuscite_vale_il_primo_genitore_con_un_avviso(self):
        sha, warning = self.choose([])
        self.assertEqual(self.commits[3], sha)
        self.assertIn("nessuna corsa riuscita", warning)

    def test_il_primo_genitore_di_una_unione_e_main_non_il_ramo(self):
        self.git("checkout", "-q", "-b", "ramo", self.commits[0])
        self.commit("lavoro")
        self.git("checkout", "-q", "main")
        self.git("merge", "-q", "--no-ff", "-m", "unione", "ramo")
        self.assertEqual(self.head, self.choose([])[0])

    def test_oltre_il_limite_e_un_errore_non_un_ripiego(self):
        runs = [(self.commits[1], "push", "success")]
        with mock.patch.object(riferimento, "MAX_DISTANCE", 3):
            self.assertEqual(self.commits[1], self.choose(runs)[0])
        with mock.patch.object(riferimento, "MAX_DISTANCE", 2):
            with self.assertRaisesRegex(riferimento.NoReference, "a 3 unioni da HEAD, il limite è 2"):
                self.choose(runs)

    def test_se_l_api_non_risponde_e_un_errore_dopo_i_tentativi(self):
        with mock.patch.object(riferimento.urllib.request, "urlopen", side_effect=OSError("giù")) as opened, \
                mock.patch.object(riferimento.time, "sleep"):
            with self.assertRaisesRegex(riferimento.NoReference, "non si leggono"):
                riferimento.choose(self.repo, "org/repo")
        self.assertEqual(riferimento.ATTEMPTS, opened.call_count)

    def test_il_riferimento_a_mano_sta_nella_storia_di_head(self):
        self.assertEqual(self.head, riferimento.explicit(self.repo, self.head))
        self.assertEqual(self.commits[0], riferimento.explicit(self.repo, self.commits[0][:10]))
        self.git("checkout", "-q", "-b", "altro", self.commits[0])
        other = self.commit("altro")
        self.git("checkout", "-q", "main")
        for bad in (other, "non-esiste", "--all"):
            with self.subTest(bad=bad), self.assertRaises(riferimento.NoReference):
                riferimento.explicit(self.repo, bad)

    def choose_nightly(self, runs):
        """Come choose, per il profilo completo: l'API filtra per evento, il lavoro è quello notturno."""
        asked = []

        def fake_call(path, _token):
            if "/jobs" in path:
                index = int(path.split("/runs/")[1].split("/")[0])
                return {"jobs": [{"name": riferimento.JOB, "conclusion": "success"},
                                 {"name": riferimento.NIGHTLY_JOB, "conclusion": runs[index][2]}]}
            event = path.split("&event=")[1]
            asked.append(event)
            return {"workflow_runs": [{"id": i, "head_sha": sha, "event": e}
                                      for i, (sha, e, _) in enumerate(runs) if e == event]}
        return riferimento.choose(self.repo, "org/repo", call=fake_call, nightly=True), asked

    def test_di_notte_vale_l_ultimo_notturno_riuscito_non_l_ultima_unione(self):
        (sha, warning), asked = self.choose_nightly([
            (self.commits[3], "push", "success"),
            (self.commits[2], "workflow_dispatch", "skipped"),
            (self.commits[1], "schedule", "success")])
        self.assertEqual((self.commits[1], None), (sha, warning))
        # Si chiede evento per evento: le corse delle unioni non devono spingere fuori il notturno.
        self.assertEqual(list(riferimento.NIGHTLY_EVENTS), asked)

    def test_di_notte_conta_anche_un_notturno_lanciato_a_mano(self):
        (sha, _), _ = self.choose_nightly([(self.commits[2], "workflow_dispatch", "success"),
                                           (self.commits[1], "schedule", "success")])
        self.assertEqual(self.commits[2], sha)

    def test_il_lavoro_notturno_ha_il_nome_del_workflow(self):
        workflow = (riferimento.ROOT / ".github" / "workflows" / riferimento.WORKFLOW).read_text(encoding="utf-8")
        for name in (riferimento.JOB, riferimento.NIGHTLY_JOB):
            self.assertIn(f"name: {name}\n", workflow)


if __name__ == "__main__":
    unittest.main()
