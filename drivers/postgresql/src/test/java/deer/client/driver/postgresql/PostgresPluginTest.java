package deer.client.driver.postgresql;

import static org.junit.jupiter.api.Assertions.assertEquals;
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

class PostgresPluginTest {
    /** {@code TIMESTAMP '…'} ignora lo scostamento e {@code X'…'} è una stringa di bit. */
    @Test
    void iLetteraliTengonoLoScostamentoEIByte() {
        var p = new PostgresPlugin();
        assertEquals("TIMESTAMP WITH TIME ZONE '2026-03-30 10:11:12.123456+05:30'",
                p.valueLiteral(java.time.OffsetDateTime.parse("2026-03-30T10:11:12.123456+05:30"), Types.TIMESTAMP));
        assertEquals("TIME WITH TIME ZONE '10:11:12.123456-04:00'",
                p.valueLiteral(java.time.OffsetTime.parse("10:11:12.123456-04:00"), Types.TIME));
        assertEquals("TIMESTAMP '2026-03-30 10:11:00'",
                p.valueLiteral(java.time.LocalDateTime.parse("2026-03-30T10:11"), Types.TIMESTAMP));
        assertEquals("'\\x01234aff'", p.valueLiteral(new byte[] {1, 0x23, 0x4a, (byte) 0xff}, Types.BINARY));
    }

    @Test
    void lUrlNonContieneMaiLaPassword() {
        var p = new ConnectionProfile("1", "pg", "postgresql", "::1", 0, "neg ozio", "ada", "", Map.of(),
                Environment.DEV, "", false, true, true);
        String url = new PostgresPlugin().jdbcUrl(p);
        assertEquals("jdbc:postgresql://[::1]:5432/neg+ozio?ApplicationName=Deer%20Client", url);
    }

    /** In auto-commit pgjdbc ignora setReadOnly se non gli si chiede «always». */
    @Test
    void unProfiloInSolaLetturaLaPortaAlServer() {
        var p = new ConnectionProfile("1", "pg", "postgresql", "h", 0, "d", "ada", "", Map.of(),
                Environment.DEV, "", false, true, true);
        var plugin = new PostgresPlugin();
        assertEquals(null, plugin.connectionProperties(p, null).getProperty("readOnlyMode"));
        assertEquals("always", plugin.connectionProperties(p.withReadOnly(true), null).getProperty("readOnlyMode"));
        assertEquals("always", new CockroachPlugin().connectionProperties(p.withReadOnly(true), null)
                .getProperty("readOnlyMode"));
    }

    @Test
    void ilPianoUsaIlFormatoTestoEConAnalyzeAncheIBuffer() {
        var plugin = new PostgresPlugin();
        assertEquals(List.of("EXPLAIN (FORMAT TEXT) SELECT 1"), plugin.explain("SELECT 1;", false));
        assertEquals(List.of("EXPLAIN (ANALYZE, BUFFERS, FORMAT TEXT) SELECT 1"), plugin.explain(" SELECT 1 ", true));
    }

    @Test
    void laQueryDeiDatiUsaLimit() {
        var t = new MetaNode(MetaKind.TABLE, "ordini", null, "public", null, null, "", false);
        assertEquals("SELECT * FROM \"public\".\"ordini\" LIMIT 200", new PostgresPlugin().previewQuery(t, 200));
    }

    @Test
    void ilMonitorUsaPgStatActivityEIdNumerici() {
        var plugin = new PostgresPlugin();
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("FROM pg_stat_activity"));
        assertEquals("SELECT pg_cancel_backend(123)", plugin.cancelSessionSql("123").orElseThrow());
        assertEquals("SELECT pg_terminate_backend(123)", plugin.terminateSessionSql("123").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.terminateSessionSql("1); DROP TABLE x; --"));
    }

    @Test
    void leModificheDiStrutturaUsanoLaSintassiDiPostgres() {
        var plugin = new PostgresPlugin();
        var t = new MetaNode(MetaKind.TABLE, "clienti", null, "public", null, null, "", false);
        var saldo = new ColumnDef("saldo", "numeric", Types.NUMERIC, 12, 2, true, null, false, "", 3);
        assertEquals("ALTER TABLE \"public\".\"clienti\" ALTER COLUMN \"saldo\" TYPE numeric(12,2) "
                + "USING \"saldo\"::numeric(12,2);", plugin.alterColumnTypeSql(t, saldo));
        assertEquals("ALTER TABLE \"public\".\"clienti\" DROP CONSTRAINT \"clienti_pkey\";",
                plugin.dropPrimaryKeySql(t, ""));
        assertEquals("ALTER TABLE \"public\".\"clienti\" ADD COLUMN \"saldo\" numeric(12,2);",
                plugin.addColumnSql(t, saldo));
        assertEquals("DROP INDEX \"public\".\"i\";", plugin.dropIndexSql(t, "i"));
        assertTrue(plugin.commonTypes().containsAll(List.of("jsonb", "uuid", "timestamptz", "bytea")));
    }

    @Test
    void ilTempoDAperturaArrivaAlDriverInSecondi() {
        assertEquals(Map.of("connectTimeout", "7", "loginTimeout", "7"),
                new PostgresPlugin().connectTimeoutProperties(7));
    }

    @Test
    void ilLetteraleStringaRaddoppiaSoloLApice() {
        var plugin = new PostgresPlugin();
        org.junit.jupiter.api.Assertions.assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
        // In questo motore la barra rovesciata è un carattere qualunque: raddoppiarla cambierebbe il valore.
        org.junit.jupiter.api.Assertions.assertEquals("'x\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> plugin.stringLiteral("a\0b"));
    }

    @Test
    void ilCommentoDiUnaVistaMaterializzataHaIlSuoTipo() {
        var v = new deer.client.db.MetaNode(deer.client.db.MetaKind.MATERIALIZED_VIEW, "mv", null, "public", null,
                null, "", false);
        org.junit.jupiter.api.Assertions.assertEquals("COMMENT ON MATERIALIZED VIEW \"public\".\"mv\" IS 'riassunto'",
                new PostgresPlugin().commentSql(v, "riassunto").orElseThrow());
    }

    @Test
    void unaNotaSuColonnaOSchemaDiventaCommentOn() {
        var t = new deer.client.db.MetaNode(deer.client.db.MetaKind.TABLE, "ordini", null, "public", null, null, "",
                false);
        org.junit.jupiter.api.Assertions.assertEquals(
                "COMMENT ON COLUMN \"public\".\"ordini\".\"importo\" IS 'in centesimi, l''IVA esclusa'",
                new PostgresPlugin().columnCommentSql(t, "importo", "in centesimi, l'IVA esclusa").orElseThrow());
        var s = new deer.client.db.MetaNode(deer.client.db.MetaKind.SCHEMA, "public", null, "public", null, null, "",
                false);
        org.junit.jupiter.api.Assertions.assertEquals("COMMENT ON SCHEMA \"public\" IS 'vendite'",
                new PostgresPlugin().commentSql(s, "vendite").orElseThrow());
    }
}
