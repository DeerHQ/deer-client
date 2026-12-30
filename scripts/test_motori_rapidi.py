"""Esegue avvio, prove e pulizia in processi distinti con Docker e Gradle simulati."""

import os
from pathlib import Path
import shutil
import subprocess
import sys
import tempfile
import time
import unittest

SCRIPTS = Path(__file__).resolve().parent

DOCKER = r"""#!/bin/bash
set -eu
case "$1" in
  run)
    test "$3" = --name
    test "${ERRORE:-}" != avvio || exit 5
    mkdir "$4"
    echo "avvio $4" >> trace ;;
  port) echo "127.0.0.1:49100" ;;
  exec)
    if [ "$2" = -i ]; then shift; fi
    test -d "$2" || exit 1
    test "${ERRORE:-}" != attesa || exit 1 ;;
  ps) if [ "$2" = -q ] || [ "${ERRORE:-}" = bloccato ]; then echo server; fi ;;
  rm)
    test "${ERRORE:-}" != bloccato || exit 1
    rmdir "$3" 2>/dev/null || true ;;
  image) echo "immagine" ;;
  *) exit 99 ;;
esac
"""

GRADLE = r"""#!/bin/bash
set -eu
if [[ "$*" = *h2ServerJar ]]; then
  echo "jar $*" >> trace
  exit 0
fi
echo "gradle $DEER_CLIENT_TEST_ENGINE_LABEL $*" >> trace
printf '%s\n' "${GRADLE_USER_HOME:-}|${JAVA_HOME:-}|${GRADLE_OPTS:-}" >> configurazioni
test "${ERRORE:-}" != gradle || exit 8
test "${ERRORE:-}" != vuoto || exit 0
case "$DEER_CLIENT_TEST_ENGINE_LABEL" in
  trino|cockroachdb) test -z "$DEER_CLIENT_TEST_ENGINE_PASSWORD" ;;
  *) test -n "$DEER_CLIENT_TEST_ENGINE_PASSWORD" ;;
esac
test "${DEER_CLIENT_TEST_ENGINE_URL#*:}" != "$DEER_CLIENT_TEST_ENGINE_URL"
out=drivers/live-tests/build/test-results/serviceTest
mkdir -p "$out"
for arg; do
  case "$arg" in
    \*Live*Test)
      cls="${arg#?}"
      if [ "${ERRORE:-}" = incompleto ] && [ "$cls" = LiveTypesTest ]; then continue; fi
      skip=0
      if [ "${ERRORE:-}" = saltati ]; then skip=1; fi
      echo "<testsuite name='deer.client.$cls' tests='1' skipped='$skip'/>" > "$out/TEST-deer.client.$cls.xml" ;;
  esac
done
"""


@unittest.skipUnless(sys.platform.startswith("linux"), "motori-rapidi.py legge /proc: si usa su Linux")
class MotoriRapidiTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        (self.root / "scripts").mkdir()
        for file in ("live-engine.sh", "motori-rapidi.py", "live-results.py", "scelta.py"):
            shutil.copyfile(SCRIPTS / file, self.root / "scripts" / file)
        for file, body in (("docker", DOCKER), ("gradlew", GRADLE)):
            command = self.root / file
            command.write_text(body, encoding="utf-8")
            command.chmod(0o755)
        self.summary = self.root / "summary"
        self.env = dict(PATH=f'{self.root}:{os.environ["PATH"]}', RUNNER_TEMP=str(self.root),
                        GITHUB_STEP_SUMMARY=str(self.summary), MOTORI='["mysql"]')
        self.addCleanup(self.invoke, "pulizia")

    def invoke(self, action, **opts):
        return subprocess.run([sys.executable, "-I", "scripts/motori-rapidi.py", action], cwd=self.root,
                              env={**self.env, **opts}, capture_output=True, text=True, timeout=12)

    def launch(self, **opts):
        self.env.update(opts)
        result = self.invoke("avvio")
        self.assertEqual(result.returncode, 0, result.stderr)

    def wait_for_server(self):
        # Docker simulato crea la cartella prima di scrivere la traccia.
        # Aspettare soltanto la cartella lascia una corsa con read_text().
        trace = self.root / "trace"
        for _ in range(100):
            if (trace.is_file() and trace.read_text().startswith("avvio ")
                    and len(list(self.root.glob("deer-client-live-*"))) == 1):
                return
            time.sleep(0.03)
        self.fail("manca un server")

    def test_server_prima_della_build_stesso_gradle_e_riepilogo(self):
        cache = str(self.root / "volume cache/gradle")
        self.launch(CLASSI_EXTRA='["LiveSqlServerMonitorTest","LiveTypesTest"]',
                    GRADLE_USER_HOME=cache, JAVA_HOME="/jdk-25", GRADLE_OPTS="-Dorg.gradle.daemon=true")
        self.wait_for_server()
        trace = self.root / "trace"
        self.assertNotIn("gradle", trace.read_text())
        result = self.invoke("prove")
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertEqual(list(self.root.glob("deer-client-live-*")), [])
        self.assertEqual(self.invoke("pulizia").returncode, 0)
        _, command = trace.read_text().splitlines()
        self.assertEqual((self.root / "configurazioni").read_text().strip(),
                         f"{cache}|/jdk-25|-Dorg.gradle.daemon=true")
        self.assertIn("gradle mysql :drivers:live-tests:serviceTest --daemon", command)
        self.assertEqual(command.count("--tests "), 6)
        self.assertNotIn("--no-daemon", command)
        self.assertIn("--tests *LiveSqlServerMonitorTest", command)
        self.assertIn("### mysql", self.summary.read_text())

    def test_errore_di_avvio_gradle_o_rapporti_ferma_la_coda(self):
        for error in ("avvio", "gradle", "vuoto", "incompleto", "saltati"):
            with self.subTest(error=error):
                self.launch(ERRORE=error)
                result = self.invoke("prove")
                self.assertNotEqual(result.returncode, 0)
                self.assertIn("prove non riuscite" if error != "incompleto" else "mancano i rapporti", result.stderr)
                self.assertEqual(list(self.root.glob("deer-client-live-*")), [])
                shutil.rmtree(self.root / "motori-rapidi")

    def test_una_build_interrotta_non_lascia_container(self):
        self.launch()
        self.wait_for_server()
        self.assertEqual(self.invoke("pulizia").returncode, 0)
        self.assertEqual(list(self.root.glob("deer-client-live-*")), [])
        self.assertNotIn("gradle", (self.root / "trace").read_text())

    def test_il_container_rimasto_attivo_fa_fallire_la_corsa(self):
        self.launch(MOTORI='["trino"]', ERRORE="bloccato")
        result = self.invoke("prove")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("Pulizia del container non confermata", result.stderr)
        self.assertEqual(self.invoke("pulizia", ERRORE="").returncode, 0)
        self.assertEqual(list(self.root.glob("deer-client-live-*")), [])

    def test_rifiuta_una_selezione_invalida_o_una_prova_non_avviata(self):
        for raw in ('["mysql","postgresql-17"]', '["mysql","oracle","trino"]', '["estraneo"]', 'false'):
            self.assertNotEqual(self.invoke("avvio", MOTORI=raw).returncode, 0)
        self.assertNotEqual(self.invoke("avvio", CLASSI_EXTRA='["Live*Test"]').returncode, 0)
        self.assertNotEqual(self.invoke("prove").returncode, 0)
        self.launch(MOTORI="[]")
        self.assertEqual(self.invoke("prove").returncode, 0)
        self.assertNotEqual(self.invoke("prove", MOTORI='["mysql"]').returncode, 0)

    def test_h2_attende_la_fine_della_build_per_chiedere_il_jar(self):
        del self.env["GITHUB_STEP_SUMMARY"]  # Uso locale, senza la pagina della corsa.
        self.launch(MOTORI='["h2-server"]')
        trace = self.root / "trace"
        self.assertFalse(trace.exists())
        result = self.invoke("prove")
        self.assertEqual(result.returncode, 0, result.stderr + result.stdout)
        self.assertIn("jar -q --daemon :drivers:live-tests:h2ServerJar", trace.read_text())
        self.assertIn("gradle h2-server", trace.read_text())
        self.assertIn("### h2-server", result.stdout)
        self.assertEqual((self.root / "configurazioni").read_text().strip(), "||")

    def test_la_scadenza_ferma_il_motore_ancora_in_avvio(self):
        self.launch(MOTORI='["mysql"]', ERRORE="attesa")
        script = self.root / "scripts/motori-rapidi.py"
        script.write_text(script.read_text().replace("LIMIT = 20 * 60", "LIMIT = 0.1"))
        result = self.invoke("prove")
        self.assertNotEqual(result.returncode, 0)
        self.assertIn("prova scaduta", result.stderr)
        self.assertEqual(list(self.root.glob("deer-client-live-*")), [])

    def test_comando_libero_del_banco_immutato(self):
        result = subprocess.run(["bash", "scripts/live-engine.sh", "mysql", "--", "bash", "-c",
                                 'echo "$DEER_CLIENT_TEST_ENGINE_LABEL"'], cwd=self.root,
                                env=self.env, capture_output=True, text=True, timeout=10)
        self.assertEqual(result.returncode, 0, result.stderr)
        self.assertEqual(result.stdout.strip().splitlines()[-1], "mysql")
        self.assertEqual(list(self.root.glob("deer-client-live-*")), [])


if __name__ == "__main__":
    unittest.main()
