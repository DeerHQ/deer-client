package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionOptions;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.drivers.DriverLibrary;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.OptionalLong;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Rete di sicurezza degli ambienti protetti, prova senza salvare e stime prima
 * di eseguire, su SQLite e H2.
 */
class EsecuzioneProtettaTest {

    private static ConnectionFactory factory(Path dir) {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")));
    }

    private static ConnectionProfile sqlite(Path file, boolean autoCommit, Environment env, boolean readOnly) {
        return new ConnectionProfile("t", "prova", "sqlite", "", 0, file.toString(), "", "", Map.of(), env, "",
                readOnly, autoCommit, false, ConnectionOptions.DEFAULTS);
    }

    private static long count(DatabaseSession s, String sql) {
        var r = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT).join();
        return ((Number) r.rows().getFirst().getFirst()).longValue();
    }

    private static DatabaseSession prepared(Path dir, String name, boolean autoCommit, Environment env)
            throws Exception {
        Path file = dir.resolve(name);
        try (var setup = factory(dir).open(sqlite(file, true, Environment.DEV, false), null)) {
            setup.execute("CREATE TABLE t (id INTEGER PRIMARY KEY, v INTEGER)", ExecutionOptions.DEFAULT).join();
            setup.execute("INSERT INTO t VALUES (1, 10), (2, 20), (3, 30)", ExecutionOptions.DEFAULT).join();
        }
        return factory(dir).open(sqlite(file, autoCommit, env, false), null);
    }

    private static Throwable cause(Runnable r) {
        try {
            r.run();
            return null;
        } catch (CompletionException e) {
            return e.getCause();
        }
    }

    @Test
    void laReteDiSicurezzaTieneLaModificaAncheConLAutoCommitFinoAlCommit(@TempDir Path dir) throws Exception {
        ExecutionOptions ok = ExecutionOptions.DEFAULT.confirm();
        try (var s = prepared(dir, "a.db", true, Environment.PROD);
                var other = factory(dir).open(sqlite(dir.resolve("a.db"), true, Environment.DEV, false), null)) {
            assertTrue(s.isAutoCommit());
            var r = (ExecutionResult.Update) s.executeHeld("UPDATE t SET v = v + 1 WHERE id < 3", ok).join();
            assertEquals(2, r.count());
            assertTrue(s.hasHeldChange());
            assertFalse(s.isAutoCommit(), "l'auto-commit è spento finché si sceglie");
            assertTrue(s.hasOpenTransaction());
            s.endHeld(true).join();
            assertFalse(s.hasHeldChange());
            assertTrue(s.isAutoCommit(), "dopo il commit l'auto-commit torna acceso");
            assertFalse(s.hasOpenTransaction());
            assertEquals(11, count(other, "SELECT v FROM t WHERE id = 1"), "il commit è arrivato al file");
        }
    }

    @Test
    void ilRollbackDellaReteAnnullaLaModificaETornaAllAutoCommit(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "b.db", true, Environment.UAT)) {
            s.executeHeld("DELETE FROM t WHERE id = 1", ExecutionOptions.DEFAULT.confirm()).join();
            s.endHeld(false).join();
            assertTrue(s.isAutoCommit());
            assertEquals(3, count(s, "SELECT COUNT(*) FROM t"));
        }
    }

    @Test
    void inUnaTransazioneManualeIlRollbackDellaReteAnnullaSoloLIstruzione(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "c.db", false, Environment.PROD)) {
            ExecutionOptions ok = ExecutionOptions.DEFAULT.confirm();
            s.execute("INSERT INTO t VALUES (4, 40)", ok).join();
            s.executeHeld("UPDATE t SET v = 0 WHERE id = 4", ok).join();
            s.endHeld(false).join();
            assertFalse(s.isAutoCommit());
            assertTrue(s.hasOpenTransaction(), "la modifica di prima resta in sospeso");
            assertEquals(40, count(s, "SELECT v FROM t WHERE id = 4"));
            assertEquals(List.of("INSERT INTO t VALUES (4, 40)"), s.transactionLog());
            s.rollback().join();
            assertEquals(3, count(s, "SELECT COUNT(*) FROM t"));
        }
    }

    @Test
    void unaModificaFallitaNellaReteNonLasciaNullaInSospeso(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "d.db", true, Environment.PROD)) {
            Throwable e = cause(() -> s.executeHeld("UPDATE manca SET v = 1 WHERE id = 1",
                    ExecutionOptions.DEFAULT.confirm()).join());
            assertInstanceOf(DatabaseException.class, e);
            assertFalse(s.hasHeldChange());
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
        }
    }

    /** Un DROP nascosto dopo una lettura chiede la conferma, anche in DEV. */
    @Test
    void unDropNascostoDopoUnaLetturaChiedeLaConferma(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "n.db", true, Environment.DEV)) {
            for (String sql : java.util.List.of("SELECT 1 AS begin, 2; DROP TABLE t", "SELECT 1\nDROP TABLE t")) {
                Throwable e = cause(() -> s.execute(sql, ExecutionOptions.DEFAULT).join());
                assertInstanceOf(ConfirmationRequiredException.class, e, sql);
            }
            assertEquals(3, count(s, "SELECT count(*) FROM t"));
        }
    }

    @Test
    void laReteChiedeComunqueLaConfermaDellAmbienteProtetto(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "e.db", true, Environment.PROD)) {
            Throwable e = cause(() -> s.executeHeld("UPDATE t SET v = 1 WHERE id = 1", ExecutionOptions.DEFAULT)
                    .join());
            assertInstanceOf(ConfirmationRequiredException.class, e);
            assertFalse(s.hasHeldChange());
        }
    }

    @Test
    void laReteValeSoloPerLeModificheDiDatiNegliAmbientiProtetti(@TempDir Path dir) {
        ConnectionProfile prod = sqlite(dir.resolve("x.db"), true, Environment.PROD, false);
        ConnectionProfile dev = sqlite(dir.resolve("x.db"), true, Environment.DEV, false);
        assertTrue(DataChange.needsSafetyNet(prod, "UPDATE t SET v = 1 WHERE id = 1"));
        assertTrue(DataChange.needsSafetyNet(prod, "DELETE FROM t"));
        assertTrue(DataChange.needsSafetyNet(prod, "/* nota */ INSERT INTO t VALUES (9, 9)"));
        assertFalse(DataChange.needsSafetyNet(prod, "SELECT * FROM t"));
        assertFalse(DataChange.needsSafetyNet(prod, "DROP TABLE t"));
        assertFalse(DataChange.needsSafetyNet(dev, "UPDATE t SET v = 1 WHERE id = 1"));
        assertFalse(DataChange.needsSafetyNet(sqlite(dir.resolve("x.db"), true, Environment.PROD, true),
                "UPDATE t SET v = 1 WHERE id = 1"), "in sola lettura la modifica si rifiuta prima");
        assertTrue(DataChange.changesSchema("TRUNCATE TABLE t"));
        assertTrue(DataChange.changesSchema("CREATE TABLE z (a INT)"));
        assertFalse(DataChange.changesSchema("DELETE FROM t"));
        assertEquals("UPDATE", DataChange.firstWord("-- commento\n  update t set v = 1"));
    }

    @Test
    void laProvaContaLeRigheMostraPrimaEDopoEAnnullaSempre(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "f.db", true, Environment.PROD)) {
            DryRun.Outcome o = DryRun.run(s, List.of("UPDATE t SET v = v * 100 WHERE id >= 2")).join();
            assertEquals(2, o.affected());
            assertTrue(o.target().isPresent());
            assertEquals(List.of(List.of(2L, 20L), List.of(3L, 30L)), longs(o.before().orElseThrow()));
            assertEquals(List.of(List.of(2L, 2000L), List.of(3L, 3000L)), longs(o.after().orElseThrow()));
            assertEquals(60, count(s, "SELECT SUM(v) FROM t"), "la prova è stata annullata");
            assertTrue(s.isAutoCommit());
            assertFalse(s.hasOpenTransaction());
        }
    }

    @Test
    void laProvaDiUnDeleteMostraLeRigheCheSparirebbero(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "g.db", true, Environment.DEV)) {
            DryRun.Outcome o = DryRun.run(s, List.of("DELETE FROM t WHERE v > 15;")).join();
            assertEquals(2, o.affected());
            assertEquals(2, o.before().orElseThrow().rows().size());
            assertEquals(0, o.after().orElseThrow().rows().size());
            assertEquals(3, count(s, "SELECT COUNT(*) FROM t"));
        }
    }

    /** Con {@code RETURNING} il driver dà righe al posto del conteggio: la prova diceva zero. */
    @Test
    void laProvaContaLeRigheAncheConReturning(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "ret.db", true, Environment.DEV)) {
            for (String sql : List.of("DELETE FROM t WHERE id <= 3 RETURNING id",
                    "UPDATE t SET v = v + 1 RETURNING id, v",
                    "INSERT INTO t VALUES (7, 7), (8, 8), (9, 9) RETURNING *")) {
                DryRun.Outcome o = DryRun.run(s, List.of(sql)).join();
                assertEquals(3, o.affected(), sql);
                assertTrue(o.complete(), sql);
            }
            DryRun.Outcome mixed = DryRun.run(s, List.of("UPDATE t SET v = v + 12 WHERE id = 2 RETURNING id",
                    "SELECT * FROM t", "DELETE FROM t WHERE id IN (1, 3)")).join();
            assertEquals(3, mixed.affected());
            assertTrue(mixed.complete(), "una lettura non rende parziale il totale");
            assertEquals(60, count(s, "SELECT SUM(v) FROM t"), "la prova è stata annullata");
        }
    }

    @Test
    void inUnaTransazioneManualeLaProvaTornaAlSavepointELasciaIlLavoroDiPrima(@TempDir Path dir)
            throws Exception {
        try (var s = prepared(dir, "h.db", false, Environment.DEV)) {
            s.execute("INSERT INTO t VALUES (5, 50)", ExecutionOptions.DEFAULT).join();
            DryRun.Outcome o = DryRun.run(s, List.of("DELETE FROM t", "INSERT INTO t VALUES (9, 9)")).join();
            assertEquals(5, o.affected(), "quattro righe cancellate e una inserita");
            assertTrue(o.target().isEmpty(), "con due istruzioni non si leggono le righe prima e dopo");
            assertEquals(4, count(s, "SELECT COUNT(*) FROM t"), "la riga inserita prima della prova resta");
            assertTrue(s.hasOpenTransaction());
            assertFalse(s.isAutoCommit());
        }
    }

    @Test
    void laProvaAnnullaAncheIlDdlDoveETransazionale(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "i.db", true, Environment.DEV)) {
            DryRun.run(s, List.of("CREATE TABLE nuova (a INTEGER)", "INSERT INTO nuova VALUES (1)")).join();
            assertEquals(0, count(s, "SELECT COUNT(*) FROM sqlite_master WHERE name = 'nuova'"));
        }
    }

    @Test
    void laProvaSiRifiutaConIlDdlDoveConfermaDaSolo(@TempDir Path dir) throws Exception {
        try (var s = factory(dir).open(new ConnectionProfile("h", "prova-h2", "h2", "", 0,
                dir.resolve("h2db").toString(), "sa", "", Map.of(), Environment.DEV, "", false, true, false),
                null)) {
            assertFalse(s.plugin().transactionalDdl());
            Throwable e = cause(() -> DryRun.run(s, List.of("CREATE TABLE z (a INT)")).join());
            assertInstanceOf(DatabaseException.class, e);
            assertTrue(e.getMessage().contains("CREATE"), e.getMessage());
            s.execute("CREATE TABLE z (a INT)", ExecutionOptions.DEFAULT).join();
            s.execute("INSERT INTO z VALUES (1)", ExecutionOptions.DEFAULT).join();
            assertEquals(1, DryRun.run(s, List.of("UPDATE z SET a = 2")).join().affected(),
                    "senza DDL la prova su H2 si fa");
            assertEquals(1, count(s, "SELECT a FROM z"));
        }
    }

    @Test
    void laProvaSiRifiutaInSolaLetturaEConLeIstruzioniDiTransazione(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "j.db", true, Environment.DEV)) {
            assertTrue(DryRun.refusal(s.plugin(), s.profile(), List.of("UPDATE t SET v = 1", "COMMIT")).isPresent());
            assertTrue(DryRun.refusal(s.plugin(), sqlite(dir.resolve("j.db"), true, Environment.DEV, true),
                    List.of("UPDATE t SET v = 1")).isPresent());
            assertTrue(DryRun.refusal(s.plugin(), s.profile(), List.of()).isPresent());
            assertTrue(DryRun.refusal(s.plugin(), s.profile(), List.of("UPDATE t SET v = 1")).isEmpty());
        }
    }

    @Test
    void leStimeDelleRigheDiUnaTabellaArrivanoDalleStatistiche(@TempDir Path dir) throws Exception {
        try (var s = prepared(dir, "k.db", true, Environment.DEV)) {
            MetaNode t = new MetaNode(MetaKind.TABLE, "t", null, null, null, null, "", false);
            assertEquals(OptionalLong.empty(), ExecutionEstimates.tableRows(s, t).join(),
                    "senza ANALYZE SQLite non ha statistiche");
            s.execute("CREATE INDEX t_v ON t(v)", ExecutionOptions.DEFAULT).join();
            s.execute("ANALYZE", ExecutionOptions.DEFAULT).join();
            assertEquals(OptionalLong.of(3), ExecutionEstimates.tableRows(s, t).join());
            assertEquals(OptionalLong.empty(), ExecutionEstimates.affectedRows(s, "DELETE FROM t").join(),
                    "SQLite non stima le righe toccate");
        }
    }

    private static List<List<Long>> longs(DryRun.Snapshot snapshot) {
        return snapshot.rows().stream().map(r -> r.stream().map(v -> ((Number) v).longValue()).toList()).toList();
    }
}
