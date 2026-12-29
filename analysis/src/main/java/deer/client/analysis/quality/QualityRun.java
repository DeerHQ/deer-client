package deer.client.analysis.quality;

import java.util.List;
import java.util.Optional;

/**
 * Un'esecuzione di un insieme di regole, con l'esito di ogni regola. Nella
 * storia finiscono solo conteggi e messaggi: mai i valori letti dal database.
 *
 * @param id identificatore dell'esecuzione
 * @param ruleSet il nome dell'insieme
 * @param connectionId la connessione controllata
 * @param trigger {@code manuale}, {@code pianificata} o {@code cli}
 * @param startedMillis l'inizio, in millisecondi dal 1970
 * @param endedMillis la fine
 * @param results un esito per ogni regola attiva, nell'ordine dell'insieme
 */
public record QualityRun(String id, String ruleSet, String connectionId, String trigger, long startedMillis,
        long endedMillis, List<Result> results) {
    /** L'esito di una regola o di un'esecuzione. */
    public enum Status {
        /** Nessuna violazione. */
        OK,
        /** I dati violano la regola. */
        VIOLATED,
        /** La regola non si è potuta controllare: rifiutata, tabella mancante, connessione caduta. */
        ERROR
    }

    /**
     * L'esito di una regola.
     *
     * @param ruleId l'id della regola
     * @param rule il nome mostrato
     * @param status l'esito
     * @param violations quante violazioni: righe, valori ripetuti o valori diversi che non corrispondono
     * @param message che cosa si è trovato, o l'errore
     * @param millis quanto è durato il controllo
     * @param definition l'impronta della regola controllata ({@link QualityRule#definition()}); {@code null}
     *         nelle esecuzioni salvate prima che ci fosse
     */
    public record Result(String ruleId, String rule, Status status, long violations, String message, long millis,
            String definition) {
        /** Un esito che non è di una regola, come una connessione che non si apre. */
        public Result(String ruleId, String rule, Status status, long violations, String message, long millis) {
            this(ruleId, rule, status, violations, message, millis, null);
        }
    }

    /** Copia l'elenco degli esiti. */
    public QualityRun {
        results = results == null ? List.of() : List.copyOf(results);
    }

    /**
     * L'ultimo controllo della regola nello stesso insieme e sulla stessa connessione. L'esito vale se il
     * controllo riguarda la definizione attuale: id e nome si possono riusare.
     *
     * @param runs le esecuzioni, dalla più recente
     */
    public static Optional<Result> lastOutcome(List<QualityRun> runs, QualityRuleSet set, QualityRule rule) {
        return runs.stream().filter(r -> set.name().equals(r.ruleSet()) && set.connectionId().equals(r.connectionId()))
                .flatMap(run -> run.results().stream())
                .filter(result -> rule.id().equals(result.ruleId()))
                .findFirst().filter(result -> rule.definition().equals(result.definition()));
    }

    /** L'esito complessivo: errore se una regola non si è potuta controllare, poi violata, poi a posto. */
    public Status status() {
        if (results.stream().anyMatch(r -> r.status() == Status.ERROR)) {
            return Status.ERROR;
        }
        return results.stream().anyMatch(r -> r.status() == Status.VIOLATED) ? Status.VIOLATED : Status.OK;
    }

    /** Gli esiti che non sono a posto. */
    public List<Result> problems() {
        return results.stream().filter(r -> r.status() != Status.OK).toList();
    }

    /** Una riga per ogni regola non a posto, per una notifica o un log. */
    public String summary() {
        StringBuilder sb = new StringBuilder();
        for (Result r : problems()) {
            sb.append(sb.isEmpty() ? "" : "\n").append(r.rule()).append(": ").append(r.message());
        }
        return sb.toString();
    }
}
