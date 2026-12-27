#!/usr/bin/env bash
# Le misure di connessioni e annullamento con la latenza simulata.
#
#   scripts/live-engine.sh postgresql-17 -- scripts/live-latency.sh <rtt in ms> [argomenti di gradle]
#
# Si lancia da scripts/live-engine.sh, che avvia il motore e dà le variabili
# DEER_CLIENT_TEST_ENGINE*. Mette scripts/latency-proxy.py tra le prove e il
# motore, con quel tempo di andata e ritorno, ed esegue LiveLatencyTest, che
# stampa le righe MISURA (nel rapporto XML di serviceTest). Con rtt 0 non c'è
# proxy: è la misura sul motore locale. La password resta nell'ambiente.
set -euo pipefail

rtt="${1:?uso: scripts/live-engine.sh <motore> -- scripts/live-latency.sh <rtt in ms> [argomenti di gradle]}"
shift
root="$(cd "$(dirname "$0")/.." && pwd)"
: "${DEER_CLIENT_TEST_ENGINE_URL:?si lancia da scripts/live-engine.sh}"

export DEER_CLIENT_TEST_LATENCY_RTT="$rtt"
if [ "$rtt" -gt 0 ]; then
  target="${DEER_CLIENT_TEST_ENGINE_URL##*@}"
  target="${target%%/*}"
  # Una porta libera, chiesta al sistema.
  listen="$(python3 -I -c 'import socket; s = socket.socket(); s.bind(("127.0.0.1", 0)); print(s.getsockname()[1])')"
  python3 -I "$root/scripts/latency-proxy.py" --ascolta "127.0.0.1:$listen" --verso "$target" --rtt "$rtt" &
  proxy=$!
  trap 'kill "$proxy" 2>/dev/null || true' EXIT
  for _ in $(seq 1 50); do
    if python3 -I -c 'import socket, sys; socket.create_connection(("127.0.0.1", int(sys.argv[1])), 1).close()' \
        "$listen" 2>/dev/null; then
      break
    fi
    sleep 0.1
  done
  export DEER_CLIENT_TEST_LATENCY_PORT="$listen"
  echo "Latenza simulata: $rtt ms tra 127.0.0.1:$listen e $target"
fi
cd "$root"
./gradlew :drivers:live-tests:serviceTest --no-daemon --tests '*LiveLatency*' "$@"
