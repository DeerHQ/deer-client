package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.IsolationLevel;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Modalità smart, livello di isolamento, log della transazione e impostazioni d'avvio, su SQLite e H2. */
class TransazioniSmartTest {

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    static ConnectionProfile sqlite(Path file, boolean autoCommit, ConnectionOptions options) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, file.toString(), "", "", Map.of(),
                Environment.DEV, "", false, autoCommit, false, options);
    }

    static ConnectionProfile h2(Path dir, boolean autoCommit, ConnectionOptions options) {
        return new ConnectionProfile("h", "prova-h2", "h2", "", 0, dir.resolve("h2db").toString(), "sa", "",
                Map.of(), Environment.DEV, "", false, autoCommit, false, options);
    }

    private static long count(DatabaseSession s, String sql) {
        var r = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    @Test
    void laModalitaSmartPassaAlManualeAllaPrimaModificaETornaAutoDopoIlCommit(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSmartCommit(true);
        Path file = dir.resolve("s.db");
        try (var s = factory(dir).open(sqlite(file, false, options), null);
                var other = factory(dir).open(sqlite(file, true, ConnectionOptions.DEFAULTS), null)) {
            assertTrue(s.isSmartCommit());
            assertTrue(s.isAutoCommit(), "in modalità smart si parte in auto-commit anche se il profilo dice manuale");
            s.execute("SELECT 1", ExecutionOptions.DEFAULT).join();
            assertTrue(s.isAutoCommit(), "una lettura non apre la transazione");
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            assertFalse(s.isAutoCommit(), "la prima modifica spegne l'auto-commit");
            assertTrue(s.hasOpenTransaction());
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of("CREATE TABLE t (id INTEGER)", "INSERT INTO t VALUES (1)"), s.transactionLog());
            s.commit().join();
            assertTrue(s.isAutoCommit(), "dopo il commit si torna all'auto-commit");
            assertFalse(s.hasOpenTransaction());
            assertEquals(List.of(), s.transactionLog());
            assertEquals(1, count(other, "SELECT COUNT(*) FROM t"), "il commit è arrivato al file");

            s.execute("INSERT INTO t VALUES (2)", ExecutionOptions.DEFAULT).join();
            assertFalse(s.isAutoCommit());
            s.rollback().join();
            assertTrue(s.isAutoCommit());
            assertEquals(1, count(s, "SELECT COUNT(*) FROM t"), "il rollback ha annullato la seconda riga");
        }
    }

    private static deer.client.db.RowSink sink(List<Object> values, boolean fails) {
        return new deer.client.db.RowSink() {
            @Override
            public void start(List<deer.client.db.ColumnInfo> columns) {}

            @Override
            public void row(List<Object> row) throws java.io.IOException {
                if (fails) {
                    throw new java.io.IOException("disco pieno");
                }
                values.add(row.getFirst());
            }

            @Override
            public void end() {}
        };
    }

    /** Un {@code @export} di una modifica: prima la modalità smart la confermava, e il registro la taceva. */
    @Test
    void lExportDiUnaModificaRestaNellaTransazione(@TempDir Path dir) throws Exception {
        for (var options : List.of(ConnectionOptions.DEFAULTS.withSmartCommit(true), ConnectionOptions.DEFAULTS)) {
            Path file = dir.resolve(options.smartCommit() + ".db");
            String update = "UPDATE t SET n = n + 81 WHERE id = 1 RETURNING n";
            try (var s = factory(dir).open(sqlite(file, false, options), null);
                    var other = factory(dir).open(sqlite(file, true, ConnectionOptions.DEFAULTS), null)) {
                s.execute("CREATE TABLE t (id INTEGER, n INTEGER)", ExecutionOptions.DEFAULT).join();
                s.execute("INSERT INTO t VALUES (1, 0)", ExecutionOptions.DEFAULT).join();
                s.commit().join();

                List<Object> exported = new java.util.ArrayList<>();
                s.stream(update, ExecutionOptions.DEFAULT, sink(exported, false)).join();
                assertEquals("[81]", exported.toString());
                assertFalse(s.isAutoCommit());
                assertTrue(s.hasOpenTransaction());
                assertEquals(List.of(update), s.transactionLog());
                assertEquals(0, count(other, "SELECT n FROM t"), "l'export ha confermato la modifica");

                // Ciò che non si esporta non resta a metà: il lavoro di prima sì.
                for (var failing : List.of(s.stream(update, ExecutionOptions.DEFAULT, sink(exported, true)),
                        s.stream("UPDATE t SET n = 5 WHERE id = 1", ExecutionOptions.DEFAULT, sink(exported, false)),
                        s.stream("CREATE TABLE u (x)", ExecutionOptions.DEFAULT, sink(exported, false)),
                        s.stream("COMMIT", ExecutionOptions.DEFAULT, sink(exported, false)))) {
                    org.junit.jupiter.api.Assertions.assertThrows(CompletionException.class, failing::join);
                }
                assertEquals(81, count(s, "SELECT n FROM t"));
                assertEquals(0, count(s, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'u'"));
                assertEquals(List.of(update), s.transactionLog());
                s.rollback().join();
                assertEquals(0, count(s, "SELECT n FROM t"));
                assertEquals(options.smartCommit(), s.isAutoCommit());
            }
        }
    }

    @Test
    void unExportFallitoComePrimaModificaTornaAllAutoCommit(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("f.db"), true,
                ConnectionOptions.DEFAULTS.withSmartCommit(true)), null)) {
            s.execute("CREATE TABLE t (n INTEGER)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            var export = s.stream("INSERT INTO t VALUES (1) RETURNING n", ExecutionOptions.DEFAULT,
                    sink(new java.util.ArrayList<>(), true));
            org.junit.jupiter.api.Assertions.assertThrows(CompletionException.class, export::join);
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
            assertEquals(0, count(s, "SELECT COUNT(*) FROM t"));
        }
    }

    @Test
    void chiAscoltaLaTransazioneSaSeSiAprePoiSeSiConfermaOSiAnnulla(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS;
        Path file = dir.resolve("a.db");
        try (var s = factory(dir).open(sqlite(file, false, options), null)) {
            var heard = new java.util.concurrent.CopyOnWriteArrayList<DatabaseSession.TransactionChange>();
            s.onTransactionChange(heard::add);
            var state = DatabaseSession.TransactionChange.STATE;
            var undone = DatabaseSession.TransactionChange.UNDONE;
            s.execute("SELECT 1", ExecutionOptions.DEFAULT).join();
            s.rollback().join();
            assertEquals(List.of(), heard, "una lettura, o un rollback senza modifiche, non cambia niente");
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(state), heard, "si avvisa quando si apre, non a ogni modifica");
            s.commit().join();
            assertEquals(List.of(state, state), heard);

            heard.clear();
            s.execute("INSERT INTO t VALUES (2)", ExecutionOptions.DEFAULT).join();
            s.rollback().join();
            assertEquals(List.of(state, undone), heard);

            heard.clear();
            s.setAutoCommit(true).join();
            s.setAutoCommit(false).join();
            assertEquals(List.of(state, state), heard);

            heard.clear();
            s.execute("INSERT INTO t VALUES (3)", ExecutionOptions.DEFAULT).join();
            s.execute("ROLLBACK", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(state, undone), heard, "anche il ROLLBACK scritto nell'editor");
        }
    }

    @Test
    void unaModificaSmartCheFallisceNonLasciaLaTransazioneAperta(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSmartCommit(true);
        try (var s = factory(dir).open(sqlite(dir.resolve("f.db"), true, options), null)) {
            var e = assertInstanceOf(CompletionException.class, catchIt(() -> s.execute(
                    "INSERT INTO manca VALUES (1)", ExecutionOptions.DEFAULT).join()));
            assertInstanceOf(DatabaseException.class, e.getCause());
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
        }
    }

    @Test
    void unCommitScrittoNellEditorChiudeLaTransazioneSmart(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS.withSmartCommit(true);
        try (var s = factory(dir).open(h2(dir, true, options), null)) {
            s.execute("CREATE TABLE t (id INT)", ExecutionOptions.DEFAULT).join();
            // H2 ha già confermato il DDL da solo: niente resta in sospeso.
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.isAutoCommit());
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertTrue(s.hasOpenTransaction());
            s.execute("COMMIT", ExecutionOptions.DEFAULT).join();
            assertFalse(s.hasOpenTransaction());
            assertTrue(s.isAutoCommit());
            assertEquals(List.of(), s.transactionLog());
        }
    }

    @Test
    void ilLogDellaTransazioneElencaLeModificheDellEditorDatiEDellImportazione(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("l.db"), true, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE t (id INTEGER, nome TEXT)", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(), s.transactionLog(), "con l'auto-commit non c'è log");
            s.setAutoCommit(false).join();
            s.apply(List.of(new BoundStatement("INSERT INTO t (id, nome) VALUES (?, ?)", List.of(1, "Ada"))),
                    ExecutionOptions.DEFAULT).join();
            var table = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "t", null, null, null, null, "",
                    false);
            s.insertBatch(table, List.of("id", "nome"), List.<List<Object>>of(List.of(2, "Bea"), List.of(3, "Cesare"))
                    .iterator(), 10, ExecutionOptions.DEFAULT).join();
            List<String> log = s.transactionLog();
            assertEquals(2, log.size());
            assertTrue(log.get(0).contains("'Ada'"), log.get(0));
            assertTrue(log.get(1).startsWith("INSERT INTO") && log.get(1).endsWith("2 righe"), log.get(1));
            // Il log si copia: nell'editor un CR diventerebbe un LF, cioè un'altra riga.
            s.apply(List.of(new BoundStatement("UPDATE t SET nome = ? WHERE id = 1", List.of("AB\rCD"))),
                    ExecutionOptions.DEFAULT).join();
            assertEquals("UPDATE t SET nome = 'AB' || char(13) || 'CD' WHERE id = 1", s.transactionLog().getLast());
            s.rollback().join();
            assertEquals(List.of(), s.transactionLog());
        }
    }

    @Test
    void oltreIlLimiteDelLogSiSaQuanteModificheMancano(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("m.db"), false, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            for (int i = 1; i < 10_000; i++) {
                s.execute("INSERT INTO t VALUES (" + i + ")", ExecutionOptions.DEFAULT).join();
            }
            assertEquals(0, s.transactionLogOmitted());
            s.execute("DELETE FROM t WHERE id = 2", ExecutionOptions.DEFAULT).join();
            assertEquals(10_000, s.transactionLog().size());
            assertEquals(1, s.transactionLogOmitted());
            s.rollback().join();
            assertEquals(0, s.transactionLogOmitted());
        }
    }

    @Test
    void ilLivelloDiIsolamentoSiImpostaAllAperturaESiCambiaPerSessione(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS.withIsolation(IsolationLevel.SERIALIZABLE);
        try (var s = factory(dir).open(h2(dir, true, options), null)) {
            assertEquals(IsolationLevel.SERIALIZABLE, s.currentIsolation().join());
            s.setIsolation(IsolationLevel.READ_COMMITTED).join();
            assertEquals(IsolationLevel.READ_COMMITTED, s.currentIsolation().join());
            assertEquals(IsolationLevel.READ_COMMITTED, s.isolation());
            s.setAutoCommit(false).join();
            s.execute("CREATE TABLE t (id INT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            var e = catchIt(() -> s.setIsolation(IsolationLevel.SERIALIZABLE).join());
            assertInstanceOf(DatabaseException.class, e.getCause(), "con una transazione aperta si rifiuta");
        }
    }

    @Test
    void leQueryDAvvioELoSchemaPredefinitoValgonoAncheDopoLaRiconnessione(@TempDir Path dir) throws Exception {
        try (var setup = factory(dir).open(h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            setup.execute("CREATE SCHEMA vendite", ExecutionOptions.DEFAULT).join();
            setup.execute("CREATE TABLE vendite.ordini (id INT)", ExecutionOptions.DEFAULT).join();
            setup.execute("CREATE TABLE avvii (n INT)", ExecutionOptions.DEFAULT).join();
        }
        var options = ConnectionOptions.DEFAULTS
                .withStartup(List.of("INSERT INTO PUBLIC.avvii VALUES (1)"), "", "VENDITE")
                .withKeepAlive(0, true);
        try (var s = factory(dir).open(h2(dir, true, options), null)) {
            assertEquals(0, count(s, "SELECT COUNT(*) FROM ordini"), "lo schema predefinito è vendite");
            assertEquals(1, count(s, "SELECT COUNT(*) FROM PUBLIC.avvii"));
            s.metadata().roots().join();
            assertEquals(2, count(s, "SELECT COUNT(*) FROM PUBLIC.avvii"),
                    "le query d'avvio girano anche sulla connessione dei metadati");
            // Il database si chiude sotto la sessione: la prossima istruzione la riapre da sé.
            try {
                s.execute("SHUTDOWN", ExecutionOptions.DEFAULT).join();
            } catch (CompletionException e) {
                // H2 può segnalare la chiusura come errore dell'istruzione stessa.
            }
            assertEquals(0, count(s, "SELECT COUNT(*) FROM ordini"), "riaperta, con lo schema predefinito");
            assertEquals(3, count(s, "SELECT COUNT(*) FROM PUBLIC.avvii"), "e con le query d'avvio");
        }
    }

    @Test
    void dopoLeQueryDAvvioLeScrittureSeguonoLAutoCommitDelProfilo(@TempDir Path dir) throws Exception {
        var factory = factory(dir);
        for (boolean autoCommit : List.of(false, true)) {
            Path database = dir.resolve(autoCommit ? "automatico" : "manuale");
            var options = ConnectionOptions.DEFAULTS.withStartup(
                    List.of("SET AUTOCOMMIT " + (autoCommit ? "FALSE" : "TRUE")), "", "");
            try (var s = factory.open(h2(database, autoCommit, options), null);
                    var other = factory.open(h2(database, true, ConnectionOptions.DEFAULTS), null)) {
                s.execute("CREATE TABLE t (id INT)", ExecutionOptions.DEFAULT).join();
                s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
                assertEquals(autoCommit, s.isAutoCommit());
                assertEquals(!autoCommit, s.transactionPending());
                assertEquals(autoCommit ? 1 : 0, count(other, "SELECT COUNT(*) FROM t"));
            }
        }
    }

    @Test
    void unaQueryDAvvioSbagliataDiceQualeEChiudeLaConnessione(@TempDir Path dir) throws Exception {
        var options = ConnectionOptions.DEFAULTS.withStartup(List.of("SELEC sbagliata"), "", "");
        var e = catchIt(() -> factory(dir).open(sqlite(dir.resolve("b.db"), true, options), null));
        assertInstanceOf(DatabaseException.class, e);
        assertTrue(e.getMessage().contains("SELEC sbagliata"), e.getMessage());
    }

    @Test
    void ilKeepAliveTieneVivaLaSessioneSenzaToccareLaTransazione(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("k.db"), false, ConnectionOptions.DEFAULTS
                .withKeepAlive(1, true)), null)) {
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            s.ping().join();
            assertTrue(s.hasOpenTransaction(), "il keep-alive non conferma e non annulla");
            assertEquals(1, s.transactionLog().size());
        }
    }

    static Throwable catchIt(ThrowingRunnable r) {
        try {
            r.run();
        } catch (Throwable t) {
            return t;
        }
        throw new AssertionError("doveva fallire");
    }

    @FunctionalInterface
    interface ThrowingRunnable {
        void run() throws Exception;
    }

    /** Un savepoint scritto a mano non chiude la transazione: le modifiche di prima restano in sospeso. */
    @Test
    void unSavepointScrittoAManoLasciaLeModificheInSospeso(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("p.db"), false, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO t VALUES (1)", ExecutionOptions.DEFAULT).join();
            for (String sql : List.of("SAVEPOINT a", "INSERT INTO t VALUES (2)", "ROLLBACK TO SAVEPOINT a",
                    "RELEASE SAVEPOINT a")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
                assertTrue(s.transactionPending(), "dopo " + sql);
            }
            s.execute("ROLLBACK", ExecutionOptions.DEFAULT).join();
            assertFalse(s.transactionPending());
        }
    }

    /** Senza modifiche un savepoint non fa comparire una transazione da confermare. */
    @Test
    void unSavepointDaSoloNonEUnaModifica(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("p.db"), false, ConnectionOptions.DEFAULTS), null)) {
            s.execute("SAVEPOINT a", ExecutionOptions.DEFAULT).join();
            assertFalse(s.transactionPending());
            s.execute("CREATE TABLE u (id INTEGER)", ExecutionOptions.DEFAULT).join();
            assertTrue(s.transactionPending());
            s.execute("COMMIT", ExecutionOptions.DEFAULT).join();
            assertFalse(s.transactionPending());
        }
    }

    /** La copia del registro deve riprodurre solo le modifiche rimaste dopo ROLLBACK TO. */
    @Test
    void dopoIlRitornoAlSavepointLaCopiaDelRegistroRiproduceIlTotale(@TempDir Path dir) throws Exception {
        String first = "UPDATE vendite SET totale=40 WHERE id=1";
        String read = "SELECT totale FROM vendite WHERE id=1";
        try (var s = factory(dir).open(sqlite(dir.resolve("copia.db"), false, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE vendite (id INTEGER PRIMARY KEY, totale INTEGER)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO vendite VALUES (1,25)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            for (String sql : List.of(first, "SAVEPOINT prima", "UPDATE vendite SET totale=55 WHERE id=1",
                    "ROLLBACK TO SAVEPOINT prima")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertEquals(40, count(s, read));
            assertTrue(s.transactionPending());
            List<String> copy = s.transactionLog();
            s.rollback().join();
            assertEquals(25, count(s, read));
            for (String sql : copy) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertEquals(40, count(s, read));
            assertEquals(List.of(first), copy);
        }
    }

    @Test
    void puntiOmonimiRitorniRipetutiERilascioDelPiuRecente(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("punti.db"), false, ConnectionOptions.DEFAULTS), null)) {
            String first = "INSERT INTO t VALUES (1)";
            s.execute("CREATE TABLE t (id INTEGER)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            for (String sql : List.of("SAVEPOINT \"Un punto\"", first, "SAVEPOINT [un punto]",
                    "INSERT INTO t VALUES (2)", "ROLLBACK /* parziale */ TO \"Un punto\";",
                    "INSERT INTO t VALUES (3)", "ROLLBACK TRANSACTION TO SAVEPOINT [UN PUNTO]")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            assertEquals(1, count(s, "SELECT COUNT(*) FROM t"));
            assertEquals(List.of(first), s.transactionLog());
            assertTrue(s.transactionPending());
            assertThrows(CompletionException.class,
                    () -> s.execute("ROLLBACK TO inesistente", ExecutionOptions.DEFAULT).join());
            assertEquals(List.of(first), s.transactionLog());
            s.execute("RELEASE SAVEPOINT \"Un punto\"", ExecutionOptions.DEFAULT).join();
            assertEquals(List.of(first), s.transactionLog());
            s.execute("ROLLBACK TO [un punto]", ExecutionOptions.DEFAULT).join();
            assertEquals(0, count(s, "SELECT COUNT(*) FROM t"));
            assertTrue(s.transactionLog().isEmpty());
            assertFalse(s.transactionPending());
            assertFalse(s.isAutoCommit());
        }
    }

    /** Chi ha appena cambiato una tabella la rilegge com'è per la sua sessione, anche prima del commit. */
    @Test
    void laTabellaAppenaCambiataSiLeggeAncheSenzaCommitENelloSchemaCorrente(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(sqlite(dir.resolve("t.db"), false, ConnectionOptions.DEFAULTS), null)) {
            s.execute("CREATE TABLE prima (id INTEGER)", ExecutionOptions.DEFAULT).join();
            s.commit().join();
            s.execute("ALTER TABLE prima RENAME TO dopo", ExecutionOptions.DEFAULT).join();
            assertTrue(s.hasOpenTransaction());
            assertEquals("id", s.tableInfo(node("dopo")).join().orElseThrow().columns().getFirst().name());
            s.rollback().join();
            assertEquals("id", s.tableInfo(node("prima")).join().orElseThrow().columns().getFirst().name());
        }
        try (var s = factory(dir).open(h2(dir, true, ConnectionOptions.DEFAULTS), null)) {
            for (String sql : List.of("CREATE SCHEMA ALTRO", "CREATE TABLE PUBLIC.T (VECCHIA INT)", "SET SCHEMA ALTRO",
                    "CREATE TABLE T (NUOVA INT)")) {
                s.execute(sql, ExecutionOptions.DEFAULT).join();
            }
            var info = s.tableInfo(node("T")).join().orElseThrow();
            assertEquals("ALTRO", info.table().schema());
            assertEquals(List.of("NUOVA"), info.columns().stream().map(c -> c.name()).toList());
            assertTrue(s.tableInfo(node("MAI_VISTA")).join().isEmpty());
        }
    }

    private static deer.client.db.MetaNode node(String table) {
        return new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, table, null, null, null, null, "", false);
    }
}
