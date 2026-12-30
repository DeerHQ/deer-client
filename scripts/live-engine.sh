#!/usr/bin/env bash
# Prova i plugin su un motore vero in un container usa e getta.
#
#   scripts/live-engine.sh <motore> [argomenti di gradle]
#   scripts/live-engine.sh <motore> -- <comando> [argomenti]
#
# Avvia il container, aspetta che risponda, esegue i test con il tag
# «servizio» del modulo drivers:live-tests e toglie il container. Con «--»
# esegue invece il comando dato, con le stesse variabili DEER_CLIENT_TEST_*
# (per esempio scripts/live-latency.sh). La password
# è generata a ogni corsa, non si stampa e non passa mai negli argomenti di un
# processo: docker la legge dall'ambiente (`-e NOME` senza valore) e i
# controlli dentro il container la prendono dall'ambiente del container.
# Serve docker. Motori:
#
#   mysql mariadb postgresql-13 … postgresql-17 sqlserver oracle clickhouse
#   trino cockroachdb h2-server
#
# h2-server è il server TCP di H2 (jdbc:h2:tcp:), della stessa versione del
# plugin, in un container Java: il database si crea alla prima connessione,
# con l'utente e la password generata della corsa, e il container
# ascolta solo su 127.0.0.1.
#
# Le immagini sono fissate qui: cambiarne una vuol dire riprovare il motore e
# aggiornare PLATFORM-COMPATIBILITY.md.
set -euo pipefail

engine="${1:?uso: scripts/live-engine.sh <motore> [argomenti di gradle]}"
shift
root="$(cd "$(dirname "$0")/.." && pwd)"
# Un nome per corsa: su una macchina condivisa due corse dello stesso motore non si tolgono il container.
name="deer-client-live-$engine-${GITHUB_RUN_ID:-local}-${GITHUB_RUN_ATTEMPT:-$$}"
# Con --attendi (lo usa motori-rapidi.py) il processo resta vivo fra due passi: le credenziali
# non escono dal suo ambiente. Il coordinatore sblocca Gradle dopo la build.
state=""
if [ "${1:-}" = --attendi ]; then
  state="${2:?manca la cartella di coordinamento}"
  shift 2
  name="deer-client-live-${state##*/}"
fi

cleanup() {
  local status=$?
  docker rm -f "$name" >/dev/null 2>&1 || true
  if [ -n "$state" ]; then
    echo "$status" > "$state/esito.tmp"
    mv "$state/esito.tmp" "$state/esito"
  fi
}
# Lettere e cifre, con maiuscola, minuscola, cifra e segno: la vogliono SQL Server e Oracle.
password="Dc-$(od -An -N12 -tx1 /dev/urandom | tr -d ' \n')-Aa1"
wait_seconds=240
args=()
command=()
# La macchina tiene nella stessa memoria il motore, Gradle e la JVM dei test
# (-Xmx1g). Molti motori, da soli, prendono una quota fissa di tutta la RAM che
# vedono: Trino l'80% fin dall'avvio, SQL Server l'80%, ClickHouse il 90%. Su
# una macchina da 3 GB il sistema uccide allora Gradle a metà prova («Gradle build
# daemon disappeared»). Qui ogni motore ha un tetto attorno a 1 GB.

case "$engine" in
  mysql)
    image="mysql:8.4"; plugin="mysql"; port=3306
    export MYSQL_ROOT_PASSWORD="$password"
    args=(-e MYSQL_ROOT_PASSWORD -e MYSQL_DATABASE=negozio)
    url="mysql://root@127.0.0.1:PORT/negozio"
    ready=(sh -c 'MYSQL_PWD="$MYSQL_ROOT_PASSWORD" exec mysql -h127.0.0.1 -uroot -e "SELECT 1" negozio') ;;
  mariadb)
    image="mariadb:11.4"; plugin="mariadb"; port=3306
    export MARIADB_ROOT_PASSWORD="$password"
    args=(-e MARIADB_ROOT_PASSWORD -e MARIADB_DATABASE=negozio)
    url="mariadb://root@127.0.0.1:PORT/negozio"
    ready=(sh -c 'MYSQL_PWD="$MARIADB_ROOT_PASSWORD" exec mariadb -h127.0.0.1 -uroot -e "SELECT 1" negozio') ;;
  postgresql-1[3-7])
    image="postgres:${engine#postgresql-}"; plugin="postgresql"; port=5432
    export POSTGRES_PASSWORD="$password"
    args=(-e POSTGRES_USER=ada -e POSTGRES_PASSWORD -e POSTGRES_DB=negozio)
    url="postgres://ada@127.0.0.1:PORT/negozio"
    ready=(psql -h127.0.0.1 -U ada -d negozio -c "SELECT 1") ;;
  sqlserver)
    image="mcr.microsoft.com/mssql/server:2022-latest"; plugin="sqlserver"; port=1433
    export MSSQL_SA_PASSWORD="$password"
    args=(-e ACCEPT_EULA=Y -e MSSQL_PID=Developer -e MSSQL_SA_PASSWORD)
    url="sqlserver://sa@127.0.0.1:PORT/negozio"
    ready=(sh -c 'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd -C -S 127.0.0.1 -U sa -Q "SELECT 1"') ;;
  oracle)
    image="gvenzl/oracle-free:23-slim"; plugin="oracle"; port=1521; wait_seconds=600
    export ORACLE_PASSWORD="$password" APP_USER_PASSWORD="$password"
    args=(-e ORACLE_PASSWORD -e APP_USER=ada -e APP_USER_PASSWORD)
    url="oracle://ada@127.0.0.1:PORT/FREEPDB1"
    ready=(healthcheck.sh) ;;
  clickhouse)
    image="clickhouse/clickhouse-server:25.8"; plugin="clickhouse"; port=8123
    export CLICKHOUSE_PASSWORD="$password"
    args=(-e CLICKHOUSE_USER=ada -e CLICKHOUSE_PASSWORD -e CLICKHOUSE_DB=negozio
      -e CLICKHOUSE_DEFAULT_ACCESS_MANAGEMENT=1
      -v "$root/drivers/live-tests/engines/clickhouse/memoria.xml:/etc/clickhouse-server/config.d/memoria.xml:ro"
      -v "$root/drivers/live-tests/engines/clickhouse/disco.xml:/etc/clickhouse-server/users.d/disco.xml:ro")
    # All'avvio ClickHouse legge i sensori della macchina, e se uno risponde vuoto si ferma («Attempt to read
    # after eof» in openSensors per thermal, in openSensorsChips per hwmon). Al loro posto una cartella senza
    # sensori.
    for sensors in /sys/class/thermal /sys/class/hwmon; do
      if [ -d "$sensors" ]; then
        args+=(-v "$root/drivers/live-tests/engines/clickhouse:$sensors:ro")
      fi
    done
    url="clickhouse://ada@127.0.0.1:PORT/negozio"
    ready=(clickhouse-client --query "SELECT 1") ;;
  trino)
    # Il solo catalogo in memoria: con quelli di esempio dell'immagine la ricerca troverebbe le loro tabelle.
    image="trinodb/trino:476"; plugin="trino"; port=8080
    # -Xms e -Xmx dichiarati prevalgono sulle percentuali di jvm.config dell'immagine.
    # DEER_LIVE_TRINO_HEAP alza il tetto: il catalogo in memoria tiene anche le righe delle prove.
    args=(-v "$root/drivers/live-tests/engines/trino/catalog:/etc/trino/catalog:ro"
      -e "JAVA_TOOL_OPTIONS=-Xms256m -Xmx${DEER_LIVE_TRINO_HEAP:-1g}")
    url="trino://ada@127.0.0.1:PORT/memory/default"; password=""
    ready=(trino --execute "SELECT 1") ;;
  cockroachdb)
    image="cockroachdb/cockroach:v26.4.2"; plugin="cockroachdb"; port=26257
    url="cockroachdb://root@127.0.0.1:PORT/defaultdb"; password=""
    ready=(cockroach sql --insecure -e "SELECT 1") ;;
  h2-server)
    image="eclipse-temurin:25-jre"; plugin="h2"; port=9092
    if [ -n "$state" ]; then
      (cd "$root" && ./gradlew -q --daemon :drivers:live-tests:h2ServerJar)
    else
      (cd "$root" && ./gradlew -q --no-daemon :drivers:live-tests:h2ServerJar)
    fi
    args=(-v "$root/drivers/live-tests/build/h2-server/h2.jar:/h2.jar:ro" -e "JAVA_TOOL_OPTIONS=-Xmx1g")
    # -tcpAllowOthers perché docker inoltra la porta da un'altra interfaccia; -ifNotExists crea il database.
    command=(java -cp /h2.jar org.h2.tools.Server -tcp -tcpAllowOthers -tcpPort 9092 -ifNotExists -baseDir /data)
    # La password generata: alla prima connessione H2 crea il database con quell'utente e quella password.
    url="h2://ada@127.0.0.1:PORT/negozio"
    ready=(bash -c 'exec 3<>/dev/tcp/127.0.0.1/9092') ;;
  *)
    echo "motore sconosciuto: $engine" >&2
    exit 2 ;;
esac

if [ "$engine" = cockroachdb ]; then
  # Un nodo solo, senza TLS e senza password: è un container di prova che ascolta su 127.0.0.1.
  command=(start-single-node --insecure --cache=128MiB
    "--max-sql-memory=${DEER_LIVE_COCKROACHDB_SQL_MEMORY:-256MiB}")
fi

docker rm -f "$name" >/dev/null 2>&1 || true
trap cleanup EXIT
if [ -n "$state" ]; then trap 'exit 1' TERM INT HUP; fi
docker run -d --name "$name" -p "127.0.0.1::$port" "${args[@]}" "$image" "${command[@]}" >/dev/null
host_port="$(docker port "$name" "$port/tcp" | head -n 1 | sed 's/.*://')"

echo "Aspetto $engine ($image)…"
deadline=$((SECONDS + wait_seconds))
until docker exec "$name" "${ready[@]}" >/dev/null 2>&1; do
  if [ "$SECONDS" -ge "$deadline" ]; then
    echo "$engine non risponde dopo $wait_seconds secondi" >&2
    docker logs --tail 40 "$name" >&2 || true
    # La risposta dell'ultima prova dice perché: rifiutata, password, avvio a metà.
    echo "--- ultima prova di prontezza:" >&2
    docker exec "$name" "${ready[@]}" 2>&1 | tail -n 5 >&2 || true
    if [ "$engine" = clickhouse ]; then
      # ClickHouse, dopo l'avvio, scrive gli errori in un file e non su stdout.
      echo "--- clickhouse-server.err.log:" >&2
      docker exec "$name" tail -n 20 /var/log/clickhouse-server/clickhouse-server.err.log >&2 || true
    fi
    exit 1
  fi
  if [ -z "$(docker ps -q -f "name=^$name$")" ]; then
    echo "il container di $engine si è fermato" >&2
    docker logs --tail 40 "$name" >&2 || true
    exit 1
  fi
  sleep 3
done
if [ "$engine" = sqlserver ]; then
  # SQL Server parte solo se vede almeno 2 GB: il tetto si mette dopo l'avvio.
  # Il database delle prove è loro: in tempdb compaiono anche gli oggetti temporanei di altre sessioni e del server
  # Come tempdb non aspetta il disco a ogni conferma: si butta alla fine.
  docker exec "$name" sh -c 'SQLCMDPASSWORD="$MSSQL_SA_PASSWORD" exec /opt/mssql-tools18/bin/sqlcmd -C -S 127.0.0.1 -U sa -b -Q "EXEC sp_configure '"'"'show advanced options'"'"', 1; RECONFIGURE; EXEC sp_configure '"'"'max server memory (MB)'"'"', 1024; RECONFIGURE; CREATE DATABASE negozio; ALTER DATABASE negozio SET RECOVERY SIMPLE; ALTER DATABASE negozio SET DELAYED_DURABILITY = FORCED;"' >/dev/null
fi
if [ "$engine" = oracle ]; then
  # L'utente delle prove amministra il suo database usa e getta: crea utenti e legge le viste V$.
  docker exec -i "$name" sqlplus -s / as sysdba >/dev/null <<'SQL'
ALTER SESSION SET CONTAINER = FREEPDB1;
GRANT DBA TO ada;
GRANT SELECT ANY DICTIONARY TO ada;
SQL
fi
if [ -n "${DEER_LIVE_HYPOPG:-}" ]; then
  # hypopg prova un indice senza crearlo: il pacchetto sta nel repository di PostgreSQL che l'immagine ha già.
  docker exec "$name" sh -c 'apt-get update -qq && apt-get install -y -qq --no-install-recommends "postgresql-$PG_MAJOR-hypopg"' >/dev/null
fi
if [ "$engine" = clickhouse ]; then
  # Il tetto di memoria conta anche ciò che il server prende da solo: se le prove ricominciano a superarlo, si vede qui.
  echo "memoria di ClickHouse appena avviato:"
  docker exec "$name" clickhouse-client --query "SELECT metric, formatReadableSize(value) FROM system.asynchronous_metrics WHERE metric IN ('MemoryResident', 'MemoryCode', 'jemalloc.allocated', 'jemalloc.resident') ORDER BY metric" || true
fi
version="$(docker image inspect --format '{{index .RepoDigests 0}}' "$image" 2>/dev/null || echo "$image")"
echo "$engine risponde: $version"

export DEER_CLIENT_TEST_ENGINE="$plugin"
export DEER_CLIENT_TEST_ENGINE_LABEL="$engine"
export DEER_CLIENT_TEST_ENGINE_URL="${url/PORT/$host_port}"
export DEER_CLIENT_TEST_ENGINE_PASSWORD="$password"
cd "$root"
if [ -n "$state" ]; then
  deadline=$((SECONDS + 3600))
  while [ ! -f "$state/via" ]; do
    if [ "$SECONDS" -ge "$deadline" ]; then echo "Attesa della build scaduta" >&2; exit 1; fi
    sleep 0.2
  done
  ./gradlew :drivers:live-tests:serviceTest --daemon "$@"
elif [ "${1:-}" = "--" ]; then
  shift
  "$@"
else
  ./gradlew :drivers:live-tests:serviceTest --no-daemon "$@"
fi
