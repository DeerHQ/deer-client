package deer.client.app;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.drivers.DriverLibrary;
import deer.client.engine.ConnectionFactory;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.PluginRegistry;
import java.nio.file.Path;
import java.sql.DriverManager;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * Riaccendere l'auto-commit con modifiche in sospeso: ogni risposta fa
 * ciò che dice, controllato da un'altra connessione allo stesso file.
 */
class PassaggioAutoCommitTest {
    /** Un paio di secondi di lavoro, e alla fine toglie la riga. */
    private static final String SLOW_DELETE = "DELETE FROM stato WHERE id = 7 AND (WITH RECURSIVE n(i) AS (SELECT 1"
            + " UNION ALL SELECT i + 1 FROM n WHERE i < 3000000) SELECT COUNT(*) FROM n) > 0";

    @TempDir
    private Path dir;
    private DatabaseSession session;
    private final AtomicInteger asked = new AtomicInteger();

    @BeforeEach
    void apri() throws Exception {
        ConnectionProfile profile = new ConnectionProfile("p", "prova", "sqlite", "", 0,
                dir.resolve("stato.db").toString(), "", "", Map.of(), Environment.DEV, "", false, true, false);
        session = new ConnectionFactory(PluginRegistry.load(), new DriverLibrary(dir.resolve("drivers")))
                .open(profile, null);
        run("CREATE TABLE stato (id INTEGER PRIMARY KEY, prezzo INTEGER NOT NULL)");
        run("INSERT INTO stato VALUES (7, 70)");
        session.setAutoCommit(false).join();
    }

    @AfterEach
    void chiudi() {
        session.close();
    }

    private void run(String sql) {
        session.execute(sql, ExecutionOptions.DEFAULT).join();
    }

    private boolean change(boolean autoCommit, Boolean answer) {
        return AutoCommitSwitch.change(session, autoCommit, () -> {
            asked.incrementAndGet();
            return answer;
        }, Runnable::run).join();
    }

    /** Quante righe vede un altro programma. */
    private int outside() throws Exception {
        try (var c = DriverManager.getConnection("jdbc:sqlite:" + dir.resolve("stato.db"));
                var r = c.createStatement().executeQuery("SELECT COUNT(*) FROM stato")) {
            return r.getInt(1);
        }
    }

    @Test
    void annullaLasciaModalitaDatiETransazione() throws Exception {
        run("DELETE FROM stato WHERE id = 7");
        assertFalse(change(true, null));
        assertEquals(1, outside());
        assertTrue(session.transactionPending() && !session.isAutoCommit());
        assertEquals(1, session.transactionLog().size());
        session.rollback().join();
        assertEquals(1, outside());
    }

    @Test
    void rollbackScartaPrimaDelPassaggio() throws Exception {
        run("DELETE FROM stato WHERE id = 7");
        assertTrue(change(true, false));
        assertEquals(1, outside());
        assertTrue(session.isAutoCommit() && !session.transactionPending());
    }

    @Test
    void soloCommitRendeVisibiliLeModifiche() throws Exception {
        run("DELETE FROM stato WHERE id = 7");
        assertTrue(change(true, true));
        assertEquals(0, outside());
        assertTrue(session.isAutoCommit());
    }

    /** L'istruzione in corso non ha ancora lasciato modifiche: la domanda arriva quando ha finito. */
    @Test
    void unaModificaAncoraInCorsoNonSiConfermaDaSola() throws Exception {
        var delete = session.execute(SLOW_DELETE, ExecutionOptions.DEFAULT);
        assertFalse(session.transactionPending());
        assertFalse(change(true, null));
        assertTrue(delete.isDone());
        assertEquals(1, asked.get());
        assertEquals(1, outside());
        assertTrue(session.transactionPending() && !session.isAutoCommit());
    }

    @Test
    void senzaModificheInSospesoNonSiChiedeNiente() throws Exception {
        assertTrue(change(true, null));
        assertTrue(session.isAutoCommit());
        assertTrue(change(false, null));
        assertFalse(session.isAutoCommit());
        assertEquals(0, asked.get());
    }
}
