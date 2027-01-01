package deer.client.db.admin;

import java.time.Instant;
import java.util.List;
import java.util.Set;

/**
 * La storia delle query che il server conserva. Il plugin dichiara se c'è,
 * quali metriche dà e scrive le query che la leggono e le istruzioni che la
 * regolano; tutti i tempi sono in UTC.
 *
 * <p>Le metriche che una versione non ha non compaiono in
 * {@link Status#metrics()}: non si leggono e non valgono zero.
 */
public interface ServerQueryHistory {
    /** Che cosa si misura. I tempi sono in millisecondi, la memoria in KB, letture e scritture in pagine. */
    enum Metric { DURATION, CPU, LOGICAL_READS, LOGICAL_WRITES, MEMORY, EXECUTIONS }

    /** Come si riassume una metrica nel periodo. */
    enum Stat { TOTAL, AVERAGE, MAXIMUM }

    /** Se il server sta raccogliendo. */
    enum State { OFF, READ_ONLY, READ_WRITE, ERROR }

    /** Perché la raccolta è in sola lettura. */
    enum ReadOnlyReason {
        DATABASE_READ_ONLY(1), SINGLE_USER(2), EMERGENCY(4), SECONDARY_REPLICA(8), SIZE_LIMIT(65536),
        STATEMENT_MEMORY(131072), PENDING_MEMORY(262144), DATABASE_SIZE_LIMIT(524288);

        private final int bit;

        ReadOnlyReason(int bit) {
            this.bit = bit;
        }

        /** I motivi scritti in un campo a bit. */
        public static List<ReadOnlyReason> of(int bits) {
            return java.util.Arrays.stream(values()).filter(r -> (bits & r.bit) != 0).toList();
        }
    }

    /** Un intervallo di tempo. */
    record Period(Instant from, Instant to) {
        /** Controlla l'ordine. */
        public Period {
            if (!from.isBefore(to)) {
                throw new IllegalArgumentException("Periodo vuoto.");
            }
        }
    }

    /**
     * Come si regola la raccolta.
     *
     * @param enabled falso per spegnerla
     * @param readWrite falso per tenerla in sola lettura
     * @param captureMode {@code ALL}, {@code AUTO}, {@code NONE} o {@code CUSTOM}
     * @param waits se raccogliere le attese
     * @param capturePolicy le quattro soglie di {@code CUSTOM}: esecuzioni, ms di compilazione,
     *     ms di esecuzione e ore di validità
     */
    record Settings(boolean enabled, boolean readWrite, String captureMode, int maxStorageMb, int flushSeconds,
            int intervalMinutes, int retentionDays, boolean waits, List<Integer> capturePolicy) {
        /** Copia le soglie. */
        public Settings {
            capturePolicy = capturePolicy == null ? List.of(30, 1000, 100, 24) : List.copyOf(capturePolicy);
        }
    }

    /**
     * Lo stato letto dal server.
     *
     * @param first inizio del primo intervallo raccolto, o {@code null}
     * @param last fine dell'ultimo, o {@code null}
     * @param version la versione maggiore del server
     */
    record Status(State actual, State desired, int readOnlyBits, long usedMb, long maxMb, String captureMode,
            int flushSeconds, int intervalMinutes, int retentionDays, Instant first, Instant last, int version) {}

    /** Una query di una riga sola sullo stato; si legge con {@link #status(List)}. */
    String statusSql();

    /** Lo stato dalla riga di {@link #statusSql()}. */
    Status status(List<String> row);

    /** Le metriche che questa versione raccoglie. */
    Set<Metric> metrics(Status status);

    /** Vero se la versione raccoglie le attese per query. */
    boolean waits(Status status);

    /** Vero se la versione ha i criteri di cattura personalizzati. */
    boolean customCapture(Status status);

    /**
     * La classifica: identificativo, testo, esecuzioni, valore della metrica,
     * durata media in ms, scarto della durata in ms, numero di piani.
     *
     * @param search testo o identificativo cercato, vuoto per tutte
     * @param onlyVariable solo le query dai tempi molto variabili
     * @param only solo questi identificativi; {@code null} per tutte
     */
    String topSql(Metric metric, Stat stat, Period period, String search, boolean onlyVariable, Set<Long> only,
            int limit);

    /**
     * Il consumo del database, una riga per intervallo raccolto: inizio e fine
     * in secondi dal 1970 e totale della metrica.
     */
    String consumptionSql(Metric metric, Period period);

    /**
     * L'andamento di una query: inizio dell'intervallo in secondi, piano,
     * esecuzioni, media e totale della metrica.
     */
    String trendSql(long queryId, Metric metric, Period period);

    /**
     * I piani di una query: identificativo, primo e ultimo uso in secondi,
     * esecuzioni, durata media e CPU media in ms, piano forzato (0 o 1) e testo del piano.
     */
    String plansSql(long queryId, Period period);

    /** Un piano in forma leggibile, un operatore per riga, da confrontare con un altro. */
    String readablePlan(String plan);

    /** Le attese nel tempo: inizio dell'intervallo in secondi, categoria, millisecondi. */
    String waitsSql(Period period);

    /** Le query che causano una categoria di attesa: identificativo, testo, millisecondi. */
    String waitQueriesSql(String category, Period period, int limit);

    /** Le istruzioni che accendono, regolano o spengono la raccolta. */
    List<AdminStatement> configure(Settings settings, Status current);

    /** Le istruzioni che svuotano la storia. */
    List<AdminStatement> clear();
}
