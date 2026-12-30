"""Il codice di una pull request gira solo sui runner di GitHub (BUILD.md, «La CI»)."""

import json
import os
import re
import subprocess
import tempfile
import textwrap
import unittest
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
WORKFLOWS = ROOT / ".github/workflows"
# Girano con eventi che arrivano anche da un fork e un token che scrive, ma solo con il codice di main.
TRUSTED_CODE = {"auto-merge.yml", "avviso-notturna.yml", "presa.yml"}
# I runner di GitHub, anche presi da una matrice. Niente gruppi e niente macchine nostre.
HOSTED = re.compile(r"(ubuntu|macos|windows)-[\w.-]+|\$\{\{ matrix\.os \}\}")


def workflows():
    for path in sorted([*WORKFLOWS.glob("*.yml"), *WORKFLOWS.glob("*.yaml")]):
        yield path.name, path.read_text(encoding="utf-8")


def events(text):
    """La sezione «on» di un workflow, senza commenti, in qualunque forma sia scritta."""
    section = re.search(r"^[\"']?on[\"']?:(.*(?:\n(?:[ #].*)?)*)", text, re.M)[1]
    return set(re.findall(r"[a-z_]+", re.sub(r"#.*", "", section)))


def jobs(text):
    """{nome: testo} dei job di un workflow."""
    parts = re.split(r"^  ([\w-]+):\n", text.split("\njobs:\n", 1)[1], flags=re.M)
    return dict(zip(parts[1::2], parts[2::2]))


class ForkTest(unittest.TestCase):

    def test_ogni_job_usa_un_runner_di_github(self):
        seen = 0
        for name, text in workflows():
            self.assertNotIn("self-hosted", text, name)
            for job, body in jobs(text).items():
                with self.subTest(workflow=name, job=job):
                    runner = re.search(r"^    runs-on: (.*)$", body, re.M)
                    if not runner:  # Un workflow del repository: i suoi job si guardano lì.
                        self.assertRegex(body, r"(?m)^    uses: \./\.github/workflows/")
                        continue
                    seen += 1
                    self.assertRegex(runner[1], rf"^(?:{HOSTED.pattern})$")
        self.assertGreater(seen, 10)

    def test_chi_gira_con_eventi_di_un_fork_usa_solo_il_codice_di_main(self):
        found = {name for name, text in workflows()
                 if events(text) & {"pull_request_target", "workflow_run", "issue_comment"}}
        self.assertEqual(TRUSTED_CODE, found)
        for name, text in workflows():
            if name in TRUSTED_CODE:
                refs = set(re.findall(r"^\s+(?:ref|repository): (.*)$", text, re.M))
                self.assertLessEqual(refs, {"refs/heads/main"}, name)
                self.assertNotRegex(text, r"gh pr checkout|git fetch|refs/pull/", name)

    def platforms(self, every):
        """Le macchine che il passo «piattaforme» sceglie, eseguito davvero."""
        step = jobs((WORKFLOWS / "build.yml").read_text(encoding="utf-8"))["scelta"].split("- id: piattaforme\n")[1]
        script = textwrap.dedent(re.search(r"^        run: \|\n((?:          .*\n)+)", step, re.M)[1])
        with tempfile.TemporaryDirectory() as folder:
            out = Path(folder, "uscita")
            subprocess.run(["bash", "-e", "-c", script], check=True, capture_output=True,
                           env={"PATH": os.environ["PATH"], "TUTTE": every, "GITHUB_OUTPUT": str(out)})
            return [entry["os"] for entry in json.loads(out.read_text(encoding="utf-8").removeprefix("include="))]

    def test_la_matrice_ha_solo_runner_di_github(self):
        self.assertEqual(["ubuntu-24.04"], self.platforms("false"))
        every = self.platforms("true")
        self.assertEqual(6, len(every))
        for runner in every:
            self.assertRegex(runner, rf"^(?:{HOSTED.pattern})$")

    def test_le_regole_di_main_chiedono_un_controllo_che_ripete_l_esito(self):
        rules = json.loads((ROOT / ".github/ruleset-main.json").read_text(encoding="utf-8"))
        by_type = {rule["type"]: rule.get("parameters") for rule in rules["rules"]}
        self.assertEqual({"deletion", "non_fast_forward", "pull_request", "required_status_checks"}, set(by_type))
        self.assertEqual(["linux"], [c["context"] for c in by_type["required_status_checks"]["required_status_checks"]])
        self.assertEqual(0, by_type["pull_request"]["required_approving_review_count"])
        linux = jobs((WORKFLOWS / "build.yml").read_text(encoding="utf-8"))["linux"]
        self.assertIn("    needs: esito\n", linux)
        # Un controllo saltato per GitHub è passato: questo deve girare anche con esito rosso.
        self.assertIn("    if: ${{ always() && ", linux)
        script = re.search(r"^        run: (.*)$", linux, re.M)[1]
        for result in ("success", "failure", "cancelled", "skipped", ""):
            done = subprocess.run(["bash", "-e", "-c", script], env={"PATH": os.environ["PATH"], "ESITO": result})
            self.assertEqual(result == "success", done.returncode == 0, result)

    def test_la_coda_unisce_solo_se_qualcuno_la_accende(self):
        queue = jobs((WORKFLOWS / "auto-merge.yml").read_text(encoding="utf-8"))["coda"]
        self.assertIn("vars.AUTO_MERGE == 'acceso' &&", queue)


if __name__ == "__main__":
    unittest.main()
