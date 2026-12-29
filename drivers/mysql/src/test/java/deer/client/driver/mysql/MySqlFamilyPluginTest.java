package deer.client.driver.mysql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Le istruzioni che i plugin MySQL e MariaDB scrivono: non serve un server. */
class MySqlFamilyPluginTest {
    private static final MetaNode CLIENTI = new MetaNode(MetaKind.TABLE, "clienti", "negozio", null, null, null, "",
            false);

    private static ConnectionProfile profile(String driver, String database) {
        return new ConnectionProfile("1", "m", driver, "db.local", 0, database, "app", "", Map.of(), Environment.DEV,
                "", false, true, false);
    }

    private static ColumnDef column(String name, String type, int size, boolean nullable, String def) {
        return new ColumnDef(name, type, Types.VARCHAR, size, 0, nullable, def, false, "", 1);
    }

    @Test
    void lUrlEIlDriverScaricatoDipendonoDalMotore() {
        assertEquals("jdbc:mysql://db.local:3306/negozio", new MySqlPlugin().jdbcUrl(profile("mysql", "negozio")));
        assertEquals("jdbc:mariadb://db.local:3306/il%20negozio",
                new MariaDbPlugin().jdbcUrl(profile("mariadb", "il negozio")));
        var mysql = (DriverSource.Download) new MySqlPlugin().driverSource();
        assertEquals("com.mysql:mysql-connector-j:26.10.0", mysql.artifact().coordinates());
        assertTrue(mysql.artifact().license().contains("FOSS Exception"));
        assertEquals("com.mysql.cj.jdbc.Driver", mysql.driverClass());
        var maria = (DriverSource.Download) new MariaDbPlugin().driverSource();
        assertEquals("org.mariadb.jdbc:mariadb-java-client:3.5.11", maria.artifact().coordinates());
        assertEquals("LGPL-2.1-or-later", maria.artifact().license());
    }

    /** Il driver di suo darebbe il primo gennaio di quell'anno. */
    @Test
    void unAnnoRestaUnNumeroSeIlProfiloNonDiceAltro() {
        for (DatabasePlugin plugin : List.of(new MySqlPlugin(), new MariaDbPlugin())) {
            var profile = profile(plugin.id(), "negozio");
            assertEquals("false", plugin.connectionProperties(profile, null).getProperty("yearIsDateType"));
            var chosen = new ConnectionProfile("1", "p", plugin.id(), "db.local", 0, "negozio", "ada", "",
                    Map.of("yearisdatetype", "true"), Environment.DEV, "", false, true, false);
            assertFalse(plugin.connectionProperties(chosen, null).containsKey("yearIsDateType"));
            var written = new ConnectionProfile("1", "p", plugin.id(), "", 0, "", "ada",
                    "jdbc:" + plugin.id() + "://db.local/negozio?yearIsDateType=true", Map.of(), Environment.DEV, "",
                    false, true, false);
            assertFalse(plugin.connectionProperties(written, null).containsKey("yearIsDateType"));
        }
    }

    @Test
    void gliIdentificatoriVannoTraApiciInversiConIlDatabase() {
        var plugin = new MySqlPlugin();
        assertEquals("`a``b`", plugin.quoteIdentifier("a`b"));
        assertEquals("SELECT * FROM `negozio`.`clienti` LIMIT 10", plugin.previewQuery(CLIENTI, 10));
        assertTrue(plugin.usesCatalogs());
        assertFalse(plugin.usesSchemas());
        assertTrue(plugin.isSystemSchema("performance_schema"));
        assertTrue(plugin.isSystemSchema("MYSQL"));
        assertFalse(plugin.isSystemSchema("negozio"));
        assertEquals("SHOW CREATE TABLE `negozio`.`clienti`", plugin.showCreate("TABLE", CLIENTI));
    }

    @Test
    void ilPianoMisuratoSiChiedeInModiDiversi() {
        assertEquals(List.of("EXPLAIN SELECT 1"), new MySqlPlugin().explain("SELECT 1;", false));
        assertEquals(List.of("EXPLAIN ANALYZE SELECT 1"), new MySqlPlugin().explain("SELECT 1", true));
        assertEquals(List.of("ANALYZE SELECT 1"), new MariaDbPlugin().explain("SELECT 1", true));
        assertTrue(new MariaDbPlugin().extraFolders().stream().anyMatch(f -> f.kind() == MetaKind.SEQUENCE));
        assertFalse(new MySqlPlugin().extraFolders().stream().anyMatch(f -> f.kind() == MetaKind.SEQUENCE));
    }

    @Test
    void leDipendenzeDiMariaDbCercanoNellaVistaIlNomeSenzaRiscriverneCaratteri() {
        String sql = new MariaDbPlugin().dependenciesQuery().orElseThrow();
        // Una virgoletta nel nome di una tabella non diventa un backtick; con ANSI_QUOTES si raddoppia.
        assertFalse(sql.contains("REPLACE(v.VIEW_DEFINITION"), sql);
        assertTrue(sql.contains("CONCAT('`', REPLACE(o.s, '`', '``'), '`.`', REPLACE(o.n, '`', '``'), '`')"), sql);
        assertTrue(sql.contains("CONCAT('\"', REPLACE(o.s, '\"', '\"\"'), '\".\"', "
                + "REPLACE(o.n, '\"', '\"\"'), '\"')"), sql);
    }

    @Test
    void leSessioniVengonoDaProcesslistESiChiudonoConKill() {
        var plugin = new MariaDbPlugin();
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("information_schema.PROCESSLIST"));
        assertEquals("KILL QUERY 42", plugin.cancelSessionSql("42").orElseThrow());
        assertEquals("KILL 42", plugin.terminateSessionSql("42").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.terminateSessionSql("42; DROP DATABASE x"));
    }

    @Test
    void leModificheDiStrutturaUsanoModifyEChange() {
        var plugin = new MySqlPlugin();
        ColumnDef nome = column("nome", "VARCHAR", 50, true, null);
        ColumnDef nomeLungo = column("nome", "VARCHAR", 100, false, "'x'");
        assertEquals("ALTER TABLE `negozio`.`clienti` ADD COLUMN `nome` VARCHAR(50);",
                plugin.addColumnSql(CLIENTI, nome));
        assertEquals("ALTER TABLE `negozio`.`clienti` MODIFY COLUMN `nome` VARCHAR(100) DEFAULT 'x' NOT NULL;",
                plugin.alterColumnSql(CLIENTI, nome, nomeLungo));
        assertEquals("ALTER TABLE `negozio`.`clienti` CHANGE COLUMN `nome` `cognome` VARCHAR(50);",
                plugin.alterColumnSql(CLIENTI, nome, column("cognome", "VARCHAR", 50, true, null)));
        assertEquals("ALTER TABLE `negozio`.`clienti` ALTER COLUMN `nome` SET DEFAULT 'y';",
                plugin.alterColumnSql(CLIENTI, nome, column("nome", "VARCHAR", 50, true, "'y'")));
        assertEquals("", plugin.alterColumnSql(CLIENTI, nome, nome));
        assertEquals("DROP INDEX `clienti_nome` ON `negozio`.`clienti`;", plugin.dropIndexSql(CLIENTI,
                "clienti_nome"));
        assertEquals("ALTER TABLE `negozio`.`clienti` DROP PRIMARY KEY;", plugin.dropPrimaryKeySql(CLIENTI, ""));
        assertEquals("ALTER TABLE `negozio`.`clienti` DROP FOREIGN KEY `fk_x`;", plugin.dropForeignKeySql(CLIENTI,
                new ForeignKeyDef("fk_x", List.of("a"), null, "altra", List.of("id"), null, null)));
        assertEquals("ALTER TABLE `negozio`.`clienti` RENAME COLUMN `a` TO `b`;", plugin.renameColumnSql(CLIENTI,
                "a", "b"));
        assertEquals("DROP TABLE `negozio`.`clienti`;", plugin.dropTableSql(CLIENTI));
    }

    @Test
    void ilCreateTableMetteICommentiInLinea() {
        var plugin = new MySqlPlugin();
        var id = new ColumnDef("id", "INT", Types.INTEGER, 10, 0, false, null, true, "chiave", 1);
        var info = new TableInfo(CLIENTI, List.of(id), List.of("id"), List.of(),
                List.of(new IndexDef("x", false, List.of("id"))), "i clienti");
        String ddl = plugin.createTableSql(info);
        assertTrue(ddl.contains("`id` INT NOT NULL AUTO_INCREMENT COMMENT 'chiave'"), ddl);
        assertFalse(ddl.contains("COMMENT ON"), ddl);
        assertTrue(ddl.contains("ALTER TABLE `negozio`.`clienti` COMMENT = 'i clienti';"), ddl);
        assertTrue(ddl.contains("CREATE INDEX `x` ON `negozio`.`clienti` (`id`);"), ddl);
        assertTrue(plugin.commonTypes().contains("JSON"));
        assertTrue(new MariaDbPlugin().commonTypes().contains("UUID"));
    }

    @Test
    void ilLetteraleStringaRaddoppiaAncheLaBarraRovesciata() {
        for (deer.client.db.DatabasePlugin plugin : List.of(new MySqlPlugin(), new MariaDbPlugin())) {
            assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
            // Con il solo apice raddoppiato «\'» chiuderebbe la stringa e il resto sarebbe SQL.
            assertEquals("'x\\\\'' OR SLEEP(10) -- '", plugin.stringLiteral("x\\' OR SLEEP(10) -- "), plugin.id());
            assertEquals("'C:\\\\dati\\\\'", plugin.stringLiteral("C:\\dati\\"), plugin.id());
            assertThrows(IllegalArgumentException.class, () -> plugin.stringLiteral("a\0b"));
        }
    }

    /** Con NO_BACKSLASH_ESCAPES una barra raddoppiata nel letterale vale due barre. */
    @Test
    void ilValoreConUnaBarraRovesciataNonDipendeDallaModalitaSql() {
        for (deer.client.db.DatabasePlugin plugin : List.of(new MySqlPlugin(), new MariaDbPlugin())) {
            String path = "CONCAT(_utf8mb4'C:', CHAR(92 USING utf8mb4), _utf8mb4'l''ora')";
            assertEquals(path, plugin.textLiteral("C:\\l'ora", Types.VARCHAR), plugin.id());
            assertEquals(path, plugin.valueLiteral("C:\\l'ora", Types.VARCHAR), plugin.id());
            assertEquals(path, plugin.shownLiteral("C:\\l'ora", Types.VARCHAR), plugin.id());
            assertEquals("CONCAT(CHAR(92, 92 USING utf8mb4), _utf8mb4'a', CHAR(13 USING utf8mb4), "
                    + "CHAR(92 USING utf8mb4))", plugin.shownTextLiteral("\\\\a\r\\", Types.VARCHAR), plugin.id());
            assertEquals("'C:/ordini'", plugin.valueLiteral("C:/ordini", Types.VARCHAR), plugin.id());
            assertThrows(IllegalArgumentException.class, () -> plugin.textLiteral("\\\0", Types.VARCHAR));
        }
    }

    @Test
    void ilCommentoDiUnaTabellaSiScriveConAlterTable() {
        var t = new MetaNode(MetaKind.TABLE, "ordini", "negozio", null, null, null, "", false);
        assertTrue(new MySqlPlugin().commentSql(t, "l'ordine").orElseThrow().contains("COMMENT = 'l''ordine'"));
        assertTrue(new MySqlPlugin().commentSql(new MetaNode(MetaKind.VIEW, "v", "negozio", null, null, null, "",
                false), "x").isEmpty());
    }

    @Test
    void laNotaDiUnaColonnaNonDiventaUnCommentoPercheServeTuttaLaDefinizione() {
        MetaNode t = new MetaNode(MetaKind.TABLE, "ordini", "negozio", null, null, null, "", false);
        assertTrue(new MySqlPlugin().columnCommentSql(t, "importo", "x").isEmpty());
    }

    @Test
    void ilPredefinitoDiMySqlSiScriveComeValoreOComeEspressione() {
        assertEquals("'001'", MySqlColumns.defaultSql("varchar", "001", ""));
        assertEquals("'L''estate'", MySqlColumns.defaultSql("varchar", "L'estate", ""));
        assertEquals("''", MySqlColumns.defaultSql("varchar", "", ""));
        assertEquals("'CURRENT_TIMESTAMP'", MySqlColumns.defaultSql("varchar", "CURRENT_TIMESTAMP", ""));
        assertEquals("'2026-04-15'", MySqlColumns.defaultSql("date", "2026-04-15", ""));
        assertEquals("1.2000", MySqlColumns.defaultSql("decimal", "1.2000", ""));
        assertEquals("b'101'", MySqlColumns.defaultSql("bit", "b'101'", ""));
        assertEquals("0x6162", MySqlColumns.defaultSql("varbinary", "0x6162", ""));
        assertEquals("''", MySqlColumns.defaultSql("varbinary", "", ""));
        assertEquals("CURRENT_TIMESTAMP(3)", MySqlColumns.defaultSql("datetime", "CURRENT_TIMESTAMP(3)",
                "DEFAULT_GENERATED on update CURRENT_TIMESTAMP(3)"));
        // Il server scrive barre rovesciate davanti ad apici e barre dell'espressione.
        assertEquals("(concat(_utf8mb4'a\\'\\\\',uuid()))", MySqlColumns.defaultSql("varchar",
                "concat(_utf8mb4\\'a\\\\\\'\\\\\\\\\\',uuid())", "DEFAULT_GENERATED"));
        assertEquals(null, MySqlColumns.defaultSql("varchar", null, ""));
    }

    @Test
    void ilTipoInteroNonHaLaLarghezzaDegliInteri() {
        assertEquals("int unsigned", MySqlColumns.fullType("int(10) unsigned"));
        assertEquals("year", MySqlColumns.fullType("year(4)"));
        assertEquals("tinyint(1)", MySqlColumns.fullType("tinyint(1)"));
        assertEquals("int(5) unsigned zerofill", MySqlColumns.fullType("int(5) unsigned zerofill"));
        assertEquals("enum('int(3)','B')", MySqlColumns.fullType("enum('int(3)','B')"));
    }

    @Test
    void currentTimestampSiCambiaConModify() {
        ColumnDef senza = new ColumnDef("quando", "datetime", Types.TIMESTAMP, 0, 0, true, null, false, "", 1);
        ColumnDef adesso = new ColumnDef("quando", "datetime", Types.TIMESTAMP, 0, 0, true, "CURRENT_TIMESTAMP", false,
                "", 1);
        assertEquals("ALTER TABLE `negozio`.`clienti` MODIFY COLUMN `quando` datetime DEFAULT CURRENT_TIMESTAMP;",
                new MySqlPlugin().alterColumnSql(CLIENTI, senza, adesso));
    }

    @Test
    void lAggiornamentoAutomaticoEntraNellaDefinizione() {
        ColumnDef fermo = new ColumnDef("quando", "datetime", Types.TIMESTAMP, 0, 0, true, null, false, "", 1);
        ColumnDef vivo = new ColumnDef("quando", "datetime", Types.TIMESTAMP, 0, 0, true, null, false, "", 1,
                MySqlColumns.onUpdate("on update current_timestamp()"));
        assertEquals("ON UPDATE CURRENT_TIMESTAMP", vivo.generation());
        assertEquals("ALTER TABLE `negozio`.`clienti` MODIFY COLUMN `quando` datetime ON UPDATE CURRENT_TIMESTAMP;",
                new MySqlPlugin().alterColumnSql(CLIENTI, fermo, vivo));
        assertEquals("ALTER TABLE `negozio`.`clienti` MODIFY COLUMN `quando` datetime;",
                new MySqlPlugin().alterColumnSql(CLIENTI, vivo, fermo));
        // La generazione di un altro motore non è di questo.
        assertEquals("", MySqlColumns.onUpdate("GENERATED ALWAYS AS IDENTITY"));
    }

    @Test
    void lAggiornamentoAutomaticoSegueIlTipoNuovo() {
        assertEquals("`quando` DATETIME(6) ON UPDATE CURRENT_TIMESTAMP(6)", conAggiornamento("DATETIME(6)"));
        assertEquals("`quando` timestamp ON UPDATE CURRENT_TIMESTAMP", conAggiornamento("timestamp"));
        assertEquals("`quando` VARCHAR(30)", conAggiornamento("VARCHAR(30)"));
    }

    private static String conAggiornamento(String type) {
        return new MySqlPlugin().columnDefinition(new ColumnDef("quando", type, Types.OTHER, 0, 0, true, null, false,
                "", 1, "ON UPDATE CURRENT_TIMESTAMP(3)"));
    }

    /** MariaDB dice «NULL» il predefinito che non c'è. */
    @Test
    void unaColonnaObbligatoriaNonHaNullComePredefinito() {
        assertEquals("`nota` int NOT NULL", new MariaDbPlugin().columnDefinition(
                new ColumnDef("nota", "int", Types.INTEGER, 0, 0, false, "NULL", false, "", 1)));
        assertEquals("`nota` varchar(9) DEFAULT 'NULL' NOT NULL", new MariaDbPlugin().columnDefinition(
                new ColumnDef("nota", "varchar(9)", Types.VARCHAR, 0, 0, false, "'NULL'", false, "", 1)));
    }
}
