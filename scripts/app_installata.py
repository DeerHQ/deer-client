#!/usr/bin/env python3
"""L'app installata su Windows, come la riceve chi la scarica.

    python -I scripts/app_installata.py app-desktop/build/package/installer
    python -I scripts/app_installata.py --app <cartella dell'app>

Il primo comando installa il .msi senza finestre, apre l'app, che si chiude da
sola dopo il primo disegno, e la disinstalla. Se Deer Client è già installato,
in qualunque cartella, si ferma prima di toccare qualcosa: installare e poi
togliere cancellerebbe quello dell'utente. Il secondo prova un'app già sul disco, anche l'app-image di
Linux, e non installa niente.

L'app installata va se:
- si apre, disegna la finestra ed esce con 0;
- scrive la cronologia, che usa la libreria nativa di SQLite;
- le librerie native di SQLite e JNA vengono dalla cartella dell'app.
"""
import argparse
import contextlib
import os
import pathlib
import re
import subprocess
import sys
import tempfile

NAME = "deer-client"
# «Loaded library <percorso>, handle 0x…», dal log della JVM.
LOADED = re.compile(r"Loaded library (.*(?:sqlitejdbc|jnidispatch)[^,]*), handle")
OPEN_SECONDS = 180
INSTALL_SECONDS = 600
# msiexec è riuscito, ma Windows finisce al prossimo riavvio.
RESTART_NEEDED = 3010
# I programmi installati, come li elenca Windows: per l'utente e per tutti, a 64 e a 32 bit.
UNINSTALL_KEYS = (r"Software\Microsoft\Windows\CurrentVersion\Uninstall",
                  r"Software\WOW6432Node\Microsoft\Windows\CurrentVersion\Uninstall")


class Failure(Exception):
    """La prova non è passata: il messaggio dice che cosa."""


def launcher(app):
    """L'eseguibile e la cartella delle librerie native di un'app fatta da jpackage."""
    windows = app / f"{NAME}.exe"
    if windows.is_file():
        return windows, app / "app" / "native"
    return app / "bin" / NAME, app / "lib" / "app" / "native"


def open_window(app):
    """Apre l'app e aspetta che si chiuda da sola. Restituisce le librerie di SQLite e JNA che ha caricato."""
    executable, native = launcher(app)
    if not executable.is_file():
        raise Failure(f"manca l'eseguibile {executable}")
    with tempfile.TemporaryDirectory(prefix="deer-client-installata-", ignore_cleanup_errors=True) as folder:
        root = pathlib.Path(folder)
        for name in ("casa", "utente", "tmp"):
            (root / name).mkdir()
        log, out = root / "librerie.log", root / "uscita.txt"
        # Il log sta nella cartella in cui parte l'app: i due punti di un percorso di Windows separano le opzioni.
        options = f"-Ddeerclient.avvio.fasi=true -Ddeerclient.avvio.esci=true -Xlog:library=info:file={log.name}"
        env = dict(os.environ, DEER_CLIENT_HOME=str(root / "casa"), HOME=str(root / "utente"),
                   LOCALAPPDATA=str(root / "utente"), TEMP=str(root / "tmp"), TMP=str(root / "tmp"),
                   JAVA_TOOL_OPTIONS=f"{os.environ.get('JAVA_TOOL_OPTIONS', '')} {options}".strip())
        try:
            with out.open("wb") as sink:
                code = subprocess.run([str(executable)], cwd=root, env=env, stdout=sink, stderr=subprocess.STDOUT,
                                      timeout=OPEN_SECONDS).returncode
        except subprocess.TimeoutExpired:
            raise Failure(f"l'app non si è chiusa in {OPEN_SECONDS} secondi") from None
        except OSError as e:
            raise Failure(f"il sistema non apre l'app: {e}") from None
        text = out.read_text(encoding="utf-8", errors="replace")
        if code != 0:
            raise Failure(f"l'app è uscita con {code}:\n{text[-4000:]}")
        if "AVVIO ferma" not in text:
            raise Failure(f"l'app è uscita senza disegnare la finestra:\n{text[-4000:]}")
        if not (root / "casa" / "data" / "history.db").is_file():
            raise Failure("l'app non ha scritto la cronologia")
        lines = log.read_text(encoding="utf-8", errors="replace") if log.is_file() else ""
        libraries = [pathlib.Path(p) for p in LOADED.findall(lines)]
        if not any("sqlitejdbc" in lib.name for lib in libraries):
            raise Failure(f"nel log non c'è la libreria di SQLite: {libraries}")
        for lib in libraries:
            if not native.is_dir() or not lib.exists() or not lib.parent.samefile(native):
                raise Failure(f"{lib} non viene da {native}")
        return libraries


def msiexec(action, msi, log):
    """Installa (/i) o toglie (/x) senza finestre e senza riavviare. Vero se il lavoro finisce solo al riavvio."""
    try:
        code = subprocess.run(["msiexec", action, str(msi), "/qn", "/norestart", "/l*v", str(log)],
                              timeout=INSTALL_SECONDS).returncode
    except subprocess.TimeoutExpired:
        raise Failure(f"msiexec {action} non ha finito in {INSTALL_SECONDS} secondi") from None
    if code not in (0, RESTART_NEEDED):
        text = log.read_text(encoding="utf-16", errors="replace") if log.is_file() else "(nessun log)"
        raise Failure(f"msiexec {action} è uscito con {code}:\n{text[-4000:]}")
    return code == RESTART_NEEDED


def registered(registry):
    """I Deer Client che Windows ha tra i programmi installati, con la cartella se la dice.

    L'installer lascia scegliere la cartella: guardarne una sola non basta.
    """
    found = []
    for hive in (registry.HKEY_CURRENT_USER, registry.HKEY_LOCAL_MACHINE):
        for path in UNINSTALL_KEYS:
            try:
                programs = registry.OpenKey(hive, path)
            except OSError:
                continue
            with programs:
                for i in range(registry.QueryInfoKey(programs)[0]):
                    values = {}
                    try:
                        with registry.OpenKey(programs, registry.EnumKey(programs, i)) as program:
                            for name in ("DisplayName", "InstallLocation"):
                                with contextlib.suppress(OSError):
                                    values[name] = str(registry.QueryValueEx(program, name)[0])
                    except OSError:
                        continue
                    title = values.get("DisplayName", "")
                    if title.lower().replace(" ", "-").startswith(NAME):
                        found.append(f"{title} {values.get('InstallLocation', '')}".strip())
    return found


def refuse_if_installed(app):
    """Si ferma se Deer Client c'è già, qui o in un'altra cartella."""
    if launcher(app)[0].is_file():
        raise Failure(f"Deer Client è già installato in {app}: non lo tocco")
    try:
        import winreg
    except ImportError:
        raise Failure("l'installer si prova solo su Windows: altrove usa --app") from None
    found = registered(winreg)
    if found:
        raise Failure(f"Deer Client è già installato ({'; '.join(found)}): non lo tocco")


def installed(folder, home):
    """La prova intera con il .msi della cartella, installato nella cartella dell'utente."""
    packages = sorted(folder.glob("*.msi"))
    if len(packages) != 1:
        raise Failure(f"in {folder} serve un .msi, ce ne sono {len(packages)}")
    msi = packages[0].resolve()
    app = home / NAME
    refuse_if_installed(app)
    problems = []
    libraries = []
    restart = False
    with tempfile.TemporaryDirectory(prefix="deer-client-msi-", ignore_cleanup_errors=True) as logs:
        msiexec("/i", msi, pathlib.Path(logs) / "installa.log")
        try:
            libraries = open_window(app)
        except Failure as e:
            problems.append(str(e))
        finally:
            # Anche se l'app non va si disinstalla; se non va nemmeno questo si dicono tutti e due i motivi.
            try:
                restart = msiexec("/x", msi, pathlib.Path(logs) / "disinstalla.log")
            except Failure as e:
                problems.append(str(e))
    if problems:
        raise Failure("\nE poi: ".join(problems))
    if restart:
        print("La disinstallazione finisce al prossimo riavvio di Windows.")
    elif launcher(app)[0].is_file():
        raise Failure(f"dopo la disinstallazione resta {launcher(app)[0]}")
    return libraries


def main(argv=None):
    parser = argparse.ArgumentParser(description=__doc__.splitlines()[0])
    what = parser.add_mutually_exclusive_group(required=True)
    what.add_argument("installer", nargs="?", type=pathlib.Path, help="la cartella con il .msi")
    what.add_argument("--app", type=pathlib.Path, help="un'app già sul disco, senza installare")
    args = parser.parse_args(argv)
    try:
        if args.app:
            libraries = open_window(args.app.resolve())
        else:
            libraries = installed(args.installer, pathlib.Path(os.environ["LOCALAPPDATA"]))
    except Failure as e:
        print(f"App installata: NON va. {e}")
        return 1
    print("App installata: va. Librerie: " + ", ".join(str(lib) for lib in libraries))
    return 0


if __name__ == "__main__":
    sys.exit(main())
