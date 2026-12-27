package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.BoundStatement;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ValueFormatter;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Testi e binari grandi letti come li legge la scheda Dati di una tabella con
 * chiave: la pagina con {@link ExecutionOptions#lazyLobs()}, poi il
 * valore riletto per chiave sulla connessione dei metadati. Dove il driver
 * dà un localizzatore la pagina porta un segnaposto con la dimensione, e il
 * contenuto arriva alla rilettura; dove il driver ha già il valore nella riga
 * arriva subito. In tutti e due i casi il contenuto dev'essere quello scritto,
 * fino a {@link ValueFormatter#LOB_PREVIEW}.
 */
@Tag(LiveEngine.TAG)
class LiveLobTest {
    private static final String TABLE = "dc_lob";
    private static final ExecutionOptions LAZY = new ExecutionOptions(100, 2, false).withLazyLobs(true);
    private static final int LONG_TEXT = 100_000;
    private static final int LONG_BYTES = 200_000;
    private static final int MEDIUM = 5_000;

    /** I tipi per il testo e per il binario lunghi, con il nome che hanno su ogni motore: una coppia per prova. */
    private static List<String[]> types(String engine) {
        return switch (engine) {
            case "postgresql", "cockroachdb" -> List.<String[]>of(new String[] {"TEXT", "BYTEA"});
            case "mysql", "mariadb" -> List.<String[]>of(new String[] {"LONGTEXT", "LONGBLOB"});
            case "sqlserver" -> List.of(new String[] {"VARCHAR(MAX)", "VARBINARY(MAX)"},
                    new String[] {"NVARCHAR(MAX)", "IMAGE"});
            case "oracle" -> List.of(new String[] {"CLOB", "BLOB"}, new String[] {"NCLOB", "BLOB"});
            // Trino non ha CLOB né BLOB: il testo lungo è VARCHAR senza lunghezza, il binario VARBINARY.
            case "trino" -> List.<String[]>of(new String[] {"VARCHAR", "VARBINARY"});
            // ClickHouse ha solo String, per testo e byte; Nullable perché la riga 3 è NULL.
            case "clickhouse" -> List.<String[]>of(new String[] {"Nullable(String)", "Nullable(String)"});
            default -> List.<String[]>of(new String[] {"CLOB", "BLOB"});
        };
    }

    /** Un testo con una lettera accentata in testa: caratteri e byte non coincidono. */
    private static String text(char letter, int length) {
        return "è" + String.valueOf(letter).repeat(length - 1);
    }

    private static byte[] bytes(int length) {
        byte[] out = new byte[length];
        for (int i = 0; i < length; i++) {
            out[i] = (byte) (i * 31 + 7);
        }
        return out;
    }

    @Test
    void testiEBinariGrandiSiLeggonoInteriConLaPaginaOSuRichiesta() throws Exception {
        LiveEngine engine = LiveEngine.require();
        for (String[] types : types(engine.id())) {
            readsWholeValues(engine, types);
        }
    }

    private static void readsWholeValues(LiveEngine engine, String[] types) throws Exception {
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            s.execute(engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY, \"nota\" " + types[0]
                    + ", \"allegato\" " + types[1] + ")"), ExecutionOptions.DEFAULT).join();
            try {
                insert(engine, s, List.of(List.of(1, "breve", new byte[] {1, 2}),
                        List.of(2, text('a', LONG_TEXT), bytes(LONG_BYTES)),
                        List.of(4, text('c', MEDIUM), bytes(MEDIUM))));
                s.execute("INSERT INTO \"" + TABLE + "\" (\"id\", \"nota\", \"allegato\") VALUES (3, NULL, NULL)",
                        ExecutionOptions.DEFAULT).join();
                if (!s.isAutoCommit()) {
                    s.commit().join();
                }

                MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                TableInfo info = s.metadata().tableInfo(table).join();
                DataEditor editor = new DataEditor(p, info);
                // Il catalogo in memoria di Trino non dichiara chiavi, e quella di ClickHouse ammette doppioni:
                // senza una chiave che identifichi la riga i LOB arrivano con la riga.
                assertEquals(engine.id().equals("trino") || engine.id().equals("clickhouse") ? List.of() : List.of("id"),
                        editor.keyColumns(), "la chiave con cui si rilegge");

                var page = (ExecutionResult.Rows) s.execute(p.dataQuery(table, "", p.quoteIdentifier("id"), 100), LAZY)
                        .join();
                List<List<Object>> rows = new java.util.ArrayList<>(page.rows());
                assertTrue(page.hasMore(), "pagine da due righe");
                // Le pagine successive leggono i LOB come la prima.
                rows.addAll(s.fetchMore(2).join().rows());
                assertEquals(4, rows.size());
                List<ColumnInfo> columns = page.columns();
                System.out.println("LOB " + engine.id() + " " + types[0] + " e " + types[1] + ": nota " + columns.get(1).typeName() + " (JDBC "
                        + columns.get(1).jdbcType() + "), allegato " + columns.get(2).typeName() + " (JDBC "
                        + columns.get(2).jdbcType() + ")");

                assertEquals("breve", rows.get(0).get(1));
                if (binaryIsText(engine)) {
                    assertInstanceOf(String.class, rows.get(0).get(2), "ClickHouse: il binario è una String");
                } else {
                    var small = assertInstanceOf(ValueFormatter.Binary.class, rows.get(0).get(2));
                    assertArrayEquals(new byte[] {1, 2}, small.head());
                    assertEquals(2, small.length());
                }
                assertNull(rows.get(2).get(1), "NULL resta null");
                assertNull(rows.get(2).get(2), "NULL resta null");

                checkText(engine, s, editor, columns, rows.get(1), text('a', LONG_TEXT));
                checkBytes(engine, s, editor, columns, rows.get(1), bytes(LONG_BYTES));
                checkText(engine, s, editor, columns, rows.get(3), text('c', MEDIUM));
                checkBytes(engine, s, editor, columns, rows.get(3), bytes(MEDIUM));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    /**
     * Quanto costa una pagina di 100 righe, ognuna con un testo e un binario
     * da 256 KiB, con i contenuti letti subito e con i LOB su richiesta. Non
     * ha soglie: scrive i tempi misurati, mediana di 5 dopo un giro a vuoto.
     */
    @Test
    void unaPaginaDiRigheConLobGrandiSiLeggeNeiDueModi() throws Exception {
        LiveEngine engine = LiveEngine.require();
        String[] types = types(engine.id()).getFirst();
        int count = 100;
        int size = 256 * 1024;
        try (DatabaseSession s = engine.open()) {
            DatabasePlugin p = s.plugin();
            LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            s.execute(engine.ddl("CREATE TABLE \"" + TABLE + "\" (\"id\" INTEGER PRIMARY KEY, \"nota\" " + types[0]
                    + ", \"allegato\" " + types[1] + ")"), ExecutionOptions.DEFAULT).join();
            try {
                String note = text('n', size);
                byte[] attachment = bytes(size);
                for (int from = 0; from < count; from += 10) {
                    List<List<Object>> batch = new java.util.ArrayList<>();
                    for (int i = from; i < from + 10; i++) {
                        batch.add(List.of(i + 1, note, attachment));
                    }
                    insert(engine, s, batch);
                }
                if (!s.isAutoCommit()) {
                    s.commit().join();
                }
                MetaNode table = engine.node(MetaKind.TABLE, TABLE);
                String sql = p.dataQuery(table, "", p.quoteIdentifier("id"), count);
                ExecutionOptions eager = new ExecutionOptions(count, count, false);
                double now = medianMillis(s, sql, eager, count, false);
                double lazy = medianMillis(s, sql, eager.withLazyLobs(true), count, engine.lobLocators());
                System.out.println(String.format(java.util.Locale.ROOT,
                        "LOB %s pagina di %d righe con %s e %s da 256 KiB: letti subito %.1f ms, su richiesta %.1f ms",
                        engine.id(), count, types[0], types[1], now, lazy));
            } finally {
                LiveEngine.attempt(s, "DROP TABLE \"" + TABLE + "\"");
            }
        }
    }

    private static double medianMillis(DatabaseSession s, String sql, ExecutionOptions options, int count,
            boolean placeholders) {
        double[] times = new double[5];
        for (int i = -1; i < times.length; i++) {
            long start = System.nanoTime();
            var page = (ExecutionResult.Rows) s.execute(sql, options).join();
            double elapsed = (System.nanoTime() - start) / 1e6;
            assertEquals(count, page.rows().size());
            assertEquals(placeholders, page.rows().getFirst().get(1) instanceof ValueFormatter.Lob,
                    "segnaposto solo dove il driver dà un localizzatore e si chiedono");
            if (i >= 0) {
                times[i] = elapsed;
            }
        }
        Arrays.sort(times);
        return times[times.length / 2];
    }

    /** Vero dove il motore non distingue il binario dal testo: ClickHouse ha solo String. */
    private static boolean binaryIsText(LiveEngine engine) {
        return engine.id().equals("clickhouse");
    }

    /**
     * Inserisce le righe (id, nota, allegato) in una transazione, o una alla
     * volta in auto-commit dove il motore scrive solo così (Trino, «Catalog
     * only supports writes using autocommit»).
     */
    private static void insert(LiveEngine engine, DatabaseSession s, List<List<Object>> rows) {
        String insert = "INSERT INTO \"" + TABLE + "\" (\"id\", \"nota\", \"allegato\") VALUES (?, ?, ?)";
        if (engine.importsInBatches()) {
            List<BoundStatement> batch = rows.stream().map(r -> new BoundStatement(insert, r)).toList();
            assertEquals(rows.size(), s.apply(batch, ExecutionOptions.DEFAULT).join());
            return;
        }
        for (List<Object> r : rows) {
            StringBuilder hex = new StringBuilder();
            for (byte b : (byte[]) r.get(2)) {
                hex.append(String.format("%02X", b));
            }
            s.execute("INSERT INTO \"" + TABLE + "\" (\"id\", \"nota\", \"allegato\") VALUES (" + r.get(0) + ", '"
                    + ((String) r.get(1)).replace("'", "''") + "', X'" + hex + "')", ExecutionOptions.DEFAULT).join();
        }
    }

    /** Il valore di una cella: quello della pagina, o quello riletto per chiave se la pagina ha un segnaposto. */
    private static Object value(LiveEngine engine, DatabaseSession s, DataEditor editor, List<ColumnInfo> columns,
            List<Object> row, int column, boolean binary, long length) throws Exception {
        Object cell = row.get(column);
        String name = columns.get(column).label();
        if (!(cell instanceof ValueFormatter.Lob lob)) {
            System.out.println("LOB " + engine.id() + " " + name + " " + length + ": con la riga");
            return cell;
        }
        System.out.println("LOB " + engine.id() + " " + name + " " + length + ": su richiesta");
        assertEquals(binary, lob.binary(), name);
        assertEquals(length, lob.length(), name + ": la dimensione del segnaposto");
        // Come la scheda Dati: la chiave dai valori della riga, la lettura sulla connessione dei metadati.
        Map<String, Object> key = new LinkedHashMap<>();
        for (String k : editor.keyColumns()) {
            for (int i = 0; i < columns.size(); i++) {
                if (columns.get(i).label().equals(k)) {
                    key.put(k, row.get(i));
                }
            }
        }
        var read = s.metadata().select(editor.valueQuery(name, key), 1).join();
        assertEquals(1, read.rows().size(), name + ": la riga riletta");
        Object value = read.rows().getFirst().getFirst();
        assertFalse(value instanceof ValueFormatter.Lob, name + ": la rilettura dà il contenuto");
        return value;
    }

    private static void checkText(LiveEngine engine, DatabaseSession s, DataEditor editor, List<ColumnInfo> columns,
            List<Object> row, String expected) throws Exception {
        Object value = value(engine, s, editor, columns, row, 1, false, expected.length());
        String text = assertInstanceOf(String.class, value, "nota");
        if (expected.length() <= ValueFormatter.LOB_PREVIEW) {
            assertEquals(expected, text);
        } else {
            assertEquals(expected.substring(0, ValueFormatter.LOB_PREVIEW) + "…", text,
                    "l'anteprima e i puntini");
        }
    }

    private static void checkBytes(LiveEngine engine, DatabaseSession s, DataEditor editor, List<ColumnInfo> columns,
            List<Object> row, byte[] expected) throws Exception {
        Object value = value(engine, s, editor, columns, row, 2, true, expected.length);
        if (binaryIsText(engine)) {
            // ClickHouse non ha un tipo binario: i byte tornano come String, e quelli non UTF-8 non
            // si possono confrontare. Si controlla solo che il valore arrivi.
            assertInstanceOf(String.class, value, "allegato");
            return;
        }
        var binary = assertInstanceOf(ValueFormatter.Binary.class, value, "allegato");
        assertEquals(expected.length, binary.length(), "la dimensione vera, non quella dell'anteprima");
        assertArrayEquals(Arrays.copyOf(expected, Math.min(expected.length, ValueFormatter.LOB_PREVIEW)),
                binary.head());
    }
}
