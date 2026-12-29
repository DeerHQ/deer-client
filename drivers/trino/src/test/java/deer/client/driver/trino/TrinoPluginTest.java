package deer.client.driver.trino;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Explanation;
import deer.client.core.SslMode;
import deer.client.core.SslSettings;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.DriverSource;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.LogicalType;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.db.TableLimit;
import java.sql.Types;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.OffsetDateTime;
import java.time.OffsetTime;
import java.util.List;
import java.util.Map;
import java.util.ServiceLoader;
import org.junit.jupiter.api.Test;

/** L'URL e le istruzioni che il plugin Trino scrive: non serve un server. */
class TrinoPluginTest {
    private final TrinoPlugin plugin = new TrinoPlugin();

    private static ConnectionProfile profile(int port, String database) {
        return new ConnectionProfile("1", "t", "trino", "trino.local", port, database, "ada", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Test
    void ilDatabaseDelProfiloECatalogoESchema() {
        assertEquals("jdbc:trino://trino.local:8080", plugin.jdbcUrl(profile(0, "")));
        assertEquals("jdbc:trino://trino.local:8080/hive", plugin.jdbcUrl(profile(0, "hive")));
        assertEquals("jdbc:trino://trino.local:443/hive/vendite%20eu", plugin.jdbcUrl(profile(443, "hive/vendite eu")));
        assertEquals("Deer Client", plugin.connectionProperties(profile(0, ""), null).get("source"));
    }

    @Test
    void ilDriverSiScaricaConLaSuaImpronta() {
        var source = (DriverSource.Download) plugin.driverSource();
        assertEquals("io.trino:trino-jdbc:484", source.artifact().coordinates());
        assertEquals("Apache License 2.0", source.artifact().license());
        assertEquals("io.trino.jdbc.TrinoDriver", source.driverClass());
    }

    /** Il driver 484 non accetta {@code LocalTime} e {@code OffsetDateTime} come parametri. */
    @Test
    void leDateCheIlDriverRifiutaPassanoComeTesto() {
        assertEquals("05:06:07.500", plugin.temporalParameter(LocalTime.of(5, 6, 7, 500_000_000)));
        assertEquals("05:06:07.500 -05:30", plugin.temporalParameter(OffsetTime.parse("05:06:07.5-05:30")));
        assertEquals("2026-03-04 05:06:07.500 +02:00", plugin.temporalParameter(
                OffsetDateTime.parse("2026-03-04T05:06:07.5+02:00")));
        assertEquals("1880-01-01 04:16:11 +00:00", plugin.temporalParameter(
                OffsetDateTime.parse("1880-01-01T05:06:07+00:49:56")));
        assertEquals(null, plugin.temporalParameter(LocalDate.of(2026, 3, 4)));
        assertEquals("TIME(6) WITH TIME ZONE", plugin.portableColumnType(Types.TIME_WITH_TIMEZONE, 21, 6));
    }

    @Test
    void triggerERiferimentiNonSiChiedonoAlServer() throws Exception {
        MetaNode table = new MetaNode(MetaKind.TABLE, "ordini", "memory", "default", null, null, "", false);
        assertTrue(plugin.triggersQuery().isEmpty());
        assertFalse(plugin.readsReferences());
        // Senza connessione: nessuna delle due letture ne ha bisogno.
        assertTrue(plugin.triggersOf(null, table).isEmpty());
        assertTrue(plugin.references(null, table).isEmpty());
    }

    private String literal(String text, String type) {
        return plugin.columnLiteral(text, new ColumnInfo("v", type, Types.OTHER));
    }

    @Test
    void ilValoreDiUnaColonnaHaIlSuoTipo() {
        assertEquals("'l''ora'", literal("l'ora", "varchar(10)"));
        assertEquals("CAST('2026-03-04' AS date)", literal("2026-03-04", "date"));
        assertEquals("CAST('2026-03-04 05:06:07.5' AS timestamp(3))", literal("2026-03-04 05:06:07.5", "timestamp(3)"));
        assertEquals("JSON '{\"a\":1}'", literal("{\"a\":1}", "json"));
        assertEquals("CAST(ARRAY['1', NULL, '2'] AS array(bigint))", literal("{1,NULL,2}", "array(bigint)"));
        assertEquals("CAST(ARRAY[] AS array(bigint))", literal("{}", "array(bigint)"));
        assertEquals("CAST(ARRAY['a,b', 'NULL', '', 'q\"\\'] AS array(varchar(4)))",
                literal("{\"a,b\",\"NULL\",\"\",\"q\\\"\\\\\"}", "array(varchar(4))"));
    }

    /** Nell'SQL mostrato i caratteri di controllo stanno dentro il valore del tipo della colonna. */
    @Test
    void iCaratteriDiControlloRestanoDentroLaConversione() {
        assertEquals("U&'a\\000Db'", shown("a\rb", "varchar(10)"));
        assertEquals("CAST(ARRAY[U&'a\\000Db', 'c'] AS array(varchar(4)))",
                shown("{\"a\rb\",c}", "array(varchar(4))"));
        assertEquals("json_parse(U&'\"\\007F\"')", shown("\"\u007f\"", "json"));
        assertEquals("CAST('2026-03-04' AS date)", shown("2026-03-04", "date"));
        assertEquals("'a\rb'", literal("a\rb", "varchar(10)"));
    }

    private String shown(String text, String type) {
        return plugin.shownColumnLiteral(text, new ColumnInfo("v", type, Types.OTHER));
    }

    @Test
    void unValoreCheNonSiRicostruisceSiRifiuta() {
        for (String type : List.of("map(varchar(1),integer)", "row(codice integer,citta varchar)", "time(3)",
                "array(array(integer))", "array(row(a integer))", "array(varbinary)", "timestamp(3) with time zone",
                "interval day to second")) {
            String message = assertThrows(IllegalArgumentException.class, () -> literal("{a=1}", type)).getMessage();
            assertTrue(message.contains("«v»") && message.contains(type), message);
        }
    }

    @Test
    void iNomiPartonoDalCatalogo() {
        var t = new MetaNode(MetaKind.TABLE, "ordini", "hive", "vendite", null, null, "", false);
        assertEquals("SELECT * FROM \"hive\".\"vendite\".\"ordini\" LIMIT 10", plugin.previewQuery(t, 10));
        var noCatalog = new MetaNode(MetaKind.TABLE, "ordini", null, "vendite", null, null, "", false);
        assertEquals("\"vendite\".\"ordini\"", plugin.qualified(noCatalog));
        assertTrue(plugin.usesCatalogs());
        assertTrue(plugin.isSystemSchema("information_schema"));
        assertTrue(plugin.isSystemSchema("system"), "il catalogo system non si cerca e non si mostra");
        assertEquals(List.of("EXPLAIN ANALYZE SELECT 1"), plugin.explain("SELECT 1;", true));
        assertEquals(List.of("EXPLAIN SELECT 1"), plugin.explain("SELECT 1", false));
        assertFalse(plugin.supportsSequences());
    }

    private static final MetaNode ORDERS = new MetaNode(MetaKind.TABLE, "ordini", "hive", "vendite", null, null, "",
            false);

    private static ColumnDef column(String name, String type, boolean nullable, String defaultValue, String comment) {
        return new ColumnDef(name, type, Types.OTHER, 0, 0, nullable, defaultValue, false, comment, 1);
    }

    @Test
    void unaTabellaNasceConUnaIstruzioneSolaECioCheMancaEScrittoSopra() {
        ForeignKeyDef fk = new ForeignKeyDef("fk_cliente", List.of("cliente"), "vendite", "clienti", List.of("id"),
                "NO ACTION", "CASCADE");
        TableInfo table = new TableInfo(ORDERS, List.of(column("id", "BIGINT", false, null, "Il numero dell'ordine"),
                column("cliente", "INTEGER", true, null, ""), column("stato", "VARCHAR(20)", false, "'nuovo'", "")),
                List.of("id"), List.of(fk), List.of(new IndexDef("uq_id", true, List.of("id")),
                        new IndexDef("uq_stato", true, List.of("stato")),
                        new IndexDef("ix_cliente", false, List.of("cliente"))), "Gli ordini");
        assertEquals("""
                -- «ordini» resta senza la chiave primaria (id): il motore accetta righe con gli stessi valori.
                -- «ordini» resta senza la chiave esterna «fk_cliente» (cliente) verso «clienti»: il motore accetta \
                valori che lì non ci sono.
                -- «ordini» resta senza il vincolo di unicità «uq_stato» (stato): il motore accetta doppioni.
                -- «ordini» resta senza l'indice «ix_cliente» (cliente).
                -- «ordini» resta senza il valore predefinito di «stato»: 'nuovo'
                CREATE TABLE "hive"."vendite"."ordini" (
                    "id" BIGINT NOT NULL COMMENT 'Il numero dell''ordine',
                    "cliente" INTEGER,
                    "stato" VARCHAR(20) NOT NULL
                ) COMMENT 'Gli ordini';
                """, plugin.createTableSql(table));
        assertEquals(List.of(TableLimit.PRIMARY_KEY, TableLimit.FOREIGN_KEY, TableLimit.UNIQUE, TableLimit.INDEX,
                TableLimit.DEFAULT), plugin.unsupportedIn(table).stream().map(Explanation::code).toList());
        TableInfo plain = new TableInfo(ORDERS, List.of(column("id", "BIGINT", false, null, "")), List.of(), List.of(),
                List.of(), "");
        assertEquals(List.of(), plugin.unsupportedIn(plain));
    }

    @Test
    void iTipiSonoQuelliDiTrino() {
        assertEquals("VARBINARY", plugin.columnTypeOf(LogicalType.of(LogicalType.Kind.BINARY)));
        assertEquals("VARCHAR", plugin.columnTypeOf(LogicalType.text(0)));
        assertEquals("VARCHAR(80)", plugin.columnTypeOf(LogicalType.text(80)));
        assertEquals("VARCHAR", plugin.columnTypeOf(LogicalType.of(LogicalType.Kind.JSON)));
        assertEquals("CHAR(36)", plugin.columnTypeOf(LogicalType.of(LogicalType.Kind.UUID)));
        assertEquals("DECIMAL(10,2)", plugin.columnTypeOf(LogicalType.decimal(10, 2)));
    }

    /** Le istruzioni che Trino rifiuta sempre, qualunque sia il connettore, sono commenti che lo dicono. */
    @Test
    void cioCheTrinoNonHaEUnCommento() {
        ColumnDef required = column("stato", "VARCHAR(20)", false, "'nuovo'", "");
        ColumnDef optional = column("stato", "VARCHAR(20)", true, null, "");
        for (String sql : List.of(plugin.addPrimaryKeySql(ORDERS, List.of("id")),
                plugin.addForeignKeySql(ORDERS, new ForeignKeyDef("", List.of("cliente"), null, "clienti",
                        List.of("id"), "NO ACTION", "NO ACTION")),
                plugin.createIndexSql(ORDERS, new IndexDef("ix", false, List.of("cliente"))),
                plugin.setDefaultSql(ORDERS, required), plugin.setDefaultSql(ORDERS, optional),
                plugin.setNullableSql(ORDERS, required))) {
            assertTrue(sql.lines().allMatch(l -> l.startsWith("-- ")) && sql.contains("«ordini»"), sql);
        }
        assertEquals("ALTER TABLE \"hive\".\"vendite\".\"ordini\" ALTER COLUMN stato DROP NOT NULL;",
                plugin.setNullableSql(ORDERS, optional));
        for (String name : List.of("order", "select", "Stato d'oggi")) {
            assertEquals("-- Trino non può rimuovere NOT NULL da «" + name + "» di «ordini» perché il nome "
                    + "richiede le virgolette. La colonna resta obbligatoria.",
                    plugin.setNullableSql(ORDERS, column(name, "VARCHAR", true, null, "")));
        }
        assertEquals("""
                -- «ordini» resta senza il valore predefinito di «stato»: 'nuovo'
                ALTER TABLE "hive"."vendite"."ordini" ADD COLUMN "stato" VARCHAR(20) NOT NULL;""",
                plugin.addColumnSql(ORDERS, required).strip());
    }

    @Test
    void leQuerySiFermanoConKillQuery() {
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("system.runtime.queries"));
        assertEquals("CALL system.runtime.kill_query(query_id => '20261212_101500_00001_abcde', "
                + "message => 'Fermata da Deer Client')", plugin.cancelSessionSql("20261212_101500_00001_abcde")
                .orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.cancelSessionSql("x'); DROP TABLE t; --"));
        assertTrue(plugin.terminateSessionSql("abc").isEmpty());
    }

    @Test
    void sslESocksUsanoLeProprietaDelDriver() {
        assertEquals(Map.of("SSL", "true", "SSLVerification", "CA", "SSLTrustStorePath", "ca.pem"),
                plugin.sslProperties(new SslSettings(SslMode.VERIFY_CA, "ca.pem", "", "")));
        assertEquals(Map.of("SSL", "false"), plugin.sslProperties(new SslSettings(SslMode.DISABLE, "ca.pem", "", "")));
        assertEquals(Map.of(), plugin.sslProperties(SslSettings.NONE));
        assertEquals(Map.of("socksProxy", "127.0.0.1:1080"), plugin.socksProperties("127.0.0.1", 1080));
    }

    @Test
    void trinoSiRiconosceDaUrlNomiEImmagini() {
        assertTrue(plugin.acceptsUrl("jdbc:trino://h:8080/hive"));
        assertFalse(plugin.acceptsUrl("jdbc:presto://h:8080/hive"));
        assertTrue(plugin.knownNames().contains("trino"));
        assertTrue(plugin.dockerImages().contains("trinodb/trino"));
        assertEquals(List.of(8080), plugin.discoveryPorts());
    }

    @Test
    void ilPluginSiTrovaConServiceLoader() {
        assertTrue(ServiceLoader.load(DatabasePlugin.class).stream().anyMatch(p -> p.get().id().equals("trino")));
    }

    /** Il driver arrotonda oltre i nove decimali: il testo del server si riscrive con la sua parola. */
    @Test
    void iDodiciDecimaliRestanoNelloScriptENellaTabellaNuova() {
        String value = "2000-02-29 23:59:59.999999999999";
        assertTrue(plugin.temporalsBeyondNanos());
        assertEquals("CAST('" + value + "' AS timestamp(12))", literal(value, "timestamp(12)"));
        assertEquals("TIMESTAMP '" + value + "'", plugin.valueLiteral(value, Types.TIMESTAMP));
        assertEquals("TIME '05:06:07.123456789012'", plugin.valueLiteral("05:06:07.123456789012", Types.TIME));
        assertEquals("'x'", plugin.valueLiteral("x", Types.VARCHAR));
        assertEquals("TIMESTAMP(12)", plugin.portableColumnType(Types.TIMESTAMP, 32, 12));
        assertEquals("TIME(12)", plugin.portableColumnType(Types.TIME, 21, 12));
        assertEquals("TIMESTAMP(10) WITH TIME ZONE",
                plugin.portableColumnType(Types.TIMESTAMP_WITH_TIMEZONE, 36, 10));
    }
}
