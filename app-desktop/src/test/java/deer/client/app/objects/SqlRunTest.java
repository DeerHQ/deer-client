package deer.client.app.objects;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Le istruzioni delle finestre che creano, rinominano ed eliminano. */
class SqlRunTest {
    private static final ExecutionOptions CONFIRMED = new ExecutionOptions(100, 100, true);

    @AfterEach
    void italian() {
        I18n.init("it");
    }

    private static ConnectionProfile profile(Path db, Environment environment, boolean autoCommit) {
        return new ConnectionProfile("prova", "Prova", "sqlite", "", 0, db.toString(), "", "", Map.of(), environment,
                "", false, autoCommit, false);
    }

    private static DatabaseSession open(Path dir, boolean autoCommit) throws Exception {
        return new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers"))).open(profile(dir.resolve("a.db"),
                Environment.DEV, autoCommit), null);
    }

    private static String failure(SqlRun run, DatabaseSession s) {
        return Fx.message(assertThrows(CompletionException.class,
                () -> run.start(CompletableFuture.completedFuture(s)).join()));
    }

    @Test
    void lErroreDiceQuanteIstruzioniEranoGiaEseguite(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            var run = new SqlRun(List.of("CREATE TABLE a (x)", "CREATE TABLE b (x)", "CREATE TABLE a (y)"), CONFIRMED);
            String text = failure(run, s);
            assertTrue(text.startsWith("Istruzione 3 di 3 non riuscita: CREATE TABLE a (y)"), text);
            assertTrue(text.endsWith("Le prime 2 sono già state eseguite."), text);
            assertEquals(2, run.executed());
        }
    }

    @Test
    void seFallisceLaPrimaNonSiParlaDiAltreIstruzioni(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            String text = failure(new SqlRun(List.of("DROP TABLE manca", "CREATE TABLE a (x)"), CONFIRMED), s);
            assertTrue(text.startsWith("Istruzione 1 di 2 non riuscita") && !text.contains("eseguit"), text);
            text = failure(new SqlRun(List.of("DROP TABLE manca"), CONFIRMED), s);
            assertFalse(text.contains("Istruzione"), text);
        }
    }

    /** Una vista tolta e non ricreata non c'è più: il salvataggio di un sorgente è tutto o niente. */
    @Test
    void tutteONessunaLasciaComEraEDiceCheSonoAnnullate(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            s.execute("CREATE VIEW v AS SELECT 1 AS x", CONFIRMED).join();
            var run = new SqlRun(List.of("DROP VIEW v", "CREATE VIEW v AS SELEC 2"), CONFIRMED, true);
            String text = failure(run, s);
            assertTrue(text.startsWith("Istruzione 2 di 2 non riuscita"), text);
            assertTrue(text.endsWith(I18n.t("tools.applyUndone")), text);
            assertEquals(0, run.executed(), "si può premere di nuovo «Esegui»");
            assertFalse(s.transactionPending());
            assertTrue(s.isAutoCommit());
            s.execute("SELECT x FROM v", CONFIRMED).join();

            run = new SqlRun(List.of("DROP VIEW v", "CREATE VIEW v AS SELECT 2 AS y"), CONFIRMED, true);
            assertEquals(2, run.start(CompletableFuture.completedFuture(s)).join());
            assertFalse(s.transactionPending(), "già confermate");
            assertEquals(List.of(), s.transactionLog());
            s.execute("SELECT y FROM v", CONFIRMED).join();
        }
    }

    @Test
    void tutteONessunaConIlCommitManualeTieneIlLavoroDiPrima(@TempDir Path dir) throws Exception {
        try (var s = open(dir, false)) {
            s.execute("CREATE TABLE a (x)", CONFIRMED).join();
            failure(new SqlRun(List.of("DROP TABLE a", "CREATE TABLE b (x, x)"), CONFIRMED, true), s);
            assertEquals(List.of("CREATE TABLE a (x)"), s.transactionLog());
            assertTrue(s.transactionPending());
            new SqlRun(List.of("CREATE TABLE b (x)", "CREATE TABLE c (x)"), CONFIRMED, true)
                    .start(CompletableFuture.completedFuture(s)).join();
            assertEquals(3, s.transactionLog().size());
            s.rollback().join();
            assertThrows(CompletionException.class, () -> s.execute("SELECT * FROM b", CONFIRMED).join());
        }
    }

    @Test
    void tutteONessunaAnnullataPrimaDiCominciareNonEsegueNiente(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            var run = new SqlRun(List.of("CREATE TABLE a (x)", "CREATE TABLE b (x)"), CONFIRMED, true);
            run.cancel();
            assertEquals("Annullata.", failure(run, s));
        }
    }

    /** Togliere e ricreare: se la definizione nuova non si crea, quella di prima torna. */
    @Test
    void seLaCreazioneFallisceSiRimetteCioCheEraStatoTolto(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            s.execute("CREATE VIEW v AS SELECT 1 AS x", CONFIRMED).join();
            var run = new SqlRun(List.of("DROP VIEW v", "CREATE VIEW v AS SELEC 2"), CONFIRMED,
                    SourceDefinition.of("CREATE VIEW v AS SELECT 1 AS x"));
            String text = failure(run, s);
            assertTrue(text.startsWith("Istruzione 2 di 2 non riuscita"), text);
            assertTrue(text.endsWith(I18n.t("sqlaction.restored")), text);
            assertFalse(run.originalLost());
            s.execute("SELECT x FROM v", CONFIRMED).join();
        }
    }

    @Test
    void seAncheIlRipristinoFallisceSiLeggeIlTestoDiPrima(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            s.execute("CREATE VIEW v AS SELECT 1 AS x", CONFIRMED).join();
            var run = new SqlRun(List.of("DROP VIEW v", "CREATE VIEW v AS SELEC 2"), CONFIRMED,
                    SourceDefinition.of("CREATE VIEW v AS SELEC 1"));
            String text = failure(run, s);
            assertTrue(text.endsWith("\nCREATE VIEW v AS SELEC 1"), text);
            assertTrue(run.originalLost());
        }
    }

    @Test
    void seNonSiToglieNullaNonSiRimetteNulla(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            var run = new SqlRun(List.of("DROP VIEW manca", "CREATE VIEW manca AS SELECT 1"), CONFIRMED,
                    SourceDefinition.of("CREATE VIEW manca AS SELECT 1"));
            failure(run, s);
            assertThrows(CompletionException.class, () -> s.execute("SELECT * FROM manca", CONFIRMED).join());
        }
    }

    @Test
    void conIlCommitManualeSiDiceCheLaTransazioneEAperta(@TempDir Path dir) throws Exception {
        try (var s = open(dir, false)) {
            var run = new SqlRun(List.of("CREATE TABLE a (x)"), CONFIRMED);
            run.start(CompletableFuture.completedFuture(s)).join();
            assertEquals("1 istruzione eseguita.\n" + I18n.t("data.savedInTransaction"), run.outcome());
            s.rollback().join();
            assertFalse(failure(new SqlRun(List.of("DROP TABLE a"), CONFIRMED), s).contains("Commit"),
                    "non c'è niente in sospeso");
        }
    }

    @Test
    void annullataPrimaDiCominciareNonEsegueNiente(@TempDir Path dir) throws Exception {
        try (var s = open(dir, true)) {
            var run = new SqlRun(List.of("CREATE TABLE a (x)"), CONFIRMED);
            run.cancel();
            assertEquals("Annullata.", failure(run, s));
            assertEquals(0, run.executed());
        }
    }

    /** SQLite, fermata una modifica, chiude la transazione da sé: quella dopo ne vuole una nuova. */
    @Test
    void annullataAMetaConIlCommitManualeSiRiprovaInUnaTransazione(@TempDir Path dir) throws Exception {
        try (var s = open(dir, false)) {
            var run = new SqlRun(List.of("CREATE TABLE a AS WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL "
                    + "SELECT i + 1 FROM n) SELECT COUNT(*) AS c FROM n"), CONFIRMED);
            var future = run.start(CompletableFuture.completedFuture(s));
            while (!future.isDone()) {
                // L'annullamento vale solo per l'istruzione in corso: arrivato prima, si ripete.
                Thread.sleep(50);
                run.cancel();
            }
            assertTrue(Fx.message(assertThrows(CompletionException.class, future::join)).startsWith("Annullata."));
            new SqlRun(List.of("CREATE TABLE a (x)"), CONFIRMED).start(CompletableFuture.completedFuture(s)).join();
            s.rollback().join();
            new SqlRun(List.of("CREATE TABLE a (x)"), CONFIRMED).start(CompletableFuture.completedFuture(s)).join();
            s.commit().join();
        }
    }

    @Test
    void lAnteprimaBastaTranneInProduzioneEPerCioCheElimina(@TempDir Path dir) {
        var dev = profile(dir.resolve("a.db"), Environment.DEV, true);
        for (String sql : List.of("ALTER TABLE a RENAME TO b", "EXEC sp_rename 'a', 'b'", "CREATE VIEW v AS SELECT 1",
                "CREATE TABLE a (x INT REFERENCES b ON DELETE CASCADE)", "COMMENT ON TABLE a IS 'x'")) {
            assertFalse(SqlActionDialog.needsConfirmation(dev, List.of(sql)), sql);
            for (Environment e : List.of(Environment.UAT, Environment.PROD)) {
                assertTrue(SqlActionDialog.needsConfirmation(profile(dir, e, true), List.of(sql)), e + " " + sql);
            }
        }
        for (String sql : List.of("DROP VIEW v", "TRUNCATE TABLE a", "ALTER TABLE a DROP COLUMN x",
                "delete from a where id = 1", "DO $$ BEGIN DROP TABLE a; END $$")) {
            assertTrue(SqlActionDialog.needsConfirmation(dev, List.of("CREATE TABLE z (x INT)", sql)), sql);
        }
    }

    @Test
    void unaSolaIstruzioneEAlSingolareNelleSeiLingue() {
        for (String language : I18n.LANGUAGES) {
            I18n.init(language);
            String one = I18n.t("tools.applied", 1);
            String two = I18n.t("tools.applied", 2);
            assertTrue(one.startsWith("1 ") && two.startsWith("2 "), language + ": " + one + two);
            assertFalse(one.substring(2).equals(two.substring(2)), language + ": " + one);
            assertFalse(I18n.t("tools.applyDone", 1).equals(I18n.t("tools.applyDone", 2).replace("2", "1")), language);
            assertFalse(I18n.t("copyTable.done", "t", "c", 1L).replace("1", "2")
                    .equals(I18n.t("copyTable.done", "t", "c", 2L)), language);
        }
    }
}
