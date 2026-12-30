"""Esegue le shell delle azioni di CI con un volume temporaneo e apt simulato."""
import os
from pathlib import Path
import re
import shutil
import subprocess
import tempfile
import textwrap
import unittest

ACTIONS = Path(__file__).resolve().parents[1] / ".github/actions"


def shell(action):
    source = (ACTIONS / action / "action.yml").read_text(encoding="utf-8")
    block = re.search(r"^      run: \|\n((?:        .*\n)+)", source, re.M)
    return textwrap.dedent(block[1])


class SetupTest(unittest.TestCase):
    def setUp(self):
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        self.root = Path(temp.name)
        self.volume = self.root / "volume locale"
        self.volume.mkdir()

    def cache(self, **overrides):
        output, home = self.root / "output", self.root / "env"
        for path in (output, home):
            path.write_text("")
        env = dict(PATH=os.environ["PATH"], CACHE="true", FORK="false", GITHUB_REF="refs/heads/main",
                   DEER_CACHE=str(self.volume), GITHUB_REPOSITORY="team/client", RUNNER_TEMP=str(self.root),
                   GITHUB_OUTPUT=str(output), GITHUB_ENV=str(home))
        subprocess.run(["bash", "-eo", "pipefail", "-c", shell("java")], env={**env, **overrides},
                       check=True, capture_output=True)
        return dict(line.split("=", 1) for path in (output, home) for line in path.read_text().splitlines())

    def test_il_runner_riprende_i_compilati_solo_sul_volume_scrivibile(self):
        folder = self.volume / "client/v1"
        self.assertEqual(self.cache(), {"quale": "runner", "jdk": str(folder),
                                        "GRADLE_USER_HOME": str(folder / "gradle")})
        compiled = folder / "gradle/compilati"
        compiled.touch()
        self.assertTrue((Path(self.cache()["GRADLE_USER_HOME"]) / "compilati").is_file())
        for value in ("", str(folder / "assente"), str(compiled)):
            self.assertEqual(self.cache(DEER_CACHE=value), {"quale": "github"})
        # La radice del volume esiste ma la cartella di questo progetto è inutilizzabile.
        (self.volume / "altro").touch()
        self.assertEqual(self.cache(GITHUB_REPOSITORY="team/altro"), {"quale": "github"})

    def test_fork_senza_volume_e_giri_completi_da_zero(self):
        self.assertEqual(self.cache(FORK="true"), {"quale": "github"})
        for options in ({"CACHE": "false"}, {"GITHUB_REF": "refs/tags/v1"}):
            result = self.cache(**options)
            gradle = Path(result.pop("GRADLE_USER_HOME"))
            self.assertEqual(result, {"quale": "nessuna"})
            self.assertEqual(list(gradle.iterdir()), [])
            (gradle / "compilati").touch()
        self.assertEqual(list(self.volume.iterdir()), [])

    def packages(self, profile, when="", failure="0", libraries=()):
        # PATH ristretto, senza i pacchetti che potrebbe avere l'host.
        tools = self.root / "bin"
        if not tools.exists():
            tools.mkdir()
            for name in ("rm", "cat", "grep"):
                (tools / name).symlink_to(shutil.which(name))
            nap = tools / "sleep"
            nap.write_text(f'#!/bin/bash\nexec "{shutil.which("sleep")}" 0.02\n')
            nap.chmod(0o755)
            sudo = tools / "sudo"
            sudo.write_text('#!/bin/bash\necho "$*"\nif [ "$2" = install ]; then exit "$FAILURE"; fi\n')
            sudo.chmod(0o755)
        # Durante l'attesa il lavoro in sottofondo può ancora eseguire ldconfig.
        if when != "attesa":
            ldconfig = tools / "ldconfig"
            ldconfig.write_text("#!/bin/bash\n" + "".join(
                f"echo '\t{name} (libc6,x86-64) => /lib/x86_64-linux-gnu/{name}'\n" for name in libraries))
            ldconfig.chmod(0o755)
        env = dict(PATH=str(tools), PROFILE=profile, MOMENTO=when, RUNNER_TEMP=str(self.root), FAILURE=failure)
        return subprocess.run([shutil.which("bash"), "-eo", "pipefail", "-c", shell("pacchetti")],
                              env=env, text=True, capture_output=True, timeout=10)

    def test_gli_strumenti_linux_dipendono_dal_tipo_di_prova(self):
        base = {"xvfb", "fontconfig", "xauth", "libgtk-3-0", "binutils", "libxtst6", "libgl1", "libxxf86vm1"}
        deb = {"fakeroot", "dpkg"}
        repo = {"gnupg", "gpgv", "apt-utils", "rpm", "createrepo-c"}
        for profile in ("finestra", "installer", "repository"):
            result = self.packages(profile)
            self.assertEqual(result.returncode, 0, result.stderr)
            installed = set(result.stdout.split("apt-get install -yq ")[1].split())
            self.assertTrue(base <= installed)
            self.assertEqual(installed & deb, set() if profile == "finestra" else deb)
            self.assertEqual(installed & repo, repo if profile == "repository" else set())
        self.assertNotEqual(self.packages("sconosciuto").returncode, 0)

    def test_ogni_libreria_di_javafx_si_installa_solo_se_manca(self):
        libraries = {"libgtk-3.so.0": "libgtk-3-0", "libXtst.so.6": "libxtst6",
                     "libGL.so.1": "libgl1", "libXxf86vm.so.1": "libxxf86vm1"}
        for missing, package in libraries.items():
            with self.subTest(missing):
                result = self.packages("finestra", libraries=[name for name in libraries if name != missing])
                self.assertEqual(result.returncode, 0, result.stderr)
                installed = set(result.stdout.split("apt-get install -yq ")[1].split())
                self.assertEqual(installed & set(libraries.values()), {package})

    def test_apt_in_sottofondo_propagato_al_passo_di_attesa(self):
        for status in (0, 17):
            start = self.packages("finestra", "avvio", str(status), libraries=["libgtk-3.so.0"])
            self.assertEqual(start.returncode, 0, start.stderr)
            ldconfig = self.root / "bin" / "ldconfig"
            original = ldconfig.read_bytes()
            result = self.packages("repository", "attesa")
            self.assertEqual(ldconfig.read_bytes(), original)
            self.assertEqual(result.returncode, status, result.stdout)
            self.assertIn("apt-get install", result.stdout)
            self.assertNotIn("libgtk-3-0", result.stdout)
            self.assertNotIn("createrepo-c", result.stdout)
