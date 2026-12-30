"""Controlli della scelta di che cosa prova la CI, sul grafo vero dei moduli."""

import pathlib
import subprocess
import sys
import tempfile
import unittest

sys.path.insert(0, str(pathlib.Path(__file__).resolve().parent))
import scelta  # noqa: E402

GRAPH = scelta.modules()


def choose(*changed, level="pull", **options):
    return scelta.choose(GRAPH, list(changed), level, **options)


def on(choice):
    """Le uscite accese, senza i motori."""
    return {key for key, value in choice.items() if value is True}


class SceltaTest(unittest.TestCase):
    def test_un_documento_non_fa_provare_nulla(self):
        for path in ("README.md", "docs/PRESTAZIONI.md", "docs/adr/0001-x.md",
                     "drivers/live-tests/README.md"):
            for level in ("pull", "coda"):
                self.assertEqual(on(choose(path, level=level)), set(), path)

    def test_il_manuale_e_il_glossario_sono_dentro_l_applicazione(self):
        for path in ("docs/MANUALE_en.md", "docs/assets/x-light.png", "docs/GLOSSARIO.md"):
            self.assertEqual(on(choose(path)), {"codice", "finestra"}, path)

    def test_gli_avvisi_di_terze_parti_li_legge_una_prova_dell_applicazione(self):
        self.assertEqual(on(choose("THIRD-PARTY-NOTICES.md")), {"codice", "finestra"})

    def test_driver_in_locale_sulla_pr_e_con_server_in_coda(self):
        for driver, primary in (("oracle", "oracle"), ("postgresql", "postgresql-17"),
                                ("mysql", "mysql"), ("sqlserver", "sqlserver")):
            path = f"drivers/{driver}/src/main/java/x/Plugin.java"
            pr = choose(path)
            self.assertEqual(pr["motori"], [])
            self.assertEqual(on(pr), {"codice", "finestra"})
            self.assertIn(f":drivers:{driver}:build", pr["gradle"])
            self.assertEqual(pr["scenari"], [])
            lot = choose(path, level="coda")
            self.assertEqual(lot["motori"], [primary])
            self.assertEqual(lot["suite"], "rapida")
            self.assertFalse(lot["postgres"])
            self.assertEqual(lot["percorso"], "rapido")
            self.assertFalse(lot["oracle"])
        self.assertTrue(choose("drivers/oracle/src/test/java/OracleIntegrationTest.java", level="coda")["oracle"])

    def test_varianti_esplicite_e_verifica_estesa(self):
        maria = "drivers/mysql/src/main/java/MariaDbPlugin.java"
        cockroach = "drivers/postgresql/src/main/java/CockroachPlugin.java"
        lot = choose(maria, cockroach, level="coda")
        self.assertEqual(lot["motori"], ["mysql", "mariadb", "postgresql-17", "cockroachdb"])
        lot = choose("drivers/mysql/src/main/java/X.java", level="coda", extended=True)
        self.assertEqual(lot["motori"], ["mysql", "mariadb"])
        self.assertEqual(lot["gradle"], ["build"])
        self.assertEqual(lot["suite"], "completa")
        self.assertTrue(lot["pacchetti"])
        self.assertEqual(lot["scenari"], list(scelta.SCENARIOS))

    def test_gradle_prova_anche_chi_legge_il_codice_solo_nei_test(self):
        self.assertEqual(choose("core/src/test/java/T.java")["gradle"], [":core:build"])
        tasks = choose("database-engine/src/main/java/F.java")["gradle"]
        for module in ("database-engine", "drivers:h2", "drivers:duckdb", "app-desktop", "drivers:live-tests"):
            self.assertIn(f":{module}:build", tasks)
        self.assertNotIn(":core:build", tasks)
        # Anche benchTest, che importa il codice della griglia da app-desktop.
        self.assertEqual(choose("app-desktop/src/main/java/X.java")["gradle"],
                         [":app-desktop:build", ":drivers:live-tests:build"])
        self.assertIn(":database-engine:build", choose("drivers/sqlite/src/main/java/Y.java")["gradle"])

    def test_una_prova_grafica_mirata_non_richiama_tutte_le_altre(self):
        app = "app-desktop/src/main/java/deer/client/app/"
        regular = choose(app + "AboutDialog.java", level="coda")
        self.assertEqual(regular["scenari"], list(scelta.ESSENTIAL))
        self.assertFalse(regular["pacchetti"])
        changed = {"griglia": "editor/ResultsView.java", "salvataggi": "editor/ScriptSaving.java",
                   "finestre-ferme": "PreferencesDialog.java", "spazi-fermi": "Workspaces.java",
                   "export-fermi": "ImportCsvDialog.java", "attesa-completamento": "Completion.java",
                   "assistente-fermo": "ai/McpService.java", "connessione-in-uso": "ConnectionDialog.java",
                   "finestre-sql": "objects/ObjectEditorTab.java", "simulazione-interna": "simulation/Model.java",
                   "bottoni": "I18n.java"}
        self.assertEqual(set(changed), set(scelta.EXTRA))
        for mode, name in changed.items():
            self.assertIn(mode, choose(app + name, level="coda")["scenari"])
        for name in ("core/src/main/java/deer/client/core/ProcessRunner.java",
                     "app-desktop/src/test/java/deer/client/app/FinestreFermeSmoke.java"):
            self.assertIn("finestre-ferme", choose(name, level="coda")["scenari"])
        self.assertIn("bottoni", choose("app-desktop/src/main/resources/deer/client/app/messages_en.properties",
                                        level="coda")["scenari"])
        self.assertEqual(choose(app + "editor/ResultsView.java")["scenari"], [])
        self.assertEqual(choose(app + "UiSmoke.java", level="coda")["scenari"], list(scelta.SCENARIOS))

    def test_pacchetti_mirate_e_archivio_di_avvio(self):
        for name in ("LICENSE", "NOTICE", "THIRD-PARTY-NOTICES.md", "app-desktop/src/packaging/licenses/a/b.md",
                     "app-desktop/src/portable/example", "app-desktop/build.gradle.kts"):
            plan = choose(name, level="coda")
            self.assertTrue(plan["pacchetti"] and plan["installer"] and plan["finestra"], name)
        for name in ("scripts/app_installata.py", "app-desktop/src/main/java/StartupArchive.java"):
            plan = choose(name, level="coda")
            self.assertTrue(plan["pacchetti"] and plan["finestra"])
            self.assertFalse(plan["installer"])
        self.assertEqual(on(choose("scripts/repo_linux.py", level="coda")), {"strumenti", "repository"})

    def test_le_prove_del_motore_modificate_non_sono_filtrate(self):
        path = "drivers/live-tests/src/test/java/LiveServerVersionTest.java"
        self.assertEqual(choose(path)["motori"], [])
        self.assertEqual(choose(path, level="coda")["suite"], "completa")
        self.assertEqual(choose(path, level="coda")["motori"], ["mysql", "postgresql-17"])

    def test_la_classe_modificata_si_aggiunge_alle_prove_rapide(self):
        path = "drivers/live-tests/src/test/java/deer/client/driver/live/LiveReadTransactionTest.java"
        plan = choose(path, level="coda")
        self.assertEqual(plan["classi"], ["LiveReadTransactionTest"])
        self.assertEqual(plan["percorso"], "esteso")
        self.assertEqual(plan["suite"], "rapida")
        self.assertEqual(plan["motori"], ["mysql", "postgresql-17"])
        with_script = choose(path, "scripts/live-engine.sh", level="coda")
        self.assertEqual(with_script["suite"], "completa")
        self.assertEqual(with_script["classi"], [])

    def test_percorsi_ordinari_e_integrali(self):
        for path in ("app-desktop/src/main/java/A.java", "core/src/test/java/CoreTest.java",
                     "drivers/mysql/src/main/java/MySQL.java", "core/src/main/java/D.java"):
            for level in ("pull", "coda"):
                self.assertEqual(choose(path, level=level)["percorso"], "rapido")
        for path in ("README.md", "scripts/motori-rapidi.py", "scripts/finestre-rapide.sh",
                     "database-engine/src/main/java/D.java",
                     "app-desktop/build.gradle.kts",
                     "drivers/postgresql/src/test/java/Integration.java"):
            self.assertEqual(choose(path, level="coda")["percorso"], "esteso", path)
        for driver in ("trino", "sqlserver", "oracle", "clickhouse"):
            plan = choose(f"drivers/{driver}/src/main/java/X.java", "drivers/mysql/src/main/java/M.java", level="coda")
            self.assertEqual(plan["percorso"], "esteso")
        self.assertTrue(choose("drivers/postgresql/src/test/java/X.java", level="coda")["postgres"])
        self.assertFalse(choose("drivers/sqlite/src/test/java/X.java", level="coda")["postgres"])

    def test_le_classi_di_un_solo_motore_richiedono_anche_il_suo_server(self):
        for name, engine in (("LiveOracleOutputTest", "oracle"), ("LiveSqlServerAlterTest", "sqlserver")):
            plan = choose(f"drivers/live-tests/src/test/java/{name}.java", level="coda")
            self.assertIn(engine, plan["motori"])
            self.assertEqual(plan["suite"], "completa")

    def test_il_codice_comune_prova_i_motori_di_riferimento_solo_in_coda(self):
        path = "database-engine/src/main/java/x/Engine.java"
        self.assertEqual(choose(path)["motori"], [])
        self.assertEqual(choose(path, level="coda")["motori"], ["mysql", "postgresql-17"])

    def test_la_coda_prova_anche_cio_che_la_modifica_raggiunge(self):
        path = "core/src/main/java/x/Core.java"
        self.assertEqual(on(choose(path)), {"codice", "finestra"})
        self.assertEqual(on(choose(path, level="coda")), {"codice", "finestra", "finestre"})
        self.assertEqual(choose(path, level="coda")["motori"], ["postgresql-17"])

    def test_un_test_cambiato_non_riapre_la_finestra(self):
        self.assertEqual(on(choose("core/src/test/java/x/CoreTest.java", level="coda")), {"codice"})

    def test_i_file_di_un_motore_provano_solo_quello(self):
        choice = choose("drivers/live-tests/engines/trino/config.properties", level="coda")
        self.assertEqual(choice["motori"], ["trino"])

    def test_il_pacchetto_si_costruisce_in_coda_se_cambia(self):
        path = "app-desktop/src/packaging/macos/Info.plist"
        self.assertFalse(choose(path)["installer"])
        self.assertTrue(choose(path, level="coda")["installer"])
        self.assertFalse(choose("app-desktop/src/main/java/x/A.java", level="coda")["installer"])

    def test_la_build_e_i_file_sconosciuti_fanno_provare_tutto(self):
        for path in ("gradle/libs.versions.toml", "buildSrc/build.gradle.kts", ".github/workflows/build.yml", "nuovo.txt"):
            choice = choose(path, level="coda")
            self.assertEqual(on(choice), {"codice", "finestra", "finestre", "pacchetti", "installer", "repository", "postgres",
                                          "strumenti"}, path)
            self.assertEqual(choice["motori"], ["mysql", "postgresql-17"])
            self.assertEqual(choice["gradle"], ["build"])
            self.assertEqual(choice["scenari"], list(scelta.SCENARIOS))

    def test_gli_script_provano_se_stessi(self):
        self.assertEqual(on(choose("scripts/presa.py", level="coda")), {"strumenti"})
        self.assertEqual(on(choose(".github/workflows/presa.yml")), {"strumenti"})
        self.assertEqual(choose("scripts/live-engine.sh")["motori"], ["mysql", "postgresql-17"])

    def test_il_livello_completo_prova_tutto_anche_se_nulla_cambia(self):
        choice = choose(level="completo")
        self.assertEqual(choice.pop("percorso"), "esteso")
        self.assertEqual(choice.pop("classi"), [])
        self.assertEqual(choice.pop("motori"), scelta.ENGINES)
        self.assertEqual(choice.pop("gradle"), ["build"])
        self.assertEqual(choice.pop("suite"), "completa")
        self.assertEqual(choice.pop("scenari"), list(scelta.SCENARIOS))
        self.assertEqual(set(choice.values()), {True})

    def test_l_etichetta_motori_li_prova_tutti(self):
        choice = choose("README.md", all_engines=True)
        self.assertEqual(choice["motori"], scelta.ENGINES)
        self.assertTrue(choice["oracle"])
        self.assertEqual(choice["suite"], "completa")

    def test_ogni_motore_dello_script_e_scelto(self):
        script = (scelta.ROOT / "scripts/live-engine.sh").read_text(encoding="utf-8")
        for engine in scelta.ENGINES:
            family = engine.split("-1")[0]
            self.assertRegex(script, rf"(?m)^  {family}", engine)
        self.assertLessEqual({e for engines in scelta.OF_DRIVER.values() for e in engines}, set(scelta.ENGINES))

    def test_i_nomi_delle_regole_esistono(self):
        names = set(scelta.OF_DRIVER) | scelta.COMMON | scelta.INTEGRATION | {scelta.APP}
        self.assertLessEqual(names, set(GRAPH))
        for path in list(scelta.SCRIPTS) + [p for p in scelta.EVERYTHING + scelta.PACKAGING]:
            self.assertTrue((scelta.ROOT / path).exists(), path)
        self.assertIn("core", GRAPH["app-desktop"].uses)
        self.assertIn("drivers:sqlite", GRAPH["database-engine"].tests_use)


class LottoTest(unittest.TestCase):
    """lotto.sh su un repository vero, con un origin."""

    def setUp(self):
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.origin = pathlib.Path(folder.name, "origin")
        self.work = pathlib.Path(folder.name, "lavoro")
        self.origin.mkdir()
        self.git(self.origin, "init", "--quiet", "--initial-branch=main")
        self.git(self.origin, "config", "uploadpack.allowAnySHA1InWant", "true")
        self.commit("base", "a.txt", "a")
        self.heads = []
        for branch, path in (("uno", "uno.txt"), ("due", "due.txt"), ("tre", "uno.txt")):
            self.git(self.origin, "switch", "--quiet", "-c", branch, "main")
            self.heads.append(self.commit(branch, path, branch))
        self.git(self.origin, "switch", "--quiet", "main")
        self.git(folder.name, "clone", "--quiet", "--branch", "main", str(self.origin), str(self.work))

    def git(self, where, *args):
        done = subprocess.run(["git", "-c", "user.name=Prova", "-c", "user.email=prova@example.com",
                               "-c", "commit.gpgsign=false", *args], cwd=where, capture_output=True, text=True,
                              check=True)
        return done.stdout.strip()

    def commit(self, message, path, text):
        (self.origin / path).write_text(text, encoding="utf-8")
        self.git(self.origin, "add", "--all")
        self.git(self.origin, "commit", "--quiet", "-m", message)
        return self.git(self.origin, "rev-parse", "HEAD")

    def run_lot(self, lot):
        return subprocess.run([str(scelta.ROOT / "scripts/lotto.sh")], cwd=self.work, capture_output=True, text=True,
                              env={"PATH": "/usr/bin:/bin", "LOTTO": lot}, check=False)

    def test_le_pull_request_si_mettono_una_sopra_l_altra(self):
        uno, due, _ = self.heads
        done = self.run_lot(f"#1@{uno} #2@{due}")
        self.assertEqual(done.returncode, 0, done.stderr)
        self.assertEqual({p.name for p in self.work.glob("*.txt")}, {"a.txt", "uno.txt", "due.txt"})
        self.assertEqual(self.git(self.work, "rev-parse", "HEAD^2"), due)
        self.assertEqual(self.git(self.work, "rev-parse", "HEAD^1^2"), uno)

    def test_un_conflitto_fa_fallire_il_lotto(self):
        uno, _, tre = self.heads
        self.assertNotEqual(self.run_lot(f"#1@{uno} #3@{tre}").returncode, 0)

    def test_una_voce_scritta_male_si_rifiuta(self):
        for lot in ("#1@main", "1@" + self.heads[0], "#1@" + self.heads[0] + " --upload-pack=x"):
            self.assertEqual(self.run_lot(lot).returncode, 2, lot)


if __name__ == "__main__":
    unittest.main()
