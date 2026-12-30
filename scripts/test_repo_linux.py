"""Test di repo_linux.py: repository apt e rpm firmati, senza rete né credenziali.

Si lancia con
python3 -I -m unittest discover -s scripts -p 'test_repo_linux.py'

Le chiavi sono usa e getta, generate a ogni corsa in una cartella temporanea
con una passphrase casuale; i pacchetti sono minuscoli e fatti qui. Dove
mancano gli strumenti (BUILD.md, «Repository Linux») le prove che li usano si
saltano e dicono quali mancano. L'installazione vera con apt e dnf è
scripts/repo-linux-e2e.sh, che vuole docker.
"""

import contextlib
import email.utils
import gzip
import hashlib
import io
import os
import os
import re
import secrets
import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import repo_linux  # noqa: E402

TOOLS = ["gpg", "gpgv", "gpgconf", "gpg-connect-agent", "apt-ftparchive", "dpkg-deb",
         "rpm", "rpmbuild", "rpmsign", "rpmkeys", "createrepo_c"]
MISSING = [t for t in TOOLS if shutil.which(t) is None]
# Con DEER_REQUIRE_REPO_TOOLS=1, per la prova completa, uno strumento assente è un guasto.
if MISSING and os.environ.get("DEER_REQUIRE_REPO_TOOLS") == "1":
    raise RuntimeError("Strumenti mancanti per la prova del repository: " + ", ".join(MISSING))


def call(command, data=None, cwd=None):
    return subprocess.run(command, input=data, cwd=cwd, capture_output=True, check=True).stdout


def throwaway_key(home: Path, passphrase: str) -> bytes:
    """Una chiave nuova in [home]; restituisce la parte privata esportata."""
    home.mkdir(mode=0o700)
    gpg = ["gpg", "--homedir", str(home), "--batch", "--pinentry-mode", "loopback", "--passphrase-fd", "0"]
    call([*gpg, "--quick-gen-key", "Prova <prova@example.invalid>", "rsa2048", "sign", "never"],
         (passphrase or "").encode() + b"\n")
    return call([*gpg, "--armor", "--export-secret-keys"], passphrase.encode() + b"\n")


def fake_deb(folder: Path, work: Path, version="1.2.3", arch="amd64", file_name=None) -> Path:
    root = Path(tempfile.mkdtemp(dir=work))
    root.chmod(0o755)
    (root / "DEBIAN").mkdir(mode=0o755)
    (root / "DEBIAN" / "control").write_text(
        f"Package: deer-client\nVersion: {version}\nArchitecture: {arch}\n"
        "Maintainer: Prova <prova@example.invalid>\nDescription: finto\n")
    target = folder / (file_name or f"deer-client-{version}-{arch}.deb")
    call(["dpkg-deb", "--root-owner-group", "--build", str(root), str(target)])
    return target


def fake_rpm(folder: Path, work: Path, version="1.2.3") -> None:
    top = Path(tempfile.mkdtemp(dir=work))
    spec = top / "fake.spec"
    spec.write_text(f"Name: deer-client\nVersion: {version}\nRelease: 1\nSummary: finto\n"
                    "License: none\nBuildArch: noarch\n%description\nfinto\n%files\n")
    call(["rpmbuild", "--quiet", "--define", f"_topdir {top}", "--define", f"_rpmdir {folder}",
          "--define", "_build_name_fmt %%{NAME}-%%{VERSION}.%%{ARCH}.rpm", "-bb", str(spec)])


class SenzaStrumentiTest(unittest.TestCase):
    """Ciò che si controlla prima di chiamare un programma."""

    def setUp(self):
        self.work = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.work)
        self.packages = self.work / "pacchetti"
        self.packages.mkdir()
        self.environ = {repo_linux.KEY_VARIABLE: "finta", repo_linux.PASSPHRASE_VARIABLE: "finta"}

    def refused(self, pattern, **arguments):
        arguments.setdefault("environ", self.environ)
        with self.assertRaisesRegex(repo_linux.RepoError, pattern):
            repo_linux.build(self.packages, self.work / "repo", **arguments)
        self.assertEqual(sorted(p.name for p in self.work.iterdir()), ["pacchetti"])

    def test_senza_chiave_si_ferma_e_dice_come_darla(self):
        self.refused("manca la chiave privata.*--key-file.*DEER_CLIENT_REPO_KEY", environ={})

    def test_senza_passphrase_si_ferma(self):
        self.refused("DEER_CLIENT_REPO_KEY_PASSPHRASE", environ={repo_linux.KEY_VARIABLE: "finta"})

    def test_una_chiave_dentro_il_repository_si_rifiuta(self):
        inside = Path(__file__).resolve().parent / "chiave.asc"
        self.refused("non deve stare dentro il repository", key_file=str(inside))

    def test_l_indirizzo_deve_essere_https(self):
        self.refused("https", url="http://example.org/repo")
        self.refused("utente", url="https://ada:segreta@example.org/repo")
        self.assertEqual(repo_linux.check_url("https://example.org/repo/"), "https://example.org/repo")
        self.assertEqual(repo_linux.check_url("http://127.0.0.1:8000"), "http://127.0.0.1:8000")

    def test_una_cartella_senza_pacchetti_si_rifiuta(self):
        self.refused("non ci sono file .deb o .rpm")

    def test_dalla_riga_di_comando_esce_con_1_e_senza_traccia(self):
        errors = io.StringIO()
        with mock.patch.dict(os.environ, clear=True), contextlib.redirect_stderr(errors):
            code = repo_linux.main(["--packages", str(self.packages), "--out", str(self.work / "repo")])
        self.assertEqual(code, 1)
        self.assertIn("manca la chiave privata di firma", errors.getvalue())
        self.assertNotIn("Traceback", errors.getvalue())


@unittest.skipIf(MISSING, f"mancano {', '.join(MISSING)} (BUILD.md, «Repository Linux»)")
class RepositoryTest(unittest.TestCase):
    """Un repository vero, fatto una volta sola e poi controllato."""

    @classmethod
    def setUpClass(cls):
        cls.work = Path(tempfile.mkdtemp())
        cls.addClassCleanup(shutil.rmtree, cls.work, ignore_errors=True)
        cls.passphrase = secrets.token_urlsafe(24)
        cls.homes = []
        cls.key = cls.new_key("chiave", cls.passphrase)
        cls.other = cls.new_key("altra", cls.passphrase)
        cls.addClassCleanup(cls.stop_agents)
        cls.packages = cls.work / "pacchetti"
        cls.packages.mkdir()
        fake_deb(cls.packages, cls.work)
        fake_rpm(cls.packages, cls.work)
        cls.out = cls.work / "repo"

        # Ogni programma chiamato, con i suoi argomenti e il suo ambiente.
        cls.calls = []
        real = subprocess.run

        def spy(command, **arguments):
            cls.calls.append((command, arguments.get("env")))
            return real(command, **arguments)

        environ = {repo_linux.KEY_VARIABLE: cls.key.decode(),
                   repo_linux.PASSPHRASE_VARIABLE: cls.passphrase}
        with mock.patch.dict(os.environ, environ), mock.patch.object(repo_linux.subprocess, "run", spy):
            cls.summary = repo_linux.build(cls.packages, cls.out, url="https://example.org/dc", valid_days=7)

        cls.public = cls.keyring("pubblica", (cls.out / "deer-client.asc").read_bytes())
        other_public = call(["gpg", "--homedir", str(cls.work / "altra"), "--batch", "--armor", "--export"])
        cls.other_public = cls.keyring("altra-pubblica", other_public)

    @classmethod
    def new_key(cls, name, passphrase):
        cls.homes.append(cls.work / name)
        return throwaway_key(cls.work / name, passphrase)

    @classmethod
    def stop_agents(cls):
        for home in cls.homes:
            subprocess.run(["gpgconf", "--homedir", str(home), "--kill", "all"], capture_output=True, check=False)

    @classmethod
    def keyring(cls, name, armored: bytes) -> Path:
        path = cls.work / f"{name}.gpg"
        path.write_bytes(call(["gpg", "--homedir", str(cls.work / "chiave"), "--batch", "--dearmor"], armored))
        return path

    def signature_holds(self, keyring, *files) -> bool:
        return subprocess.run(["gpgv", "--keyring", str(keyring), *map(str, files)],
                              capture_output=True, check=False).returncode == 0

    def build(self, key, passphrase, packages=None):
        out = self.work / "altro"
        environ = {repo_linux.KEY_VARIABLE: key.decode(), repo_linux.PASSPHRASE_VARIABLE: passphrase}
        repo_linux.build(packages or self.packages, out, environ=environ)

    def assert_nothing_written(self):
        self.assertFalse((self.work / "altro").exists())
        self.assertEqual([p.name for p in self.work.glob(".altro-*")], [])

    def test_l_indice_apt_elenca_il_pacchetto_con_la_sua_impronta(self):
        packages = (self.out / "apt/dists/stable/main/binary-amd64/Packages").read_text()
        filename = re.search(r"^Filename: (.+)$", packages, re.M).group(1)
        self.assertEqual(filename, "pool/main/d/deer-client/deer-client_1.2.3_amd64.deb")
        digest = hashlib.sha256((self.out / "apt" / filename).read_bytes()).hexdigest()
        self.assertIn(f"SHA256: {digest}", packages)
        self.assertEqual(gzip.decompress((self.out / "apt/dists/stable/main/binary-amd64/Packages.gz")
                                         .read_bytes()).decode(), packages)

    def test_release_porta_le_impronte_degli_indici_e_una_scadenza(self):
        dists = self.out / "apt/dists/stable"
        release = (dists / "Release").read_text()
        for name in ("main/binary-amd64/Packages", "main/binary-amd64/Packages.gz"):
            content = (dists / name).read_bytes()
            self.assertRegex(release, rf" {hashlib.sha256(content).hexdigest()} +{len(content)} {name}\n")
        for line in ("Suite: stable", "Components: main", "Architectures: amd64", "Valid-Until: "):
            self.assertIn(line, release)
        dates = dict(re.findall(r"^(Date|Valid-Until): (.+)$", release, re.M))
        written, until = (email.utils.parsedate_to_datetime(dates[k]) for k in ("Date", "Valid-Until"))
        days = (until - written).total_seconds() / 86400
        self.assertTrue(6.9 < days <= 7, days)

    def test_le_firme_apt_valgono_solo_con_la_chiave_di_chi_pubblica(self):
        dists = self.out / "apt/dists/stable"
        for files in ((dists / "InRelease",), (dists / "Release.gpg", dists / "Release")):
            self.assertTrue(self.signature_holds(self.public, *files))
            self.assertFalse(self.signature_holds(self.other_public, *files))

    def test_un_indice_manomesso_non_passa_la_firma(self):
        dists = self.out / "apt/dists/stable"
        for name, files in (("InRelease", ()), ("Release", (dists / "Release.gpg",))):
            changed = self.work / f"manomesso-{name}"
            changed.write_text((dists / name).read_text().replace("Origin: DeerHQ", "Origin: Altri"))
            self.assertFalse(self.signature_holds(self.public, *files, changed))
        metadata = self.out / "rpm/noarch/repodata/repomd.xml"
        changed = self.work / "manomesso-repomd"
        changed.write_bytes(metadata.read_bytes() + b"\n")
        self.assertFalse(self.signature_holds(self.public, metadata.with_name("repomd.xml.asc"), changed))

    def test_il_pacchetto_rpm_e_firmato_e_l_indice_descrive_la_copia_firmata(self):
        signed = self.out / "rpm/noarch/deer-client-1.2.3-1.noarch.rpm"
        original = next(self.packages.rglob("*.rpm"))
        database = self.work / "rpmdb"
        database.mkdir(exist_ok=True)
        rpmkeys = ["rpmkeys", "--dbpath", str(database)]
        call([*rpmkeys, "--import", str(self.out / "deer-client.asc")])
        self.assertIn(b"signatures OK", call([*rpmkeys, "--checksig", str(signed)]))
        # L'originale resta com'era: si firma la copia.
        self.assertNotIn(b"signatures OK", call([*rpmkeys, "--checksig", str(original)]))
        repodata = signed.parent / "repodata"
        primary = gzip.decompress(next(repodata.glob("*primary.xml.gz")).read_bytes()).decode()
        self.assertIn(hashlib.sha256(signed.read_bytes()).hexdigest(), primary)
        self.assertTrue(self.signature_holds(self.public, repodata / "repomd.xml.asc", repodata / "repomd.xml"))
        self.assertFalse(self.signature_holds(
            self.other_public, repodata / "repomd.xml.asc", repodata / "repomd.xml"))

    def test_i_file_per_l_utente_chiedono_di_verificare_tutto(self):
        sources = (self.out / "deer-client.sources").read_text()
        self.assertIn("URIs: https://example.org/dc/apt\n", sources)
        self.assertIn("Signed-By: /etc/apt/keyrings/deer-client.asc\n", sources)
        self.assertNotIn("Trusted", sources)
        repo = (self.out / "deer-client.repo").read_text()
        for line in ("baseurl=https://example.org/dc/rpm/$basearch", "gpgcheck=1", "repo_gpgcheck=1",
                     "gpgkey=https://example.org/dc/deer-client.asc"):
            self.assertIn(line + "\n", repo)

    def test_il_server_web_puo_leggere_tutto(self):
        for path in [self.out, *self.out.rglob("*")]:
            self.assertEqual(path.stat().st_mode & 0o777, 0o755 if path.is_dir() else 0o644, path)

    def test_chiave_e_passphrase_non_passano_in_argomenti_ambiente_albero_o_riepilogo(self):
        secret_lines = [line for line in self.key.decode().splitlines() if len(line) == 64]
        self.assertTrue(secret_lines)
        hidden = [self.passphrase, secret_lines[0], "PRIVATE KEY"]
        self.assertTrue(self.calls)
        for command, env in self.calls:
            for text in hidden:
                self.assertNotIn(text, " ".join(map(str, command)))
            self.assertIsNotNone(env, command)
            self.assertNotIn(repo_linux.KEY_VARIABLE, env)
            self.assertNotIn(repo_linux.PASSPHRASE_VARIABLE, env)
        for path in self.out.rglob("*"):
            if path.is_file():
                content = path.read_bytes()
                for text in hidden:
                    self.assertNotIn(text.encode(), content, path)
        for text in hidden:
            self.assertNotIn(text, self.summary)

    def test_il_portachiavi_temporaneo_si_cancella(self):
        homes = {env["GNUPGHOME"] for _, env in self.calls if env and "GNUPGHOME" in env
                 and Path(env["GNUPGHOME"]).name.startswith("dc-gpg-")}
        self.assertEqual(len(homes), 1)
        self.assertFalse(Path(homes.pop()).exists())

    def test_una_passphrase_sbagliata_ferma_tutto(self):
        with self.assertRaisesRegex(repo_linux.RepoError, "la passphrase"):
            self.build(self.key, "non-questa")
        self.assert_nothing_written()

    def test_basta_la_sottochiave_di_firma_con_la_primaria_fuori_linea(self):
        home = self.work / "sottochiave"
        self.homes.append(home)
        home.mkdir(mode=0o700)
        secret = self.passphrase.encode() + b"\n"
        gpg = ["gpg", "--homedir", str(home), "--batch", "--pinentry-mode", "loopback", "--passphrase-fd", "0"]
        call([*gpg, "--quick-gen-key", "Prova <prova@example.invalid>", "rsa2048", "cert", "never"], secret)
        listing = call(["gpg", "--homedir", str(home), "--batch", "--with-colons", "--list-keys"]).decode()
        fingerprint = re.search(r"^fpr:+([0-9A-F]+):", listing, re.M).group(1)
        call([*gpg, "--quick-add-key", fingerprint, "rsa2048", "sign", "never"], secret)
        subkeys = call([*gpg, "--armor", "--export-secret-subkeys"], secret)
        packages = self.work / "solo-deb"
        packages.mkdir()
        fake_deb(packages, self.work)
        self.build(subkeys, self.passphrase, packages)
        self.addCleanup(shutil.rmtree, self.work / "altro")
        public = self.keyring("sottochiave-pubblica", (self.work / "altro" / "deer-client.asc").read_bytes())
        dists = self.work / "altro" / "apt/dists/stable"
        self.assertTrue(self.signature_holds(public, dists / "InRelease"))
        self.assertFalse((self.work / "altro" / "rpm").exists())

    def test_una_chiave_senza_passphrase_si_rifiuta(self):
        bare = self.new_key("nuda", "")
        with self.assertRaisesRegex(repo_linux.RepoError, "non ha passphrase"):
            self.build(bare, "qualsiasi")
        self.assert_nothing_written()

    def test_una_chiave_pubblica_al_posto_della_privata_si_rifiuta(self):
        with self.assertRaisesRegex(repo_linux.RepoError, "una sola chiave privata"):
            self.build((self.out / "deer-client.asc").read_bytes(), self.passphrase)
        self.assert_nothing_written()

    def test_due_pacchetti_uguali_si_rifiutano(self):
        doubled = self.work / "doppi"
        doubled.mkdir()
        fake_deb(doubled, self.work, file_name="uno.deb")
        fake_deb(doubled, self.work, file_name="due.deb")
        with self.assertRaisesRegex(repo_linux.RepoError, "due pacchetti con lo stesso nome"):
            self.build(self.key, self.passphrase, doubled)
        self.assert_nothing_written()

    def test_una_cartella_di_uscita_non_vuota_non_si_tocca(self):
        busy = self.work / "piena"
        busy.mkdir()
        (busy / "tienimi").write_text("x")
        environ = {repo_linux.KEY_VARIABLE: self.key.decode(), repo_linux.PASSPHRASE_VARIABLE: self.passphrase}
        with self.assertRaisesRegex(repo_linux.RepoError, "non è una cartella vuota"):
            repo_linux.build(self.packages, busy, environ=environ)
        self.assertEqual([p.name for p in busy.iterdir()], ["tienimi"])


if __name__ == "__main__":
    unittest.main()
