"""Un motore vero avviato mentre la build compila, con pulizia anche se le prove falliscono.

    python3 -I scripts/motori-rapidi.py avvio|prove|pulizia

Si usa su Linux, con Java pronto. MOTORI e CLASSI_EXTRA
sono array JSON, con al massimo un motore. In RUNNER_TEMP, una cartella per esecuzione, passano il
piano, i log e i segnali fra passi. La password resta nel processo che
esegue live-engine.sh e che alla fine avvia Gradle.
"""

import json
import os
from pathlib import Path
import re
import signal
import subprocess
import sys
import tempfile
import time

ROOT = Path(__file__).resolve().parents[1]
ENGINES = ("mysql", "mariadb", "postgresql-13", "postgresql-14", "postgresql-15", "postgresql-16", "postgresql-17",
           "sqlserver", "oracle", "clickhouse", "trino", "cockroachdb", "h2-server")

ESSENTIAL = ("LiveConformanceTest", "LiveNavigatorTest", "LiveTransferTest",
             "LiveOpenTransactionTest", "LiveTypesTest")
REPORTS = ROOT / "drivers/live-tests/build/test-results/serviceTest"
LIMIT = 20 * 60


def plan():
    engines = json.loads(os.environ["MOTORI"])
    extra = json.loads(os.environ.get("CLASSI_EXTRA", "[]"))
    if not isinstance(engines, list) or len(engines) > 1 or (engines and engines[0] not in ENGINES):
        raise ValueError("Si accetta un solo motore")
    if not isinstance(extra, list) or not all(isinstance(c, str) and re.fullmatch(r"Live[A-Za-z0-9_]+Test", c)
                                              for c in extra):
        raise ValueError("Classi di prova non valide")
    return (engines[0] if engines else None), list(dict.fromkeys([*ESSENTIAL, *extra]))


def start(state, engine, classes):
    filters = [item for name in classes for item in ("--tests", "*" + name)]
    with (state / "log").open("w") as log:
        proc = subprocess.Popen(["bash", "scripts/live-engine.sh", engine, "--attendi", str(state), *filters],
                                cwd=ROOT, stdin=subprocess.DEVNULL, stdout=log, stderr=subprocess.STDOUT,
                                start_new_session=True)
    (state / "pid").write_text(str(proc.pid))
    print(f"{engine} in avvio", flush=True)


def active(state):
    # Su Linux, prima di segnalare un gruppo controlla che il PID
    # appartenga ancora al nostro processo con la sua cartella usa e getta.
    try:
        pid = int((state / "pid").read_text())
        args = Path(f"/proc/{pid}/cmdline").read_bytes().split(b"\0")
        if os.fsencode(state) in args and os.getpgid(pid) == pid:
            return pid
    except (FileNotFoundError, ProcessLookupError):
        pass
    return None


def cleanup(state):
    if not state:
        return
    pid = active(state)
    if pid:
        try:
            os.killpg(pid, signal.SIGTERM)
            deadline = time.monotonic() + 5
            while active(state) and time.monotonic() < deadline:
                time.sleep(0.1)
            if active(state):
                os.killpg(pid, signal.SIGKILL)
        except ProcessLookupError:
            pass
    # Anche se il processo è stato ucciso prima della trap di uscita.
    name = "deer-client-live-" + state.name
    subprocess.run(["docker", "rm", "-f", name], capture_output=True, timeout=30)
    remaining = subprocess.check_output(["docker", "ps", "-aq", "-f", f"name=^/{name}$"], timeout=15)
    if remaining.strip():
        raise RuntimeError(f"Pulizia del container non confermata: {name}")


def test(state, engine, classes):
    # I risultati di una build precedente non possono far passare questa.
    for file in REPORTS.glob("TEST-*.xml"):
        file.unlink()
    done = state / "esito"
    (state / "via").touch()
    deadline = time.monotonic() + LIMIT
    with (state / "log").open(encoding="utf-8", errors="replace") as log:
        while not done.exists():
            print(log.read(), end="", flush=True)
            if time.monotonic() >= deadline:
                raise TimeoutError(f"{engine}: prova scaduta")
            if not active(state) and not done.exists():
                raise RuntimeError(f"{engine}: avvio interrotto")
            time.sleep(0.2)
        print(log.read(), end="", flush=True)
    summary = subprocess.run([sys.executable, "-I", "scripts/live-results.py", engine], cwd=ROOT,
                             stdout=subprocess.PIPE, text=True)
    print(summary.stdout)
    if os.environ.get("GITHUB_STEP_SUMMARY"):
        with Path(os.environ["GITHUB_STEP_SUMMARY"]).open("a", encoding="utf-8") as out:
            out.write(summary.stdout + "\n")
    if done.read_text().strip() != "0" or summary.returncode:
        raise RuntimeError(f"{engine}: prove non riuscite")
    reports = {file.stem.split(".")[-1] for file in REPORTS.glob("TEST-*.xml")}
    missing = set(classes) - reports
    if missing:
        raise RuntimeError(f"{engine}: mancano i rapporti di {sorted(missing)}")


def main(action):
    folder = Path(os.environ["RUNNER_TEMP"]).resolve() / "motori-rapidi"
    saved = folder / "piano.json"
    if action == "avvio":
        engine, classes = plan()
        folder.mkdir(mode=0o700)
        saved.write_text(json.dumps([engine, classes]))
        if engine:
            state = Path(tempfile.mkdtemp(prefix=engine + "-", dir=folder))
            # H2 richiede un task Gradle per preparare il jar. Attende la build.
            if engine != "h2-server":
                start(state, engine, classes)
        return

    state = next((p for p in folder.glob("*") if p.is_dir()), None)
    if action == "pulizia":
        cleanup(state)
    elif action == "prove":
        try:
            engine, classes = plan()
            if [engine, classes] != json.loads(saved.read_text()) or bool(engine) != bool(state):
                raise ValueError("Il piano del motore è cambiato dopo l'avvio")
            if engine == "h2-server":
                start(state, engine, classes)
            if engine:
                test(state, engine, classes)
        finally:
            cleanup(state)
    else:
        raise ValueError("Scegliere avvio, prove o pulizia")


if __name__ == "__main__":
    main(sys.argv[1])
