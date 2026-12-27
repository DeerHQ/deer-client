package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.DatabasePlugin;
import deer.client.db.JdbcMetadata;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/**
 * Su SQL Server il modello dello schema legge le colonne dalle viste
 * {@code sys}: devono essere uguali, campo per campo, a quelle che il
 * driver ricava da {@code sp_columns}, per ogni tipo.
 */
@Tag(LiveEngine.TAG)
class LiveSqlServerColumnsTest {
    private static final List<String> SCENARIO = List.of(
            "CREATE TYPE dcc.codice FROM varchar(20) NOT NULL",
            "CREATE TYPE dcc.soldi FROM decimal(10,3)",
            "CREATE TYPE dcc.numero FROM int NOT NULL",
            "CREATE TABLE dcc.numeri (a bigint IDENTITY(5,2) PRIMARY KEY, b int NOT NULL DEFAULT 7, c smallint,"
                    + " d tinyint, e bit DEFAULT (1), f decimal(12,2), g numeric(20,0), h money, i smallmoney,"
                    + " j float, k float(20), l real, m dcc.soldi, n AS (c + d), o AS (c * 2) PERSISTED, p int SPARSE)",
            "CREATE TABLE dcc.testi (a char(5), b varchar(30), c varchar(max), d text, e nchar(5),"
                    + " f nvarchar(30) DEFAULT N'ciao', g nvarchar(max), h ntext, i sysname, j dcc.codice,"
                    + " k nvarchar(10) COLLATE Latin1_General_BIN2)",
            "CREATE TABLE dcc.date_e_ore (a date, b datetime, c datetime2, d datetime2(3), e datetime2(0),"
                    + " f smalldatetime, g time, h time(2), i datetimeoffset, j datetimeoffset(1))",
            "CREATE TABLE dcc.altri (a binary(4), b varbinary(9), c varbinary(max), d image,"
                    + " e uniqueidentifier DEFAULT NEWID(), f xml, g sql_variant, h hierarchyid, i geometry,"
                    + " j geography, k rowversion)",
            "CREATE TABLE dcc.identita_numeric (a numeric(9,0) IDENTITY, b int)",
            "CREATE TABLE dcc.identita_decimal (a decimal(9,0) IDENTITY, b int)",
            "CREATE TABLE dcc.identita_alias (a dcc.numero IDENTITY, b int)",
            // Una colonna tolta lascia un buco nei numeri di sys.columns.
            "CREATE TABLE dcc.colonna_tolta (a int, b int, c int)",
            "ALTER TABLE dcc.colonna_tolta DROP COLUMN b",
            "CREATE DEFAULT dcc.vecchio AS 42",
            "CREATE TABLE dcc.predefinito_vecchio (a int, b int)",
            "EXEC sp_bindefault 'dcc.vecchio', 'dcc.predefinito_vecchio.b'",
            // Anche le viste, con una colonna identità e una calcolata.
            "CREATE VIEW dcc.vista_numeri AS SELECT * FROM dcc.numeri",
            "CREATE VIEW dcc.vista_identita AS SELECT a, b, b + 1 AS c FROM dcc.identita_decimal");

    private static final List<String> CLEAN = List.of("DROP VIEW IF EXISTS dcc.vista_numeri, dcc.vista_identita",
            "DROP TABLE IF EXISTS dcc.numeri, dcc.testi, dcc.date_e_ore, dcc.altri, dcc.identita_numeric,"
                    + " dcc.identita_decimal, dcc.identita_alias, dcc.colonna_tolta, dcc.predefinito_vecchio",
            "DROP DEFAULT IF EXISTS dcc.vecchio", "DROP TYPE IF EXISTS dcc.codice", "DROP TYPE IF EXISTS dcc.soldi",
            "DROP TYPE IF EXISTS dcc.numero", "DROP SCHEMA IF EXISTS dcc");

    @Test
    void leColonneSonoQuelleDelDriverPerOgniTipo() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "solo SQL Server legge le colonne da sys");
        try (DatabaseSession s = engine.open()) {
            s.ping().join();
            run(s, CLEAN);
            try {
                run(s, List.of("CREATE SCHEMA dcc"));
                run(s, SCENARIO);
                DatabasePlugin plugin = s.plugin();
                for (String catalog : new String[] {null, s.metadata().read(c -> c.getCatalog()).join()}) {
                    AtomicInteger driverReads = new AtomicInteger();
                    List<TableInfo> ours = s.metadata().read(c -> plugin.schemaModelWithViews(
                            LiveSchemaModelTest.counting(c, "getColumns", driverReads), catalog, "dcc",
                            names -> { })).join();
                    List<TableInfo> driver = s.metadata()
                            .read(c -> JdbcMetadata.schemaModelWithViews(c, catalog, "dcc", false, names -> { })).join();
                    assertEquals(0, driverReads.get(), "le colonne le ha lette il driver");
                    assertEquals(11, ours.size(), ours.toString());
                    assertEquals(lines(driver), lines(ours));
                }
            } finally {
                run(s, CLEAN);
            }
        }
    }

    private static void run(DatabaseSession s, List<String> statements) {
        for (String sql : statements) {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        }
    }

    private static String lines(List<TableInfo> model) {
        List<String> out = new ArrayList<>();
        for (TableInfo t : model) {
            t.columns().forEach(c -> out.add(t.table().name() + " " + c));
        }
        return String.join("\n", out);
    }
}
