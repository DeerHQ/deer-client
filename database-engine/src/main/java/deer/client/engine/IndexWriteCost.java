package deer.client.engine;

import deer.client.db.JdbcNames;
import deer.client.db.MetaNode;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;

/**
 * Quanto un indice in più costa a ogni riga scritta: una stima dalle larghezze dichiarate delle colonne e
 * dalla profondità che avrebbe l'albero, senza creare niente.
 *
 * <pre>
 * voce    = larghezza delle colonne + 12 (puntatore e intestazione)
 * voci    = pagina × 0,9 / voce
 * livelli = 1, più uno ogni volta che le pagine del livello sotto sono più di una
 * lette   = livelli          scritte = 1 + 2 / voci          spazio = voce / 0,7
 * </pre>
 */
public final class IndexWriteCost {
    private static final int ENTRY_OVERHEAD = 12;
    /** Per una colonna di cui il driver non dice niente. */
    private static final int UNKNOWN_WIDTH = 16;

    private IndexWriteCost() {}

    /** Una colonna della chiave, come la descrive il driver. */
    public record Column(int type, String typeName, int size) {}

    /**
     * @param keyBytes la somma delle larghezze delle colonne
     * @param entryBytes una voce dell'indice
     * @param perPage le voci in una pagina
     * @param levels i livelli dell'albero, e le pagine lette per scrivere una riga
     * @param pagesWritten le pagine scritte in media per riga
     * @param bytesAdded lo spazio aggiunto in media per riga, con le pagine riempite al 70%
     */
    public record Cost(int keyBytes, int entryBytes, int pageBytes, int perPage, int levels, double pagesWritten,
            long bytesAdded) {}

    public static Cost estimate(long rows, List<Column> columns, int pageBytes) {
        int key = columns.stream().mapToInt(IndexWriteCost::width).sum();
        int entry = key + ENTRY_OVERHEAD;
        // Almeno due voci per pagina, o l'albero non finirebbe di crescere.
        int perPage = Math.max(2, (int) (pageBytes * 0.9 / entry));
        int levels = 1;
        for (long pages = (Math.max(0, rows) + perPage - 1) / perPage; pages > 1;
                pages = (pages + perPage - 1) / perPage) {
            levels++;
        }
        return new Cost(key, entry, pageBytes, perPage, levels, 1 + 2.0 / perPage, Math.round(entry / 0.7));
    }

    /** I byte di un valore: pieni per i tipi fissi, metà del massimo per quelli variabili. */
    static int width(Column c) {
        boolean national = c.typeName() != null && c.typeName().toUpperCase(java.util.Locale.ROOT).startsWith("N");
        int size = Math.max(0, c.size());
        return switch (c.type()) {
            case Types.BOOLEAN, Types.BIT, Types.TINYINT -> 1;
            case Types.SMALLINT -> 2;
            case Types.INTEGER, Types.REAL, Types.DATE -> 4;
            case Types.BIGINT, Types.DOUBLE, Types.FLOAT, Types.TIME, Types.TIMESTAMP,
                    Types.TIMESTAMP_WITH_TIMEZONE -> 8;
            case Types.NUMERIC, Types.DECIMAL -> size == 0 || size > 38 ? UNKNOWN_WIDTH : size / 2 + 1;
            case Types.CHAR, Types.NCHAR, Types.BINARY ->
                    (int) Math.min(8000, (long) size * (c.type() == Types.NCHAR || national ? 2 : 1));
            case Types.VARCHAR, Types.NVARCHAR, Types.VARBINARY -> size == 0 || size > 8000 ? 64
                    : Math.max(1, c.type() == Types.NVARCHAR || national ? size : size / 2) + 2;
            default -> UNKNOWN_WIDTH;
        };
    }

    /** Le colonne della chiave, nell'ordine dato; di quella che il driver non trova si assume la misura. */
    public static List<Column> columns(Connection connection, MetaNode table, List<String> names)
            throws SQLException {
        var md = connection.getMetaData();
        Column[] found = new Column[names.size()];
        try (ResultSet rs = md.getColumns(table.catalog(), JdbcNames.pattern(table.schema()),
                JdbcNames.pattern(table.name()), "%")) {
            while (rs.next()) {
                String name = rs.getString("COLUMN_NAME");
                Column column = new Column(rs.getInt("DATA_TYPE"), rs.getString("TYPE_NAME"),
                        rs.getInt("COLUMN_SIZE"));
                for (int i = 0; i < found.length; i++) {
                    if (names.get(i).equalsIgnoreCase(name)) {
                        found[i] = column;
                    }
                }
            }
        }
        List<Column> out = new ArrayList<>();
        for (Column c : found) {
            out.add(c != null ? c : new Column(Types.OTHER, "", 0));
        }
        return out;
    }
}
