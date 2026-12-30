#!/usr/bin/env python3
"""Prove dello storico delle prestazioni (scripts/storico.py).

python3 -I -m unittest discover -s scripts -p 'test_*.py'
"""
import json
import pathlib
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import storico  # noqa: E402


def report(day, commit, navigator=160.0, p95=3.0):
    return {"formato": 1, "data": f"2026-12-{day:02d}T10:00:00Z", "commit": commit, "profilo": "ci",
            "metriche": {"navigator.tabelle_ms": {"unita": "ms", "mediana": navigator, "p95": navigator + 30},
                         "completamento.tabelle_ms": {"unita": "ms", "mediana": 0.8, "p95": p95}}}


def git(args, cwd):
    return subprocess.run(["git", *args], cwd=cwd, capture_output=True, text=True, check=True).stdout.strip()


class RamoDeiDati(unittest.TestCase):
    def setUp(self):
        self.tmp = tempfile.TemporaryDirectory()
        root = pathlib.Path(self.tmp.name)
        self.remote = root / "remoto.git"
        self.repo = root / "copia"
        git(["init", "-q", "--bare", "-b", "main", str(self.remote)], root)
        git(["init", "-q", "-b", "main", str(self.repo)], root)
        (self.repo / "codice.txt").write_text("codice\n", encoding="utf-8")
        git(["add", "-A"], self.repo)
        git(["-c", "user.name=prova", "-c", "user.email=prova@example.invalid", "commit", "-q", "-m", "inizio"],
            self.repo)
        git(["remote", "add", "origin", str(self.remote)], self.repo)
        git(["push", "-q", "origin", "main"], self.repo)

    def tearDown(self):
        self.tmp.cleanup()

    def files(self):
        return git(["ls-tree", "-r", "--name-only", storico.BRANCH], self.remote).splitlines()

    def test_la_prima_corsa_crea_un_ramo_di_soli_dati(self):
        name = storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(1, "aaa1111"), run=42)
        self.assertEqual("corse/2026-12-01T100000Z-aaa1111.json", name)
        self.assertEqual(["README.md", name, "tendenza-corse.svg"], self.files())
        # Il ramo non ha la storia né i file del codice.
        self.assertEqual("1", git(["rev-list", "--count", storico.BRANCH], self.remote))
        saved = json.loads(git(["show", f"{storico.BRANCH}:{name}"], self.remote))
        self.assertEqual("42", saved["corsa"])
        self.assertEqual(160.0, saved["metriche"]["navigator.tabelle_ms"]["mediana"])

    def test_ogni_corsa_aggiunge_un_file_e_un_commit(self):
        storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(1, "aaa1111"))
        storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(2, "bbb2222", 200.0))
        storico.add_report(self.repo, "origin", storico.BRANCH, "notturno", report(3, "ccc3333"))
        self.assertEqual(["README.md", "corse/2026-12-01T100000Z-aaa1111.json",
                          "corse/2026-12-02T100000Z-bbb2222.json", "notturno/2026-12-03T100000Z-ccc3333.json",
                          "tendenza-corse.svg", "tendenza-notturno.svg"], self.files())
        self.assertEqual("3", git(["rev-list", "--count", storico.BRANCH], self.remote))
        readme = git(["show", f"{storico.BRANCH}:README.md"], self.remote)
        self.assertIn("bbb2222", readme)
        self.assertIn("tendenza-notturno.svg", readme)

    def test_la_copia_di_lavoro_del_repository_non_cambia(self):
        before = git(["rev-parse", "HEAD"], self.repo)
        storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(1, "aaa1111"))
        self.assertEqual(before, git(["rev-parse", "HEAD"], self.repo))
        self.assertEqual("main", git(["rev-parse", "--abbrev-ref", "HEAD"], self.repo))
        self.assertEqual("", git(["status", "--porcelain"], self.repo))
        self.assertEqual(1, len(git(["worktree", "list"], self.repo).splitlines()))

    def test_funziona_da_una_copia_parziale_come_quella_della_ci(self):
        (self.repo / "scripts").mkdir()
        (self.repo / "scripts" / "uno.py").write_text("1\n", encoding="utf-8")
        (self.repo / "docs").mkdir()
        (self.repo / "docs" / "due.md").write_text("2\n", encoding="utf-8")
        git(["add", "-A"], self.repo)
        git(["-c", "user.name=prova", "-c", "user.email=prova@example.invalid", "commit", "-q", "-m", "cartelle"],
            self.repo)
        git(["sparse-checkout", "set", "scripts"], self.repo)
        self.assertFalse((self.repo / "docs").exists())
        # La prima corsa crea il ramo, la seconda lo rilegge: la tendenza ha bisogno di tutte e due.
        storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(1, "aaa1111"))
        storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(2, "bbb2222", 200.0))
        self.assertEqual(["README.md", "corse/2026-12-01T100000Z-aaa1111.json",
                          "corse/2026-12-02T100000Z-bbb2222.json", "tendenza-corse.svg"], self.files())
        readme = git(["show", f"{storico.BRANCH}:README.md"], self.remote)
        self.assertIn("aaa1111", readme)
        self.assertIn("bbb2222", readme)
        # La copia del repository resta parziale e pulita.
        self.assertFalse((self.repo / "docs").exists())
        self.assertEqual("", git(["status", "--porcelain"], self.repo))

    def test_un_remoto_che_non_risponde_e_un_errore(self):
        with self.assertRaises(RuntimeError):
            storico.add_report(self.repo, str(self.remote) + "-che-non-esiste", storico.BRANCH, "corse",
                               report(1, "aaa1111"))

    def test_il_ramo_dei_dati_non_ha_niente_del_codice(self):
        storico.add_report(self.repo, "origin", storico.BRANCH, "corse", report(1, "aaa1111"))
        self.assertNotIn("codice.txt", self.files())
        self.assertEqual("", git(["log", "--format=%P", storico.BRANCH], self.remote))

    def test_il_rapporto_passa_tra_i_lavori_su_una_riga(self):
        path = pathlib.Path(self.tmp.name) / "bench.json"
        path.write_text(json.dumps(dict(report(1, "aaa1111"), campioni={"x": [1, 2]}), indent=1), encoding="utf-8")
        line = storico.job_output(path)
        self.assertTrue(line.startswith("bench={"))
        self.assertNotIn("\n", line)
        back = json.loads(line.partition("=")[2])
        self.assertEqual("aaa1111", back["commit"])
        self.assertNotIn("campioni", back)
        self.assertEqual("", storico.job_output(path.with_name("manca.json")))

    def test_il_nome_del_file_non_esce_dalla_cartella(self):
        name = storico.file_name({"data": "2026-12-01T10:00:00Z", "commit": "../../x/y"})
        self.assertEqual("2026-12-01T100000Z-xy.json", name)


class Tendenza(unittest.TestCase):
    def setUp(self):
        self.reports = [report(1, "aaa1111", 100.0), report(2, "bbb2222", 120.0), report(3, "ccc3333", 220.0, 9.0)]

    def test_la_tabella_confronta_l_ultima_corsa_con_le_precedenti(self):
        text = storico.trend_markdown(self.reports, "corse")
        # La mediana delle due corse precedenti è 110: 220 è il doppio.
        self.assertIn("| `navigator.tabelle_ms` (mediana) | 220 ms | 110 ms | +100.0% | 100 ms | 220 ms | 3 |", text)
        # Del completamento si controlla il p95, non la mediana.
        self.assertIn("| `completamento.tabelle_ms` (p95) | 9.00 ms | 3.00 ms | +200.0% |", text)
        self.assertIn("3 corse, dal 2026-12-01T10:00:00Z (commit aaa1111) al 2026-12-03T10:00:00Z", text)

    def test_con_una_sola_corsa_non_c_e_differenza(self):
        text = storico.trend_markdown(self.reports[:1], "corse")
        self.assertIn("| `navigator.tabelle_ms` (mediana) | 100 ms |  |  | 100 ms | 100 ms | 1 |", text)

    def test_solo_le_ultime_corse(self):
        text = storico.trend_markdown(self.reports, "corse", last=2)
        self.assertIn("2 corse, dal 2026-12-02", text)

    def test_il_grafico_ha_un_riquadro_per_misura_e_l_ultimo_valore(self):
        svg = storico.trend_svg(self.reports, "corse")
        self.assertTrue(svg.startswith("<svg "))
        self.assertEqual(2, svg.count("<polyline "))
        self.assertIn("navigator.tabelle_ms", svg)
        self.assertIn(">220</text>", svg)
        import xml.dom.minidom
        xml.dom.minidom.parseString(svg)

    def test_una_corsa_senza_la_misura_spezza_la_linea(self):
        reports = [report(d, f"c{d}") for d in range(1, 6)]
        del reports[2]["metriche"]["navigator.tabelle_ms"]
        svg = storico.trend_svg(reports, "corse")
        # Due tratti per il navigator, uno per il completamento.
        self.assertEqual(3, svg.count("<polyline "))

    def test_un_file_rovinato_si_salta(self):
        with tempfile.TemporaryDirectory() as tmp:
            folder = pathlib.Path(tmp) / "corse"
            folder.mkdir()
            (folder / "b.json").write_text(json.dumps(report(2, "bbb2222")), encoding="utf-8")
            (folder / "a.json").write_text(json.dumps(report(3, "ccc3333")), encoding="utf-8")
            (folder / "rotto.json").write_text("{", encoding="utf-8")
            loaded = storico.load_series(tmp, "corse")
        # In ordine di data, non di nome.
        self.assertEqual(["bbb2222", "ccc3333"], [r["commit"] for r in loaded])


if __name__ == "__main__":
    unittest.main()
