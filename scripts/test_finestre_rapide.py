"""Esegue il ciclo di uiSmokeBatch con una JVM finta e le basi SQLite vere."""
from contextlib import closing
import json
import os
from pathlib import Path
import sqlite3
import subprocess
import sys
import tempfile
import unittest

SCRIPTS = Path(__file__).resolve().parent
# Lo stesso elenco di finestre-rapide.sh.
SCENARIOS = ("cambio-workspace", "chiusura", "transazione-scheda", "riapertura", "griglia", "salvataggi",
             "finestre-ferme", "spazi-fermi", "export-fermi", "attesa-completamento", "assistente-fermo",
             "connessione-in-uso", "finestre-sql", "simulazione-interna", "bottoni")


@unittest.skipUnless(sys.platform.startswith("linux"), "finestre-rapide.sh si usa su Linux")
class FinestreRapideTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory(prefix="prove finestre ")
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.summary = self.root / "summary"
        self.build = self.root / "build"
        self.log = self.root / "avvii.jsonl"
        self.java = self.root / "java.py"
        self.java.write_text("""
import json
import os
import sys

with open("avvii.jsonl", "a") as log:
    print(json.dumps([sys.argv[1:], os.environ.get("DEER_CLIENT_HOME")]), file=log)
if sys.argv[-1] == os.environ["FAIL"]:
    sys.exit(23)
""", encoding="utf-8")

    def launch(self, modes, fail=""):
        env = dict(os.environ, SCENARI=modes, RUNNER_TEMP=str(self.root), DEER_CLIENT_HOME="inutilizzata",
                   GITHUB_STEP_SUMMARY=str(self.summary), FAIL=fail, PATH=f'{self.root}:{os.environ["PATH"]}')
        return subprocess.run(["bash", str(SCRIPTS / "finestre-rapide.sh"), str(self.build),
                               "deer.client.app.UiSmokeMain", sys.executable, "-I", str(self.java),
                               "-cp", "uno due:tre", "-javaagent:agente prova.jar", "-Dfile.encoding=UTF-8"],
                              cwd=self.root, env=env, text=True, capture_output=True, timeout=30)

    def calls(self):
        return [json.loads(line) for line in self.log.read_text(encoding="utf-8").splitlines()]

    def test_query_anche_senza_scenari_e_cartelle_nuove_al_rilancio(self):
        for _ in range(2):
            result = self.launch("[]")
            self.assertEqual(result.returncode, 0, result.stderr)
        first, second = self.calls()
        self.assertEqual([first[0][-1], second[0][-1]], ["query", "query"])
        self.assertNotEqual(first[1], second[1])

    def test_ordine_isolamento_regola_file_e_tempi(self):
        result = self.launch(json.dumps(SCENARIOS))
        self.assertEqual(result.returncode, 0, result.stderr)
        summary = self.summary.read_text(encoding="utf-8")
        calls = self.calls()
        self.assertEqual([args[-1] for args, _ in calls], ["query", *SCENARIOS])
        work = Path(calls[0][1]).parent.parent
        self.assertTrue((work / "file-rule").is_dir())
        for args, home in calls:
            mode = args[-1]
            with self.subTest(mode=mode):
                self.assertEqual(args, ["-cp", "uno due:tre", "-javaagent:agente prova.jar",
                                        "-Dfile.encoding=UTF-8", f"-Ddeerclient.filerule={mode}",
                                        f"-Ddeerclient.filerule.seen={work}/file-rule",
                                        f"-Dsmoke.png={self.build}/ui-smoke-{mode}.png",
                                        "deer.client.app.UiSmokeMain", mode])
                self.assertRegex(summary, rf"\| {mode} \| \d+ \| 0 \|")
                if mode == "bottoni":
                    self.assertIsNone(home)  # ButtonsSmoke prepara una cartella per lingua.
                    continue
                self.assertEqual(Path(home), work / mode / "home")
                config = json.loads((Path(home) / "config/connections.json").read_text(encoding="utf-8"))
                db = config["connections"][0]["database"]
                self.assertEqual(Path(db), work / mode / "negozio.db")
                with closing(sqlite3.connect(db)) as conn:
                    self.assertEqual(conn.execute("SELECT COUNT(*) FROM ordini").fetchone(), (1000,))

    def test_il_tempo_non_dipende_dall_orologio_di_sistema(self):
        # L'ora di sistema può tornare indietro durante uno scenario.
        clock = self.root / "date"
        clock.write_text("#!/bin/sh\nif [ -e prima ]; then echo 217; else touch prima; echo 1000; fi\n")
        clock.chmod(0o755)
        result = self.launch("[]")
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertRegex(self.summary.read_text(encoding="utf-8"), r"\| query \| \d+ \| 0 \|")

    def test_primo_errore_ferma_le_prove(self):
        result = self.launch('["griglia","salvataggi"]', fail="griglia")
        self.assertEqual(result.returncode, 23, result.stderr)
        self.assertEqual([args[-1] for args, _ in self.calls()], ["query", "griglia"])
        self.assertRegex(self.summary.read_text(encoding="utf-8"), r"\| griglia \| \d+ \| 23 \|")

    def test_rifiuta_liste_non_valide_prima_di_avviare_java(self):
        for modes in ["", "null", "{}", '["query"]', '["griglia","griglia"]', '["../altro"]']:
            with self.subTest(modes=modes):
                self.assertNotEqual(self.launch(modes).returncode, 0)
                self.assertFalse(self.log.exists())


if __name__ == "__main__":
    unittest.main()
