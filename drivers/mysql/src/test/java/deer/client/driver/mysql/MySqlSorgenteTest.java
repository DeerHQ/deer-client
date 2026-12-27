package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import deer.client.core.ExplainedArgumentException;
import deer.client.db.DatabasePlugin;
import deer.client.db.DatabasePlugin.SourceDefinition;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.List;
import org.junit.jupiter.api.Test;

/** «Salva» della pagina Sorgente vale sul database dell'oggetto, non su quello attivo. */
class MySqlSorgenteTest {
    private static MetaNode node(MetaKind kind, String name) {
        return new MetaNode(kind, name, "filiale", null, null, null, "", false);
    }

    private static DatabasePlugin.SourceSwap swap(MetaKind kind, String name, String source) {
        DatabasePlugin plugin = new MySqlPlugin();
        return plugin.sourceSwap(node(kind, name), source, SourceDefinition.of(source)).orElseThrow();
    }

    private static String created(MetaKind kind, String name, String source) {
        return swap(kind, name, source).create();
    }

    private static String refused(MetaKind kind, String name, String source) {
        DatabasePlugin plugin = new MariaDbPlugin();
        return assertThrows(ExplainedArgumentException.class, () -> plugin.replaceSourceSql(node(kind, name), source))
                .explanation().code().name();
    }

    @Test
    void nelTriggerSiQualificanoIlNomeELaTabella() {
        String source = "CREATE DEFINER=`root`@`%` TRIGGER scorte BEFORE INSERT ON prezzi\n"
                + "FOR EACH ROW SET NEW.totale = NEW.totale + 400;\n";
        var swap = swap(MetaKind.TRIGGER, "scorte", source);
        assertEquals("DROP TRIGGER IF EXISTS `filiale`.`scorte`;", swap.drop());
        assertEquals("CREATE DEFINER=`root`@`%` TRIGGER `filiale`.scorte BEFORE INSERT ON `filiale`.prezzi\n"
                + "FOR EACH ROW SET NEW.totale = NEW.totale + 400", swap.create());
        assertEquals(swap.create(), swap.restore().text());
    }

    @Test
    void leClausoleECommentiPrimaDelNomeRestanoComeSono() {
        assertEquals("-- nota\n# altra\nCREATE OR REPLACE DEFINER = 'u'@10.0.0.1 PROCEDURE IF NOT EXISTS "
                + "/* qui */ `filiale`.`or``dine`() SELECT 1 -- coda", created(MetaKind.PROCEDURE, "or`dine",
                        "-- nota\n# altra\nCREATE OR REPLACE DEFINER = 'u'@10.0.0.1 PROCEDURE IF NOT EXISTS "
                                + "/* qui */ `or``dine`() SELECT 1 -- coda;"));
        assertEquals("CREATE DEFINER=CURRENT_USER() AGGREGATE FUNCTION `filiale`.Sconto(i int) RETURNS int RETURN 1",
                created(MetaKind.FUNCTION, "sconto",
                        "CREATE DEFINER=CURRENT_USER() AGGREGATE FUNCTION Sconto(i int) RETURNS int RETURN 1"));
    }

    @Test
    void ilCorpoRestaIntero() {
        String body = "BEGIN\n  IF 1 THEN SELECT 'a;'; END IF;\n\n  SELECT * FROM prezzi;\nEND";
        assertEquals("CREATE PROCEDURE `filiale`.p()\n" + body,
                created(MetaKind.PROCEDURE, "p", "CREATE PROCEDURE p()\n" + body + ";"));
    }

    /** Il corpo non si interpreta: ciò che in MySQL non è un commento, o non chiude una stringa, resta com'è. */
    @Test
    void ilCorpoConLeRegoleDiMySqlRestaIntero() {
        for (String body : List.of("RETURN CONCAT('l\\'ordine #', i)", "SET NEW.nota = 'dell\\'ordine -- nuovo'",
                "BEGIN /* vedi /* nota */ SELECT 1; END", "RETURN i--1", "RETURN 'a\\' /* b'", "SELECT \"l\\\"a; # b\"",
                "BEGIN SELECT 1; END # l'ultima", "BEGIN SELECT 1; END -- x", "SELECT 'a\\\\'")) {
            for (MetaKind kind : List.of(MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.TRIGGER)) {
                boolean trigger = kind == MetaKind.TRIGGER;
                String source = "CREATE " + kind + " `x`" + (trigger ? " BEFORE INSERT ON `prezzi` FOR EACH ROW " : "() ")
                        + body;
                String bound = "CREATE " + kind + " `filiale`.`x`"
                        + (trigger ? " BEFORE INSERT ON `filiale`.`prezzi` FOR EACH ROW " : "() ") + body;
                var swap = swap(kind, "x", source + ";\n");
                assertEquals(bound, swap.create());
                assertEquals(bound, swap.restore().text());
            }
            assertEquals("CREATE OR REPLACE VIEW `filiale`.`x` AS " + body + ";", new MySqlPlugin().replaceSourceSql(
                    node(MetaKind.VIEW, "x"), "CREATE VIEW `x` AS " + body + ";\n"));
        }
    }

    @Test
    void lIntestazioneSiLeggeConLeRegoleDiMySql() {
        assertEquals("/* vedi /* nota */ CREATE PROCEDURE `filiale`.p() SELECT 1", created(MetaKind.PROCEDURE, "p",
                "/* vedi /* nota */ CREATE PROCEDURE p() SELECT 1"));
        // «--» senza spazio non è un commento; una barra rovesciata tra apici dipende dal sql_mode.
        for (String source : List.of("--nota\nCREATE PROCEDURE p() SELECT 1",
                "CREATE DEFINER='a\\'@'%' PROCEDURE p() SELECT 1", "CREATE PROCEDURE `p() SELECT 1",
                "CREATE PROCEDURE /* p() SELECT 1")) {
            assertEquals("SOURCE_UNREADABLE", refused(MetaKind.PROCEDURE, "p", source), source);
        }
    }

    @Test
    void siCreaESiRimetteConIlSqlModeDellOggetto() {
        var original = MySqlFamilyPlugin.withMode("CREATE PROCEDURE p() SELECT 1;\n", "ANSI_QUOTES,NO_BACKSLASH_ESCAPES");
        var swap = new MySqlPlugin().sourceSwap(node(MetaKind.PROCEDURE, "p"), "CREATE PROCEDURE p() SELECT 2",
                original).orElseThrow();
        assertEquals("""
                SET @deer_client_sql_mode = @@SESSION.sql_mode;
                SET SESSION sql_mode = 'ANSI_QUOTES,NO_BACKSLASH_ESCAPES';
                DROP PROCEDURE IF EXISTS `filiale`.`p`;
                CREATE PROCEDURE `filiale`.p() SELECT 2
                ;
                SET SESSION sql_mode = @deer_client_sql_mode;
                """, swap.script());
        var restore = swap.restore();
        assertEquals(List.of("SET @deer_client_sql_mode = @@SESSION.sql_mode",
                "SET SESSION sql_mode = 'ANSI_QUOTES,NO_BACKSLASH_ESCAPES'"), restore.before());
        assertEquals("CREATE PROCEDURE `filiale`.p() SELECT 1", restore.text());
        assertEquals(List.of("SET SESSION sql_mode = @deer_client_sql_mode"), restore.after());
        assertEquals(List.of(), MySqlFamilyPlugin.withMode("x", null).before());
    }

    @Test
    void ilTriggerRestaPrimaDiQuelloCheLoSegue() {
        String body = " SET NEW.nota = 'ON x FOR EACH ROW'";
        String head = "CREATE DEFINER=`root`@`%` TRIGGER `on` BEFORE INSERT ON ";
        for (String table : List.of("prezzi", "`filiale`.`prezzi`", "`for` /* qui */")) {
            assertEquals(head + table + " for each row PRECEDES `b``spese`" + body,
                    MySqlSource.precedes(head + table + " for each row" + body, "b`spese"));
        }
        String already = head + "prezzi FOR EACH ROW\nFOLLOWS a" + body;
        assertEquals(already, MySqlSource.precedes(already, "b"));
        String ordered = MySqlSource.precedes(head + "prezzi FOR EACH ROW" + body, "b");
        var swap = swap(MetaKind.TRIGGER, "on", ordered);
        assertEquals("CREATE DEFINER=`root`@`%` TRIGGER `filiale`.`on` BEFORE INSERT ON `filiale`.prezzi "
                + "FOR EACH ROW PRECEDES `b`" + body, swap.create());
        assertEquals(swap.create(), swap.restore().text());
    }

    /** Il server accorcia i nomi del corpo solo per il database attivo: si legge con un altro, e poi si torna. */
    @Test
    void laVistaSiLeggeFuoriDalSuoDatabase() {
        String[] active = {"filiale"};
        var connection = (Connection) Proxy.newProxyInstance(getClass().getClassLoader(),
                new Class<?>[] {Connection.class}, (proxy, method, args) -> switch (method.getName()) {
                    case "getCatalog" -> active[0];
                    case "setCatalog" -> {
                        active[0] = (String) args[0];
                        yield null;
                    }
                    case "createStatement" -> throw new SQLException("letto da " + active[0]);
                    default -> throw new AssertionError(method);
                });
        assertEquals("letto da information_schema", assertThrows(SQLException.class,
                () -> new MySqlPlugin().definitionOf(connection, node(MetaKind.VIEW, "v"))).getMessage());
        assertEquals("filiale", active[0]);
    }

    @Test
    void unNomeGiaQualificatoConIlDatabaseDellOggettoNonCambia() {
        for (String source : List.of("CREATE TRIGGER filiale.t AFTER DELETE ON `filiale`.`prezzi` FOR EACH ROW BEGIN END",
                "CREATE TRIGGER \"filiale\".\"t\" AFTER DELETE ON filiale . prezzi FOR EACH ROW BEGIN END")) {
            assertEquals(source, created(MetaKind.TRIGGER, "t", source));
        }
    }

    @Test
    void seLaDestinazioneNonECertaNonSiToglieNulla() {
        assertEquals("SOURCE_OTHER_DATABASE", refused(MetaKind.PROCEDURE, "p",
                "CREATE PROCEDURE negozio.p() SELECT 1"));
        assertEquals("SOURCE_OTHER_DATABASE", refused(MetaKind.TRIGGER, "t",
                "CREATE TRIGGER t BEFORE INSERT ON negozio.prezzi FOR EACH ROW BEGIN END"));
        assertEquals("SOURCE_OTHER_DATABASE", refused(MetaKind.VIEW, "v", "CREATE VIEW negozio.v AS SELECT 1"));
        assertEquals("SOURCE_OTHER_NAME", refused(MetaKind.PROCEDURE, "p", "CREATE PROCEDURE q() SELECT 1"));
        for (String source : List.of("", "-- solo un commento", "DROP PROCEDURE p", "CREATE TABLE p (x int)",
                "CREATE PROCEDURE", "CREATE /*!50003 PROCEDURE*/ p() SELECT 1",
                "CREATE PROCEDURE /*!50000 negozio.*/ p() SELECT 1")) {
            assertEquals("SOURCE_UNREADABLE", refused(MetaKind.PROCEDURE, "p", source), source);
        }
        DatabasePlugin plugin = new MySqlPlugin();
        MetaNode nowhere = new MetaNode(MetaKind.PROCEDURE, "p", null, null, null, null, "", false);
        assertThrows(ExplainedArgumentException.class,
                () -> plugin.replaceSourceSql(nowhere, "CREATE PROCEDURE p() SELECT 1"));
    }

    @Test
    void senzaLaDefinizioneAttualeNonSiToglie() {
        DatabasePlugin plugin = new MySqlPlugin();
        var e = assertThrows(ExplainedArgumentException.class, () -> plugin.sourceSwap(node(MetaKind.PROCEDURE, "p"),
                "CREATE PROCEDURE p() SELECT 2", SourceDefinition.of("-- definizione non disponibile")));
        assertEquals("SOURCE_NO_ORIGINAL", e.explanation().code().name());
    }

    @Test
    void anchePerLaVistaIlNomeVaNelDatabaseDellOggetto() {
        assertEquals("CREATE OR REPLACE ALGORITHM=UNDEFINED DEFINER=`root`@`localhost` SQL SECURITY DEFINER "
                + "VIEW `filiale`.`v` AS select 1;", new MySqlPlugin().replaceSourceSql(node(MetaKind.VIEW, "v"),
                        "CREATE ALGORITHM=UNDEFINED DEFINER=`root`@`localhost` SQL SECURITY DEFINER "
                                + "VIEW `v` AS select 1;"));
    }
}
