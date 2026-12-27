package deer.client.driver.live;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.driver.live.SyntheticData.Column;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.function.Function;

/**
 * Scrive i dati sintetici in un database con le classi dell'applicazione:
 * la tabella con {@code CREATE TABLE}, le righe con
 * {@link DatabaseSession#insertBatch}, la stessa strada dell'importazione.
 */
final class SyntheticLoader {
    /** Righe per batch dell'inserimento. */
    static final int BATCH = 1_000;

    private final DatabaseSession session;
    private final SyntheticTypes types;
    private final Function<String, MetaNode> node;
    private final long seed;

    /** Il risultato del caricamento di una tabella. */
    record Loaded(String table, long rows, long millis, String checksum) {}

    SyntheticLoader(DatabaseSession session, SyntheticTypes types, Function<String, MetaNode> node, long seed) {
        this.session = session;
        this.types = types;
        this.node = node;
        this.seed = seed;
    }

    /** Il nodo di una tabella senza catalogo né schema, per i motori che non li usano. */
    static MetaNode plain(String name) {
        return new MetaNode(MetaKind.TABLE, name, null, null, null, null, "", false);
    }

    /** Il nome della tabella a tipi misti di {@code rows} righe: {@code dc_dati_1m}. */
    static String mixedName(long rows) {
        return "dc_dati_" + label(rows);
    }

    static String label(long rows) {
        if (rows % 1_000_000 == 0) {
            return rows / 1_000_000 + "m";
        }
        if (rows % 1_000 == 0) {
            return rows / 1_000 + "k";
        }
        return Long.toString(rows);
    }

    /** Ricrea la tabella a tipi misti con {@code rows} righe. */
    Loaded mixed(long rows) {
        return table(mixedName(rows), SyntheticData.mixedColumns(), rows, true);
    }

    /** Ricrea una tabella larga di {@code width} colonne con {@code rows} righe. */
    Loaded wide(int width, long rows) {
        return table("dc_larga_" + width, SyntheticData.wideColumns(width), rows, true);
    }

    /**
     * Come {@link #wide}, con istruzioni {@code INSERT … VALUES} scritte per
     * intero invece dei parametri del driver: per i motori che non importano
     * a blocchi. {@code batch} righe per istruzione.
     */
    Loaded wideWithLiterals(int width, long rows, int batch) {
        String name = "dc_larga_" + width;
        List<Column> columns = SyntheticData.wideColumns(width);
        long start = System.nanoTime();
        session.execute("DROP TABLE IF EXISTS " + quote(name), ExecutionOptions.DEFAULT.confirm()).join();
        execute(createTable(name, columns, false));
        for (long first = 1; first <= rows; first += batch) {
            StringBuilder sql = new StringBuilder("INSERT INTO ").append(quote(name)).append(" VALUES ");
            for (long r = first; r < Math.min(first + batch, rows + 1); r++) {
                sql.append(r == first ? "(" : ", (");
                List<Object> row = SyntheticData.row(seed, r, columns);
                for (int c = 0; c < row.size(); c++) {
                    sql.append(c == 0 ? "" : ", ").append(SyntheticTypes.literal(row.get(c)));
                }
                sql.append(')');
            }
            execute(sql.toString());
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        return new Loaded(name, rows, millis, SyntheticData.checksum(seed, columns, rows));
    }

    /**
     * Crea {@code tables} tabelle vuote {@code dc_schema_00001…} (con una riga
     * ciascuna se {@code oneRow}). Quelle che esistono già si lasciano: così
     * uno schema grande si completa a più riprese.
     */
    Loaded schema(int tables, boolean oneRow) {
        long start = System.nanoTime();
        List<Column> columns = SyntheticData.schemaColumns();
        for (int i = 1; i <= tables; i++) {
            String name = String.format(Locale.ROOT, "dc_schema_%05d", i);
            execute(createTable(name, columns, true));
            if (oneRow) {
                insert(name, columns, 1);
            }
        }
        return new Loaded("dc_schema_*", tables, (System.nanoTime() - start) / 1_000_000, "");
    }

    private Loaded table(String name, List<Column> columns, long rows, boolean drop) {
        long start = System.nanoTime();
        if (drop) {
            // Solo le tabelle del generatore, tutte con il prefisso dc_: la conferma è data qui.
            session.execute("DROP TABLE IF EXISTS " + quote(name), ExecutionOptions.DEFAULT.confirm()).join();
        }
        execute(createTable(name, columns, false));
        long written = insert(name, columns, rows);
        if (written != rows) {
            throw new IllegalStateException(name + ": scritte " + written + " righe invece di " + rows);
        }
        long millis = (System.nanoTime() - start) / 1_000_000;
        return new Loaded(name, rows, millis, SyntheticData.checksum(seed, columns, rows));
    }

    private long insert(String name, List<Column> columns, long rows) {
        List<String> names = columns.stream().map(Column::name).toList();
        return session.insertBatch(node.apply(name), names, new Rows(columns, rows), BATCH,
                ExecutionOptions.DEFAULT).join();
    }

    private String createTable(String name, List<Column> columns, boolean ifMissing) {
        List<String> parts = new ArrayList<>();
        for (Column c : columns) {
            parts.add(quote(c.name()) + " " + types.sql(c.type()));
        }
        return "CREATE TABLE " + (ifMissing ? "IF NOT EXISTS " : "") + quote(name) + " ("
                + String.join(", ", parts) + ")" + types.tableSuffix();
    }

    private String quote(String identifier) {
        return session.plugin().quoteIdentifier(identifier);
    }

    private void execute(String sql) {
        session.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    /** Le righe generate una alla volta: nessuna tabella intera in memoria. */
    private final class Rows implements Iterator<List<Object>> {
        private final List<Column> columns;
        private final long rows;
        private long next = 1;

        Rows(List<Column> columns, long rows) {
            this.columns = columns;
            this.rows = rows;
        }

        @Override
        public boolean hasNext() {
            return next <= rows;
        }

        @Override
        public List<Object> next() {
            if (!hasNext()) {
                throw new NoSuchElementException();
            }
            List<Object> row = SyntheticData.row(seed, next++, columns);
            for (int i = 0; i < row.size(); i++) {
                row.set(i, types.bindable(columns.get(i).type(), row.get(i)));
            }
            return row;
        }
    }
}
