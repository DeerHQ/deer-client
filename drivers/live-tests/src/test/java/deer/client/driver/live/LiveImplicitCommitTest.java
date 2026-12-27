package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.List;
import java.util.concurrent.CompletionException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** In commit manuale lo stato della sessione è quello del server, anche dopo un DDL che conferma da solo. */
@Tag(LiveEngine.TAG)
class LiveImplicitCommitTest {
    private final LiveEngine engine = LiveEngine.require();

    @Test
    void unDdlConfermaELaSessioneLoSa() throws Exception {
        try (DatabaseSession s = open(); DatabaseSession other = engine.open()) {
            create(s);
            try {
                run(s, "UPDATE dcimplicito_t SET nota = 'valida'");
                assertEquals("prima", nota(other));
                assertTrue(s.commitsPending("CREATE TABLE dcimplicito_n (id INT)"));
                run(s, "CREATE TABLE dcimplicito_n (id INT)");
                assertFalse(s.transactionPending());
                assertEquals("valida", nota(other));

                run(s, "UPDATE dcimplicito_t SET nota = 'fallita'");
                assertThrows(CompletionException.class, () -> run(s, "CREATE TABLE dcimplicito_n (id INT)"));
                assertFalse(s.transactionPending());
                assertEquals(List.of(), s.transactionLog());
                assertEquals("fallita", nota(other));
            } finally {
                drop(s);
            }
        }
    }

    @Test
    void cioCheNonConfermaLasciaLeModificheInSospeso() throws Exception {
        try (DatabaseSession s = open()) {
            create(s);
            try {
                run(s, "UPDATE dcimplicito_t SET nota = 'dopo'");
                assertThrows(CompletionException.class, () -> run(s, "CREATE TABLE (id INT)"));
                assertThrows(CompletionException.class, () -> run(s, "INSERT INTO dcimplicito_t VALUES (1, 'doppia')"));
                if (engine.id().equals("oracle")) {
                    assertFalse(s.commitsPending("ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY'"));
                    run(s, "ALTER SESSION SET NLS_DATE_FORMAT = 'YYYY-MM-DD HH24:MI:SS'");
                    run(s, "BEGIN NULL; END;");
                }
                if (List.of("mysql", "mariadb").contains(engine.id())) {
                    assertFalse(s.commitsPending("/* prova */ create temporary table dcimplicito_p (id INT)"));
                    run(s, "CREATE TEMPORARY TABLE dcimplicito_p (id INT)");
                    run(s, "DROP TEMPORARY TABLE dcimplicito_p");
                }
                assertTrue(s.transactionPending());
                s.rollback().join();
                assertEquals("prima", nota(s));
                if (engine.id().equals("oracle")) {
                    run(s, "UPDATE dcimplicito_t SET nota = 'blocco'");
                    run(s, "BEGIN COMMIT; END;");
                    assertFalse(s.transactionPending());
                    s.rollback().join();
                    assertEquals("blocco", nota(s));
                }
            } finally {
                drop(s);
            }
        }
    }

    private DatabaseSession open() throws Exception {
        assumeTrue(List.of("oracle", "h2", "mysql", "mariadb").contains(engine.id()), "solo chi conferma da solo");
        return engine.open(engine.profile(false));
    }

    private static void create(DatabaseSession s) {
        drop(s);
        run(s, "CREATE TABLE dcimplicito_t (id INT PRIMARY KEY, nota VARCHAR(32))");
        run(s, "INSERT INTO dcimplicito_t VALUES (1, 'prima')");
        s.commit().join();
    }

    private static void drop(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP TABLE dcimplicito_t");
        LiveEngine.attempt(s, "DROP TABLE dcimplicito_n");
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static String nota(DatabaseSession s) {
        return String.valueOf(((ExecutionResult.Rows) s.execute("SELECT nota FROM dcimplicito_t",
                ExecutionOptions.DEFAULT).join()).rows().getFirst().getFirst());
    }
}
