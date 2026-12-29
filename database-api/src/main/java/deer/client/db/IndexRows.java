package deer.client.db;

import java.sql.Connection;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Gli indici di una tabella dalle righe del catalogo, una per colonna: li usa
 * un plugin il cui server dà le parti di un indice e non il suo testo. Un
 * indice con sole colonne in ordine crescente resta senza corpo, così si
 * riscrive uguale in ogni motore (vedi {@link IndexDetail}).
 */
public final class IndexRows {
    private final DatabasePlugin plugin;
    private final Map<String, Row> rows = new LinkedHashMap<>();

    /** Per gli indici del motore di {@code plugin}, che ne scrive i nomi. */
    public IndexRows(DatabasePlugin plugin) {
        this.plugin = plugin;
    }

    /** Una lettura degli indici dal catalogo del motore. */
    @FunctionalInterface
    public interface Reader {
        /** Gli indici della tabella. */
        List<IndexDef> read() throws SQLException;
    }

    /**
     * Gli indici da {@code reader}; dal driver, senza dettagli, se il server
     * non ha quelle viste o quelle colonne: una versione vecchia, o un altro
     * database che parla la stessa lingua.
     */
    public static List<IndexDef> read(Connection connection, MetaNode table, Reader reader) throws SQLException {
        try {
            return reader.read();
        } catch (SQLException e) {
            if (e.getSQLState() == null || !e.getSQLState().startsWith("42")) {
                throw e;
            }
            return JdbcMetadata.indexes(connection.getMetaData(), table);
        }
    }

    /** L'indice con questo nome, nuovo alla prima riga che lo nomina. */
    public Row index(String name, boolean unique) {
        return rows.computeIfAbsent(name, n -> new Row(unique));
    }

    /** Gli indici, nell'ordine in cui sono arrivati. */
    public List<IndexDef> list() {
        List<IndexDef> out = new ArrayList<>();
        rows.forEach((name, r) -> out.add(new IndexDef(name, r.unique, r.columns, r.detail(), r.constraint)));
        return out;
    }

    /** Un indice mentre arrivano le sue righe. */
    public final class Row {
        private final boolean unique;
        private final List<String> columns = new ArrayList<>();
        private final List<String> written = new ArrayList<>();
        private final List<String> included = new ArrayList<>();
        private String dialect = plugin.id();
        private String kind = "";
        private String options = "";
        private String predicate = "";
        private boolean ordinary = true;
        private boolean known = true;
        private boolean constraint;

        private Row(boolean unique) {
            this.unique = unique;
        }

        /** Una colonna dell'indice, in ordine crescente o discendente. */
        public Row column(String name, boolean descending) {
            columns.add(name);
            written.add(plugin.quoteIdentifier(name) + (descending ? " DESC" : ""));
            ordinary &= !descending;
            return this;
        }

        /**
         * Una voce che non è una colonna sola.
         *
         * @param name come si nomina fra le colonne
         * @param sql come si scrive nell'istruzione
         */
        public Row expression(String name, String sql) {
            columns.add(name);
            written.add(sql);
            ordinary = false;
            return this;
        }

        /** Una colonna portata dall'indice senza farne parte ({@code INCLUDE}). */
        public Row include(String name) {
            included.add(plugin.quoteIdentifier(name));
            return this;
        }

        /** Le parole prima di {@code INDEX}. */
        public Row kind(String words) {
            kind = words;
            return this;
        }

        /** Le opzioni dopo le colonne, per esempio {@code INVISIBLE}. */
        public Row options(String words) {
            options = words;
            return this;
        }

        /** La condizione delle righe comprese; {@code null} se le comprende tutte. */
        public Row predicate(String sql) {
            predicate = sql == null ? "" : sql.strip();
            return this;
        }

        /** L'indice si può descrivere, ma le righe del catalogo non bastano a ricrearlo. */
        public Row notWritable() {
            dialect = "";
            return this;
        }

        /** Di questo indice non si può dire se è uguale a un altro, per esempio perché è disattivato. */
        public Row unknown() {
            known = false;
            return this;
        }

        /** Un vincolo si regge su questo indice, se {@code used}: vedi {@link IndexDef#constraint()}. */
        public Row constraint(boolean used) {
            constraint = used;
            return this;
        }

        private IndexDetail detail() {
            if (!known) {
                return null;
            }
            String body = ordinary && included.isEmpty() && options.isEmpty() ? ""
                    : "(" + String.join(", ", written) + ")"
                            + (included.isEmpty() ? "" : " INCLUDE (" + String.join(", ", included) + ")")
                            + (options.isEmpty() ? "" : " " + options);
            return new IndexDetail(dialect, kind, body, predicate);
        }
    }
}
