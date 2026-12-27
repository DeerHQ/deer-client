package deer.client.ai;

import java.util.List;
import java.util.Map;

/**
 * I metadati che l'utente ha scelto di mandare: solo le tabelle spuntate,
 * e le righe di esempio solo se ha dato il consenso per questa richiesta.
 *
 * @param dialect il nome del dialetto SQL, come lo dà il plugin del database
 * @param tables le tabelle scelte
 * @param samples righe di esempio per tabella (chiave: {@link Table#qualifiedName()}); si mandano
 *     solo con {@code includeRows}
 * @param includeRows il consenso, valido per una richiesta, a mandare righe di dati
 */
public record SchemaContext(String dialect, List<Table> tables, Map<String, Rows> samples, boolean includeRows) {

    /** Copia le liste. */
    public SchemaContext {
        dialect = dialect == null || dialect.isBlank() ? "SQL" : dialect.strip();
        tables = List.copyOf(tables);
        samples = Map.copyOf(samples);
    }

    /** Lo stesso contesto senza righe di dati. */
    public SchemaContext withoutRows() {
        return new SchemaContext(dialect, tables, Map.of(), false);
    }

    /**
     * Una tabella o vista.
     *
     * @param schema lo schema, o {@code null}
     * @param name il nome
     * @param view vero per una vista
     * @param columns le colonne in ordine
     * @param primaryKey le colonne della chiave primaria
     * @param foreignKeys le chiavi esterne
     * @param note la nota scritta sulla tabella nel progetto, vuota se non c'è
     */
    public record Table(String schema, String name, boolean view, List<Column> columns, List<String> primaryKey,
            List<ForeignKey> foreignKeys, String note) {

        /** Senza nota. */
        public Table(String schema, String name, boolean view, List<Column> columns, List<String> primaryKey,
                List<ForeignKey> foreignKeys) {
            this(schema, name, view, columns, primaryKey, foreignKeys, "");
        }

        /** Copia le liste. */
        public Table {
            columns = List.copyOf(columns);
            primaryKey = List.copyOf(primaryKey);
            foreignKeys = List.copyOf(foreignKeys);
            note = note == null ? "" : note.strip();
        }

        /** Il nome con lo schema, se c'è. */
        public String qualifiedName() {
            return schema == null || schema.isEmpty() ? name : schema + "." + name;
        }
    }

    /**
     * Una colonna.
     *
     * @param name il nome
     * @param type il tipo come lo chiama il database
     * @param nullable vero se accetta {@code NULL}
     * @param note la nota scritta sulla colonna nel progetto, vuota se non c'è
     */
    public record Column(String name, String type, boolean nullable, String note) {
        /** Senza nota. */
        public Column(String name, String type, boolean nullable) {
            this(name, type, nullable, "");
        }

        /** La nota mai {@code null}. */
        public Column {
            note = note == null ? "" : note.strip();
        }
    }

    /**
     * Una chiave esterna.
     *
     * @param columns le colonne della tabella
     * @param refTable la tabella puntata, con lo schema se c'è
     * @param refColumns le colonne puntate
     */
    public record ForeignKey(List<String> columns, String refTable, List<String> refColumns) {
        /** Copia le liste. */
        public ForeignKey {
            columns = List.copyOf(columns);
            refColumns = List.copyOf(refColumns);
        }
    }

    /**
     * Alcune righe di una tabella, come testo.
     *
     * @param columns i nomi delle colonne
     * @param rows le righe; {@code null} per NULL
     */
    public record Rows(List<String> columns, List<List<String>> rows) {
        /** Copia le liste. */
        public Rows {
            columns = List.copyOf(columns);
            rows = rows.stream().map(r -> java.util.Collections.unmodifiableList(new java.util.ArrayList<>(r)))
                    .toList();
        }
    }
}
