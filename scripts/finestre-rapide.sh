#!/usr/bin/env bash
# Chiamato da :app-desktop:uiSmokeBatch sotto un solo Xvfb. Dopo la cartella
# di build e la classe principale, Gradle passa il comando java con classpath,
# agente dei file e opzioni della stessa JVM di uiSmoke.
set -euo pipefail
output=$1
main=$2
shift 2
: "${1:?manca il comando java}"
scripts=$(cd "$(dirname "$0")" && pwd)
modes=$(python3 -I - "$scripts" <<'PY'
import json
import os

# Gli scenari che si possono aggiungere alla query, sempre presente.
SCENARIOS = ("cambio-workspace", "chiusura", "transazione-scheda", "riapertura", "griglia", "salvataggi",
             "finestre-ferme", "spazi-fermi", "export-fermi", "attesa-completamento", "assistente-fermo",
             "connessione-in-uso", "finestre-sql", "simulazione-interna", "bottoni")

modes = json.loads(os.environ["SCENARI"])
if (not isinstance(modes, list) or not all(mode in SCENARIOS for mode in modes)
        or len(modes) != len(set(modes))):
    raise SystemExit("Scenari della finestra non validi")
print("query", *modes, sep="\n")
PY
)

# L'ora di sistema può essere corretta durante una prova: serve un orologio monotono.
monotonic_ms() {
    python3 -I -c 'import time; print(time.monotonic_ns() // 1_000_000)'
}

# Una nuova cartella anche se la stessa prova è stata già lanciata nella stessa sessione.
work=$(mktemp -d "$RUNNER_TEMP/finestre.XXXXXXXX")
mkdir -p "$output" "$work/file-rule"
summary=${GITHUB_STEP_SUMMARY:-/dev/null}
printf '\n| Prova JavaFX | Durata (ms) | Uscita |\n| --- | ---: | ---: |\n' >> "$summary"
while IFS= read -r mode; do
    echo "::group::JavaFX $mode"
    start=$(monotonic_ms)
    # ButtonsSmoke prepara una cartella per lingua in ciascuna JVM figlia.
    if [[ $mode == bottoni ]]; then
        unset DEER_CLIENT_HOME
    else
        DEER_CLIENT_HOME=$(python3 -I "$scripts/smoke-home.py" "$work/$mode")
        export DEER_CLIENT_HOME
    fi
    status=0
    "$@" "-Ddeerclient.filerule=$mode" "-Ddeerclient.filerule.seen=$work/file-rule" \
        "-Dsmoke.png=$output/ui-smoke-$mode.png" "$main" "$mode" </dev/null || status=$?
    end=$(monotonic_ms)
    elapsed=$((end - start))
    echo "JavaFX $mode in $elapsed ms (uscita $status)"
    echo "::endgroup::"
    printf '| %s | %d | %d |\n' "$mode" "$elapsed" "$status" >> "$summary"
    if ((status != 0)); then exit "$status"; fi
done <<< "$modes"
