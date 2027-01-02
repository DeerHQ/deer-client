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
        WAIT,
        /** Dà un valore a una variabile: {@code taskName} è il nome, il valore un testo o la prima cella di una query. */
        SET,
        /** Importa il file in una tabella ({@code taskName}, come {@code schema.tabella}). */
        IMPORT,
        /** Avvia un programma scelto dall'utente ({@code file}), senza shell; {@code sql}: un argomento per riga. */
        PROGRAM,
        /** Comprime la cartella {@code file} nel file ZIP {@code taskName}. */
        ZIP,
        /**
         * Esegue il report {@code file} su una connessione e lo scrive in {@code taskName}; {@code sql}: un
         * parametro {@code nome=valore} per riga.
         */
        REPORT,
        /** Invia i file ({@code file}, separati da {@code ;}) alla destinazione {@code taskName}; {@code sql}: oggetto. */
        SEND,
        /**
         * Scrive in {@code file} lo script che porta lo schema di {@code taskName} (id di connessione) come
         * quello della connessione; {@code sql}: schema sorgente e di destinazione, uno per riga.
         */
        SCHEMA_COMPARE,
        /** Come sopra per i dati delle tabelle; la terza riga di {@code sql} sono i nomi, vuota per tutte. */
        DATA_COMPARE,
        /** Scrive in {@code file} la documentazione dello schema ({@code sql}, vuoto per il corrente). */
        DOCUMENT,
        /** Scrive in {@code file} il rapporto del controllo di salute del server. */
        HEALTH,
        /** Analizza il codice di {@code file} (file o cartella) e scrive il rapporto in {@code taskName}. */
        ANALYZE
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
     * @param condition quando eseguire il passo ({@link StepFlow#holds}); vuoto per sempre
     * @param forEach su che cosa ripeterlo, con {@code ${item}} nei campi; vuoto per una volta sola
     */
    public record Step(Kind kind, String taskName, String connectionId, String file, String sql, String format,
            int seconds, boolean continueOnFailure, String condition, String forEach) {
        /** Un passo senza condizione e senza ripetizione. */
        public Step(Kind kind, String taskName, String connectionId, String file, String sql, String format,
                int seconds, boolean continueOnFailure) {
            this(kind, taskName, connectionId, file, sql, format, seconds, continueOnFailure, "", "");
        }

        /** Lo stesso passo con condizione e ripetizione. */
        public Step withFlow(String when, String over) {
            return new Step(kind, taskName, connectionId, file, sql, format, seconds, continueOnFailure, when, over);
        }

        /** Normalizza i campi. */
        public Step {
            Objects.requireNonNull(kind, "kind");
            taskName = taskName == null ? "" : taskName;
            connectionId = connectionId == null ? "" : connectionId;
            file = file == null ? "" : file;
            sql = sql == null ? "" : sql;
            format = format == null ? "" : format;
            seconds = Math.max(0, seconds);
            condition = condition == null ? "" : condition;
            forEach = forEach == null ? "" : forEach;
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
