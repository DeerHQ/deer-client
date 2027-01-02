package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MetadataService;
import deer.client.engine.ScriptRunner;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il DDL di SQL Server si riesegue e dà una tabella uguale; le routine hanno il loro nome. */
@Tag(LiveEngine.TAG)
class LiveSqlServerDdlTest {
    private static final Map<String, String> TABLES = Map.of(
            "dc_ampi", "id int PRIMARY KEY, grande nvarchar(max), foglio varchar(max), foto varbinary(max), "
                    + "intervallo time(3), aggiornato datetime2(2), inizio datetimeoffset(5), secondo time(0)",
            "dc_variabili", "id int PRIMARY KEY, guid UNIQUEIDENTIFIER DEFAULT(NEWID()), prezzo MONEY, "
                    + "ridotto SMALLMONEY, versione rowversion",
            "dc_numeri", "id INT IDENTITY(20,3) NOT NULL PRIMARY KEY, codice int NOT NULL",
            "dc_cifre", "id int PRIMARY KEY, qta int NOT NULL, doppio AS qta*2 PERSISTED, testo AS "
                    + "CONCAT('n', qta), fisso AS ISNULL(qta, 0) PERSISTED NOT NULL",
            "dc_misti", "id decimal(20,0) IDENTITY(5,10) PRIMARY KEY, [mio nome] dbo.dc_codice NOT NULL, "
                    + "c char(3), n nchar(4) COLLATE Latin1_General_BIN2, b binary(6), d numeric(9,4) DEFAULT 1.5, "
                    + "x xml, f float, r real, s sql_variant, raro int SPARSE NULL, sn sysname, t text, "
                    + "h hierarchyid, g geography, dt datetime, sd smalldatetime");

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<List<Object>> columns(DatabaseSession s, String table) {
        return LiveEngine.rows(s, "SELECT c.name, TYPE_NAME(c.user_type_id), c.max_length, c.precision, c.scale, "
                + "c.is_nullable, c.is_identity, c.is_computed, c.is_sparse, c.collation_name, "
                + "CAST(i.seed_value AS varchar(40)), CAST(i.increment_value AS varchar(40)), p.definition, "
                + "p.is_persisted, d.definition FROM sys.columns c "
                + "LEFT JOIN sys.identity_columns i ON i.object_id = c.object_id AND i.column_id = c.column_id "
                + "LEFT JOIN sys.computed_columns p ON p.object_id = c.object_id AND p.column_id = c.column_id "
                + "LEFT JOIN sys.default_constraints d ON d.object_id = c.default_object_id "
                + "WHERE c.object_id = OBJECT_ID('dbo." + table + "') ORDER BY c.column_id");
    }

    @Test
    void ilDdlDiUnaTabellaRieseguitoDaLeStesseColonne() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I tipi sono di SQL Server");
        try (DatabaseSession s = engine.open()) {
            TABLES.keySet().forEach(t -> List.of(t, t + "_copia").forEach(n -> exec(s, "DROP TABLE IF EXISTS dbo." + n)));
            exec(s, "DROP TYPE IF EXISTS dbo.dc_codice");
            exec(s, "CREATE TYPE dbo.dc_codice FROM varchar(12)");
            try {
                for (Map.Entry<String, String> t : TABLES.entrySet()) {
                    exec(s, "CREATE TABLE dbo." + t.getKey() + " (" + t.getValue() + ")");
                    String ddl = s.metadata().ddl(engine.node(MetaKind.TABLE, t.getKey())).join();
                    assertTrue(ddl.startsWith("CREATE TABLE"), ddl);
                    String copy = ddl.replace("[" + t.getKey() + "]", "[" + t.getKey() + "_copia]");
                    for (String sql : ScriptRunner.statements(copy, s.plugin().flavor())) {
                        exec(s, sql);
                    }
                    assertEquals(columns(s, t.getKey()), columns(s, t.getKey() + "_copia"), ddl);
                }
                exec(s, "INSERT INTO dbo.dc_ampi (id, grande, foglio, foto) VALUES "
                        + "(155, N'testo esteso 漢字', REPLICATE('A', 3000), 0x0044ff)");
                exec(s, "INSERT INTO dbo.dc_ampi_copia SELECT * FROM dbo.dc_ampi");
                assertEquals("[[testo esteso 漢字, 3000]]", LiveEngine.rows(s,
                        "SELECT grande, LEN(foglio) FROM dbo.dc_ampi_copia").toString());
            } finally {
                TABLES.keySet().forEach(t -> List.of(t, t + "_copia")
                        .forEach(n -> exec(s, "DROP TABLE IF EXISTS dbo." + n)));
                exec(s, "DROP TYPE IF EXISTS dbo.dc_codice");
            }
        }
    }

    /** Vincoli e indici, con il nome della tabella tolto e i nomi dati dal server ridotti a {@code null}. */
    private static List<List<Object>> keys(DatabaseSession s, String table) {
        List<List<Object>> out = new ArrayList<>(LiveEngine.rows(s, "SELECT CASE WHEN k.is_system_named = 1 THEN NULL "
                + "ELSE REPLACE(i.name, '" + table + "', '') END AS nome, i.type_desc, i.is_unique, i.is_primary_key, "
                + "i.is_unique_constraint, i.ignore_dup_key, c.name, ic.key_ordinal, ic.is_descending_key "
                + "FROM sys.indexes i JOIN sys.index_columns ic ON ic.object_id = i.object_id AND ic.index_id = i.index_id "
                + "JOIN sys.columns c ON c.object_id = ic.object_id AND c.column_id = ic.column_id "
                + "LEFT JOIN sys.key_constraints k ON k.parent_object_id = i.object_id AND k.unique_index_id = i.index_id "
                + "WHERE i.object_id = OBJECT_ID('dbo." + table + "') ORDER BY nome, i.type_desc, c.name"));
        out.addAll(LiveEngine.rows(s, "SELECT CASE WHEN is_system_named = 1 THEN NULL "
                + "ELSE REPLACE(name, '" + table + "', '') END AS nome, parent_column_id, definition "
                + "FROM sys.default_constraints WHERE parent_object_id = OBJECT_ID('dbo." + table
                + "') ORDER BY parent_column_id"));
        return out;
    }

    @Test
    void ilDdlConservaIVincoliConNomeTipoEDirezione() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "CLUSTERED e i nomi dei vincoli sono letti da sys");
        List<String> forms = List.of(
                "id int NOT NULL, codice varchar(20) NOT NULL, quantita int CONSTRAINT df_dc_chiavi DEFAULT (1) NOT NULL, "
                        + "g uniqueidentifier ROWGUIDCOL CONSTRAINT [x()] DEFAULT NEWID() NOT NULL, "
                        + "CONSTRAINT pk_dc_chiavi PRIMARY KEY NONCLUSTERED (id DESC), "
                        + "CONSTRAINT uq_dc_chiavi UNIQUE (codice) WITH (IGNORE_DUP_KEY = ON)",
                // I nomi li dà il server: la chiave primaria resta fuori dall'ordine delle righe.
                "id int PRIMARY KEY NONCLUSTERED, giorno date DEFAULT GETDATE(), n int UNIQUE",
                "a int NOT NULL, b int NOT NULL, c int, PRIMARY KEY (b DESC, a), UNIQUE NONCLUSTERED (c, a DESC)",
                "a int NOT NULL PRIMARY KEY, b int NOT NULL UNIQUE CLUSTERED");
        List<String> indexes = List.of("CREATE UNIQUE INDEX ix_dc_chiavi ON dbo.dc_chiavi (id)",
                "CREATE CLUSTERED INDEX ix_dc_chiavi ON dbo.dc_chiavi (giorno)",
                "CREATE INDEX ix_dc_chiavi ON dbo.dc_chiavi (c)", "CREATE INDEX ix_dc_chiavi ON dbo.dc_chiavi (a, b)");
        try (DatabaseSession s = engine.open()) {
            for (int i = 0; i < forms.size(); i++) {
                List.of("dc_chiavi", "dc_doppia").forEach(n -> exec(s, "DROP TABLE IF EXISTS dbo." + n));
                try {
                    exec(s, "CREATE TABLE dbo.dc_chiavi (" + forms.get(i) + ")");
                    exec(s, indexes.get(i));
                    String ddl = s.metadata().ddl(engine.node(MetaKind.TABLE, "dc_chiavi")).join();
                    assertTrue(ddl.startsWith("CREATE TABLE"), ddl);
                    String copy = ddl.replace("dc_chiavi", "dc_doppia").replace("[x()]", "[y()]");
                    for (String sql : ScriptRunner.statements(copy, s.plugin().flavor())) {
                        exec(s, sql);
                    }
                    assertEquals(keys(s, "dc_chiavi").toString().replace("x()", "y()"),
                            keys(s, "dc_doppia").toString(), ddl);
                } finally {
                    List.of("dc_chiavi", "dc_doppia").forEach(n -> exec(s, "DROP TABLE IF EXISTS dbo." + n));
                }
            }
        }
    }

    @Test
    void ciCheIlDdlNonRiportaStaInUnCommento() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I vincoli sono letti da sys");
        try (DatabaseSession s = engine.open()) {
            exec(s, "DROP TABLE IF EXISTS dbo.dc_limiti");
            exec(s, "CREATE TABLE dbo.dc_limiti (id int PRIMARY KEY, qta int CONSTRAINT dc_ck CHECK (qta > 0), "
                    + "mail varchar(50) MASKED WITH (FUNCTION = 'email()'))");
            try {
                String ddl = s.metadata().ddl(engine.node(MetaKind.TABLE, "dc_limiti")).join();
                String note = ddl.lines().takeWhile(l -> l.startsWith("--")).collect(Collectors.joining(" "));
                assertTrue(note.contains("[mail] MASKED") && !note.contains("dc_ck"), ddl);
                assertTrue(ddl.contains("CONSTRAINT [dc_ck] CHECK ([qta]>(0))"), ddl);
                assertTrue(ddl.contains("\nCREATE TABLE"), ddl);
            } finally {
                exec(s, "DROP TABLE IF EXISTS dbo.dc_limiti");
            }
        }
    }

    @Test
    void procedureEFunzioniCiSonoUnaVoltaConIlLoroNomeEIlDdl() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "I nomi con ;0 e ;1 sono di mssql-jdbc");
        Map<String, MetaKind> routines = Map.of("dc_iva", MetaKind.FUNCTION, "dc_righe", MetaKind.FUNCTION,
                "dc_tabella", MetaKind.FUNCTION, "dc_ordini_per", MetaKind.PROCEDURE);
        try (DatabaseSession s = engine.open()) {
            routines.forEach((n, k) -> exec(s, "DROP " + k + " IF EXISTS dbo." + n));
            exec(s, "DROP PROCEDURE IF EXISTS dbo.dc_ordini_cliente");
            exec(s, "CREATE FUNCTION dbo.dc_iva(@v decimal(22,6)) RETURNS decimal(22,6) AS BEGIN RETURN @v*1.22 END");
            exec(s, "CREATE FUNCTION dbo.dc_righe(@v int) RETURNS TABLE AS RETURN (SELECT @v AS v)");
            exec(s, "CREATE FUNCTION dbo.dc_tabella(@v int) RETURNS @t TABLE (v int) AS BEGIN INSERT @t VALUES (@v); "
                    + "RETURN END");
            exec(s, "CREATE PROCEDURE dbo.dc_ordini_per @cliente int AS BEGIN SET NOCOUNT ON; SELECT @cliente; END");
            try {
                for (Map.Entry<String, MetaKind> r : routines.entrySet()) {
                    List<MetaNode> found = s.metadata().search(r.getKey(),
                            Set.of(MetaKind.PROCEDURE, MetaKind.FUNCTION), 50).join();
                    assertEquals(List.of(r.getKey() + " " + r.getValue()),
                            found.stream().map(n -> n.name() + " " + n.kind()).toList());
                    String ddl = s.metadata().ddl(found.getFirst()).join();
                    assertTrue(ddl.startsWith("CREATE " + r.getValue()), ddl);
                }
                List<String> listed = routines(s);
                assertEquals(routines.entrySet().stream().map(r -> r.getKey() + " " + r.getValue()).sorted().toList(),
                        listed.stream().filter(n -> n.startsWith("dc_")).sorted().toList());
                assertFalse(listed.stream().anyMatch(n -> n.contains(";")), listed.toString());

                MetaNode procedure = engine.node(MetaKind.PROCEDURE, "dc_ordini_per");
                exec(s, s.plugin().renameSql(procedure, "dc_ordini_cliente"));
                assertTrue(routines(s).contains("dc_ordini_cliente PROCEDURE"));
            } finally {
                routines.forEach((n, k) -> exec(s, "DROP " + k + " IF EXISTS dbo." + n));
                exec(s, "DROP PROCEDURE IF EXISTS dbo.dc_ordini_cliente");
            }
        }
    }

    /** Le voci di «Procedure e funzioni» di {@code dbo}, scendendo dalla radice del navigator. */
    private static List<String> routines(DatabaseSession s) throws Exception {
        MetadataService md = s.metadata();
        Deque<MetaNode> queue = new ArrayDeque<>(md.roots().join());
        List<String> found = new ArrayList<>();
        while (!queue.isEmpty()) {
            MetaNode node = queue.poll();
            if (node.kind() == MetaKind.PROCEDURE || node.kind() == MetaKind.FUNCTION) {
                found.add(node.name() + " " + node.kind());
            } else if (node.kind() == MetaKind.FOLDER ? node.folderOf() == MetaKind.PROCEDURE
                    : node.kind() != MetaKind.SCHEMA || node.name().equals("dbo")) {
                queue.addAll(md.children(node).join());
            }
        }
        return found;
    }

    @Test
    void loScriptRiportaSpazioEIndiciECopiaGliAccessiConLImpronta() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("sqlserver"), "Compressione e accessi di SQL Server");
        try (DatabaseSession s = engine.open()) {
            String database = String.valueOf(LiveEngine.rows(s, "SELECT DB_NAME()").getFirst().getFirst());
            String login = "dc_copia_accesso";
            List<String> clean = List.of("DROP TABLE IF EXISTS dbo.dc_spazio", "DROP USER IF EXISTS " + login,
                    "IF SUSER_ID('" + login + "') IS NOT NULL DROP LOGIN " + login);
            clean.forEach(sql -> exec(s, sql));
            try {
                exec(s, "CREATE TABLE dbo.dc_spazio (id int NOT NULL PRIMARY KEY WITH (DATA_COMPRESSION = PAGE), "
                        + "nome varchar(20))");
                exec(s, "CREATE INDEX dc_spazio_nome ON dbo.dc_spazio (nome) WITH (FILLFACTOR = 70)");
                String ddl = s.metadata().ddl(engine.node(MetaKind.TABLE, "dc_spazio")).join();
                assertTrue(ddl.contains("DATA_COMPRESSION = PAGE") && ddl.contains("FILLFACTOR = 70"), ddl);
                for (String sql : ddl.lines().filter(l -> l.contains(" REBUILD WITH (")).toList()) {
                    exec(s, sql);
                }
                // La password nasce casuale e non compare in nessun messaggio.
                exec(s, "CREATE LOGIN " + login + " WITH PASSWORD = '" + java.util.UUID.randomUUID() + "Aa1'");
                exec(s, "CREATE USER " + login + " FOR LOGIN " + login);
                var copy = s.plugin().databaseCopy().orElseThrow();
                exec(s, "GRANT SELECT ON SCHEMA::dbo TO " + login);
                var users = s.readAside(c -> copy.users(c, database, List.of("dbo"))).join();
                assertTrue(users.stream().anyMatch(u -> u.sql().contains("ON SCHEMA::[dbo] TO [" + login + "]")),
                        users.toString());
                var account = s.readAside(c -> copy.accounts(c, database, List.of("dbo"))).join().stream()
                        .filter(a -> a.shown().contains("[" + login + "]")).findFirst().orElseThrow();
                assertTrue(account.hasSecret() && account.shown().contains("HASHED"), account.shown());
                String hash = "SELECT CONVERT(varchar(600), CAST(LOGINPROPERTY('" + login
                        + "', 'PasswordHash') AS varbinary(256)), 1)";
                String before = String.valueOf(LiveEngine.rows(s, hash));
                exec(s, "DROP USER " + login);
                exec(s, "DROP LOGIN " + login);
                exec(s, account.sql());
                assertTrue(before.equals(String.valueOf(LiveEngine.rows(s, hash))), "impronta diversa");
            } finally {
                clean.forEach(sql -> exec(s, sql));
            }
        }
    }
}
