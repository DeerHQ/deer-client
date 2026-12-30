#!/usr/bin/env python3
"""Crea i repository apt e rpm firmati da una cartella di pacchetti già costruiti.

Scrive un albero statico da copiare su un server web. Non pubblica nulla, non
usa la rete e non crea chiavi (ADR 0031, BUILD.md «Repository Linux»).

Uso:
    python3 -I scripts/repo_linux.py --packages CARTELLA --out CARTELLA
        [--key-file FILE] [--url INDIRIZZO] [--valid-days N]

La chiave la dà chi pubblica: la chiave privata OpenPGP, esportata con
`gpg --armor --export-secret-keys`, sta in un file fuori dal repository
(--key-file) o nella variabile DEER_CLIENT_REPO_KEY. Deve avere una
passphrase, letta solo da DEER_CLIENT_REPO_KEY_PASSPHRASE. Né la chiave né la
passphrase passano negli argomenti di un processo, nei log o su disco in
chiaro: la chiave entra in un portachiavi temporaneo, dove resta cifrata, e il
portachiavi si cancella alla fine.

Servono gpg, e per i .deb apt-ftparchive e dpkg-deb, per i .rpm rpm, rpmsign e
createrepo_c. Su Ubuntu 24.04: apt install gnupg apt-utils rpm createrepo-c
"""

from __future__ import annotations

import argparse
import gzip
import os
import re
import shutil
import signal
import subprocess
import sys
import tempfile
import urllib.parse
from pathlib import Path

KEY_VARIABLE = "DEER_CLIENT_REPO_KEY"
PASSPHRASE_VARIABLE = "DEER_CLIENT_REPO_KEY_PASSPHRASE"

SUITE = "stable"
COMPONENT = "main"
ORIGIN = "DeerHQ"
LABEL = "Deer Client"
PUBLIC_KEY = "deer-client.asc"

# I campi dei pacchetti finiscono nei nomi dei file: niente barre né «..».
NAME = re.compile(r"[A-Za-z0-9][A-Za-z0-9+._-]*")
VERSION = re.compile(r"[A-Za-z0-9][A-Za-z0-9+.~:^-]*")


class RepoError(Exception):
    """Un errore da dire a chi pubblica, senza traccia di Python."""


def child_environment(gpg_home: Path | None = None) -> dict[str, str]:
    """L'ambiente dei programmi chiamati: senza chiave e passphrase."""
    env = {k: v for k, v in os.environ.items() if k not in (KEY_VARIABLE, PASSPHRASE_VARIABLE)}
    env["LC_ALL"] = "C.UTF-8"
    if gpg_home is not None:
        env["GNUPGHOME"] = str(gpg_home)
    return env


def run(command: list[str], *, cwd: Path | None = None, data: bytes | None = None,
        gpg_home: Path | None = None) -> bytes:
    """Esegue un programma senza shell e ne restituisce l'uscita."""
    result = subprocess.run(command, cwd=cwd, input=data, capture_output=True,
                            env=child_environment(gpg_home), check=False)
    if result.returncode != 0:
        detail = result.stderr.decode(errors="replace").strip()[-2000:]
        raise RepoError(f"{Path(command[0]).name} è fallito (codice {result.returncode}):\n{detail}")
    return result.stdout


def require_tools(tools: list[str]) -> None:
    missing = [t for t in tools if shutil.which(t) is None]
    if missing:
        raise RepoError(f"mancano i programmi {', '.join(missing)}. "
                        "Su Ubuntu 24.04: apt install gnupg apt-utils rpm createrepo-c")


def read_key(key_file: str | None, environ: dict[str, str]) -> tuple[bytes, str]:
    """La chiave privata e la passphrase di chi pubblica, o un errore che dice come darle."""
    if key_file:
        path = Path(key_file).resolve()
        repository = Path(__file__).resolve().parent.parent
        if path.is_relative_to(repository):
            raise RepoError("la chiave privata non deve stare dentro il repository: "
                            "spostala fuori (BUILD.md, «Repository Linux»)")
        if not path.is_file():
            raise RepoError(f"il file della chiave non esiste: {path}")
        key = path.read_bytes()
    else:
        key = environ.get(KEY_VARIABLE, "").encode()
    if not key.strip():
        raise RepoError("manca la chiave privata di firma. Dalla con --key-file <file fuori dal "
                        f"repository> o nella variabile {KEY_VARIABLE} (BUILD.md, «Repository Linux»). "
                        "Lo strumento non ne crea una.")
    passphrase = environ.get(PASSPHRASE_VARIABLE, "")
    if not passphrase:
        raise RepoError(f"manca la passphrase della chiave: va nella variabile {PASSPHRASE_VARIABLE}. "
                        "Una chiave senza passphrase non si accetta.")
    if "\n" in passphrase or "\r" in passphrase:
        raise RepoError(f"{PASSPHRASE_VARIABLE} deve stare su una riga sola")
    return key, passphrase


class Signer:
    """Un portachiavi temporaneo con la sola chiave di chi pubblica."""

    def __init__(self, key: bytes, passphrase: str):
        self._key = key
        self._passphrase = passphrase
        self.home: Path | None = None
        self.fingerprint = ""

    def __enter__(self) -> "Signer":
        # In memoria se si può: la chiave è cifrata, ma non c'è motivo di scriverla sul disco.
        memory = Path("/dev/shm")
        base = memory if memory.is_dir() and os.access(memory, os.W_OK) else None
        self.home = Path(tempfile.mkdtemp(prefix="dc-gpg-", dir=base))
        try:
            self._load()
        except BaseException:
            self.__exit__()
            raise
        return self

    def __exit__(self, *_) -> None:
        if self.home is None:
            return
        subprocess.run(["gpgconf", "--homedir", str(self.home), "--kill", "all"],
                       capture_output=True, env=child_environment(), check=False)
        shutil.rmtree(self.home, ignore_errors=True)
        self.home = None

    def gpg(self, *args: str, data: bytes | None = None) -> bytes:
        return run(["gpg", "--batch", "--no-tty", *args], data=data, gpg_home=self.home)

    def _load(self) -> None:
        (self.home / "gpg-agent.conf").write_text("allow-preset-passphrase\n")
        try:
            self.gpg("--import", data=self._key)
        except RepoError as error:
            raise RepoError("la chiave non si legge: serve una chiave privata OpenPGP "
                            f"(gpg --armor --export-secret-keys).\n{error}") from error
        listing = self.gpg("--with-colons", "--with-keygrip", "--list-secret-keys").decode()
        records = [line.split(":") for line in listing.splitlines()]
        primaries = [r for r in records if r[0] == "sec"]
        if len(primaries) != 1:
            raise RepoError(f"serve una sola chiave privata, ne ho trovate {len(primaries)}")
        primary = primaries[0]
        if primary[1] in ("e", "r", "d"):
            raise RepoError("la chiave è scaduta, revocata o disabilitata")
        if "S" not in primary[11]:
            raise RepoError("la chiave non può firmare")
        self.fingerprint = next(r[9] for r in records if r[0] == "fpr")
        grips = {r[9] for r in records if r[0] == "grp"}

        preset = Path(run(["gpgconf", "--list-dirs", "libexecdir"]).decode().strip()) / "gpg-preset-passphrase"
        keys = run(["gpg-connect-agent", "KEYINFO --list", "/bye"], gpg_home=self.home).decode()
        for line in keys.splitlines():
            fields = line.split()
            if len(fields) < 8 or fields[:2] != ["S", "KEYINFO"] or fields[2] not in grips:
                continue
            # La parte privata che c'è davvero: «C» è in chiaro, «P» è cifrata.
            if fields[7] == "C":
                raise RepoError("la chiave non ha passphrase: su disco resterebbe in chiaro. "
                                "Mettine una con gpg --edit-key, comando passwd, e riesportala.")
            if fields[7] == "P":
                run([str(preset), "--preset", fields[2]], data=self._passphrase.encode(), gpg_home=self.home)
        try:
            self.gpg("--pinentry-mode", "error", "--local-user", self.fingerprint, "--sign",
                     "--output", "-", data=b"prova")
        except RepoError as error:
            raise RepoError("la firma di prova è fallita: o la passphrase in "
                            f"{PASSPHRASE_VARIABLE} non è quella della chiave, o non c'è una sottochiave "
                            f"di firma valida.\n{error}") from error

    def sign(self, source: Path, target: Path, mode: str) -> None:
        """Firma [source] in [target]: `--detach-sign` o `--clearsign`."""
        self.gpg("--pinentry-mode", "error", "--local-user", self.fingerprint, "--digest-algo", "SHA512",
                 "--armor", "--output", str(target), mode, str(source))

    def sign_rpm(self, package: Path) -> None:
        run(["rpmsign",
             "--define", f"_gpg_name {self.fingerprint}",
             "--define", f"_gpg_path {self.home}",
             "--define", "_gpg_digest_algo sha256",
             "--define", "_gpg_sign_cmd_extra_args --batch --no-tty --pinentry-mode error",
             "--addsign", str(package)], gpg_home=self.home)

    def public_key(self) -> bytes:
        return self.gpg("--armor", "--export-options", "export-minimal", "--export", self.fingerprint)


def check_field(value: str, pattern: re.Pattern[str], package: Path) -> str:
    if not pattern.fullmatch(value) or ".." in value:
        raise RepoError(f"{package.name}: nome, versione o architettura non validi: {value!r}")
    return value


def deb_identity(package: Path) -> tuple[str, str, str]:
    out = run(["dpkg-deb", "--show", "--showformat=${Package}\n${Version}\n${Architecture}", str(package)])
    name, version, arch = out.decode().split("\n")
    return (check_field(name, NAME, package), check_field(version, VERSION, package),
            check_field(arch, NAME, package))


def rpm_identity(package: Path) -> tuple[str, str, str, str]:
    out = run(["rpm", "--query", "--package", "--nosignature",
               "--queryformat", "%{NAME}\n%{VERSION}\n%{RELEASE}\n%{ARCH}", str(package)])
    name, version, release, arch = out.decode().split("\n")
    return (check_field(name, NAME, package), check_field(version, VERSION, package),
            check_field(release, VERSION, package), check_field(arch, NAME, package))


def place(package: Path, target: Path) -> None:
    if target.exists():
        raise RepoError(f"due pacchetti con lo stesso nome, versione e architettura: {target.name}")
    target.parent.mkdir(parents=True, exist_ok=True)
    shutil.copyfile(package, target)


def build_apt(debs: list[Path], root: Path, signer: Signer, valid_days: int | None) -> list[str]:
    """Il repository apt in [root]; restituisce le architetture."""
    architectures = set()
    for package in debs:
        name, version, arch = deb_identity(package)
        architectures.add(arch)
        # Come in Debian, il nome del file non porta l'epoca.
        plain = version.split(":", 1)[-1]
        place(package, root / "pool" / COMPONENT / name[0] / name / f"{name}_{plain}_{arch}.deb")
    binary = sorted(architectures - {"all"}) or ["all"]

    dists = root / "dists" / SUITE
    for arch in binary:
        directory = dists / COMPONENT / f"binary-{arch}"
        directory.mkdir(parents=True)
        index = run(["apt-ftparchive", "--arch", arch, "packages", "pool"], cwd=root)
        (directory / "Packages").write_bytes(index)
        (directory / "Packages.gz").write_bytes(gzip.compress(index, mtime=0))

    options = {"Origin": ORIGIN, "Label": LABEL, "Suite": SUITE, "Codename": SUITE,
               "Components": COMPONENT, "Architectures": " ".join(binary)}
    if valid_days is not None:
        # Secondi da adesso: apt-ftparchive ne ricava Valid-Until, che da solo non accetta.
        options["ValidTime"] = str(valid_days * 86400)
    command = ["apt-ftparchive"]
    for field, value in options.items():
        command += ["-o", f"APT::FTPArchive::Release::{field}={value}"]
    release = run([*command, "release", "."], cwd=dists)
    (dists / "Release").write_bytes(release)
    signer.sign(dists / "Release", dists / "InRelease", "--clearsign")
    signer.sign(dists / "Release", dists / "Release.gpg", "--detach-sign")
    return binary


def build_rpm(rpms: list[Path], root: Path, signer: Signer) -> list[str]:
    """I repository rpm in [root], uno per architettura; restituisce le architetture."""
    identified = [(package, rpm_identity(package)) for package in rpms]
    binary = sorted({i[3] for _, i in identified} - {"noarch"}) or ["noarch"]
    for package, (name, version, release, arch) in identified:
        for directory in (binary if arch == "noarch" else [arch]):
            target = root / directory / f"{name}-{version}-{release}.{arch}.rpm"
            place(package, target)
            signer.sign_rpm(target)
    for arch in binary:
        run(["createrepo_c", "--quiet", "--no-database", "--general-compress-type", "gz", str(root / arch)])
        metadata = root / arch / "repodata" / "repomd.xml"
        signer.sign(metadata, metadata.with_name("repomd.xml.asc"), "--detach-sign")
    return binary


def verify(tree: Path, work: Path) -> None:
    """Ricontrolla le firme scritte con la sola chiave pubblica, come farà il client."""
    public = tree / PUBLIC_KEY
    keyring = work / "public.gpg"
    run(["gpg", "--batch", "--no-tty", "--homedir", str(work), "--dearmor", "--output", str(keyring), str(public)])
    check = ["gpgv", "--keyring", str(keyring)]
    for release in tree.glob("apt/dists/*/Release"):
        run([*check, str(release.with_name("InRelease"))])
        run([*check, str(release.with_name("Release.gpg")), str(release)])
    for metadata in tree.glob("rpm/*/repodata/repomd.xml"):
        run([*check, str(metadata.with_name("repomd.xml.asc")), str(metadata)])
    packages = sorted(tree.glob("rpm/*/*.rpm"))
    if packages:
        database = work / "rpmdb"
        database.mkdir()
        rpmkeys = ["rpmkeys", "--dbpath", str(database)]
        run([*rpmkeys, "--import", str(public)])
        for package in packages:
            out = run([*rpmkeys, "--checksig", str(package)]).decode()
            # Un pacchetto senza firma passa lo stesso, con «digests OK» e basta.
            if "signatures OK" not in out:
                raise RepoError(f"{package.name} non risulta firmato: {out.strip()}")


def check_url(url: str) -> str:
    parts = urllib.parse.urlsplit(url)
    local = parts.scheme == "http" and parts.hostname in ("127.0.0.1", "localhost")
    if not (parts.scheme == "https" and parts.hostname or local):
        raise RepoError("--url deve essere https:// (http:// solo per le prove su 127.0.0.1)")
    if parts.username or parts.password or parts.query or parts.fragment or any(c.isspace() for c in url):
        raise RepoError("--url non deve avere utente, password, parametri o spazi")
    return url.rstrip("/")


def write_client_files(tree: Path, url: str, deb_architectures: list[str], rpm: bool) -> None:
    """I file che l'utente copia sul suo sistema per aggiungere il repository."""
    if deb_architectures:
        lines = ["Types: deb", f"URIs: {url}/apt", f"Suites: {SUITE}", f"Components: {COMPONENT}"]
        if deb_architectures != ["all"]:
            lines.append(f"Architectures: {' '.join(deb_architectures)}")
        lines.append(f"Signed-By: /etc/apt/keyrings/{PUBLIC_KEY}")
        (tree / "deer-client.sources").write_text("\n".join(lines) + "\n")
    if rpm:
        (tree / "deer-client.repo").write_text(
            "[deer-client]\n"
            "name=Deer Client\n"
            f"baseurl={url}/rpm/$basearch\n"
            "enabled=1\n"
            "gpgcheck=1\n"
            "repo_gpgcheck=1\n"
            f"gpgkey={url}/{PUBLIC_KEY}\n")


def make_readable(tree: Path) -> None:
    """Il server web deve poter leggere l'albero, qualunque sia l'umask."""
    tree.chmod(0o755)
    for path in tree.rglob("*"):
        path.chmod(0o755 if path.is_dir() else 0o644)


def build(packages: Path, out: Path, key_file: str | None = None, url: str | None = None,
          valid_days: int | None = None, environ: dict[str, str] | None = None) -> str:
    """Crea l'albero in [out] e restituisce il riepilogo. [out] compare solo se tutto riesce."""
    key, passphrase = read_key(key_file, dict(os.environ) if environ is None else environ)
    if url is not None:
        url = check_url(url)
    if valid_days is not None and valid_days < 1:
        raise RepoError("--valid-days deve essere almeno 1")
    if not packages.is_dir():
        raise RepoError(f"la cartella dei pacchetti non esiste: {packages}")
    debs = sorted(packages.glob("*.deb"))
    rpms = sorted(packages.glob("*.rpm"))
    if not debs and not rpms:
        raise RepoError(f"in {packages} non ci sono file .deb o .rpm")
    if out.exists() and (not out.is_dir() or any(out.iterdir())):
        raise RepoError(f"{out} esiste e non è una cartella vuota: scegline una nuova")

    tools = ["gpg", "gpgv", "gpgconf", "gpg-connect-agent"]
    tools += ["apt-ftparchive", "dpkg-deb"] if debs else []
    tools += ["rpm", "rpmsign", "rpmkeys", "createrepo_c"] if rpms else []
    require_tools(tools)

    out = out.resolve()
    out.parent.mkdir(parents=True, exist_ok=True)
    tree = Path(tempfile.mkdtemp(prefix=f".{out.name}-", dir=out.parent))
    try:
        with Signer(key, passphrase) as signer, tempfile.TemporaryDirectory() as work:
            deb_architectures = build_apt(debs, tree / "apt", signer, valid_days) if debs else []
            rpm_architectures = build_rpm(rpms, tree / "rpm", signer) if rpms else []
            (tree / PUBLIC_KEY).write_bytes(signer.public_key())
            verify(tree, Path(work))
            if url is not None:
                write_client_files(tree, url, deb_architectures, bool(rpms))
            fingerprint = signer.fingerprint
        make_readable(tree)
        if out.exists():
            out.rmdir()
        tree.rename(out)
    finally:
        shutil.rmtree(tree, ignore_errors=True)

    lines = [f"Repository scritto in {out}", f"Chiave: {fingerprint}"]
    lines.append(f"apt: {len(debs)} pacchetti ({', '.join(deb_architectures)})" if debs
                 else "apt: nessun .deb, repository non creato")
    lines.append(f"rpm: {len(rpms)} pacchetti ({', '.join(rpm_architectures)})" if rpms
                 else "rpm: nessun .rpm, repository non creato")
    lines += [f"  {p.name}" for p in debs + rpms]
    lines.append("Niente è stato pubblicato.")
    return "\n".join(lines)


def interrupted(number, _frame):
    raise KeyboardInterrupt


def main(argv: list[str] | None = None) -> int:
    parser = argparse.ArgumentParser(
        description="Crea i repository apt e rpm firmati da una cartella di .deb e .rpm.",
        epilog=f"La chiave privata sta in --key-file o in {KEY_VARIABLE}; "
               f"la passphrase in {PASSPHRASE_VARIABLE}.")
    parser.add_argument("--packages", required=True, type=Path, help="cartella con i .deb e i .rpm")
    parser.add_argument("--out", required=True, type=Path, help="cartella nuova o vuota per il repository")
    parser.add_argument("--key-file", help="chiave privata OpenPGP, fuori dal repository")
    parser.add_argument("--url", help="indirizzo da cui si servirà: scrive deer-client.sources e .repo")
    parser.add_argument("--valid-days", type=int, help="giorni di validità dell'indice apt (Valid-Until)")
    args = parser.parse_args(argv)
    signal.signal(signal.SIGTERM, interrupted)
    try:
        print(build(args.packages, args.out, args.key_file, args.url, args.valid_days))
    except RepoError as error:
        print(f"repo_linux: {error}", file=sys.stderr)
        return 1
    except KeyboardInterrupt:
        print("repo_linux: interrotto, niente scritto", file=sys.stderr)
        return 130
    return 0


if __name__ == "__main__":
    sys.exit(main())
