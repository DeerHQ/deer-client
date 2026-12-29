package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.ExplainedArgumentException;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.NativeTool;
import deer.client.drivers.DriverLibrary;
import deer.client.sql.SqlFlavor;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Copia tra database, esecuzione di script, ricerca nei dati e comandi degli strumenti nativi. */
class StrumentiDatiTest {

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static ConnectionProfile sqlite(Path file) {
        return TransazioniSmartTest.sqlite(file, true, ConnectionOptions.DEFAULTS);
    }

    private static List<List<Object>> rows(DatabaseSession s, String sql) {
        return ((ExecutionResult.Rows) s.execute(sql, new ExecutionOptions(100, 10_000, false)).join()).rows();
    }

    private static MetaNode table(String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false);
    }

    @Test
    void unaTabellaSiCopiaDaSqliteAH2CreandolaColDdlDiH2(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("o.db")), null);
                var dst = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            src.execute("CREATE TABLE clienti (id INTEGER PRIMARY KEY, nome VARCHAR(40) NOT NULL, saldo DECIMAL(10,2), "
                    + "nota TEXT, foto BLOB)", ExecutionOptions.DEFAULT).join();
            src.execute("INSERT INTO clienti VALUES (1, 'Ada', 10.50, 'prima', X'0102')", ExecutionOptions.DEFAULT)
                    .join();
            for (int i = 2; i <= 1200; i++) {
                src.execute("INSERT INTO clienti VALUES (" + i + ", 'n" + i + "', " + i + ", NULL, NULL)",
                        ExecutionOptions.DEFAULT).join();
            }
            var info = src.metadata().tableInfo(table(null, "clienti")).join();
            MetaNode target = table("PUBLIC", "clienti");
            String ddl = TableCopy.createTableSql(info, target, dst.plugin());
            assertTrue(ddl.startsWith("CREATE TABLE \"PUBLIC\".\"clienti\""), ddl);
            assertFalse(ddl.endsWith(";"));
            var names = info.columns().stream().map(c -> c.name()).toList();
            var copy = new TableCopy();
            long n = copy.run(src, dst, new TableCopy.Mapping(info.table(), target, names, names), info, 100,
                    ExecutionOptions.DEFAULT).join();
            assertEquals(1200, n);
            assertEquals(1200, copy.copied());
            var first = rows(dst, "SELECT \"nome\", \"saldo\", \"nota\", \"foto\" FROM \"clienti\" WHERE \"id\" = 1")
                    .getFirst();
            assertEquals("Ada", first.get(0));
            assertEquals(0, new java.math.BigDecimal("10.50").compareTo((java.math.BigDecimal) first.get(1)));
            assertEquals("prima", first.get(2));
            assertEquals(1200L, ((Number) rows(dst, "SELECT COUNT(*) FROM \"clienti\"").getFirst().getFirst())
                    .longValue());
            var created = dst.metadata().tableInfo(target).join();
            assertEquals(List.of("id"), created.primaryKey(), "la chiave primaria passa alla copia");
        }
    }

    @Test
    void creareLaDestinazioneNonConfermaUnaModificaSenzaConsenso(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("o.db")), null);
                var dst = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            src.execute("CREATE TABLE ordini (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            src.execute("INSERT INTO ordini VALUES (1)", ExecutionOptions.DEFAULT).join();
            dst.execute("CREATE TABLE NOTE (id INTEGER PRIMARY KEY)", ExecutionOptions.DEFAULT).join();
            dst.setAutoCommit(false).join();
            dst.execute("INSERT INTO NOTE VALUES (3)", ExecutionOptions.DEFAULT).join();
            var info = src.metadata().tableInfo(table(null, "ordini")).join();
            var dest = table("PUBLIC", "ordini");
            var mapping = new TableCopy.Mapping(info.table(), dest, List.of("id"), List.of("id"));

            var asked = new ArrayList<DatabaseSession>();
            var refused = new TableCopy(problem -> false, target -> {
                asked.add(target);
                return false;
            });
            var failure = assertThrows(CompletionException.class,
                    () -> refused.run(src, dst, mapping, info, 1, ExecutionOptions.DEFAULT).join());
            assertInstanceOf(CancellationException.class, failure.getCause());
            assertEquals(List.of(dst), asked);
            assertFalse(refused.created());
            dst.rollback().join();
            assertEquals(List.of(), rows(dst, "SELECT id FROM NOTE"));

            dst.execute("INSERT INTO NOTE VALUES (3)", ExecutionOptions.DEFAULT).join();
            var accepted = new TableCopy(problem -> false, target -> true);
            assertEquals(1L, accepted.run(src, dst, mapping, info, 1, ExecutionOptions.DEFAULT).join());
            dst.rollback().join();
            assertEquals(List.of(List.of(3)), rows(dst, "SELECT id FROM NOTE"));
            assertEquals(List.of(), rows(dst, "SELECT \"id\" FROM \"ordini\""));

            dst.execute("INSERT INTO NOTE VALUES (4)", ExecutionOptions.DEFAULT).join();
            assertEquals(1L, new TableCopy().run(src, dst, mapping, null, 1, ExecutionOptions.DEFAULT).join());
            dst.rollback().join();
            assertEquals(List.of(List.of(3)), rows(dst, "SELECT id FROM NOTE"));
            assertEquals(List.of(), rows(dst, "SELECT \"id\" FROM \"ordini\""));
        }
    }

    @Test
    void laCopiaTraFileSqliteConservaValoreETipoDiOgniCella(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("o.db")), null);
                var dst = factory(dir).open(sqlite(dir.resolve("d.db")), null)) {
            src.execute("CREATE TABLE contenuti (id INTEGER PRIMARY KEY, allegato BLOB, quantita INTEGER)",
                    ExecutionOptions.DEFAULT).join();
            src.execute("""
                    INSERT INTO contenuti VALUES
                      (1, '0x4142', ''), (2, '[NULL]', '  '), (3, X'4142', 42), (4, '', NULL)
                    """, ExecutionOptions.DEFAULT).join();
            MetaNode table = table(null, "contenuti");
            var info = src.metadata().tableInfo(table).join();
            List<String> names = List.of("id", "allegato", "quantita");
            assertEquals(4, new TableCopy().run(src, dst, new TableCopy.Mapping(table, table, names, names), info,
                    1, ExecutionOptions.DEFAULT).join());
            String check = """
                    SELECT id, typeof(allegato), quote(allegato), typeof(quantita), quote(quantita)
                    FROM contenuti ORDER BY id
                    """;
            assertEquals(rows(src, check), rows(dst, check));
        }
    }

    @Test
    void leColonneSiAbbinanoPerNomeELaCopiaVaInUnaTabellaEsistente(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null);
                var dst = factory(dir).open(sqlite(dir.resolve("d.db")), null)) {
            src.execute("CREATE TABLE ORDINI (ID INT, CLIENTE VARCHAR(20), TOTALE DOUBLE)", ExecutionOptions.DEFAULT)
                    .join();
            src.execute("INSERT INTO ORDINI VALUES (1, 'Ada', 9.5), (2, 'Bea', 3.25)", ExecutionOptions.DEFAULT)
                    .join();
            dst.execute("CREATE TABLE ordini (totale REAL, id INTEGER, altro TEXT, cliente TEXT)",
                    ExecutionOptions.DEFAULT).join();
            // L'abbinamento per nome lo propone CsvImportPlan (data-transfer); qui è già fatto.
            List<String> from = List.of("TOTALE", "ID", "CLIENTE");
            List<String> to = List.of("totale", "id", "cliente");
            long n = new TableCopy().run(src, dst, new TableCopy.Mapping(table("PUBLIC", "ORDINI"),
                    table(null, "ordini"), from, to), null, 1, ExecutionOptions.DEFAULT).join();
            assertEquals(2, n);
            assertEquals(0, src.sideConnectionsLent(), "a copia finita la laterale dell'origine è già tornata");
            var r = rows(dst, "SELECT id, cliente, totale, altro FROM ordini ORDER BY id");
            assertEquals(List.of(2L, "Bea", 3.25), List.of(((Number) r.get(1).get(0)).longValue(), r.get(1).get(1),
                    ((Number) r.get(1).get(2)).doubleValue()));
            assertEquals(null, r.getFirst().get(3));
        }
    }

    /** SQLite tiene un decimale come un numero a 64 bit: la copia lo dice prima di scriverlo. */
    @Test
    void unValoreCheCambierebbeSiChiedePrimaDiScriverlo(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null);
                var dst = factory(dir).open(sqlite(dir.resolve("d.db")), null)) {
            src.execute("CREATE TABLE MISURE (ID INT PRIMARY KEY, N DECIMAL(38,20))", ExecutionOptions.DEFAULT).join();
            src.execute("INSERT INTO MISURE VALUES (1, 12.5), (2, 0.12345678901234567891), (3, 0.12345678901234567892)",
                    ExecutionOptions.DEFAULT).join();
            var info = src.metadata().tableInfo(table("PUBLIC", "MISURE")).join();
            List<String> names = List.of("ID", "N");
            var refused = new TableCopy.Mapping(info.table(), table(null, "rifiutata"), names, names);
            var e = org.junit.jupiter.api.Assertions.assertThrows(java.util.concurrent.CompletionException.class,
                    () -> new TableCopy().run(src, dst, refused, info, 1, ExecutionOptions.DEFAULT).join());
            assertTrue(e.getMessage().contains("0.12345678901234567891"), e.getMessage());
            assertEquals("0", rows(dst, "SELECT count(*) FROM rifiutata").getFirst().getFirst().toString());
            var problems = new java.util.ArrayList<String>();
            var accepted = new TableCopy.Mapping(info.table(), table(null, "accettata"), names, names);
            assertEquals(3L, new TableCopy(p -> problems.add(p.getMessage())).run(src, dst, accepted, info, 1,
                    ExecutionOptions.DEFAULT).join());
            assertEquals(1, problems.size(), "un sì vale per tutte le righe: " + problems);
            // In una tabella che c'è già i tipi li ha scelti chi l'ha creata: nessuna domanda.
            assertEquals(3L, new TableCopy().run(src, dst, refused, null, 1, ExecutionOptions.DEFAULT).join());
        }
    }

    /** Un decimale senza limiti, un BIGINT e nove decimali di secondo: sullo stesso motore non cambia niente. */
    @Test
    void unaCopiaSulloStessoMotoreHaGliStessiValori(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE A (ID INT PRIMARY KEY, N DECIMAL(45,20), D DECFLOAT, T TIME(9), TS TIMESTAMP(9))",
                    ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO A VALUES (1, 0.12345678901234567891, 12.000000000001, '23:59:59.999999999', "
                    + "'2026-03-29 02:30:00.123456789'), (2, NULL, NULL, NULL, NULL)", ExecutionOptions.DEFAULT).join();
            var info = s.metadata().tableInfo(table("PUBLIC", "A")).join();
            var names = info.columns().stream().map(c -> c.name()).toList();
            assertEquals(2L, new TableCopy().run(s, s, new TableCopy.Mapping(info.table(), table("PUBLIC", "B"), names,
                    names), info, 10, ExecutionOptions.DEFAULT).join());
            assertEquals(List.of(), rows(s, "SELECT * FROM A EXCEPT SELECT * FROM B"));
            assertEquals("23:59:59.999999999", rows(s, "SELECT T FROM A WHERE ID = 1").getFirst().getFirst(),
                    "la griglia non toglie i decimali");
        }
    }

    /** Date, ore, UUID e array diventano testo leggibile dove la destinazione tiene testo. */
    @Test
    void dateEOreArrivanoInSqliteComeTestoIsoETornanoUguali(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null);
                var dst = factory(dir).open(sqlite(dir.resolve("d.db")), null)) {
            String columns = "(ID INT PRIMARY KEY, D DATE, T TIME(6), TS TIMESTAMP(6), "
                    + "TZ TIMESTAMP(6) WITH TIME ZONE, U UUID, A INTEGER ARRAY, C CLOB)";
            src.execute("CREATE TABLE ORE " + columns, ExecutionOptions.DEFAULT).join();
            src.execute("CREATE TABLE RITORNO " + columns, ExecutionOptions.DEFAULT).join();
            src.execute("INSERT INTO ORE VALUES (1, DATE '2026-01-31', TIME '10:00:00', TIMESTAMP '2026-01-31 10:00:00', "
                    + "TIMESTAMP WITH TIME ZONE '2026-01-31 10:00:00+05:30', '6f1c2a3e-0000-4000-8000-000000000001', "
                    + "ARRAY[1, NULL, 3], REPEAT('x', 100000)), (2, NULL, TIME '10:11:12.345678', "
                    + "TIMESTAMP '2026-03-29 02:30:00.000001', NULL, NULL, NULL, NULL)", ExecutionOptions.DEFAULT).join();
            var info = src.metadata().tableInfo(table("PUBLIC", "ORE")).join();
            var names = info.columns().stream().map(c -> c.name()).toList();
            MetaNode target = table(null, "ORE");
            assertEquals(2, new TableCopy().run(src, dst, new TableCopy.Mapping(info.table(), target, names, names),
                    info, 100, ExecutionOptions.DEFAULT).join());
            assertEquals(List.of(
                    List.of("2026-01-31", "10:00:00", "2026-01-31 10:00:00", "2026-01-31 10:00:00+05:30",
                            "6f1c2a3e-0000-4000-8000-000000000001", "{1,NULL,3}", 100000),
                    java.util.Arrays.asList(null, "10:11:12.345678", "2026-03-29 02:30:00.000001", null, null, null,
                            null)),
                    rows(dst, "SELECT D || '', T || '', TS || '', TZ || '', U || '', A || '', length(C) FROM ORE "
                            + "ORDER BY ID"));
            assertEquals(List.of(List.of("text", "text", "text", "text")),
                    rows(dst, "SELECT typeof(D), typeof(T), typeof(TS), typeof(TZ) FROM ORE WHERE ID = 1"));

            // Lo stesso testo si rilegge: la copia di ritorno ha gli stessi valori.
            List<String> back = List.of("ID", "D", "T", "TS", "TZ", "U", "C");
            new TableCopy().run(dst, src, new TableCopy.Mapping(target, table("PUBLIC", "RITORNO"), back, back), null,
                    100, ExecutionOptions.DEFAULT).join();
            assertEquals(2L, ((Number) rows(src, "SELECT COUNT(*) FROM ORE O JOIN RITORNO R ON (O.ID, O.T, O.TS) = "
                    + "(R.ID, R.T, R.TS) AND O.D IS NOT DISTINCT FROM R.D AND O.TZ IS NOT DISTINCT FROM R.TZ "
                    + "AND O.U IS NOT DISTINCT FROM R.U").getFirst().getFirst()).longValue());
        }
    }

    /** Verso lo stesso motore un array resta un array e un'ora tiene i decimali, anche nella tabella creata. */
    @Test
    void traDueH2NonSiPerdeNiente(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            src.execute("CREATE TABLE A (ID INT, T TIME(6), TZ TIMESTAMP(6) WITH TIME ZONE, V INTEGER ARRAY)",
                    ExecutionOptions.DEFAULT).join();
            src.execute("INSERT INTO A VALUES (1, TIME '10:11:12.345678', "
                    + "TIMESTAMP WITH TIME ZONE '2026-01-31 10:00:00.5+05:30', ARRAY[1, NULL])",
                    ExecutionOptions.DEFAULT).join();
            var info = src.metadata().tableInfo(table("PUBLIC", "A")).join();
            var names = List.of("ID", "T", "TZ");
            new TableCopy().run(src, src, new TableCopy.Mapping(info.table(), table("PUBLIC", "B"), names, names), info,
                    100, ExecutionOptions.DEFAULT).join();
            assertEquals(rows(src, "SELECT T, TZ FROM A"), rows(src, "SELECT T, TZ FROM B"));
            src.execute("CREATE TABLE C (V INTEGER ARRAY)", ExecutionOptions.DEFAULT).join();
            new TableCopy().run(src, src, new TableCopy.Mapping(info.table(), table("PUBLIC", "C"), List.of("V"),
                    List.of("V")), null, 100, ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(List.of("{1,NULL}", 2)), rows(src, "SELECT V, CARDINALITY(V) FROM C"));
        }
    }

    /** Una lettura per un file dà i testi interi; quella della griglia un'anteprima che si riconosce. */
    @Test
    void iTestiLunghiEsconoInteriSoloAChiLiScrive(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(TransazioniSmartTest.h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            int limit = ValueFormatter.LOB_PREVIEW;
            String sql = "SELECT CAST(REPEAT('à', 1000000) AS CLOB), REPEAT('b', 1000000), REPEAT('c', " + limit
                    + "), REPEAT('d', " + (limit - 1) + ") || '…'";
            List<List<Object>> rows = new java.util.ArrayList<>();
            var sink = new deer.client.db.RowSink() {
                @Override
                public void start(List<deer.client.db.ColumnInfo> columns) { }

                @Override
                public void row(List<Object> values) {
                    rows.add(values);
                }

                @Override
                public void end() { }
            };
            s.stream(sql, ExecutionOptions.DEFAULT.withWholeValues(true), sink).join();
            assertEquals(List.of("à".repeat(1_000_000), "b".repeat(1_000_000), "c".repeat(limit),
                    "d".repeat(limit - 1) + "…"), rows.getFirst());
            List<Object> shown = rows(s, sql).getFirst();
            assertEquals("à".repeat(limit) + "…", shown.get(0));
            // I puntini del valore non sono quelli dell'anteprima.
            assertEquals(List.of(true, true, false, false), shown.stream().map(ValueFormatter::isPreview).toList());
        }
    }

    @Test
    void unaCopiaAnnullataNonLasciaRigheNellaDestinazione(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("a.db")), null);
                var dst = factory(dir).open(sqlite(dir.resolve("b.db")), null)) {
            src.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            src.execute("WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < 200000) "
                    + "INSERT INTO t SELECT i FROM n", ExecutionOptions.DEFAULT).join();
            dst.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            var copy = new TableCopy();
            var future = copy.run(src, dst, new TableCopy.Mapping(table(null, "t"), table(null, "t"), List.of("id"),
                    List.of("id")), null, 10, ExecutionOptions.DEFAULT);
            while (copy.copied() < 10 && !future.isDone()) {
                Thread.onSpinWait();
            }
            copy.cancel();
            var e = TransazioniSmartTest.catchIt(future::join);
            assertInstanceOf(CompletionException.class, e);
            assertEquals(0L, ((Number) rows(dst, "SELECT COUNT(*) FROM t").getFirst().getFirst()).longValue());
        }
    }

    /** Chi copia deve sapere se la tabella è rimasta, vuota, o se non è mai nata. */
    @Test
    void laCopiaNonRiuscitaDiceSeLaTabellaEStataCreata(@TempDir Path dir) throws Exception {
        try (var src = factory(dir).open(sqlite(dir.resolve("a.db")), null);
                var dst = factory(dir).open(sqlite(dir.resolve("b.db")), null)) {
            src.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            var info = src.metadata().tableInfo(table(null, "t")).join();
            var mapping = new TableCopy.Mapping(table(null, "manca"), table(null, "t"), List.of("id"), List.of("id"));
            var first = new TableCopy();
            TransazioniSmartTest.catchIt(first.run(src, dst, mapping, info, 10, ExecutionOptions.DEFAULT)::join);
            assertTrue(first.created(), "la tabella c'è, le righe no");
            var second = new TableCopy();
            TransazioniSmartTest.catchIt(second.run(src, dst, mapping, info, 10, ExecutionOptions.DEFAULT)::join);
            assertFalse(second.created(), "la tabella c'era già");
            var third = new TableCopy();
            third.cancel();
            TransazioniSmartTest.catchIt(third.create(dst, table(null, "nuova"), info, ExecutionOptions.DEFAULT)::join);
            assertFalse(third.created(), "annullata prima di cominciare");
        }
    }

    /**
     * Su SQLite l'annullamento vale per la connessione: arrivato tardi fermava l'istruzione dopo.
     * Qui arriva tardi di sicuro, perché i thread che lo mandano al driver sono tutti occupati.
     */
    @Test
    void unAnnullamentoInRitardoNonFermaLIstruzioneDopo(@TempDir Path dir) throws Exception {
        String count = "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < %d) "
                + "SELECT COUNT(*) FROM n";
        var release = new java.util.concurrent.CountDownLatch(1);
        try (var s = factory(dir).open(sqlite(dir.resolve("c.db")), null)) {
            var pool = java.util.concurrent.ForkJoinPool.commonPool();
            for (int i = 0; i < pool.getParallelism(); i++) {
                pool.execute(() -> {
                    try {
                        release.await();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                });
            }
            var first = s.execute(count.formatted(3_000_000), ExecutionOptions.DEFAULT);
            Thread.sleep(100);
            s.cancel();
            first.handle((r, e) -> null).join(); // finita o annullata: conta solo quella dopo
            var second = s.execute(count.formatted(5_000_000), ExecutionOptions.DEFAULT);
            Thread.sleep(200);
            release.countDown();
            var rows = ((ExecutionResult.Rows) second.join()).rows();
            assertEquals(5_000_000L, ((Number) rows.getFirst().getFirst()).longValue());
        } finally {
            release.countDown();
        }
    }

    @Test
    void unoScriptSiFermaAlPrimoErroreOppureContinua(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("s.db")), null)) {
            String script = "CREATE TABLE t (id INTEGER);\nINSERT INTO t VALUES (1);\nINSERT INTO manca VALUES (2);\n"
                    + "INSERT INTO t VALUES (3);\n";
            List<String> statements = ScriptRunner.statements(script, s.plugin().flavor());
            assertEquals(4, statements.size());
            List<ScriptRunner.Step> steps = Collections.synchronizedList(new ArrayList<>());
            var stop = new ScriptRunner(s).run(statements, true, ExecutionOptions.DEFAULT, steps::add).join();
            assertEquals(new ScriptRunner.Outcome(2, 1, 4, false), stop);
            assertEquals(3, steps.size());
            assertFalse(steps.get(2).ok());
            assertTrue(steps.get(2).error().contains("manca"), steps.get(2).error());

            s.execute("DELETE FROM t WHERE id > 0", ExecutionOptions.DEFAULT.confirm()).join();
            var go = new ScriptRunner(s).run(statements.subList(1, 4), false, ExecutionOptions.DEFAULT, x -> { })
                    .join();
            assertEquals(new ScriptRunner.Outcome(2, 1, 3, false), go);
            assertEquals(2L, ((Number) rows(s, "SELECT COUNT(*) FROM t").getFirst().getFirst()).longValue());
        }
    }

    @Test
    void goConConteggioFermaLoScriptPrimaDiQualsiasiScrittura() {
        String script = "INSERT INTO t VALUES (1);\r\n  go\t2 -- ripeti\r\nSELECT * FROM t;";
        var error = assertThrows(ExplainedArgumentException.class,
                () -> ScriptRunner.statements(script, SqlFlavor.SQLSERVER));
        assertEquals(EngineProblem.BATCH_COUNT_UNSUPPORTED, error.explanation().code());
        assertEquals(List.of("SELECT '\nGO 2\n'", "SELECT 2"), ScriptRunner.statements(
                "SELECT '\nGO 2\n';\nGO\n/*\nGO 3\n*/\nSELECT 2;", SqlFlavor.SQLSERVER));
    }

    @Test
    void laRicercaNeiDatiTrovaIlTestoInTutteLeColonneTestualiConUnLimite(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("r.db")), null)) {
            s.execute("CREATE TABLE clienti (id INTEGER, nome TEXT, citta TEXT)", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE TABLE note (id INTEGER, testo TEXT)", ExecutionOptions.DEFAULT).join();
            s.execute("CREATE TABLE numeri (n INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO clienti VALUES (1, 'Ada', 'Roma'), (2, 'Bea', 'ROMAGNA'), (3, 'Ciro', 'Napoli'), "
                    + "(4, 'Roma Bea', 'Milano')", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO note VALUES (1, 'nulla da dire'), (2, 'l''arco di roma')", ExecutionOptions.DEFAULT)
                    .join();
            List<DataSearch.Hit> seen = Collections.synchronizedList(new ArrayList<>());
            var hits = new DataSearch(s).run(null, null, "roma", 2, seen::add).join();
            assertEquals(2, hits.size());
            var clienti = hits.stream().filter(h -> h.table().name().equals("clienti")).findFirst().orElseThrow();
            assertEquals(2, clienti.rows(), "al massimo il limite per tabella");
            var note = hits.stream().filter(h -> h.table().name().equals("note")).findFirst().orElseThrow();
            assertEquals(1, note.rows());
            assertEquals("", note.error());
            assertEquals(3L, rows(s, clienti.query()).size(), "la query da aprire mostra tutte le righe trovate");
            assertEquals(hits.size(), seen.size());
            var apostrofo = new DataSearch(s).run(null, null, "l'arco", 10, x -> { }).join();
            assertEquals(1, apostrofo.size(), "l'apostrofo non rompe la query");
            s.execute("INSERT INTO numeri VALUES (94711)", ExecutionOptions.DEFAULT).join();
            var numero = new DataSearch(s).run(null, null, "471", 10, x -> { }).join();
            assertEquals(List.of("numeri"), numero.stream().map(h -> h.table().name()).toList(),
                    "un numero si cerca come testo");
            assertTrue(clienti.more(), "clienti ha più righe del limite");
            assertFalse(note.more());
            // Il testo cercato è un parametro: apici e barre rovesciate non diventano SQL.
            var barra = new DataSearch(s).run(null, null, "x\\' OR 1=1 -- ", 10, x -> { }).join();
            assertEquals(0, barra.size(), "nessuna riga e nessun errore: " + barra);
        }
    }

    /** Con migliaia di tabelle il driver SQLite superava il limite SQL già leggendo le colonne. */
    @Test
    void laRicercaNeiDatiRaggiungeLeUltimeTabelleDiUnGrandeArchivioSqlite(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("large.db");
        try (var connection = java.sql.DriverManager.getConnection("jdbc:sqlite:" + file);
                var st = connection.createStatement()) {
            connection.setAutoCommit(false);
            for (int i = 1; i <= 5002; i++) {
                st.execute("CREATE TABLE xmill_" + i + " (id INTEGER PRIMARY KEY, etichetta TEXT)");
            }
            st.execute("INSERT INTO xmill_5000 VALUES (1, 'Punto5000')");
            st.execute("INSERT INTO xmill_5001 VALUES (1, 'Punto5001')");
            st.execute("INSERT INTO xmill_5002 VALUES (2, 'AltroPunto')");
            connection.commit();
        }
        try (var s = factory(dir).open(sqlite(file), null)) {
            var hits = new DataSearch(s).run(null, null, "Punto5001", 100, x -> { }).join();
            assertEquals(1, hits.size());
            var hit = hits.getFirst();
            assertEquals("xmill_5001", hit.table().name());
            assertEquals("", hit.error());
            assertEquals(1, hit.rows());
            assertFalse(hit.more());
        }
    }

    /** {@code %}, {@code _} e la barra rovesciata si cercano come sono scritti. */
    @Test
    void laRicercaNeiDatiPrendeIlTestoAllaLettera(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("l.db")), null)) {
            s.execute("CREATE TABLE citta (id INTEGER PRIMARY KEY, piazza TEXT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO citta VALUES (1, 'Punto'), (2, NULL), (3, ''), (4, '10%'), (5, 'a_b!'), "
                    + "(6, 'C:\\x')", ExecutionOptions.DEFAULT).join();
            for (var expected : Map.of("%", 4, "_", 5, "B!", 5, "_b!", 5, "\\X", 6, "unt", 1).entrySet()) {
                var hits = new DataSearch(s).run(null, null, expected.getKey(), 10, x -> { }).join();
                assertEquals(1, hits.size(), expected.getKey());
                assertEquals(1, hits.getFirst().rows(), expected.getKey());
                assertEquals(expected.getValue(), ((Number) rows(s, hits.getFirst().query()).getFirst().getFirst())
                        .intValue(), hits.getFirst().query());
            }
            assertEquals("UPPER(\"a\") LIKE UPPER('%unt%')", DataSearch.condition(s.plugin(), List.of("\"a\""),
                    "unt"), "senza caratteri speciali la query resta semplice");
        }
    }

    /** Il plugin vero, ma con una conversione che il server rifiuta per le colonne con quel nome. */
    private static deer.client.db.DatabasePlugin refusing(deer.client.db.DatabasePlugin real, String column) {
        return (deer.client.db.DatabasePlugin) java.lang.reflect.Proxy.newProxyInstance(
                StrumentiDatiTest.class.getClassLoader(), new Class<?>[] {deer.client.db.DatabasePlugin.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("searchableText")
                            && ((deer.client.db.ColumnDef) args[0]).name().equals(column)) {
                        return java.util.Optional.of("funzione_che_non_esiste(\"" + column + "\")");
                    }
                    try {
                        return method.invoke(real, args);
                    } catch (java.lang.reflect.InvocationTargetException e) {
                        throw e.getCause();
                    }
                });
    }

    @Test
    void unaColonnaCheIlServerRifiutaNonFaSaltareLeAltre(@TempDir Path dir) throws Exception {
        var profile = sqlite(dir.resolve("c.db"));
        try (var first = factory(dir).open(profile, null)) {
            first.execute("CREATE TABLE t (guasta TEXT, nome TEXT)", ExecutionOptions.DEFAULT).join();
            first.execute("CREATE TABLE sola (guasta TEXT)", ExecutionOptions.DEFAULT).join();
            first.execute("INSERT INTO t VALUES ('x', 'Roma')", ExecutionOptions.DEFAULT).join();
            String url = first.plugin().jdbcUrl(profile);
            ConnectionFactory.Opener opener = () -> {
                try {
                    return java.sql.DriverManager.getConnection(url);
                } catch (java.sql.SQLException e) {
                    throw DatabaseException.of(e);
                }
            };
            try (var s = new DatabaseSession(profile, refusing(first.plugin(), "guasta"), opener.open(), opener)) {
                var hits = new DataSearch(s).run(null, null, "roma", 10, x -> { }).join();
                var t = hits.stream().filter(h -> h.table().name().equals("t")).findFirst().orElseThrow();
                assertEquals("", t.error());
                assertEquals(1, t.rows());
                assertFalse(t.query().contains("guasta"), "la query da aprire non usa la colonna rifiutata");
                var sola = hits.stream().filter(h -> h.table().name().equals("sola")).findFirst().orElseThrow();
                assertTrue(sola.error().contains("funzione_che_non_esiste"), "senza altre colonne l'errore si vede");
            }
        }
    }

    /** In SQLite il tipo dichiarato non lega i valori. */
    @Test
    void unTestoInUnaColonnaDiInteriDiSqliteSiTrova(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("z.db")), null)) {
            s.execute("CREATE TABLE zone (cap INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO zone VALUES (50123), ('Roma')", ExecutionOptions.DEFAULT).join();
            var hits = new DataSearch(s).run(null, null, "roma", 10, x -> { }).join();
            assertEquals(1, hits.size());
            assertEquals(1, hits.getFirst().rows());
            assertEquals(List.of(List.of("Roma")), rows(s, hits.getFirst().query()));
            assertEquals(1, new DataSearch(s).run(null, null, "501", 10, x -> { }).join().size());
        }
    }

    @Test
    void unTestoConLettereNonSiCercaTraINumeri() {
        var numero = new deer.client.db.ColumnDef("n", "integer", java.sql.Types.INTEGER, 0, 0, true, null, false,
                "", 1);
        var testo = new deer.client.db.ColumnDef("t", "text", java.sql.Types.VARCHAR, 0, 0, true, null, false, "", 2);
        assertFalse(DataSearch.mayContain(numero, "Roma"));
        assertTrue(DataSearch.mayContain(numero, "12%"));
        assertTrue(DataSearch.mayContain(numero, "NaN"));
        assertTrue(DataSearch.mayContain(testo, "Roma"));
    }

    @Test
    void ilComandoNativoRifiutaIValoriCheSarebberoOpzioni() {
        var tool = new NativeTool("dump", List.of("--host={host}", "-U", "{user}", "--file={file}", "{database}"),
                "DB_PASSWORD", deer.client.db.DbText.NONE.text());
        for (String[] v : new String[][] {{"db.local", "ada", "--file=/tmp/altro"}, {"db.local", "-W", "negozio"},
                {"-h", "ada", "negozio"}, {"db.local", "ada", "host=altro.invalid dbname=x"},
                {"db.local", "ada", "esempio://altro.invalid/x"}}) {
            var profile = new ConnectionProfile("x", "x", "esempio", v[0], 0, v[2], v[1], "", Map.of(),
                    Environment.DEV, "", false, true, false);
            assertThrows(DatabaseException.class, () -> NativeCommand.build(tool, Path.of("dump"),
                    profile, 5432, Path.of("/tmp/out.sql"), null), String.join(" ", v));
        }
    }

    @Test
    void ilComandoNativoTieneLaPasswordNellAmbienteENonNegliArgomenti() throws Exception {
        var tool = new NativeTool("dump", List.of("--host={host}", "--port={port}", "-U", "{user}", "--file={file}",
                "{database}"), "DB_PASSWORD", deer.client.db.DbText.NONE.text());
        var profile = new ConnectionProfile("x", "x", "postgresql", "db.local", 0, "negozio", "ada", "", Map.of(),
                Environment.DEV, "", false, true, false);
        char[] secret = "pass-segreta".toCharArray();
        // Eseguibile e file arrivano al programma come li scrive il sistema: su Windows
        // con la barra rovesciata, e il file con l'unità davanti perché è reso assoluto.
        Path exe = Path.of("/usr/bin/dump");
        Path out = Path.of("/tmp/out.sql");
        var cmd = NativeCommand.build(tool, exe, profile, 5432, out, secret);
        assertEquals(List.of(exe.toString(), "--host=db.local", "--port=5432", "-U", "ada",
                "--file=" + out.toAbsolutePath(), "negozio"), cmd.command());
        assertTrue(Path.of(cmd.command().get(5).substring("--file=".length())).isAbsolute(),
                "il file di backup è un percorso assoluto");
        assertTrue(cmd.command().stream().noneMatch(a -> a.contains("pass-segreta")));
        assertEquals(Map.of("DB_PASSWORD", "pass-segreta"), cmd.environment());
        assertFalse(cmd.toString().contains("pass-segreta"));

        var noUser = new ConnectionProfile("x", "x", "postgresql", "", 0, "negozio", "", "", Map.of(),
                Environment.DEV, "", false, true, false);
        Path other = Path.of("/tmp/o.sql");
        var local = NativeCommand.build(tool, Path.of("dump"), noUser, 5432, other, null);
        assertEquals(List.of("dump", "--file=" + other.toAbsolutePath(), "negozio"), local.command(),
                "senza server e senza utente le opzioni si tolgono, anche -U separato");
        assertEquals(Map.of(), local.environment());
    }

    @Test
    void ilProgrammaSiCercaNellaCartellaIndicataPrimaCheNelPath(@TempDir Path dir) throws Exception {
        Path exe = dir.resolve("strumento-prova");
        java.nio.file.Files.writeString(exe, "#!/bin/sh\necho ciao\n");
        assertTrue(exe.toFile().setExecutable(true));
        assertEquals(exe, NativeCommand.locate("strumento-prova", dir).orElseThrow());
        assertTrue(NativeCommand.locate("strumento-che-non-esiste-davvero", dir).isEmpty());
    }

    /** Nel PATH il nome storico può essere del programma di un altro motore. */
    @Test
    void ilNomeNuovoDiUnoStrumentoVinceNelPathEQuelloStoricoNellaCartellaScelta(@TempDir Path dir) throws Exception {
        List<String> names = List.of("nuovo", "storico");
        Path first = program(dir, "mysql", "storico");
        Path second = program(dir, "mariadb", "nuovo");
        String path = first.getParent() + java.io.File.pathSeparator + second.getParent();
        assertEquals(second, NativeCommand.locate(names, null, path).orElseThrow());
        assertEquals(first, NativeCommand.locate(names, null, first.getParent().toString()).orElseThrow());
        assertEquals(first, NativeCommand.locate(names, first.getParent(), path).orElseThrow());
        assertEquals(second, NativeCommand.locate(names, second.getParent(), first.getParent().toString())
                .orElseThrow());
        assertEquals(second, NativeCommand.locate(names, dir, path).orElseThrow());
        assertTrue(NativeCommand.locate(names, dir, null).isEmpty());
        assertEquals(first, NativeCommand.locate(new NativeTool("nuovo", List.of(), "", null, List.of("storico")),
                first.getParent()).orElseThrow());
    }

    private static Path program(Path dir, String folder, String name) throws Exception {
        Path exe = java.nio.file.Files.createDirectories(dir.resolve(folder)).resolve(name);
        java.nio.file.Files.writeString(exe, "#!/bin/sh\n");
        assertTrue(exe.toFile().setExecutable(true));
        return exe;
    }

    @Test
    void lerroreDiUnaRicercaVuotaSiSpiega(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("v.db")), null)) {
            var e = TransazioniSmartTest.catchIt(() -> new DataSearch(s).run(null, null, " ", 5, x -> { }).join());
            assertInstanceOf(DatabaseException.class, e.getCause());
        }
    }
}
