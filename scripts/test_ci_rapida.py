"""Esegue i comandi veri di build.yml, senza dipendere da Gradle, Docker o dalla rete."""
import json
import os
from pathlib import Path
import re
import subprocess
import sys
import tempfile
import textwrap
import unittest

sys.path.insert(0, str(Path(__file__).resolve().parent))
import scelta  # noqa: E402

BUILD = (scelta.ROOT / ".github/workflows/build.yml").read_text(encoding="utf-8")


def command(marker, workflow=BUILD):
    block = re.split(r"        run: (?:&\w+ )?\|\n", workflow.split(marker, 1)[1], maxsplit=1)[1]
    return textwrap.dedent(re.split(r"\n(?=\S| {1,9}\S)", block, maxsplit=1)[0])


class PipelineTest(unittest.TestCase):
    def setUp(self):
        work = tempfile.TemporaryDirectory()
        self.addCleanup(work.cleanup)
        self.root = Path(work.name)
        self.env = dict(os.environ, RUNNER_TEMP=work.name, GITHUB_STEP_SUMMARY=str(self.root / "summary"))
        (self.root / "scripts").mkdir()
        for name in ("gradlew", "scripts/live-engine.sh"):
            script = self.root / name
            script.write_text('#!/bin/bash\nprintf "%s\\n" "$@"\n', encoding="utf-8")
            script.chmod(0o755)

    def shell(self, marker, **env):
        return subprocess.run(["bash", "-eo", "pipefail", "-c", command(marker)],
                              cwd=self.root, env={**self.env, **env}, text=True, capture_output=True)

    def plan(self, level, *options):
        output = self.root / "output"
        output.write_text("", encoding="utf-8")
        subprocess.run([sys.executable, "-I", str(scelta.ROOT / "scripts/scelta.py"), "--livello", level,
                        "--uscita", str(output), *options], env=self.env, cwd=self.root, capture_output=True,
                       check=True)
        return dict(line.split("=", 1) for line in output.read_text(encoding="utf-8").splitlines())

    def gate(self, outputs, **changes):
        jobs = {job: {"result": changes.get(job, "success")}
                for job in ("scelta", "build", "postgres", "oracle", "engines", "strumenti")}
        jobs["scelta"]["outputs"] = outputs
        return self.shell("Tutto ciò che andava provato", JOB=json.dumps(jobs))

    def test_dalla_scelta_al_controllo_finale(self):
        full = self.plan("completo")
        self.assertEqual(full["suite"], "completa")
        self.assertEqual(self.gate(full).returncode, 0)
        for job in ("scelta", "build", "postgres", "oracle", "engines", "strumenti"):
            for result in ("skipped", "cancelled", "failure"):
                self.assertNotEqual(self.gate(full, **{job: result}).returncode, 0, (job, result))
        for key in ("percorso", "classi", "suite", "codice", "gradle", "motori", "scenari", "pacchetti", "repository"):
            self.assertNotEqual(self.gate({k: v for k, v in full.items() if k != key}).returncode, 0, key)
        self.assertNotEqual(self.gate(dict(full, gradle="[]")).returncode, 0)
        self.assertNotEqual(self.gate(dict(full, scenari="null")).returncode, 0)
        self.assertNotEqual(self.gate(dict(full, suite='"completa"')).returncode, 0)

    def test_base_irreperibile_e_base_valida(self):
        fallback = self.plan("coda", "--base", "0" * 40)
        self.assertEqual(fallback["gradle"], '["build"]')
        self.assertEqual(json.loads(fallback["scenari"]), list(scelta.SCENARIOS))
        self.assertEqual(self.gate(fallback, oracle="skipped").returncode, 0)
        # Indipendente dalla storia della macchina che sta eseguendo le prove.
        def git(*args):
            subprocess.run(["git", "-c", "user.name=Prova", "-c", "user.email=ci@example.org",
                            "-c", "commit.gpgsign=false", *args], cwd=self.root, capture_output=True, check=True)
        git("init", "--quiet")
        git("commit", "--allow-empty", "-m", "base")
        self.env.update(GIT_DIR=str(self.root / ".git"), GIT_WORK_TREE=str(self.root))
        minimal = self.plan("pull", "--base", "HEAD")
        self.assertEqual(minimal["suite"], "rapida")
        jobs = {name: "skipped" for name in ("build", "postgres", "oracle", "engines", "strumenti")}
        self.assertEqual(self.gate(minimal, **jobs).returncode, 0)
        self.assertNotEqual(self.gate(minimal, **dict(jobs, build="success")).returncode, 0)

    def test_esito_rapido_attende_tutte_le_prove_sullo_stesso_runner(self):
        plan = scelta.choose(scelta.modules(), ["drivers/mysql/src/main/java/Database.java"], "coda")
        outputs = {k: v if isinstance(v, str) else json.dumps(v) for k, v in plan.items()}
        jobs = {name: "skipped" for name in ("build", "postgres", "oracle", "engines", "strumenti")}
        self.assertEqual(outputs["percorso"], "rapido")
        self.assertEqual(self.gate(outputs, **jobs).returncode, 0)
        for key, value in (("percorso", ""), ("percorso", "esteso"), ("suite", "completa"),
                           ("postgres", "true"), ("installer", "true"), ("classi", "null"),
                           ("motori", '["mysql","mariadb"]')):
            self.assertNotEqual(self.gate({**outputs, key: value}, **jobs).returncode, 0, key)
        env = dict(CODICE="true", FINESTRA="true", MOTORI=outputs["motori"],
                   MODULI="success", FINESTRE="success", SERVER="success")
        marker = "Controlla i passi rapidi richiesti"
        self.assertEqual(self.shell(marker, **env).returncode, 0)
        for name in ("MODULI", "FINESTRE", "SERVER"):
            for outcome in ("skipped", "failure", "cancelled", ""):
                self.assertNotEqual(self.shell(marker, **{**env, name: outcome}).returncode, 0, name)
        self.assertEqual(self.shell(marker, **dict(env, SERVER="skipped", MOTORI="[]")).returncode, 0)
        self.assertIn("run: *compila", BUILD)
        self.assertIn("needs.scelta.outputs.percorso == 'rapido' && 60 || 5", BUILD)

    def test_compiti_gradle(self):
        def gradle(level, tasks):
            return self.shell("      - name: Build e test", LIVELLO=level, TASKS=json.dumps(tasks))
        tasks = [":drivers:mysql:build", ":app-desktop:build"]
        self.assertEqual(gradle("pull", tasks).stdout.splitlines(), tasks)
        self.assertEqual(gradle("completo", tasks).stdout.splitlines(), ["build"])
        self.assertEqual(gradle("coda", ["build"]).stdout.splitlines(), ["build"])
        for invalid in ([], ["--info"], [":app:build clean"], [":app:test"], {}, None):
            self.assertNotEqual(gradle("coda", invalid).returncode, 0, invalid)

    def test_filtri_per_i_motori(self):
        def live(suite, extra="[]"):
            return self.shell("      - name: Prove su ", ENGINE="mysql", SUITE=suite, CLASSI_EXTRA=extra)
        self.assertEqual(live("completa").stdout.splitlines(), ["mysql"])
        args = live("rapida").stdout.splitlines()
        self.assertEqual(args[0], "mysql")
        self.assertEqual(args[1::2], ["--tests"] * 5)
        self.assertEqual(set(args[2::2]), {"*LiveConformanceTest", "*LiveNavigatorTest", "*LiveTransferTest",
                                           "*LiveOpenTransactionTest", "*LiveTypesTest"})
        root = scelta.ROOT / "drivers/live-tests/src/test/java"
        for pattern in args[2::2]:
            self.assertEqual(len(list(root.rglob(pattern[1:] + ".java"))), 1)
        self.assertNotEqual(live("").returncode, 0)
        self.assertEqual(live("rapida", '["LiveReadTransactionTest"]').stdout.splitlines()[-2:],
                         ["--tests", "*LiveReadTransactionTest"])
        self.assertNotEqual(live("rapida", '["--skip"]').returncode, 0)

    def test_il_job_repository_richiede_tutti_gli_strumenti(self):
        self.assertIn('DEER_REQUIRE_REPO_TOOLS: "1"', BUILD)
        result = subprocess.run([sys.executable, "-I", str(scelta.ROOT / "scripts/test_repo_linux.py")],
                                env=dict(self.env, PATH=str(self.root), DEER_REQUIRE_REPO_TOOLS="1"),
                                capture_output=True, text=True)
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Strumenti mancanti", result.stderr)

    def test_ogni_scenario_ha_un_passo_e_il_filtro_corrispondente(self):
        blocks = BUILD.split("      - name: ")
        pairs = [(re.search(r"scenari .*?, '([a-z-]+)'", step)[1], match[1]) for step in blocks
                 if (match := re.search(r"-PsmokeArgs=([a-z-]+)", step)) and "outputs.scenari" in step]
        self.assertEqual(pairs, [(mode, mode) for mode in scelta.SCENARIOS])

    def test_partenza_automatica_e_riserva_senza_gh(self):
        for name, body in (("date", 'echo 1\n'), ("curl", """read -r header
[ "$header" = "Authorization: Bearer prova" ] || exit 3
case "$*" in
  *check-runs*) echo "$CHECKS" ;;
  *notturna.yml/runs*) echo "$RUNS" ;;
  *dispatches*) echo "$*" ;;
  *) exit 8 ;;
esac
""")):
            script = self.root / name
            script.write_text("#!/bin/bash\n" + body, encoding="utf-8")
            script.chmod(0o755)
        env = dict(PATH=f'{self.root}:{os.environ["PATH"]}', GITHUB_API_URL="https://example.invalid",
                   GH_TOKEN="prova", GITHUB_RUN_ID="9", GITHUB_REPOSITORY="team/client", GITHUB_SHA="a" * 40,
                   EVENTO="schedule", CONTROLLO="tutto / esito", GITHUB_OUTPUT=str(self.root / "output"),
                   CHECKS='{"check_runs":[]}', RUNS='{"total_count":0,"workflow_runs":[]}')
        def launch(file, marker, **override):
            source = (scelta.ROOT / ".github/workflows" / file).read_text(encoding="utf-8")
            result = subprocess.run(["bash", "-eo", "pipefail", "-c", command(marker, source)],
                                    cwd=self.root, env={**env, **override}, text=True, capture_output=True)
            self.assertEqual(result.returncode, 0, result.stderr)
            return result.stdout
        queue = launch("build.yml", "      # Il token arriva a curl da stdin, mai")
        self.assertIn("/auto-merge.yml/dispatches", queue)
        self.assertIn('{"ref":"main"}', queue)
        start = ("auto-merge.yml", "La prova notturna, se è ora")
        self.assertIn('{"ref":"main","inputs":{"di_notte":true}}', launch(*start))
        self.assertNotIn("/dispatches", launch(*start, RUNS='{"total_count":1}'))
        probe = ("notturna.yml", "main è cambiato dall'ultima notte verde")
        self.assertIn("Serve: true", launch(*probe))
        self.assertIn("Serve: false", launch(*probe, RUNS='{"workflow_runs":[{"id":7,"conclusion":"success"}]}'))
        self.assertIn("Serve: true", launch(*probe, RUNS='{"workflow_runs":[{"id":7,"conclusion":"cancelled"}]}'))
        self.assertIn("Serve: false", launch(*probe, CHECKS='{"check_runs":[{"conclusion":"success","completed_at":"2"}]}'))

    def test_la_copia_parziale_non_toglie_i_file_al_lavoro_dopo(self):
        """I runner tengono la copia tra un lavoro e l'altro: con i singoli file non torna più intera."""
        folders = set()
        for path in sorted((scelta.ROOT / ".github").rglob("*.y*ml")):
            text = path.read_text(encoding="utf-8")
            self.assertNotIn("sparse-checkout-cone-mode", text, path.name)
            folders.update(re.findall(r"^ +sparse-checkout: (.*)$", text, re.M))
        self.assertEqual({"scripts"}, folders)

        origin, copy = self.root / "origine", self.root / "copia"

        def git(*args, cwd=copy):
            subprocess.run(["git", "-c", "user.name=prova", "-c", "user.email=prova@example.invalid", *args],
                           cwd=cwd, check=True, capture_output=True)
        for name in ("scripts/uno.py", "scripts/due.sh", "app/tre.java"):
            (origin / name).parent.mkdir(parents=True, exist_ok=True)
            (origin / name).write_text(name, encoding="utf-8")
        git("init", "-q", "-b", "main", cwd=origin)
        git("add", ".", cwd=origin)
        git("commit", "-qm", "prova", cwd=origin)
        git("clone", "-q", "--no-checkout", str(origin), str(copy), cwd=self.root)
        # Gli stessi comandi di actions/checkout: prima la copia parziale, poi quella intera.
        git("sparse-checkout", "set", *folders)
        git("checkout", "--force", "main")
        self.assertFalse((copy / "app").exists())
        git("sparse-checkout", "disable")
        git("config", "--local", "--unset-all", "extensions.worktreeConfig")
        git("checkout", "--force", "main")
        self.assertTrue((copy / "scripts/due.sh").is_file())
        self.assertTrue((copy / "app/tre.java").is_file())

    def test_nessun_successo_senza_prove_effettive(self):
        def summary():
            return subprocess.run([sys.executable, "-I", str(scelta.ROOT / "scripts/live-results.py"),
                                   "mysql", str(self.root)], text=True, capture_output=True)
        self.assertNotEqual(summary().returncode, 0)
        for tests, skipped, failures, expected in ((0, 0, 0, 1), (2, 2, 0, 1), (2, 1, 0, 0), (2, 0, 1, 1)):
            (self.root / "TEST-Live.xml").write_text(
                f'<testsuite tests="{tests}" skipped="{skipped}" failures="{failures}"/>', encoding="utf-8")
            self.assertEqual(summary().returncode, expected)


if __name__ == "__main__":
    unittest.main()
