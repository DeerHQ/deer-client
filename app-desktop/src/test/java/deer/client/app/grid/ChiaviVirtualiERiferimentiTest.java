package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.analysis.keys.VirtualKey;
import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaNode;
import deer.client.db.ReferenceDef;
import deer.client.db.TableInfo;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.BoundStatement;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataService;
import deer.client.engine.PluginRegistry;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ChiaviVirtualiERiferimentiTest {
    private static final DatabasePlugin SQLITE = PluginRegistry.load().byId("sqlite").orElseThrow();

    private static VirtualKey ordiniClienti() {
        return new VirtualKey(null, "ordini", List.of("cliente_id"), null, "clienti", List.of("id"));
    }

    @Test
    void unaChiaveVirtualeControllaLeColonneESiRiconosceDalNome() {
        VirtualKey k = ordiniClienti();
        assertTrue(VirtualKey.isVirtual(k.toForeignKey().name()));
        assertFalse(VirtualKey.isVirtual("fk_ordini"));
        boolean caseSensitive = SQLITE.namesDifferByCase();
        assertTrue(k.from("main", "ORDINI", caseSensitive), "senza schema vale per ogni schema");
        assertTrue(k.to(null, "clienti", caseSensitive));
        assertFalse(k.to(null, "ordini", caseSensitive));
        assertThrows(IllegalArgumentException.class, () -> new VirtualKey(null, "a", List.of("x", "y"), null, "b",
                List.of("id")));
        assertThrows(IllegalArgumentException.class, () -> new VirtualKey(null, "a", List.of(), null, "b",
                List.of()));
    }

    @Test
    void leChiaviVirtualiEIDizionariSiSalvanoPerConnessione(@TempDir Path dir) throws Exception {
        Path file = dir.resolve(VirtualKeyStore.FILE_NAME);
        VirtualKeyStore store = new VirtualKeyStore(file);
        int[] notified = {0};
        store.addListener(() -> notified[0]++);
        store.add("p1", ordiniClienti());
        store.add("p1", ordiniClienti());
        store.setDictionary("p1", VirtualKeyStore.dictionaryKey(null, "ordini", List.of("cliente_id")),
                new VirtualKeyStore.Dictionary(true, "", true));
        assertEquals(2, notified[0], "la stessa chiave due volte si salva una volta");
        String json = Files.readString(file);
        assertTrue(json.contains("cliente_id") && json.contains("clienti"));
        assertFalse(json.contains("jdbc:"), "nel file solo nomi di tabelle e colonne");

        VirtualKeyStore again = new VirtualKeyStore(file);
        assertEquals(List.of(ordiniClienti()), again.keys("p1"));
        assertTrue(again.keys("p2").isEmpty());
        VirtualKeyStore.Dictionary d = again.dictionary("p1", VirtualKeyStore.dictionaryKey(null, "ordini",
                List.of("cliente_id"))).orElseThrow();
        assertTrue(d.enabled() && d.replace());
        again.remove("p1", ordiniClienti());
        assertTrue(new VirtualKeyStore(file).keys("p1").isEmpty());
    }

    private static TableInfo table(String name, List<ColumnDef> cols, List<String> pk) {
        return new TableInfo(ReferenceQueries.table(null, null, name), cols, pk, List.of(), List.of(), "");
    }

    private static ColumnDef col(String name, int type, String typeName) {
        return new ColumnDef(name, typeName, type, 0, 0, true, null, false, "", 1);
    }

    @Test
    void leChiaviVirtualiSiUnisconoAlCatalogoInUscitaEInEntrata() {
        TableInfo ordini = table("ordini", List.of(col("id", Types.INTEGER, "INTEGER"),
                col("cliente_id", Types.INTEGER, "INTEGER")), List.of("id"));
        boolean caseSensitive = SQLITE.namesDifferByCase();
        TableInfo merged = VirtualKeyStore.withVirtualKeys(ordini, List.of(ordiniClienti()), caseSensitive);
        assertEquals(1, merged.foreignKeys().size());
        assertEquals("clienti", merged.foreignKeys().getFirst().refTable());
        TableInfo clienti = table("clienti", List.of(), List.of());
        assertTrue(VirtualKeyStore.withVirtualKeys(clienti, List.of(ordiniClienti()), caseSensitive) == clienti);
        List<ReferenceDef> in = VirtualKeyStore.withVirtualReferences(List.of(), null, "clienti",
                List.of(ordiniClienti()), caseSensitive);
        assertEquals(1, in.size());
        assertEquals("ordini", in.getFirst().table());
        assertEquals(List.of("cliente_id"), in.getFirst().key().columns());
    }

    @Test
    void laColonnaDescrittivaSiIndovinaTraQuelleDiTesto() {
        List<ColumnDef> cols = List.of(col("id", Types.INTEGER, "INTEGER"), col("name", Types.INTEGER, "INTEGER"),
                col("titolo", Types.VARCHAR, "TEXT"), col("nome", Types.VARCHAR, "TEXT"),
                col("title", Types.VARCHAR, "TEXT"));
        assertEquals("nome", ReferenceQueries.guessDescription(cols, List.of("id")).orElseThrow(),
                "«name» non è di testo; «nome» viene prima di «title»");
        assertTrue(ReferenceQueries.guessDescription(List.of(col("id", Types.INTEGER, "INTEGER")), List.of("id"))
                .isEmpty());
        assertTrue(ReferenceQueries.isText(col("x", Types.OTHER, "character varying")));
    }

    @Test
    void leQueryHannoSegnapostiEValoriLegatiMaiNelTesto() {
        MetaNode ordini = ReferenceQueries.table(null, null, "ordini");
        BoundStatement rows = ReferenceQueries.rows(SQLITE, ordini, List.of("cliente_id"), List.of("1' OR '1'='1"),
                10).orElseThrow();
        assertTrue(rows.sql().contains("\"cliente_id\" = ?"), rows.sql());
        assertFalse(rows.sql().contains("OR '1'"));
        assertEquals(List.of("1' OR '1'='1"), rows.params());
        assertTrue(ReferenceQueries.rows(SQLITE, ordini, List.of("a"), java.util.Arrays.asList((Object) null), 10)
                .isEmpty(), "una chiave nulla non ha righe che la puntano");
        BoundStatement count = ReferenceQueries.count(SQLITE, ordini, List.of("a", "b"), List.of(1, 2)).orElseThrow();
        assertTrue(count.sql().toUpperCase().contains("COUNT"));
        assertEquals(2, count.params().size());

        List<List<Object>> keys = new ArrayList<>();
        for (int i = 0; i < 450; i++) {
            keys.add(List.of(i % 300));
        }
        List<BoundStatement> lookups = ReferenceQueries.lookups(SQLITE, ReferenceQueries.table(null, null, "clienti"),
                List.of("id"), "nome", keys, ReferenceQueries.LOOKUP_BATCH);
        assertEquals(2, lookups.size(), "300 chiavi distinte, a blocchi di 200");
        assertEquals(200, lookups.getFirst().params().size());
        assertEquals(100, lookups.get(1).params().size());
        assertTrue(lookups.getFirst().sql().contains("\"id\" IN (?, ?"), lookups.getFirst().sql());
        String composite = SQLITE.lookupQuery(ReferenceQueries.table(null, null, "t"), List.of("a", "b"), "d", 2);
        assertTrue(composite.contains("(\"a\" = ? AND \"b\" = ?) OR (\"a\" = ? AND \"b\" = ?)"), composite);
        assertEquals(Set.of(List.of(1), List.of(2)), ReferenceQueries.keysOf(List.of(List.of(1), List.of(2),
                List.of(1), java.util.Collections.singletonList(null)), 0));
        assertEquals("10", ReferenceQueries.keyText(new java.math.BigDecimal("10.00")));
        assertEquals(new BoundStatement.Typed("x", Types.OTHER, "uuid"), ReferenceQueries.param("x", Types.OTHER,
                "uuid"));
    }

    @Test
    void riferimentiEDizionariSuUnDatabaseVero(@TempDir Path dir) throws Exception {
        ConnectionProfile profile = new ConnectionProfile("t", "prova", "sqlite", "", 0,
                dir.resolve("negozio.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false,
                ConnectionOptions.DEFAULTS);
        ConnectionFactory factory = new ConnectionFactory(PluginRegistry.load(),
                new DriverLibrary(dir.resolve("drivers")));
        try (DatabaseSession s = factory.open(profile, null)) {
            for (String sql : List.of("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT)",
                    "CREATE TABLE ordini (id INTEGER PRIMARY KEY, cliente_id INTEGER, importo REAL)",
                    "INSERT INTO clienti VALUES (1, 'Ada'), (2, 'Grace'), (3, 'Alan')",
                    "INSERT INTO ordini VALUES (10, 1, 5), (11, 1, 7), (12, 2, 9)")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            MetadataService md = s.metadata();
            MetaNode ordini = ReferenceQueries.table(null, null, "ordini");
            ExecutionResult.Rows n = md.select(ReferenceQueries.count(SQLITE, ordini, List.of("cliente_id"),
                    List.of(1)).orElseThrow(), 1).join();
            assertEquals(2L, ((Number) n.rows().getFirst().getFirst()).longValue());
            ExecutionResult.Rows rows = md.select(ReferenceQueries.rows(SQLITE, ordini, List.of("cliente_id"),
                    List.of(1), 100).orElseThrow(), 100).join();
            assertEquals(2, rows.rows().size());
            assertEquals(List.of("id", "cliente_id", "importo"), rows.columns().stream().map(c -> c.label()).toList());
            ExecutionResult.Rows injected = md.select(ReferenceQueries.count(SQLITE, ordini, List.of("cliente_id"),
                    List.of("1 OR 1=1")).orElseThrow(), 1).join();
            assertEquals(0L, ((Number) injected.rows().getFirst().getFirst()).longValue());

            List<BoundStatement> lookups = ReferenceQueries.lookups(SQLITE, ReferenceQueries.table(null, null,
                    "clienti"), List.of("id"), "nome", List.of(List.of(1), List.of(2), List.of(9)), 2);
            assertEquals(2, lookups.size());
            java.util.Map<List<String>, Object> names = new java.util.HashMap<>();
            for (BoundStatement st : lookups) {
                names.putAll(ReferenceQueries.descriptions(md.select(st, 10).join(), 1));
            }
            assertEquals(Map.of(List.of("1"), "Ada", List.of("2"), "Grace"), names);
            assertThrows(java.util.concurrent.CompletionException.class, () -> md.select(
                    new BoundStatement("DELETE FROM ordini", List.of()), 1).join());
            assertEquals(3L, ((Number) ((ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM ordini",
                    ExecutionOptions.DEFAULT).join()).rows().getFirst().getFirst()).longValue(),
                    "la connessione dei metadati non modifica");
            assertTrue(md.enumValues(ordini).join().isEmpty());
        }
    }
}
