package deer.client.driver.oracle;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class OraclePluginTest {
    private static ConnectionProfile profile(Map<String, String> props) {
        return new ConnectionProfile("1", "o", "oracle", "db.local", 0, "FREEPDB1", "scott", "", props,
                Environment.DEV, "", false, true, false);
    }

    @Test
    void ilServiceNameEIlPredefinito() {
        assertEquals("jdbc:oracle:thin:@//db.local:1521/FREEPDB1", new OraclePlugin().jdbcUrl(profile(Map.of())));
    }

    @Test
    void ilSidSiAttivaConUnaProprieta() {
        var plugin = new OraclePlugin();
        var p = profile(Map.of(OraclePlugin.SID_PROPERTY, "true"));
        assertEquals("jdbc:oracle:thin:@db.local:1521:FREEPDB1", plugin.jdbcUrl(p));
        assertFalse(plugin.connectionProperties(p, null).containsKey(OraclePlugin.SID_PROPERTY));
    }

    @Test
    void gliSchemiDiSistemaSonoNascosti() {
        var plugin = new OraclePlugin();
        assertTrue(plugin.isSystemSchema("SYS"));
        assertTrue(plugin.isSystemSchema("APEX_240200"));
        assertFalse(plugin.isSystemSchema("HR"));
    }

    @Test
    void ilLimiteSiScriveConFetchFirst() {
        var plugin = new OraclePlugin();
        var t = new MetaNode(MetaKind.TABLE, "EMP", null, "HR", null, null, "", false);
        assertEquals("SELECT * FROM \"HR\".\"EMP\" FETCH FIRST 50 ROWS ONLY", plugin.previewQuery(t, 50));
        assertEquals("SELECT * FROM \"HR\".\"EMP\"\nWHERE SAL > 10\nORDER BY ENAME\nFETCH FIRST 5 ROWS ONLY",
                plugin.dataQuery(t, "SAL > 10", "ENAME", 5));
        assertEquals("SELECT * FROM \"HR\".\"EMP\"", plugin.dataQuery(t, " ", "", 0));
    }

    /**
     * Le pagine per chiave: con una chiave di testo l'ordine segue
     * NLS_SORT, che cambia con la lingua, e il confronto no; con una chiave
     * numerica sono d'accordo.
     */
    @Test
    void lePaginePerChiaveSoloConUnaChiaveNumerica() {
        var plugin = new OraclePlugin();
        assertTrue(plugin.keysetOrders(new ColumnDef("ID", "NUMBER", Types.NUMERIC, 10, 0, false, null, false, "", 1)));
        assertFalse(plugin.keysetOrders(
                new ColumnDef("NOME", "VARCHAR2", Types.VARCHAR, 40, 0, false, null, false, "", 1)));
        assertFalse(plugin.keysetOrders(
                new ColumnDef("SIGLA", "NCHAR", Types.NCHAR, 3, 0, false, null, false, "", 1)));
    }

    /** Con {@code NLS_SORT = BINARY} nella sessione anche una chiave di testo usa le pagine per chiave. */
    @Test
    void lePaginePerChiaveDiTestoSoloConNlsSortBinary() {
        var plugin = new OraclePlugin();
        var table = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "T", null, "HR", null, null, "", true);
        var nome = new ColumnDef("NOME", "VARCHAR2", Types.VARCHAR, 40, 0, false, null, false, "", 1);
        var id = new ColumnDef("ID", "NUMBER", Types.NUMERIC, 10, 0, false, null, false, "", 2);
        var unknown = new deer.client.db.TableInfo(table, List.of(nome, id), List.of("NOME"), List.of(), List.of(), "");
        assertFalse(plugin.keysetOrders(nome, unknown));
        assertTrue(plugin.keysetOrders(id, unknown));
        var binary = unknown.withBinaryTextOrder(true);
        assertTrue(plugin.keysetOrders(nome, binary));
        assertTrue(plugin.keysetOrders(id, binary));
        assertFalse(plugin.keysetOrders(
                new ColumnDef("X", "XMLTYPE", Types.OTHER, 0, 0, false, null, false, "", 3), binary));
    }

    /**
     * {@code NLS_SORT} si legge sulla connessione che ordina le righe, non con
     * la struttura (connessione dei metadati), e solo con una chiave di testo.
     */
    @Test
    void nlsSortSiLeggeSullaConnessioneDeiDatiESoloConUnaChiaveDiTesto() throws Exception {
        var plugin = new OraclePlugin();
        var table = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "T", null, "HR", null, null, "", true);
        var nome = new ColumnDef("NOME", "VARCHAR2", Types.VARCHAR, 40, 0, false, null, false, "", 1);
        var id = new ColumnDef("ID", "NUMBER", Types.NUMERIC, 10, 0, false, null, false, "", 2);
        var byName = new deer.client.db.TableInfo(table, List.of(nome, id), List.of("NOME"), List.of(), List.of(), "");
        var byId = new deer.client.db.TableInfo(table, List.of(nome, id), List.of("ID"), List.of(), List.of(), "");
        assertTrue(plugin.sessionTableInfo(nlsConnection("BINARY"), byName).binaryTextOrder());
        assertFalse(plugin.sessionTableInfo(nlsConnection("WEST_EUROPEAN"), byName).binaryTextOrder());
        // Con una chiave numerica la connessione non si tocca.
        assertFalse(plugin.sessionTableInfo(null, byId).binaryTextOrder());
    }

    /** Una connessione finta che risponde solo alla domanda su {@code NLS_SORT}. */
    private static java.sql.Connection nlsConnection(String sort) {
        boolean[] read = {false};
        var rows = fake(java.sql.ResultSet.class, name -> switch (name) {
            case "next" -> !read[0] && (read[0] = true);
            case "getString" -> sort;
            default -> null;
        });
        var statement = fake(java.sql.Statement.class, name -> "executeQuery".equals(name) ? rows : null);
        return fake(java.sql.Connection.class, name -> "createStatement".equals(name) ? statement : null);
    }

    private static <T> T fake(Class<T> type, java.util.function.Function<String, Object> answer) {
        return type.cast(java.lang.reflect.Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type},
                (proxy, method, args) -> answer.apply(method.getName())));
    }

    @Test
    void ilPianoStimatoPassaPerPlanTableEQuelloMisuratoAggiungeIlSuggerimento() {
        var plugin = new OraclePlugin();
        assertEquals(List.of("EXPLAIN PLAN FOR SELECT * FROM dual",
                "SELECT plan_table_output FROM TABLE(DBMS_XPLAN.DISPLAY())"),
                plugin.explain("SELECT * FROM dual;", false));
        assertEquals("SELECT /*+ gather_plan_statistics */ * FROM dual",
                plugin.explain("SELECT * FROM dual;", true).get(1));
        assertEquals("SELECT /*+ gather_plan_statistics full(d) */ * FROM dual d",
                plugin.explain("SELECT /*+ full(d) */ * FROM dual d", true).get(1));
        // Un blocco PL/SQL non si misura: si torna alle istruzioni del piano stimato.
        assertEquals(plugin.explain("BEGIN NULL; END", false), plugin.explain("BEGIN NULL; END", true));
    }

    @Test
    void ilMonitorUsaVSessionEIdentificatoriSidSerial() {
        var plugin = new OraclePlugin();
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("FROM v$session"));
        assertEquals("ALTER SYSTEM KILL SESSION '12,345' IMMEDIATE", plugin.terminateSessionSql("12, 345")
                .orElseThrow());
        assertEquals("ALTER SYSTEM CANCEL SQL '12,345'", plugin.cancelSessionSql("12,345").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.terminateSessionSql("12' IMMEDIATE; --"));
        assertThrows(IllegalArgumentException.class, () -> plugin.terminateSessionSql("12"));
    }

    @Test
    void leModificheDiStrutturaUsanoModify() {
        var plugin = new OraclePlugin();
        var t = new MetaNode(MetaKind.TABLE, "EMP", null, "HR", null, null, "", false);
        var sal = new ColumnDef("SAL", "NUMBER", Types.NUMERIC, 10, 2, false, "0", false, "", 2);
        assertEquals("ALTER TABLE \"HR\".\"EMP\" ADD (\"SAL\" NUMBER(10,2) DEFAULT 0 NOT NULL);",
                plugin.addColumnSql(t, sal));
        assertEquals("ALTER TABLE \"HR\".\"EMP\" MODIFY (\"SAL\" NUMBER(10,2));", plugin.alterColumnTypeSql(t, sal));
        assertEquals("ALTER TABLE \"HR\".\"EMP\" MODIFY (\"SAL\" NOT NULL);", plugin.setNullableSql(t, sal));
        var senza = new ColumnDef("SAL", "NUMBER", Types.NUMERIC, 10, 2, true, null, false, "", 2);
        assertEquals("ALTER TABLE \"HR\".\"EMP\" MODIFY (\"SAL\" DEFAULT NULL);", plugin.setDefaultSql(t, senza));
        assertEquals("ALTER TABLE \"HR\".\"EMP\" DROP PRIMARY KEY;", plugin.dropPrimaryKeySql(t, null));
        assertTrue(plugin.commonTypes().contains("VARCHAR2(255 CHAR)"));
    }

    @Test
    void ilTempoDAperturaArrivaAlDriverInMillisecondi() {
        assertEquals(Map.of("oracle.net.CONNECT_TIMEOUT", "7000"), new OraclePlugin().connectTimeoutProperties(7));
    }

    @Test
    void ilLetteraleStringaRaddoppiaSoloLApice() {
        var plugin = new OraclePlugin();
        org.junit.jupiter.api.Assertions.assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
        // In questo motore la barra rovesciata è un carattere qualunque: raddoppiarla cambierebbe il valore.
        org.junit.jupiter.api.Assertions.assertEquals("'x\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> plugin.stringLiteral("a\0b"));
    }

    @Test
    void ilCommentoDiUnaVistaUsaCommentOnTable() {
        var v = new deer.client.db.MetaNode(deer.client.db.MetaKind.VIEW, "V", null, "APP", null, null, "", false);
        org.junit.jupiter.api.Assertions.assertTrue(new OraclePlugin().commentSql(v, "vista").orElseThrow()
                .startsWith("COMMENT ON TABLE "));
    }

    private final OraclePlugin plugin = new OraclePlugin();

    @Test
    void unLobVuotoNonDiventaNull() {
        assertEquals("EMPTY_CLOB()", plugin.textLiteral("", java.sql.Types.CLOB));
        assertEquals("EMPTY_CLOB()", plugin.valueLiteral("", java.sql.Types.NCLOB));
        assertEquals("''", plugin.textLiteral("", java.sql.Types.VARCHAR));
        assertEquals("EMPTY_BLOB()",
                plugin.valueLiteral(new byte[0], java.sql.Types.BLOB));
    }

    @Test
    void unTestoLungoSiDivideInPezziCheStannoInUnLetterale() {
        assertEquals("'" + "x".repeat(4000) + "'",
                plugin.textLiteral("x".repeat(4000), java.sql.Types.CLOB));
        assertEquals("TO_CLOB('" + "x".repeat(4000) + "')\n  || TO_CLOB('z')",
                plugin.textLiteral("x".repeat(4000) + "z", java.sql.Types.CLOB));
        // Un carattere da quattro byte non si divide.
        assertEquals("TO_NCLOB('" + "x".repeat(3999) + "')\n  || TO_NCLOB('🚲')",
                plugin.textLiteral("x".repeat(3999) + "🚲", java.sql.Types.NCLOB));
    }

    /** I caratteri di controllo si scrivono dentro i pezzi: un letterale solo passerebbe il limite. */
    @Test
    void unTestoLungoConCaratteriDiControlloRestaInPezzi() {
        String text = "x".repeat(4000) + "a\rb";
        String expected = "TO_CLOB('" + "x".repeat(4000) + "')\n  || TO_CLOB('a' || CHR(13) || 'b')";
        assertEquals(expected, plugin.shownTextLiteral(text, java.sql.Types.CLOB));
        assertEquals(expected, plugin.shownLiteral(text, java.sql.Types.CLOB));
        assertEquals("'a' || CHR(13) || 'b'", plugin.shownLiteral("a\rb", java.sql.Types.VARCHAR));
    }

    @Test
    void leDateDiconoIlLoroFormato() {
        int type = java.sql.Types.TIMESTAMP;
        assertEquals("TO_DATE('2026-10-25 02:15:59', 'YYYY-MM-DD HH24:MI:SS')",
                plugin.textLiteral("2026-10-25 02:15:59.0", type));
        assertEquals("TIMESTAMP '2026-10-25 02:15:59.123456789'",
                plugin.textLiteral("2026-10-25 02:15:59.123456789", type));
        assertEquals("TO_DATE('2026-10-25', 'YYYY-MM-DD')",
                plugin.textLiteral("2026-10-25", type));
        assertEquals("'25-OTT-26'", plugin.textLiteral("25-OTT-26", type));
        assertEquals("'2026-10-25'",
                plugin.textLiteral("2026-10-25", java.sql.Types.VARCHAR));
    }

    @Test
    void unBinarioLungoSiCostruisceInUnBlocco() {
        byte[] value = new byte[2001];
        java.util.Arrays.fill(value, (byte) 0xFA);
        assertThrows(IllegalArgumentException.class, () -> plugin.valueLiteral(value, java.sql.Types.BLOB));
        var statement = new deer.client.db.LongBinaries.Statement(plugin.longBinaries(),
                b -> plugin.valueLiteral(b, java.sql.Types.BLOB));
        String sql = "INSERT INTO t VALUES (" + statement.literal(new byte[] {1}) + ", " + statement.literal(value) + ")";
        assertEquals("INSERT INTO t VALUES (HEXTORAW('01'), deer_blob_1)", sql);
        String script = statement.script(sql);
        assertTrue(script.startsWith("DECLARE\n  deer_blob_1 BLOB;\n"), script);
        assertTrue(script.contains("  aggiungi(deer_blob_1, 'fa');\n  " + sql + ";\nEND;"), script);
        assertTrue(script.endsWith("END;\n/"), script);
        assertTrue(script.lines().allMatch(l -> l.length() < 2500), "SQL*Plus non legge righe più lunghe");
    }

    @Test
    void unIstanteConIlFusoSiScriveConLoScostamento() {
        int type = plugin.standardType(-101);
        assertEquals(java.sql.Types.TIMESTAMP_WITH_TIMEZONE, type);
        assertEquals(java.sql.Types.TIMESTAMP_WITH_TIMEZONE, plugin.standardType(-102));
        assertEquals(java.sql.Types.TIMESTAMP, plugin.standardType(java.sql.Types.TIMESTAMP));
        assertEquals("TIMESTAMP '2026-10-25 02:15:59.123456789 +02:00'",
                plugin.textLiteral("2026-10-25 02:15:59.123456789+02:00", type));
        assertEquals("TIMESTAMP '2026-10-25 00:15:59 +00:00'",
                plugin.valueLiteral(java.time.OffsetDateTime.parse("2026-10-25T00:15:59Z"), type));
    }

    @Test
    void lIndiceNasceNelloSchemaDellaTabella() {
        var hr = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ORDERS", null, "HR", null, null, "", false);
        var index = new deer.client.db.IndexDef("ORDERS_I", false, java.util.List.of("STATUS"));
        assertEquals("CREATE INDEX \"HR\".\"ORDERS_I\" ON \"HR\".\"ORDERS\" (\"STATUS\");",
                new OraclePlugin().createIndexSql(hr, index));
    }
}
