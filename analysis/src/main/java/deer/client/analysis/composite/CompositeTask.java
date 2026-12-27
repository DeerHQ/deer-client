package deer.client.analysis.composite;

import java.util.List;
import java.util.Objects;

/**
 * Un'attività composta: passi in ordine, ognuno con la scelta di fermarsi
 * o continuare se fallisce. Non contiene mai segreti: le connessioni si
 * nominano per id.
 *
 * @param name il nome, unico
 * @param steps i passi
 */
public record CompositeTask(String name, List<Step> steps) {
    /** Che cosa fa un passo. */
    public enum Kind {
        /** Esegue uno script SQL da un file su una connessione. */
        SCRIPT,
        /** Esegue un'attività salvata di export. */
        EXPORT,
        /** Esporta il risultato di una query in un file. */
        QUERY_EXPORT,
        /** Esegue un'attività salvata di copia tra database. */
        TRANSFER,
        /** Aspetta qualche secondo. */
        WAIT
    }

    /**
     * Un passo.
     *
     * @param kind che cosa fa
     * @param taskName l'attività salvata, per export e copia
     * @param connectionId la connessione, per script ed export di una query
     * @param file lo script da eseguire, o il file in cui esportare la query
     * @param sql la query da esportare
     * @param format il formato dell'export della query ({@code CSV}, {@code JSON}…), vuoto per dedurlo dal file
     * @param seconds i secondi d'attesa
     * @param continueOnFailure vero per passare al passo successivo anche se questo fallisce
     */
    public record Step(Kind kind, String taskName, String connectionId, String file, String sql, String format,
            int seconds, boolean continueOnFailure) {
        /** Normalizza i campi. */
        public Step {
            Objects.requireNonNull(kind, "kind");
            taskName = taskName == null ? "" : taskName;
            connectionId = connectionId == null ? "" : connectionId;
            file = file == null ? "" : file;
            sql = sql == null ? "" : sql;
            format = format == null ? "" : format;
            seconds = Math.max(0, seconds);
        }

        /** Un passo che esegue uno script. */
        public static Step script(String connectionId, String file, boolean continueOnFailure) {
            return new Step(Kind.SCRIPT, "", connectionId, file, "", "", 0, continueOnFailure);
        }

        /** Un passo che esegue un'attività salvata di export. */
        public static Step export(String taskName, boolean continueOnFailure) {
            return new Step(Kind.EXPORT, taskName, "", "", "", "", 0, continueOnFailure);
        }

        /** Un passo che esporta il risultato di una query. */
        public static Step queryExport(String connectionId, String sql, String file, boolean continueOnFailure) {
            return new Step(Kind.QUERY_EXPORT, "", connectionId, file, sql, "", 0, continueOnFailure);
        }

        /** Un passo che esegue un'attività salvata di copia. */
        public static Step transfer(String taskName, boolean continueOnFailure) {
            return new Step(Kind.TRANSFER, taskName, "", "", "", "", 0, continueOnFailure);
        }

        /** Un passo d'attesa. */
        public static Step waitFor(int seconds) {
            return new Step(Kind.WAIT, "", "", "", "", "", seconds, true);
        }
    }

    /** Copia i passi. */
    public CompositeTask {
        Objects.requireNonNull(name, "name");
        steps = steps == null ? List.of() : List.copyOf(steps);
    }
}
