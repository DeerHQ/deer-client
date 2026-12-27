package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.ExecutionResult;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.StatementRun;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * «Salva» della pagina Sorgente su un oggetto di un database che non è quello attivo, con e senza un omonimo in
 * quello attivo. Solo MySQL e MariaDB.
 */
@Tag(LiveEngine.TAG)
class LiveSourceReplaceTest {
    private static final String OTHER = "dcsorgente_filiale";
    /** La clausola {@code DEFINER}, con i nomi tra apici inversi o virgolette. */
    private static final Pattern DEFINER = Pattern.compile(
            "DEFINER\\s*=\\s*(`(?:[^`]|``)*`|\"(?:[^\"]|\"\")*\")(@(`(?:[^`]|``)*`|\"(?:[^\"]|\"\")*\"))?");

    @Test
    void laRoutineSiSostituisceNelSuoDatabase() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            for (boolean homonym : new boolean[] {false, true}) {
                prepare(s);
                try {
                    run(s, "CREATE PROCEDURE " + OTHER + ".dcsorgente_ordine() SELECT 12");
                    run(s, "CREATE FUNCTION " + OTHER + ".dcsorgente_sconto(i int) RETURNS int DETERMINISTIC RETURN i+14");
                    if (homonym) {
                        run(s, "CREATE PROCEDURE dcsorgente_ordine() SELECT 99");
                        run(s, "CREATE FUNCTION dcsorgente_sconto(i int) RETURNS int DETERMINISTIC RETURN i+99");
                    }

                    replace(s, node(MetaKind.PROCEDURE, "dcsorgente_ordine"), "12", "13");
                    replace(s, node(MetaKind.FUNCTION, "dcsorgente_sconto"), "14", "24");

                    assertEquals(13, number(s, "CALL " + OTHER + ".dcsorgente_ordine()"));
                    assertEquals(25, number(s, "SELECT " + OTHER + ".dcsorgente_sconto(1)"));
                    assertEquals(homonym ? 2 : 0, number(s, "SELECT COUNT(*) FROM information_schema.ROUTINES "
                            + "WHERE ROUTINE_SCHEMA = DATABASE() AND ROUTINE_NAME LIKE 'dcsorgente%'"));
                    if (homonym) {
                        assertEquals(99, number(s, "CALL dcsorgente_ordine()"));
                    }
                } finally {
                    clean(s);
                }
            }
        }
    }

    @Test
    void ilTriggerRestaSullaSuaTabella() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            for (boolean homonym : new boolean[] {false, true}) {
                prepare(s);
                try {
                    trigger(s, 300);
                    if (homonym) {
                        run(s, "CREATE TRIGGER dcsorgente_scorte BEFORE INSERT ON dcsorgente_prezzi FOR EACH ROW "
                                + "SET NEW.totale = NEW.totale + 7");
                    }

                    replace(s, node(MetaKind.TRIGGER, "dcsorgente_scorte"), "300", "400");

                    run(s, "INSERT INTO dcsorgente_prezzi VALUES (1, 1)");
                    run(s, "INSERT INTO " + OTHER + ".dcsorgente_prezzi VALUES (1, 1)");
                    assertEquals(homonym ? 8 : 1, number(s, "SELECT totale FROM dcsorgente_prezzi"));
                    assertEquals(401, number(s, "SELECT totale FROM " + OTHER + ".dcsorgente_prezzi"));
                } finally {
                    clean(s);
                }
            }
        }
    }

    @Test
    void seLaNuovaDefinizioneNonSiCreaQuellaDiPrimaSiRimette() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            prepare(s);
            try {
                run(s, "CREATE PROCEDURE " + OTHER + ".dcsorgente_ordine() SELECT 12");
                trigger(s, 300);

                restore(s, node(MetaKind.PROCEDURE, "dcsorgente_ordine"), "SELECT 12", "SELEC 12");
                restore(s, node(MetaKind.TRIGGER, "dcsorgente_scorte"), "SET NEW", "SETT NEW");

                assertEquals(12, number(s, "CALL " + OTHER + ".dcsorgente_ordine()"));
                run(s, "INSERT INTO " + OTHER + ".dcsorgente_prezzi VALUES (1, 1)");
                assertEquals(301, number(s, "SELECT totale FROM " + OTHER + ".dcsorgente_prezzi"));
            } finally {
                clean(s);
            }
        }
    }

    /** Corpi che un lexer senza le regole di MySQL legge male: si salvano interi e tornano interi. */
    @Test
    void ilCorpoConLeRegoleDiMySqlNonSiAccorcia() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            prepare(s);
            try {
                run(s, "CREATE FUNCTION " + OTHER + ".dcsorgente_testo(i int) RETURNS varchar(50) DETERMINISTIC "
                        + "RETURN CONCAT('l\\'ordine #', i)");
                run(s, "CREATE FUNCTION " + OTHER + ".dcsorgente_meno(i int) RETURNS int DETERMINISTIC RETURN i--14");
                run(s, "CREATE PROCEDURE " + OTHER + ".dcsorgente_ordine() BEGIN /* vedi /* nota */ SELECT 12; END");
                run(s, "CREATE VIEW " + OTHER + ".dcsorgente_vista AS SELECT 'l\\'a # b' AS x");

                restore(s, node(MetaKind.FUNCTION, "dcsorgente_testo"), "RETURN CONCAT", "RETURNN CONCAT");
                restore(s, node(MetaKind.FUNCTION, "dcsorgente_meno"), "RETURN i", "RETURNN i");
                restore(s, node(MetaKind.PROCEDURE, "dcsorgente_ordine"), "SELECT 12", "SELEC 12");
                assertEquals(11, number(s, "SELECT CHAR_LENGTH(" + OTHER + ".dcsorgente_testo(1))"));
                assertEquals(15, number(s, "SELECT " + OTHER + ".dcsorgente_meno(1)"));
                assertEquals(12, number(s, "CALL " + OTHER + ".dcsorgente_ordine()"));

                replace(s, node(MetaKind.FUNCTION, "dcsorgente_testo"), "ordine #", "ordine n. #");
                replace(s, node(MetaKind.FUNCTION, "dcsorgente_meno"), "14", "24");
                replace(s, node(MetaKind.PROCEDURE, "dcsorgente_ordine"), "12", "13");
                MetaNode view = node(MetaKind.VIEW, "dcsorgente_vista");
                run(s, s.plugin().replaceSourceSql(view, edited(s.metadata().source(view).join(), "# b", "# bc")));
                assertEquals(14, number(s, "SELECT CHAR_LENGTH(" + OTHER + ".dcsorgente_testo(1))"));
                assertEquals(25, number(s, "SELECT " + OTHER + ".dcsorgente_meno(1)"));
                assertEquals(13, number(s, "CALL " + OTHER + ".dcsorgente_ordine()"));
                assertEquals(8, number(s, "SELECT CHAR_LENGTH(x) FROM " + OTHER + ".dcsorgente_vista"));
            } finally {
                clean(s);
            }
        }
    }

    /** Le virgolette doppie sono una stringa o un nome secondo il {@code sql_mode} con cui la routine è nata. */
    @Test
    void siRimetteConIlSqlModeDellOggettoELaSessioneResta() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            prepare(s);
            try {
                run(s, "SET SESSION sql_mode = ''");
                run(s, "CREATE PROCEDURE " + OTHER + ".dcsorgente_ordine() SELECT CHAR_LENGTH(\"ab\")");
                run(s, "SET SESSION sql_mode = 'ANSI_QUOTES'");

                restore(s, node(MetaKind.PROCEDURE, "dcsorgente_ordine"), "SELECT CHAR", "SELEC CHAR");

                assertEquals(2, number(s, "CALL " + OTHER + ".dcsorgente_ordine()"));
                assertEquals(1, number(s, "SELECT @@SESSION.sql_mode = 'ANSI_QUOTES'"));
            } finally {
                clean(s);
            }
        }
    }

    /** Anche la definizione nuova nasce con il {@code sql_mode} dell'oggetto, non con quello della sessione. */
    @Test
    void siSalvaConIlSqlModeDellOggettoELaSessioneResta() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            prepare(s);
            try {
                run(s, "SET SESSION sql_mode = ''");
                run(s, "CREATE PROCEDURE " + OTHER + ".dcsorgente_ordine() SELECT CHAR_LENGTH(\"ab\")");
                run(s, "SET SESSION sql_mode = 'ANSI_QUOTES'");

                replace(s, node(MetaKind.PROCEDURE, "dcsorgente_ordine"), "\"ab\"", "\"abc\"");

                assertEquals(3, number(s, "CALL " + OTHER + ".dcsorgente_ordine()"));
                assertEquals(1, number(s, "SELECT @@SESSION.sql_mode = 'ANSI_QUOTES'"));
            } finally {
                clean(s);
            }
        }
    }

    /** La vista sta nel database del profilo e la sessione ne ha attivo un altro, con una tabella omonima. */
    @Test
    void laVistaContinuaALeggereLeSueTabelle() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            prepare(s);
            var active = (ExecutionResult.Rows) s.execute("SELECT DATABASE()",
                    ExecutionOptions.DEFAULT.confirm()).join();
            String home = String.valueOf(active.rows().getFirst().getFirst());
            try {
                run(s, "INSERT INTO dcsorgente_prezzi VALUES (1, 10)");
                run(s, "INSERT INTO " + OTHER + ".dcsorgente_prezzi VALUES (1, 20)");
                run(s, "CREATE VIEW dcsorgente_vista AS SELECT totale + 1 AS x FROM dcsorgente_prezzi");
                run(s, "USE " + OTHER);

                MetaNode view = new MetaNode(MetaKind.VIEW, "dcsorgente_vista", home, null, null, null, "", false);
                String text = s.metadata().definition(view).join().text();
                run(s, s.plugin().replaceSourceSql(view, edited(text, "+ 1", "+ 2")));

                assertEquals(12, number(s, "SELECT x FROM `" + home + "`.dcsorgente_vista"));
            } finally {
                LiveEngine.attempt(s, "USE `" + home + "`");
                LiveEngine.attempt(s, "DROP VIEW dcsorgente_vista");
                clean(s);
            }
        }
    }

    /** Due trigger sullo stesso evento: il primo resta primo, salvato o rimesso. */
    @Test
    void ilTriggerRestaAlSuoPosto() throws Exception {
        LiveEngine engine = engine();
        try (DatabaseSession s = engine.open()) {
            prepare(s);
            try {
                String on = " BEFORE INSERT ON " + OTHER + ".dcsorgente_prezzi FOR EACH ROW SET NEW.totale = NEW.totale ";
                run(s, "CREATE TRIGGER " + OTHER + ".dcsorgente_a" + on + "* 2");
                run(s, "CREATE TRIGGER " + OTHER + ".dcsorgente_b" + on + "+ 10");

                restore(s, node(MetaKind.TRIGGER, "dcsorgente_a"), "SET NEW", "SETT NEW");
                run(s, "INSERT INTO " + OTHER + ".dcsorgente_prezzi VALUES (1, 100)");
                assertEquals(210, number(s, "SELECT totale FROM " + OTHER + ".dcsorgente_prezzi WHERE id = 1"));

                replace(s, node(MetaKind.TRIGGER, "dcsorgente_a"), "* 2", "* 3");
                replace(s, node(MetaKind.TRIGGER, "dcsorgente_b"), "+ 10", "+ 20");
                run(s, "INSERT INTO " + OTHER + ".dcsorgente_prezzi VALUES (2, 100)");
                assertEquals(320, number(s, "SELECT totale FROM " + OTHER + ".dcsorgente_prezzi WHERE id = 2"));
            } finally {
                clean(s);
            }
        }
    }

    private static LiveEngine engine() {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("mysql") || engine.id().equals("mariadb"), "solo MySQL e MariaDB");
        return engine;
    }

    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, OTHER, null, null, null, "", false);
    }

    private static void prepare(DatabaseSession s) {
        clean(s);
        run(s, "CREATE DATABASE " + OTHER);
        run(s, "CREATE TABLE dcsorgente_prezzi (id int PRIMARY KEY, totale int)");
        run(s, "CREATE TABLE " + OTHER + ".dcsorgente_prezzi (id int PRIMARY KEY, totale int)");
    }

    private static void clean(DatabaseSession s) {
        LiveEngine.attempt(s, "DROP DATABASE " + OTHER);
        LiveEngine.attempt(s, "DROP PROCEDURE dcsorgente_ordine");
        LiveEngine.attempt(s, "DROP FUNCTION dcsorgente_sconto");
        LiveEngine.attempt(s, "DROP TABLE dcsorgente_prezzi");
    }

    private static void trigger(DatabaseSession s, int added) {
        run(s, "CREATE TRIGGER " + OTHER + ".dcsorgente_scorte BEFORE INSERT ON " + OTHER + ".dcsorgente_prezzi "
                + "FOR EACH ROW SET NEW.totale = NEW.totale + " + added);
    }

    private static DatabasePlugin.SourceSwap swap(DatabaseSession s, MetaNode node, String from, String to)
            throws Exception {
        DatabasePlugin.SourceDefinition original = s.metadata().definition(node).join();
        // Il testo letto si cambia come nella pagina: il server lo dà senza il database.
        return s.plugin().sourceSwap(node, edited(original.text(), from, to), original).orElseThrow();
    }

    /**
     * Il testo con {@code from} cambiato in {@code to} dopo il {@code DEFINER}: l'account e il suo host vengono dal
     * server di prova e possono contenere le stesse cifre, ma la modifica riguarda solo ciò che segue.
     */
    private static String edited(String text, String from, String to) {
        Matcher definer = DEFINER.matcher(text);
        int body = definer.find() ? definer.end() : 0;
        String rest = text.substring(body);
        assertTrue(rest.contains(from), text);
        return text.substring(0, body) + rest.replace(from, to);
    }

    @Test
    void laModificaDiProvaNonToccaLAccount() {
        String header = "CREATE DEFINER=`caso12``14`@`137.0.0.1` PROCEDURE `dcsorgente_ordine`()\n";
        assertEquals(header + "SELECT 13", edited(header + "SELECT 12", "12", "13"));
        String quoted = "CREATE DEFINER=\"caso14\"@\"%\" FUNCTION \"dcsorgente_sconto\"(i int) ";
        assertEquals(quoted + "RETURN i+24", edited(quoted + "RETURN i+14", "14", "24"));
    }

    private static void replace(DatabaseSession s, MetaNode node, String from, String to) throws Exception {
        assertEquals(2, swapRun(swap(s, node, from, to)).start(CompletableFuture.completedFuture(s)).join());
    }

    private static void restore(DatabaseSession s, MetaNode node, String from, String to) throws Exception {
        StatementRun run = swapRun(swap(s, node, from, to));
        assertThrows(CompletionException.class, () -> run.start(CompletableFuture.completedFuture(s)).join());
        assertEquals(1, run.executed());
        assertEquals(StatementRun.Restored.DONE, run.restored(), () -> String.valueOf(run.restoreError()));
    }

    /** Come la finestra di «Salva», che esegue con lo stesso {@link StatementRun}. */
    private static StatementRun swapRun(DatabasePlugin.SourceSwap swap) {
        return new StatementRun(List.of(swap.drop(), swap.create()), ExecutionOptions.DEFAULT.confirm(), swap.restore());
    }

    private static void run(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static int number(DatabaseSession s, String sql) {
        var rows = (ExecutionResult.Rows) s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        return ((Number) rows.rows().getFirst().getFirst()).intValue();
    }
}
