package deer.client.driver.sqlserver;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.ColumnDef;
import deer.client.db.DriverSource;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.sql.Types;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Le istruzioni che il plugin SQL Server scrive: non serve un server. */
class SqlServerPluginTest {
    private static final MetaNode ORDINI = new MetaNode(MetaKind.TABLE, "ordini", null, "dbo", null, null, "", false);

    private static ConnectionProfile profile(String database) {
        return new ConnectionProfile("1", "s", "sqlserver", "sql.local", 0, database, "sa", "", Map.of(),
                Environment.DEV, "", false, true, false);
    }

    @Test
    void lUrlHaIlDatabaseTraGraffeENessunaCredenziale() {
        var plugin = new SqlServerPlugin();
        assertEquals("jdbc:sqlserver://sql.local:1433;databaseName={vendite};applicationName={Deer Client}",
                plugin.jdbcUrl(profile("vendite")));
        assertEquals("jdbc:sqlserver://sql.local:1433;databaseName={a;b}}c};applicationName={Deer Client}",
                plugin.jdbcUrl(profile("a;b}c")));
        assertFalse(plugin.jdbcUrl(profile("x")).contains("password"));
        var source = (DriverSource.Download) plugin.driverSource();
        assertEquals("com.microsoft.sqlserver:mssql-jdbc:13.6.3.jre11", source.artifact().coordinates());
        assertEquals("MIT License", source.artifact().license());
    }

    /** Come DATETIME un'ora si arrotonda a 1/300 di secondo. */
    @Test
    void leOrePartonoComeTimeSeIlProfiloNonDiceAltro() {
        var plugin = new SqlServerPlugin();
        assertEquals("false", plugin.connectionProperties(profile("x"), null).getProperty("sendTimeAsDatetime"));
        var chosen = new ConnectionProfile("1", "s", "sqlserver", "sql.local", 0, "x", "sa", "",
                Map.of("sendtimeasdatetime", "true"), Environment.DEV, "", false, true, false);
        assertFalse(plugin.connectionProperties(chosen, null).containsKey("sendTimeAsDatetime"));
    }

    @Test
    void identificatoriTraQuadreESchemiDiSistemaNascosti() {
        var plugin = new SqlServerPlugin();
        assertEquals("[a]]b]", plugin.quoteIdentifier("a]b"));
        assertTrue(plugin.isSystemSchema("sys"));
        assertTrue(plugin.isSystemSchema("INFORMATION_SCHEMA"));
        assertTrue(plugin.isSystemSchema("db_owner"));
        assertFalse(plugin.isSystemSchema("dbo"));
        assertFalse(plugin.isSystemSchema("vendite"));
    }

    @Test
    void soloLaRicercaNeiDatiRinunciaAdAspettareUnBlocco() {
        var plugin = new SqlServerPlugin();
        String filter = "UPPER([nome]) LIKE UPPER(?)";
        assertEquals("SELECT TOP (5) * FROM [dbo].[ordini] WITH (NOWAIT)\nWHERE " + filter,
                plugin.dataSearchQuery(ORDINI, filter, 5));
        assertEquals("SELECT * FROM [dbo].[ordini]\nWHERE " + filter, plugin.dataQuery(ORDINI, filter, "", 0));
    }

    @Test
    void ilLimiteSiScriveConTop() {
        var plugin = new SqlServerPlugin();
        assertEquals("SELECT TOP (50) * FROM [dbo].[ordini]", plugin.previewQuery(ORDINI, 50));
        assertEquals("SELECT TOP (5) * FROM [dbo].[ordini]\nWHERE totale > 10\nORDER BY id",
                plugin.dataQuery(ORDINI, "totale > 10", "id", 5));
        assertEquals("SELECT * FROM [dbo].[ordini]", plugin.dataQuery(ORDINI, "", "", 0));
    }

    /**
     * Le pagine per chiave: un testo non Unicode si confronta come
     * {@code varchar}, non come il {@code nvarchar} che il driver manda,
     * così il confronto segue la collation dell'ordine.
     */
    @Test
    void laChiaveDiTestoNonUnicodeSiConfrontaComeVarchar() {
        var plugin = new SqlServerPlugin();
        assertEquals("CAST(? AS VARCHAR(40))",
                plugin.keyParameter(new ColumnDef("nome", "varchar", Types.VARCHAR, 40, 0, false, null, false, "", 1)));
        assertEquals("CAST(? AS VARCHAR(10))",
                plugin.keyParameter(new ColumnDef("sigla", "char", Types.CHAR, 10, 0, false, null, false, "", 1)));
        assertEquals("?",
                plugin.keyParameter(new ColumnDef("n", "nvarchar", Types.NVARCHAR, 40, 0, false, null, false, "", 1)));
        assertEquals("?",
                plugin.keyParameter(new ColumnDef("id", "int", Types.INTEGER, 10, 0, false, null, false, "", 1)));
    }

    @Test
    void ilPianoAccendeEPoiSpegneLImpostazioneDiSessione() {
        var plugin = new SqlServerPlugin();
        assertEquals(List.of("SET SHOWPLAN_ALL ON", "SELECT 1"), plugin.explain("SELECT 1;", false));
        assertEquals(List.of("SET SHOWPLAN_ALL OFF"), plugin.explainCleanup(false));
        assertEquals(List.of("SET STATISTICS PROFILE ON", "SELECT 1"), plugin.explain("SELECT 1", true));
        assertEquals(List.of("SET STATISTICS PROFILE OFF"), plugin.explainCleanup(true));
    }

    @Test
    void leSessioniSiChiudonoConKillESenzaInterruzione() {
        var plugin = new SqlServerPlugin();
        assertTrue(plugin.sessionsQuery().orElseThrow().contains("sys.dm_exec_sessions"));
        assertTrue(plugin.cancelSessionSql("53").isEmpty());
        assertEquals("KILL 53", plugin.terminateSessionSql("53").orElseThrow());
        assertThrows(IllegalArgumentException.class, () -> plugin.terminateSessionSql("53 OR 1=1"));
    }

    @Test
    void leModificheDiStrutturaUsanoLaSintassiDiSqlServer() {
        var plugin = new SqlServerPlugin();
        var totale = new ColumnDef("totale", "decimal", Types.DECIMAL, 12, 2, false, "0", false, "", 3);
        assertEquals("ALTER TABLE [dbo].[ordini] ADD [totale] decimal(12,2) DEFAULT 0 NOT NULL;",
                plugin.addColumnSql(ORDINI, totale));
        assertEquals("ALTER TABLE [dbo].[ordini] ALTER COLUMN [totale] decimal(12,2) NOT NULL;",
                plugin.alterColumnTypeSql(ORDINI, totale));
        assertEquals("EXEC sp_rename N'[dbo].[ordini].[a]', N'b', 'COLUMN';", plugin.renameColumnSql(ORDINI, "a", "b"));
        assertEquals("DROP INDEX [i] ON [dbo].[ordini];", plugin.dropIndexSql(ORDINI, "i"));
        String def = plugin.setDefaultSql(ORDINI, totale);
        assertTrue(def.startsWith("EXEC sp_executesql N'DECLARE @df sysname"), def);
        assertTrue(def.endsWith("ALTER TABLE [dbo].[ordini] ADD DEFAULT 0 FOR [totale];"), def);
        assertEquals(2, def.lines().count(), "una riga per istruzione: " + def);
        assertTrue(plugin.dropPrimaryKeySql(ORDINI, "").startsWith("EXEC sp_executesql N'DECLARE @pk"));
        assertEquals("ALTER TABLE [dbo].[ordini] DROP CONSTRAINT [pk_ordini];",
                plugin.dropPrimaryKeySql(ORDINI, "pk_ordini"));
        var info = new TableInfo(ORDINI, List.of(totale), List.of(), List.of(), List.of(), "commento");
        assertFalse(plugin.createTableSql(info).contains("COMMENT ON"));
        assertTrue(plugin.commonTypes().contains("nvarchar(max)"));
    }

    @Test
    void iTipiHannoLaDimensioneSoloDoveSqlServerLaAccetta() {
        assertEquals("[c] nvarchar(max)", definition("nvarchar", Types.NVARCHAR, Integer.MAX_VALUE / 2, 0));
        assertEquals("[c] varchar(max)", definition("varchar", Types.VARCHAR, Integer.MAX_VALUE, 0));
        assertEquals("[c] varbinary(20)", definition("varbinary", Types.VARBINARY, 20, 0));
        assertEquals("[c] varchar(80)", definition("varchar(80)", Types.VARCHAR, 0, 0));
        assertEquals("[c] uniqueidentifier", definition("uniqueidentifier", Types.CHAR, 36, 0));
        assertEquals("[c] money", definition("money", Types.DECIMAL, 19, 4));
        assertEquals("[c] timestamp", definition("timestamp", Types.BINARY, 8, 0));
        assertEquals("[c] time(3)", definition("time", Types.TIME, 12, 3));
        assertEquals("[c] datetime2", definition("datetime2", Types.TIMESTAMP, 27, 7));
        assertEquals("[c] int identity", definition("int identity", Types.INTEGER, 10, 0));
        assertEquals("[c] numeric(20) identity", definition("numeric() identity", Types.NUMERIC, 20, 0));
        assertEquals("[c] mio_codice", definition("mio_codice", Types.VARCHAR, 12, 0));
    }

    private static String definition(String type, int jdbcType, int size, int scale) {
        return new SqlServerPlugin().columnDefinition(
                new ColumnDef("c", type, jdbcType, size, scale, true, null, false, "", 1));
    }

    @Test
    void leRoutinePerdonoIlNumeroDelDriverEStannoNelLoroTipo() {
        var plugin = new SqlServerPlugin();
        assertEquals("ordini_per", plugin.routineName(MetaKind.PROCEDURE, "ordini_per;1").orElseThrow());
        assertEquals("iva", plugin.routineName(MetaKind.FUNCTION, "iva;0").orElseThrow());
        assertEquals("a;1", plugin.routineName(MetaKind.PROCEDURE, "a;1;1").orElseThrow());
        assertTrue(plugin.routineName(MetaKind.PROCEDURE, "iva;0").isEmpty());
        assertTrue(plugin.routineName(MetaKind.FUNCTION, "ordini_per;1").isEmpty());
    }

    @Test
    void ilTempoDAperturaArrivaAlDriverInSecondi() {
        assertEquals(Map.of("loginTimeout", "7"), new SqlServerPlugin().connectTimeoutProperties(7));
    }

    @Test
    void ilLetteraleStringaRaddoppiaSoloLApice() {
        var plugin = new SqlServerPlugin();
        org.junit.jupiter.api.Assertions.assertEquals("'O''Hara'", plugin.stringLiteral("O'Hara"));
        org.junit.jupiter.api.Assertions.assertEquals("N'l''œuvre ☕'", plugin.stringLiteral("l'œuvre ☕"));
        // In questo motore la barra rovesciata è un carattere qualunque: raddoppiarla cambierebbe il valore.
        org.junit.jupiter.api.Assertions.assertEquals("'x\\'' OR 1=1 -- '", plugin.stringLiteral("x\\' OR 1=1 -- "));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class,
                () -> plugin.stringLiteral("a\0b"));
    }

    @Test
    void leDateNonDipendonoDallaLinguaDelLogin() {
        var plugin = new SqlServerPlugin();
        var day = java.time.LocalDate.of(2026, 3, 4);
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04T10:11:12.123'",
                plugin.valueLiteral(day.atTime(10, 11, 12, 123_000_000), java.sql.Types.TIMESTAMP));
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04T10:11:00+05:30'", plugin.valueLiteral(
                day.atTime(10, 11).atOffset(java.time.ZoneOffset.ofHoursMinutes(5, 30)), java.sql.Types.TIMESTAMP));
        // Una data da sola va bene in una colonna DATE; in un DATETIME giorno e mese si potrebbero scambiare.
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04'", plugin.valueLiteral(day, java.sql.Types.DATE));
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04T00:00:00'",
                plugin.valueLiteral(java.sql.Date.valueOf(day), java.sql.Types.TIMESTAMP));
    }

    /** La griglia tiene le date come testo: «Copia come INSERT», i filtri e le esportazioni passano da qui. */
    @Test
    void ancheUnaDataTenutaComeTestoNonDipendeDallaLinguaDelLogin() {
        var plugin = new SqlServerPlugin();
        int dateTime = java.sql.Types.TIMESTAMP;
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04T10:11:12.123'",
                plugin.textLiteral("2026-03-04 10:11:12.123", dateTime));
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04T10:11:00'",
                plugin.textLiteral("2026-03-04 10:11", dateTime));
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04T00:00:00'",
                plugin.textLiteral("2026-03-04", dateTime));
        // Un testo che non è una data, o una colonna che non lo è, restano come sono.
        org.junit.jupiter.api.Assertions.assertEquals("'l''altro ieri'", plugin.textLiteral("l'altro ieri", dateTime));
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04 10:11:12'",
                plugin.textLiteral("2026-03-04 10:11:12", java.sql.Types.VARCHAR));
        org.junit.jupiter.api.Assertions.assertEquals("'2026-03-04'",
                plugin.textLiteral("2026-03-04", java.sql.Types.DATE));
    }

    @Test
    void iCommentiVannoNellaProprietaEstesa() {
        var plugin = new SqlServerPlugin();
        String table = plugin.commentSql(ORDINI, "l'ordine").orElseThrow();
        assertTrue(table.contains("sp_updateextendedproperty N'MS_Description', N'l''ordine', N'SCHEMA', N'dbo', "
                + "N'TABLE', N'ordini' ELSE EXEC sys.sp_addextendedproperty"), table);
        String column = plugin.columnCommentSql(ORDINI, "totale", "").orElseThrow();
        assertTrue(column.endsWith("EXEC sys.sp_dropextendedproperty N'MS_Description', N'SCHEMA', N'dbo', N'TABLE', "
                + "N'ordini', N'COLUMN', N'totale'"), column);
        var sequence = new MetaNode(MetaKind.SEQUENCE, "s", null, "dbo", null, null, "", false);
        assertTrue(plugin.commentSql(sequence, "x").isEmpty());
    }

    @Test
    void ilVincoloSenzaNomeSiToglieSenzaFunzioniNellExec() {
        var plugin = new SqlServerPlugin();
        var c = new ColumnDef("totale", "int", Types.INTEGER, 0, 0, true, null, false, "", 1);
        for (String sql : List.of(plugin.setDefaultSql(ORDINI, c), plugin.dropPrimaryKeySql(ORDINI, null))) {
            assertTrue(sql.contains("QUOTENAME(@") && sql.endsWith("EXEC (@sql)';"), sql);
        }
    }
}
