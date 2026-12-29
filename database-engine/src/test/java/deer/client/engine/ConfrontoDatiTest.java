package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.driver.h2.H2Plugin;
import deer.client.driver.sqlite.SqlitePlugin;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.sql.Connection;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Il confronto dei dati in streaming e lo script che sincronizza la destra, su SQLite e H2. */
class ConfrontoDatiTest {

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static MetaNode table(String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false);
    }

    private static void run(DatabaseSession s, String... sql) {
        for (String st : sql) {
            s.execute(st, ExecutionOptions.DEFAULT).join();
        }
    }

    private static void apply(DatabaseSession s, List<String> statements) {
        for (String st : statements) {
            s.execute(st, new ExecutionOptions(100, 1000, true)).join();
        }
    }

    @Test
    void dueTabelleSqliteSiConfrontanoELoScriptRendeUgualeLaDestra(@TempDir Path dir) throws Exception {
        try (var left = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null);
                var right = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("b.db"), true,
                        ConnectionOptions.DEFAULTS), null)) {
            String ddl = "CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome TEXT, credito REAL, nota TEXT)";
            run(left, ddl, "INSERT INTO clienti VALUES (1, 'Ada', 10.5, 'x'), (2, 'Grace', 3, NULL), "
                    + "(3, 'Alan', NULL, 'l''apice'), (5, 'Edsger', 1, 'ok')");
            run(right, ddl, "INSERT INTO clienti VALUES (1, 'Ada', 10.50, 'x'), (2, 'Grace', 4, NULL), "
                    + "(4, 'Barbara', 9, NULL), (5, 'Edsger', 1, 'diversa')");
            MetaNode t = table(null, "clienti");
            var cols = List.of("id", "nome", "credito", "nota");
            var cmp = new DataCompare();
            var r = cmp.run(new DataCompare.Source(left, DataCompare.tableQuery(left.plugin(), t, cols,
                    List.of("id"))), new DataCompare.Source(right, DataCompare.tableQuery(right.plugin(), t, cols,
                            List.of("id"))), List.of("id")).join();
            assertEquals(4, r.leftRows());
            assertEquals(4, r.rightRows());
            assertEquals(1, r.onlyLeft(), "la riga 3");
            assertEquals(1, r.onlyRight(), "la riga 4");
            assertEquals(2, r.different(), "le righe 2 e 5");
            assertEquals(1, r.equal(), "10.5 e 10.50 sono lo stesso numero");
            assertEquals(8, cmp.rowsRead());
            var diff2 = r.differences().stream().filter(d -> d.kind() == DataCompare.Kind.DIFFERENT).findFirst()
                    .orElseThrow();
            assertEquals(List.of(2), diff2.changed(), "solo il credito della riga 2 cambia");
            var statements = DataCompareScript.statements(r, right.plugin(), t);
            assertTrue(statements.getFirst().startsWith("DELETE FROM \"clienti\" WHERE \"id\" = 4"),
                    statements.toString());
            assertTrue(statements.stream().anyMatch(s -> s.contains("'l''apice'")), statements.toString());
            apply(right, statements);
            var again = new DataCompare().run(new DataCompare.Source(left, DataCompare.tableQuery(left.plugin(), t,
                    cols, List.of("id"))), new DataCompare.Source(right, DataCompare.tableQuery(right.plugin(), t,
                            cols, List.of("id"))), List.of("id")).join();
            assertTrue(again.same(), "dopo lo script la destra è uguale alla sinistra: " + again.differences());
        }
    }

    @Test
    void loScriptConservaIlTestoNumericoNelleColonneDinamicheSqlite(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            run(s, "CREATE TABLE orig (id INTEGER PRIMARY KEY, codice)",
                    "CREATE TABLE copia (id INTEGER PRIMARY KEY, codice)",
                    "INSERT INTO orig VALUES (1, 23), (2, '007'), (3, '009')",
                    "INSERT INTO copia VALUES (1, 23), (2, '008')");
            var left = new DataCompare.Source(s, "SELECT * FROM orig ORDER BY id");
            var right = new DataCompare.Source(s, "SELECT * FROM copia ORDER BY id");
            var result = new DataCompare().run(left, right, List.of("id")).join();
            var info = s.metadata().tableInfo(table(null, "copia")).join();
            apply(s, DataCompareScript.statements(result, s.plugin(), info));

            var rows = (ExecutionResult.Rows) s.execute("SELECT quote(codice), typeof(codice) FROM copia ORDER BY id",
                    ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(List.of("23", "integer"), List.of("'007'", "text"), List.of("'009'", "text")),
                    rows.rows());
            assertTrue(new DataCompare().run(left, right, List.of("id")).join().same());
        }
    }

    @Test
    void leColonneNonConfrontateSiDiconoPerLatoAncheNelloScript(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            run(s, "CREATE TABLE clienti_copia (id INTEGER PRIMARY KEY, nome TEXT, citta TEXT)",
                    "CREATE TABLE ordini (id INTEGER PRIMARY KEY, totale REAL)",
                    "CREATE TABLE archivio (id INTEGER PRIMARY KEY, nome TEXT)",
                    "INSERT INTO clienti_copia VALUES (1, 'Ada', 'Roma')", "INSERT INTO ordini VALUES (1, 9)",
                    "INSERT INTO archivio VALUES (1, 'Grace')");
            var copia = new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(), table(null, "clienti_copia"),
                    List.of(), List.of("id")));
            var r = new DataCompare().run(copia, new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(),
                    table(null, "ordini"), List.of(), List.of("id"))), List.of("id")).join();
            assertEquals(List.of("nome", "citta"), r.leftOnlyColumns());
            assertEquals(List.of("totale"), r.rightOnlyColumns());
            String script = DataCompareScript.script(r, s.plugin(), table(null, "ordini"));
            assertTrue(script.contains("-- Colonne non confrontate, solo a sinistra (2): nome, citta\n"), script);
            assertTrue(script.contains("-- Colonne non confrontate, solo a destra (1): totale\n"), script);
            assertTrue(script.contains("solo la presenza delle righe"), script);
            assertFalse(script.contains("Le due parti sono uguali"), script);

            var diverse = new DataCompare().run(copia, new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(),
                    table(null, "archivio"), List.of(), List.of("id"))), List.of("id")).join();
            String update = DataCompareScript.script(diverse, s.plugin(), table(null, "archivio"));
            assertTrue(update.contains("solo a sinistra (1): citta"), update);
            assertFalse(update.contains("solo a destra"), update);
            assertFalse(update.contains("solo la presenza"), update);
        }
    }

    @Test
    void sqliteEH2SiConfrontanoConNumeriEDateDiTipiDiversi(@TempDir Path dir) throws Exception {
        try (var left = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null);
                var right = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS),
                        null)) {
            run(left, "CREATE TABLE prezzi (id INTEGER PRIMARY KEY, nome TEXT, prezzo DECIMAL(10,2), giorno DATE)",
                    "INSERT INTO prezzi VALUES (1, 'pane', 1.50, '2026-01-31'), (2, 'latte', 0.99, '2026-02-01'), "
                            + "(3, 'uova', 2.10, '2026-02-02')");
            run(right, "CREATE TABLE \"prezzi\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(20), "
                    + "\"prezzo\" DECIMAL(10,2), \"giorno\" DATE)",
                    "INSERT INTO \"prezzi\" VALUES (1, 'pane', 1.5, DATE '2026-01-31'), "
                            + "(2, 'latte', 1.09, DATE '2026-02-01'), (9, 'sale', 0.30, DATE '2026-03-01')");
            var cols = List.of("id", "nome", "prezzo", "giorno");
            MetaNode lt = table(null, "prezzi");
            MetaNode rt = table("PUBLIC", "prezzi");
            var r = new DataCompare().run(
                    new DataCompare.Source(left, DataCompare.tableQuery(left.plugin(), lt, cols, List.of("id"))),
                    new DataCompare.Source(right, DataCompare.tableQuery(right.plugin(), rt, cols, List.of("id"))),
                    List.of("id")).join();
            assertEquals(1, r.equal(), "1.50 e 1.5, '2026-01-31' e DATE '2026-01-31'");
            assertEquals(1, r.different());
            assertEquals(1, r.onlyLeft());
            assertEquals(1, r.onlyRight());
            String script = DataCompareScript.script(r, right.plugin(), rt);
            assertTrue(script.contains("UPDATE \"PUBLIC\".\"prezzi\" SET \"prezzo\" = 0.99 WHERE \"id\" = 2"),
                    script);
            apply(right, DataCompareScript.statements(r, right.plugin(), rt));
            var again = new DataCompare().run(
                    new DataCompare.Source(left, DataCompare.tableQuery(left.plugin(), lt, cols, List.of("id"))),
                    new DataCompare.Source(right, DataCompare.tableQuery(right.plugin(), rt, cols, List.of("id"))),
                    List.of("id")).join();
            assertTrue(again.same(), again.differences().toString());
        }
    }

    /** {@code nome} e {@code "Nome"} restano due colonne, ciascuna con la sua. */
    @Test
    void leColonneCheDifferisconoPerLeMaiuscoleVannoCiascunaNellaSua(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            run(s, "CREATE TABLE \"orig\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(5), \"Nome\" VARCHAR(5))",
                    "CREATE TABLE \"dest\" (\"id\" INTEGER PRIMARY KEY, \"nome\" VARCHAR(5), \"Nome\" VARCHAR(5))",
                    "INSERT INTO \"orig\" VALUES (1, 'A', 'B')", "INSERT INTO \"dest\" VALUES (1, 'A', 'C')");
            MetaNode left = table("PUBLIC", "orig");
            MetaNode right = table("PUBLIC", "dest");
            var r = new DataCompare().run(
                    new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(), left, List.of(), List.of("id"))),
                    new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(), right, List.of(), List.of("id"))),
                    List.of("id")).join();
            assertEquals(List.of("UPDATE \"PUBLIC\".\"dest\" SET \"Nome\" = 'B' WHERE \"id\" = 1"),
                    DataCompareScript.statements(r, s.plugin(), right));

            var ambiguo = new DataCompare().run(
                    new DataCompare.Source(s, "SELECT \"id\", \"nome\" AS \"NOME\" FROM \"orig\" ORDER BY \"id\""),
                    new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(), right, List.of(), List.of("id"))),
                    List.of("id")).join();
            assertEquals(List.of("NOME", "nome", "Nome"), ambiguo.ambiguousColumns());
            assertTrue(DataCompareScript.statements(ambiguo, s.plugin(), right).isEmpty());
            assertFalse(DataCompareScript.script(ambiguo, s.plugin(), right).contains("UPDATE"));
        }
    }

    @Test
    void unaTabellaGrandeSiConfrontaContandoOltreLeDifferenzeTenute(@TempDir Path dir) throws Exception {
        try (var left = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null);
                var right = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS),
                        null)) {
            run(left, "CREATE TABLE n (id INTEGER PRIMARY KEY, v INTEGER)",
                    "WITH RECURSIVE s(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM s WHERE i < 30000) "
                            + "INSERT INTO n SELECT i, i FROM s");
            run(right, "CREATE TABLE \"n\" (\"id\" INTEGER PRIMARY KEY, \"v\" INTEGER)",
                    "INSERT INTO \"n\" SELECT X, CASE WHEN MOD(X, 100) = 0 THEN -X ELSE X END "
                            + "FROM SYSTEM_RANGE(2, 30001)");
            var cmp = new DataCompare(50);
            var r = cmp.run(
                    new DataCompare.Source(left, DataCompare.wrapQuery(left.plugin(), "SELECT id, v FROM n",
                            List.of("id"))),
                    new DataCompare.Source(right, DataCompare.tableQuery(right.plugin(), table("PUBLIC", "n"),
                            List.of(), List.of("id"))), List.of("ID")).join();
            assertEquals(30000, r.leftRows());
            assertEquals(30000, r.rightRows());
            assertEquals(1, r.onlyLeft(), "la riga 1");
            assertEquals(1, r.onlyRight(), "la riga 30001");
            assertEquals(300, r.different(), "i multipli di 100 da 100 a 30000");
            assertEquals(50, r.differences().size());
            assertTrue(r.truncated());
            assertTrue(DataCompareScript.script(r, right.plugin(), table("PUBLIC", "n")).contains("parziale"));
        }
    }

    /** Il totale calcolato non si scrive: altrimenti il DELETE passa, e l'UPDATE e l'INSERT falliscono. */
    @Test
    void leColonneCalcolateNonSiScrivono(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            String columns = " (id INT PRIMARY KEY, prezzo INT, pezzi INT, totale INT GENERATED ALWAYS AS ";
            run(s, "CREATE TABLE righe" + columns + "(prezzo * pezzi))",
                    "CREATE TABLE archivio" + columns + "(prezzo * pezzi))",
                    "CREATE TABLE altra_formula" + columns + "(prezzo + pezzi))",
                    "INSERT INTO righe (id, prezzo, pezzi) VALUES (1, 10, 3), (2, 2, 7)",
                    "INSERT INTO archivio (id, prezzo, pezzi) VALUES (1, 5, 3), (9, 40, 4)",
                    "INSERT INTO altra_formula (id, prezzo, pezzi) VALUES (1, 10, 3), (2, 2, 7)");
            var left = source(s, "RIGHE");
            TableInfo archivio = s.metadata().tableInfo(table("PUBLIC", "ARCHIVIO")).join();
            var r = new DataCompare().run(left, source(s, "ARCHIVIO"), List.of("ID")).join();
            assertEquals(List.of("TOTALE"), DataCompareScript.computedColumns(r, archivio));
            assertEquals(0, DataCompareScript.onlyComputed(r, archivio));
            apply(s, DataCompareScript.statements(r, s.plugin(), archivio));
            assertTrue(new DataCompare().run(left, source(s, "ARCHIVIO"), List.of("ID")).join().same());

            // Con un'altra formula non c'è istruzione che le renda uguali: lo si dice, e non si scrive niente.
            TableInfo altra = s.metadata().tableInfo(table("PUBLIC", "ALTRA_FORMULA")).join();
            var stuck = new DataCompare().run(left, source(s, "ALTRA_FORMULA"), List.of("ID")).join();
            assertEquals(2, DataCompareScript.onlyComputed(stuck, altra));
            assertEquals(List.of(), DataCompareScript.statements(stuck, s.plugin(), altra));
            String script = DataCompareScript.script(stuck, s.plugin(), altra);
            assertTrue(script.contains("da aggiornare: 0"), script);
            assertTrue(script.contains("2 righe differiscono solo in queste colonne"), script);
            assertTrue(script.lines().allMatch(l -> l.startsWith("--")), script);
        }
    }

    private static DataCompare.Source source(DatabaseSession s, String table) {
        return new DataCompare.Source(s, DataCompare.tableQuery(s.plugin(), table("PUBLIC", table), List.of(),
                List.of("ID")));
    }

    /** Una connessione come quella di ClickHouse: niente transazioni, e {@code setAutoCommit(false)} rifiutato. */
    private static Connection senzaTransazioni(Connection vera) {
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(ConfrontoDatiTest.class.getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, m, args) -> switch (m.getName()) {
                    case "setAutoCommit", "rollback", "commit" ->
                            throw new java.sql.SQLFeatureNotSupportedException(m.getName() + " is not supported.");
                    case "getMetaData" -> java.lang.reflect.Proxy.newProxyInstance(
                            ConfrontoDatiTest.class.getClassLoader(), new Class<?>[] {java.sql.DatabaseMetaData.class},
                            (q, n, a) -> n.getName().equals("supportsTransactions") ? false
                                    : n.invoke(vera.getMetaData(), a));
                    default -> m.invoke(vera, args);
                });
    }

    @Test
    void unMotoreSenzaTransazioniSiConfrontaInAutoCommit() throws Exception {
        try (Connection c = java.sql.DriverManager.getConnection("jdbc:sqlite::memory:");
                Connection d = java.sql.DriverManager.getConnection("jdbc:sqlite::memory:")) {
            try (var a = c.createStatement(); var b = d.createStatement()) {
                a.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)");
                a.execute("INSERT INTO t VALUES (1, 'Ada'), (2, 'Grace')");
                b.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, nome TEXT)");
                b.execute("INSERT INTO t VALUES (1, 'Ada'), (2, 'Alan')");
            }
            String q = "SELECT id, nome FROM t ORDER BY id";
            var r = new DataCompare().compare(new DataCompare.Side(senzaTransazioni(c), q, new SqlitePlugin()),
                    new DataCompare.Side(senzaTransazioni(d), q, new SqlitePlugin()), List.of("id"));
            assertEquals(1, r.equal());
            assertEquals(1, r.different());
        }
    }

    @Test
    void leChiaviFuoriOrdineORipetuteFermanoIlConfronto(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            run(s, "CREATE TABLE t (id INTEGER, v TEXT)", "INSERT INTO t VALUES (1, 'a'), (2, 'b'), (2, 'c')");
            try (SideConnection.Lease la = s.leaseSideConnection(); SideConnection.Lease lb = s.leaseSideConnection()) {
                Connection a = la.connection();
                Connection b = lb.connection();
                var e = assertThrows(DatabaseException.class, () -> new DataCompare().compare(
                        new DataCompare.Side(a, "SELECT DISTINCT id FROM t ORDER BY id DESC", s.plugin()),
                        new DataCompare.Side(b, "SELECT DISTINCT id FROM t ORDER BY id", s.plugin()),
                        List.of("id")));
                assertTrue(e.getMessage().contains("fuori ordine"), e.getMessage());
                var dup = assertThrows(DatabaseException.class, () -> new DataCompare().compare(
                        new DataCompare.Side(a, "SELECT * FROM t WHERE id < 2 ORDER BY id", s.plugin()),
                        new DataCompare.Side(b, "SELECT * FROM t ORDER BY id", s.plugin()), List.of("id")));
                assertTrue(dup.getMessage().contains("più righe"), dup.getMessage());
            }
        }
    }

    @Test
    void ilConfrontoAccettaSoloLetture(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.sqlite(dir.resolve("a.db"), true,
                ConnectionOptions.DEFAULTS), null)) {
            var src = new DataCompare.Source(s, "DELETE FROM t");
            var e = assertThrows(CompletionException.class, () -> new DataCompare().run(src, src, List.of("id"))
                    .join());
            assertInstanceOf(DatabaseException.class, e.getCause());
            assertFalse(e.getCause().getMessage().isEmpty());
        }
    }

    /** Un {@code NULL} in una chiave va dove lo mettono i due motori. */
    @Test
    void iNullDelleChiaviVannoInFondoSoloSeCeLiMettonoTutteEDueLeParti() {
        var due = java.util.Arrays.<Object>asList(2, "lab");
        var nessuno = java.util.Arrays.<Object>asList(null, "magazzino");
        var no = List.of(false, false);
        assertTrue(DataCompare.compareKeys(due, nessuno, no, no, true) < 0);
        assertTrue(DataCompare.compareKeys(nessuno, due, no, no, true) > 0);
        assertTrue(DataCompare.compareKeys(due, nessuno, no, no, false) > 0);
        assertEquals(0, DataCompare.compareKeys(nessuno, nessuno, no, no, true));
        DatabasePlugin sqlite = new SqlitePlugin();
        DatabasePlugin standard = new H2Plugin();
        DatabasePlugin inFondo = (DatabasePlugin) java.lang.reflect.Proxy.newProxyInstance(
                ConfrontoDatiTest.class.getClassLoader(), new Class<?>[] {DatabasePlugin.class}, (proxy, m, args) ->
                        m.getName().equals("ascendingNullsLast") ? true : m.invoke(standard, args));
        MetaNode t = table(null, "t");
        String semplice = "SELECT * FROM \"t\"\nORDER BY \"a\", \"b\"";
        assertEquals(semplice, DataCompare.tableQuery(inFondo, t, List.of(), List.of("a", "b"), inFondo),
                "con lo stesso ordine dalle due parti resta quello dell'indice");
        assertEquals("SELECT * FROM \"t\"\nORDER BY \"a\" COLLATE deer_client_compare, \"b\" COLLATE deer_client_compare",
                DataCompare.tableQuery(sqlite, t, List.of(), List.of("a", "b"), inFondo));
        assertEquals("SELECT * FROM \"t\"\nORDER BY \"a\" NULLS FIRST, \"b\" NULLS FIRST",
                DataCompare.tableQuery(inFondo, t, List.of(), List.of("a", "b"), sqlite));
    }

    /** Il testo dopo la data si normalizzava come un'ora, e ogni «T» diventava uno spazio. */
    @Test
    void unTestoCheCominciaConDataEOraSiConfrontaComEScritto() {
        assertFalse(DataCompare.sameValue("2026-05-04 10:30 AT1", "2026-05-04 10:30 A 1", false));
        assertFalse(DataCompare.sameValue("2026-05-04T10:30 nota", "2026-05-04 10:30 nota", false));
        assertFalse(DataCompare.sameValue("2026-05-04 10:30:00 alle 11:00:00.50", "2026-05-04 10:30:00 alle 11:00:00.5",
                false));
        // Una data con l'ora e nient'altro resta la stessa, comunque sia scritta.
        assertTrue(DataCompare.sameValue("2026-05-04T10:30", "2026-05-04 10:30:00.000", false));
        assertTrue(DataCompare.sameValue("2026-05-04T10:30:00Z", "2026-05-04 10:30:00Z", false));
        assertTrue(DataCompare.sameValue("2026-05-04T10:30:00+02:00", "2026-05-04 10:30:00+02:00", false));
    }

    @Test
    void iValoriSiConfrontanoPerSignificato() {
        assertTrue(DataCompare.sameValue(new java.math.BigDecimal("1.50"), 1.5, false));
        assertTrue(DataCompare.sameValue(Boolean.TRUE, 1, false));
        assertTrue(DataCompare.sameValue(java.sql.Timestamp.valueOf("2026-01-01 10:00:00"), "2026-01-01T10:00", false));
        assertTrue(DataCompare.sameValue(new byte[] {1, 2}, new byte[] {1, 2}, false));
        assertFalse(DataCompare.sameValue("a", "A", false));
        assertFalse(DataCompare.sameValue(null, "", false));
        assertTrue(DataCompare.compareValues(null, 0, false) < 0);
        assertTrue(DataCompare.compareValues(9, 10L, false) < 0);
        assertTrue(DataCompare.sameValue(java.time.LocalTime.of(1, 0), "01:00:00", false));
        assertFalse(DataCompare.sameValue(java.time.LocalTime.of(1, 0, 0, 123_000),
                java.time.LocalTime.of(1, 0, 0, 987_000), false), "i decimali di un'ora contano");
    }

    /** Un istante con il fuso e lo stesso scritto senza, come tra PostgreSQL e MySQL. */
    @Test
    void unIstanteConIlFusoSiConfrontaConQuelloCheMostraLaGriglia() {
        var instant = java.time.OffsetDateTime.parse("2026-07-01T10:00:00.5Z");
        var shown = instant.atZoneSameInstant(java.time.ZoneId.systemDefault()).toLocalDateTime();
        assertTrue(DataCompare.sameValue(instant, shown, false));
        assertTrue(DataCompare.sameValue(shown, instant, false));
        assertFalse(DataCompare.sameValue(instant, shown.plusNanos(1_000), false));
        // Le 02:30 del cambio d'ora: due istanti che senza lo scostamento hanno lo stesso testo.
        var before = java.time.OffsetDateTime.parse("2024-10-27T02:30:00+02:00");
        var after = java.time.OffsetDateTime.parse("2024-10-27T02:30:00+01:00");
        assertFalse(DataCompare.sameValue(before, after, false));
        assertTrue(DataCompare.compareValues(before, after, false) < 0,
                "viene prima, anche se «+02» viene dopo «+01»");
        assertTrue(DataCompare.sameValue(before, "2024-10-27 02:30:00+02:00", false));
    }

    /** Il database ordina le durate per quanto durano: come testo {@code 123:00:00} verrebbe prima. */
    @Test
    void leDurateSiOrdinanoPerQuantoDurano() {
        List<Object> ordered = List.of("-838:59:59", "-02:00:00.5", "-02:00:00", "-01:30:25.123456",
                java.time.LocalTime.MIDNIGHT, java.time.LocalTime.of(1, 0, 0, 123_000), java.time.LocalTime.of(23, 0),
                "24:00:00", "123:00:00", "123:00:00.1");
        for (int i = 1; i < ordered.size(); i++) {
            assertTrue(DataCompare.compareKeys(List.of(ordered.get(i - 1)), List.of(ordered.get(i)), List.of(true),
                    List.of(false), false) < 0, ordered.get(i - 1) + " " + ordered.get(i));
        }
    }

    @Test
    void oreEIstantiSiConfrontanoELoScriptLiRiportaInteri(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            for (String t : List.of("A", "B")) {
                run(s, "CREATE TABLE " + t + " (ID INT PRIMARY KEY, ORA TIME(9), ISTANTE TIMESTAMP(6) WITH TIME ZONE,"
                        + " GIORNO DATE, LOCALE TIMESTAMP(6))");
            }
            run(s, "INSERT INTO A VALUES (1, TIME '01:00:00.000123', TIMESTAMP WITH TIME ZONE "
                    + "'2024-10-27 02:30:00+02:00', DATE '2024-02-29', TIMESTAMP '2024-03-31 02:10:17.456123')",
                    "INSERT INTO A VALUES (2, TIME '23:59:59.999999999', NULL, NULL, NULL)",
                    "INSERT INTO B VALUES (1, TIME '01:00:00.000987', TIMESTAMP WITH TIME ZONE "
                    + "'2024-10-27 02:30:00+01:00', DATE '2024-02-29', TIMESTAMP '2024-03-31 02:10:17.456123')");
            var a = new DataCompare.Source(s, "SELECT * FROM A ORDER BY ID");
            var b = new DataCompare.Source(s, "SELECT * FROM B ORDER BY ID");
            var r = new DataCompare().run(a, b, List.of("ID")).join();
            assertEquals(1, r.onlyLeft());
            assertEquals(List.of(1, 2), r.differences().getFirst().changed());
            var info = s.metadata().tableInfo(table("PUBLIC", "B")).join();
            var statements = DataCompareScript.statements(r, s.plugin(), info);
            apply(s, statements);
            assertTrue(new DataCompare().run(a, b, List.of("ID")).join().same(), statements.toString());
            var left = (deer.client.db.ExecutionResult.Rows) s.execute("SELECT COUNT(*) FROM (SELECT * FROM A EXCEPT "
                    + "SELECT * FROM B)", ExecutionOptions.DEFAULT).join();
            assertEquals("0", String.valueOf(left.rows().getFirst().getFirst()), statements.toString());
        }
    }
}
