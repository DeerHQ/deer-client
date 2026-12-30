"""Prove di temurin.sh, con un curl finto al posto di GitHub."""
import hashlib
import os
from pathlib import Path
import re
import subprocess
import tempfile
import unittest

SCRIPT = Path(__file__).with_name("temurin.sh")
RELEASE = "https://github.com/adoptium/temurin25-binaries/releases/download/jdk-25.0.5.1%2B2"

# Scrive l'indirizzo chiesto; l'archivio contiene «jdk».
CURL = r"""#!/usr/bin/env bash
out=
while [ $# -gt 1 ]; do
  case "$1" in -o) out="$2"; shift ;; esac
  shift
done
echo "$1" >> "$RICHIESTE"
printf jdk > "$out"
"""


class TemurinTest(unittest.TestCase):
    def run_script(self, system="Linux", runner_arch="X64", arch="", known=True, cache=None):
        """Lancia lo script; con `known` le sue impronte sono quella dell'archivio finto."""
        temp = tempfile.TemporaryDirectory()
        self.addCleanup(temp.cleanup)
        root = Path(temp.name)
        curl = root / "bin" / "curl"
        curl.parent.mkdir()
        curl.write_text(CURL, encoding="utf-8")
        script = root / "temurin.sh"
        text = SCRIPT.read_text(encoding="utf-8")
        if known:
            text = re.sub(r"digest=[0-9a-f]{64}", "digest=" + hashlib.sha256(b"jdk").hexdigest(), text)
        script.write_text(text, encoding="utf-8")
        for file in (curl, script):
            file.chmod(0o755)
        asked, output = root / "richieste", root / "output"
        asked.touch()
        output.touch()
        env = {"PATH": f"{curl.parent}{os.pathsep}{os.environ['PATH']}", "RUNNER_OS": system,
               "RUNNER_ARCH": runner_arch, "RUNNER_TEMP": str(root), "GITHUB_OUTPUT": str(output),
               "RICHIESTE": str(asked)}
        if cache:
            env["JDK_CACHE"] = str(cache)
        done = subprocess.run([script, arch], env=env, capture_output=True, text=True)
        return done, asked.read_text(encoding="utf-8").splitlines(), output.read_text(encoding="utf-8"), root

    def test_ogni_piattaforma_scarica_il_suo_archivio(self):
        cases = {("Linux", "X64", ""): "x64_linux_hotspot_25.0.5.1_2.tar.gz",
                 ("Linux", "ARM64", "aarch64"): "aarch64_linux_hotspot_25.0.5.1_2.tar.gz",
                 ("macOS", "X64", "x64"): "x64_mac_hotspot_25.0.5.1_2.tar.gz",
                 ("macOS", "ARM64", "aarch64"): "aarch64_mac_hotspot_25.0.5.1_2.tar.gz",
                 ("Windows", "ARM64", "x64"): "x64_windows_hotspot_25.0.5.1_2.zip"}
        for (system, runner_arch, arch), end in cases.items():
            with self.subTest(system=system, arch=arch):
                done, asked, output, root = self.run_script(system, runner_arch, arch)
                self.assertEqual(done.returncode, 0, done.stdout + done.stderr)
                self.assertEqual(asked, [f"{RELEASE}/OpenJDK25U-jdk_{end}"])
                self.assertEqual(output, f"file={root}/OpenJDK25U-jdk_{end}\n")

    def test_un_file_diverso_da_quello_conosciuto_ferma_il_job(self):
        with tempfile.TemporaryDirectory() as cache:
            done, asked, output, root = self.run_script(known=False, cache=cache)
            self.assertEqual(list(Path(cache).iterdir()), [])
        self.assertNotEqual(done.returncode, 0)
        self.assertIn("::error", done.stdout)
        self.assertEqual((len(asked), output), (1, ""))
        self.assertEqual(list(root.glob("OpenJDK*")), [])

    def test_il_volume_evita_il_download_solo_se_la_copia_e_integra(self):
        with tempfile.TemporaryDirectory() as cache:
            done, asked, _, _ = self.run_script(cache=cache)
            self.assertEqual((done.returncode, len(asked)), (0, 1))
            archive, = Path(cache).iterdir()
            done, asked, output, root = self.run_script(cache=cache)
            self.assertEqual((done.returncode, asked), (0, []))
            self.assertEqual(output, f"file={root}/{archive.name}\n")
            self.assertEqual((root / archive.name).read_bytes(), b"jdk")
            archive.write_bytes(b"troncato")
            done, asked, _, _ = self.run_script(cache=cache)
            self.assertEqual((done.returncode, len(asked), archive.read_bytes()), (0, 1, b"jdk"))

    def test_le_impronte_sono_una_per_archivio(self):
        digests = re.findall(r"digest=([0-9a-f]{64}) ", SCRIPT.read_text(encoding="utf-8"))
        self.assertEqual((len(digests), len(set(digests))), (5, 5))

    def test_un_sistema_senza_impronta_si_dice_prima_di_scaricare(self):
        for system, arch in (("Haiku", "x64"), ("Linux", "riscv"), ("Windows", "aarch64")):
            with self.subTest(system=system, arch=arch):
                done, asked, _, _ = self.run_script(system, arch=arch)
                self.assertNotEqual(done.returncode, 0)
                self.assertIn("::error::", done.stdout)
                self.assertEqual(asked, [])


if __name__ == "__main__":
    unittest.main()
