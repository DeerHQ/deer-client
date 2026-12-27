package deer.client.app.notebook;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;
import com.fasterxml.jackson.annotation.JsonPropertyOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Un notebook SQL: un titolo, le impostazioni e le celle nell'ordine. È il
 * contenuto di un file {@code .deernb} ({@link NotebookFile}): JSON leggibile,
 * con i campi sempre nello stesso ordine, perché un notebook sotto Git dia
 * differenze piccole e chiare.
 *
 * @param format versione del formato ({@link #FORMAT})
 * @param title il titolo
 * @param settings le impostazioni
 * @param cells le celle, nell'ordine
 */
@JsonPropertyOrder({"format", "title", "settings", "cells"})
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Notebook(int format, String title, Settings settings, List<Cell> cells) {
    /** La versione del formato scritta da questa versione dell'applicazione. */
    public static final int FORMAT = 1;
    /** Righe salvate per cella, se il file non dice altro. */
    public static final int DEFAULT_SAVED_ROWS = 100;
    /** Il massimo di righe salvate per cella che si può scegliere. */
    public static final int MAX_SAVED_ROWS = 10_000;
    /** Il nome di una cella, usato nelle variabili {@code ${nome.colonna}} e dai grafici. */
    public static final Pattern LABEL = Pattern.compile("[A-Za-z_][A-Za-z0-9_]*");

    public Notebook {
        title = title == null ? "" : title;
        settings = settings == null ? Settings.DEFAULT : settings;
        cells = cells == null ? List.of() : List.copyOf(cells);
    }

    /** Un notebook vuoto, con il titolo dato. */
    public static Notebook empty(String title) {
        return new Notebook(FORMAT, title, Settings.DEFAULT, List.of());
    }

    /** Le stesse celle senza i risultati: per la sessione, che non tiene dati. */
    public Notebook withoutResults() {
        return new Notebook(format, title, settings, cells.stream().map(c -> c.withResult(null)).toList());
    }

    /**
     * Le celle SQL senza un risultato prendono quello della stessa cella di
     * {@code saved}, se ha ancora lo stesso testo e la stessa connessione.
     */
    public Notebook withResultsOf(Notebook saved) {
        return new Notebook(format, title, settings, cells.stream().map(c -> c.result() != null ? c
                : saved.cells().stream().filter(s -> s.result() != null && s.id().equals(c.id())
                        && Objects.equals(s.text(), c.text()) && Objects.equals(s.connection(), c.connection()))
                        .findFirst().map(s -> c.withResult(s.result())).orElse(c)).toList());
    }

    /** La cella col nome dato (senza badare alle maiuscole), se c'è. */
    public java.util.Optional<Cell> cell(String label) {
        return cells.stream().filter(c -> c.label() != null && c.label().equalsIgnoreCase(label)).findFirst();
    }

    /**
     * Le impostazioni del notebook.
     *
     * @param savedRows righe salvate al massimo nel file per ogni cella SQL
     * @param continueOnError vero se «Esegui tutto» va avanti dopo una cella in errore
     */
    @JsonPropertyOrder({"savedRows", "continueOnError"})
    public record Settings(int savedRows, boolean continueOnError) {
        public static final Settings DEFAULT = new Settings(DEFAULT_SAVED_ROWS, false);

        public Settings {
            savedRows = Math.max(0, Math.min(MAX_SAVED_ROWS, savedRows));
        }
    }

    /** I tipi di cella. */
    public enum Kind {
        @JsonProperty("sql")
        SQL,
        @JsonProperty("markdown")
        MARKDOWN,
        @JsonProperty("chart")
        CHART
    }

    /**
     * Una cella.
     *
     * @param id identificativo stabile nel file
     * @param kind il tipo
     * @param label il nome della cella SQL, per le variabili e per i grafici; {@code null} per le altre
     * @param connection la connessione della cella SQL; {@code null} se non è scelta
     * @param text l'SQL o il testo Markdown; {@code null} per un grafico
     * @param chart il grafico; solo per le celle grafico
     * @param result l'ultimo risultato salvato; solo per le celle SQL eseguite
     */
    @JsonPropertyOrder({"id", "kind", "label", "connection", "text", "chart", "result"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Cell(String id, Kind kind, String label, ConnectionRef connection, String text, ChartSpec chart,
            Result result) {
        public Cell {
            kind = kind == null ? Kind.MARKDOWN : kind;
        }

        public Cell withText(String t) {
            return new Cell(id, kind, label, connection, t, chart, result);
        }

        public Cell withLabel(String l) {
            return new Cell(id, kind, l, connection, text, chart, result);
        }

        /** Un risultato appartiene solo alla connessione su cui è stata eseguita la cella. */
        public Cell withConnection(ConnectionRef c) {
            return new Cell(id, kind, label, c, text, chart, Objects.equals(connection, c) ? result : null);
        }

        public Cell withChart(ChartSpec c) {
            return new Cell(id, kind, label, connection, text, c, result);
        }

        public Cell withResult(Result r) {
            return new Cell(id, kind, label, connection, text, chart, r);
        }

        /** Vero se il risultato è di un testo diverso da quello di adesso; falso se non si sa. */
        public boolean outdated() {
            return result != null && result.outdatedFor(text);
        }
    }

    /**
     * La connessione di una cella: l'identificativo e, per chi apre il file
     * su un'altra macchina, il nome. Mai credenziali.
     */
    @JsonPropertyOrder({"id", "name"})
    public record ConnectionRef(String id, String name) {}

    /**
     * Un grafico sul risultato di una cella SQL.
     *
     * @param source il nome della cella SQL
     * @param type il tipo ({@code BAR}, {@code LINE}… come {@link deer.client.app.grid.ChartKind})
     * @param x la colonna dell'asse X
     * @param y le colonne dei valori
     * @param function l'aggregazione ({@link deer.client.db.Aggregation})
     */
    @JsonPropertyOrder({"source", "type", "x", "y", "function"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record ChartSpec(String source, String type, String x, List<String> y, String function) {
        public ChartSpec {
            y = y == null ? List.of() : List.copyOf(y);
        }
    }

    /**
     * Una colonna del risultato salvato.
     *
     * @param name l'etichetta
     * @param type il tipo del database
     * @param jdbcType il tipo JDBC ({@link java.sql.Types})
     */
    @JsonPropertyOrder({"name", "type", "jdbcType"})
    public record Column(String name, String type, int jdbcType) {}

    /**
     * L'ultimo risultato di una cella SQL, salvato nel file.
     *
     * @param ranAt quando è stata eseguita, ISO-8601 in UTC
     * @param rowCount righe lette
     * @param moreRows vero se il risultato aveva altre righe oltre quelle lette
     * @param updateCount righe toccate da un'istruzione che modifica; {@code null} per una query
     * @param error il messaggio d'errore, se la cella è fallita
     * @param columns le colonne
     * @param masked le colonne i cui valori sono mascherati nel file
     * @param rows le prime righe, come testo; {@code null} per {@code NULL}
     * @param sqlHash l'impronta del testo eseguito ({@link #hash}); {@code null} se il file non la dice
     */
    @JsonPropertyOrder({"ranAt", "sqlHash", "rowCount", "moreRows", "updateCount", "error", "columns", "masked", "rows"})
    @JsonInclude(JsonInclude.Include.NON_NULL)
    public record Result(String ranAt, long rowCount, boolean moreRows, Long updateCount, String error,
            List<Column> columns, List<String> masked, List<List<String>> rows, String sqlHash) {
        public Result {
            columns = columns == null ? List.of() : List.copyOf(columns);
            masked = masked == null || masked.isEmpty() ? null : List.copyOf(masked);
            rows = rows == null ? List.of() : rows.stream().map(r -> r == null ? List.<String>of()
                    : java.util.Collections.unmodifiableList(new ArrayList<>(r))).toList();
        }

        /** Un risultato di cui non si sa il testo eseguito. */
        public Result(String ranAt, long rowCount, boolean moreRows, Long updateCount, String error,
                List<Column> columns, List<String> masked, List<List<String>> rows) {
            this(ranAt, rowCount, moreRows, updateCount, error, columns, masked, rows, null);
        }

        /** Lo stesso risultato, con l'impronta del testo che lo ha prodotto. */
        public Result ranBy(String text) {
            return new Result(ranAt, rowCount, moreRows, updateCount, error, columns, masked, rows, hash(text));
        }

        /** Lo stesso risultato con al più {@code limit} righe; il conteggio resta quello di quando è stato letto. */
        public Result limited(int limit) {
            return rows.size() <= limit ? this : new Result(ranAt, rowCount, moreRows, updateCount, error, columns,
                    masked, rows.subList(0, Math.max(0, limit)), sqlHash);
        }

        /** Vero se è il risultato di un testo diverso da {@code text}; falso se non si sa. */
        public boolean outdatedFor(String text) {
            return sqlHash != null && !sqlHash.equals(hash(text));
        }

        /** L'impronta di un testo SQL, senza gli spazi ai bordi: 16 cifre bastano a dire se è cambiato. */
        static String hash(String text) {
            try {
                byte[] digest = MessageDigest.getInstance("SHA-256")
                        .digest((text == null ? "" : text.strip()).getBytes(StandardCharsets.UTF_8));
                return HexFormat.of().formatHex(digest, 0, 8);
            } catch (NoSuchAlgorithmException e) {
                throw new IllegalStateException(e);
            }
        }

        /** Vero se nel file ci sono meno righe di quelle lette. */
        public boolean truncated() {
            return moreRows || rows.size() < rowCount;
        }

        /** Vero se la colonna è mascherata nel file. */
        public boolean isMasked(String column) {
            return masked != null && masked.stream().anyMatch(m -> m.equalsIgnoreCase(column));
        }
    }

    /**
     * Un nome libero per una cella SQL: {@code q1}, {@code q2}…
     *
     * @param taken i nomi già usati
     */
    public static String freeLabel(java.util.Collection<String> taken) {
        Set<String> lower = new HashSet<>();
        taken.forEach(t -> {
            if (t != null) {
                lower.add(t.toLowerCase(Locale.ROOT));
            }
        });
        for (int i = 1;; i++) {
            if (!lower.contains("q" + i)) {
                return "q" + i;
            }
        }
    }
}
