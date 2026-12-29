package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.DatabasePlugin;
import deer.client.engine.PluginRegistry;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * Il progettista di tabelle con il dialetto del motore: gli script generati si
 * eseguono davvero su SQLite, il database incluso nel pacchetto.
 */
class PluginDdlDialectTest {

    private static DatabasePlugin sqlite() {
        return PluginRegistry.load().byId("sqlite").orElseThrow();
    }

    private static TableSpec ordini() {
        TableRef ref = new TableRef(null, null, "ordini");
        return new TableSpec(ref, List.of(
                new ColumnSpec(null, "id", "INTEGER", 0, 0, true, "", true, false, ""),
                new ColumnSpec(null, "cliente", "VARCHAR", 80, 0, true, "", false, false, ""),
                new ColumnSpec(null, "importo", "NUMERIC", 10, 2, false, "0", false, false, "")),
                List.of(new IndexSpec("idx_ordini_cliente", false, List.of("cliente"))), List.of(), "");
    }

    private static void run(Connection c, List<String> statements) throws Exception {
        try (Statement st = c.createStatement()) {
            for (String sql : statements) {
                if (!sql.strip().startsWith("--")) {
                    st.execute(sql);
                }
            }
        }
    }

    private static List<String> columns(Connection c, String table) throws Exception {
        List<String> out = new ArrayList<>();
        try (ResultSet rs = c.getMetaData().getColumns(null, null, table, null)) {
            while (rs.next()) {
                out.add(rs.getString("COLUMN_NAME"));
            }
        }
        return out;
    }

    @Test
    void laTabellaNuovaSiCreaSuSqlite() throws Exception {
        PluginDdlDialect dialect = new PluginDdlDialect(sqlite());
        List<String> script = dialect.createTable(ordini());
        assertTrue(script.getFirst().startsWith("CREATE TABLE"), script.toString());
        assertTrue(script.stream().noneMatch(s -> s.endsWith(";")), "le istruzioni non hanno il punto e virgola");
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            run(c, script);
            assertEquals(List.of("id", "cliente", "importo"), columns(c, "ordini"));
            try (Statement st = c.createStatement()) {
                st.execute("INSERT INTO ordini (id, cliente) VALUES (1, 'Ada')");
            }
        }
    }

    @Test
    void aggiungereERinominareColonneFunzionaSuSqlite() throws Exception {
        PluginDdlDialect dialect = new PluginDdlDialect(sqlite());
        TableSpec before = ordini();
        try (Connection c = DriverManager.getConnection("jdbc:sqlite::memory:")) {
            run(c, dialect.createTable(before));
            List<ColumnSpec> cols = new ArrayList<>();
            for (ColumnSpec col : before.columns()) {
                cols.add(col.withOriginalName(col.name()));
            }
            ColumnSpec cliente = cols.get(1);
            cols.set(1, new ColumnSpec("cliente", "nome_cliente", cliente.type(), cliente.length(), 0, true, "",
                    false, false, ""));
            cols.add(ColumnSpec.of("note", "TEXT"));
            TableSpec start = before.withColumns(before.columns().stream()
                    .map(col -> col.withOriginalName(col.name())).toList());
            List<String> alter = TableDiff.alterStatements(start, before.withColumns(cols), dialect);
            assertFalse(alter.isEmpty());
            run(c, alter);
            assertEquals(List.of("id", "nome_cliente", "importo", "note"), columns(c, "ordini"));
        }
    }

    @Test
    void cioCheSqliteNonSaFareDiventaUnCommento() {
        PluginDdlDialect dialect = new PluginDdlDialect(sqlite());
        TableRef ref = new TableRef(null, null, "ordini");
        ColumnSpec before = new ColumnSpec("importo", "importo", "NUMERIC", 10, 2, false, "0", false, false, "");
        ColumnSpec after = new ColumnSpec("importo", "importo", "TEXT", 0, 0, false, "0", false, false, "");
        List<String> st = dialect.alterColumn(ref, before, after);
        assertTrue(st.stream().allMatch(s -> s.startsWith("--")), st.toString());
    }

    @Test
    void leIstruzioniDelPluginSiDividonoSenzaPuntoEVirgola() {
        assertEquals(List.of("-- nota", "CREATE TABLE t (\n    a INT\n)", "CREATE INDEX i ON t (a)"),
                new PluginDdlDialect(sqlite()).split("-- nota\nCREATE TABLE t (\n    a INT\n);\nCREATE INDEX i ON t (a);\n"));
    }

    /** Ogni motore rinomina a modo suo, e la tabella resta dov'era. */
    @Test
    void laRinominaEQuellaDelMotore() {
        PluginRegistry plugins = PluginRegistry.load();
        TableRef ref = new TableRef("negozio", null, "ordini");
        assertEquals(List.of("RENAME TABLE `negozio`.`ordini` TO `negozio`.`ordini storici`"),
                new PluginDdlDialect(plugins.byId("mysql").orElseThrow()).renameTable(ref, "ordini storici"));
        List<String> sqlServer = new PluginDdlDialect(plugins.byId("sqlserver").orElseThrow())
                .renameTable(new TableRef(null, "dbo", "ordini"), "ordini storici");
        assertTrue(sqlServer.size() == 1 && sqlServer.getFirst().contains("sp_rename"), sqlServer.toString());
        assertEquals(List.of("ALTER TABLE \"ordini\" RENAME TO \"ordini storici\""),
                new PluginDdlDialect(sqlite()).renameTable(new TableRef(null, null, "ordini"), "ordini storici"));
    }

    /** I commenti si scrivono come vuole il motore: {@code COMMENT ON} non c'è ovunque. */
    @Test
    void iCommentiSonoQuelliDelMotore() {
        PluginRegistry plugins = PluginRegistry.load();
        TableRef ref = new TableRef(null, "dbo", "ordini");
        PluginDdlDialect sqlServer = new PluginDdlDialect(plugins.byId("sqlserver").orElseThrow());
        for (List<String> st : List.of(sqlServer.tableComment(ref, "x"), sqlServer.columnComment(ref, "id", "x"))) {
            assertTrue(st.size() == 1 && st.getFirst().contains("MS_Description")
                    && !st.getFirst().contains("COMMENT ON"), st.toString());
        }
        assertEquals(List.of("ALTER TABLE `negozio`.`ordini` COMMENT = 'x'"),
                new PluginDdlDialect(plugins.byId("mysql").orElseThrow())
                        .tableComment(new TableRef("negozio", null, "ordini"), "x"));
        assertEquals(List.of("COMMENT ON COLUMN \"dbo\".\"ordini\".\"id\" IS 'x'"),
                new PluginDdlDialect(plugins.byId("postgresql").orElseThrow()).columnComment(ref, "id", "x"));
    }

    private static PluginDdlDialect dialect(String engine) {
        return new PluginDdlDialect(PluginRegistry.load().byId(engine).orElseThrow());
    }

    private static ColumnSpec id(String original, String type, String defaultValue, boolean auto) {
        return new ColumnSpec(original, "id", type, 0, 0, true, defaultValue, true, auto, "");
    }

    private static TableSpec soloId(ColumnSpec id) {
        return new TableSpec(new TableRef(null, "qa", "auto_solo"), List.of(id), List.of(), List.of(), "");
    }

    /** La spunta «Auto» arriva al database, sia creando la tabella sia cambiandola. */
    @Test
    void autoSuPostgresqlEUnaIdentity() {
        PluginDdlDialect pg = dialect("postgresql");
        TableSpec auto = soloId(id(null, "INTEGER", "", true));
        assertEquals(List.of("CREATE TABLE \"qa\".\"auto_solo\" (\n    \"id\" INTEGER GENERATED BY DEFAULT AS IDENTITY"
                + " NOT NULL,\n    PRIMARY KEY (\"id\")\n)"), pg.createTable(auto));
        assertEquals(List.of(), TableValidation.autoIncrementProblems(null, auto, pg));

        TableSpec plain = soloId(id("id", "int4", "", false));
        TableSpec read = soloId(id("id", "int4", "", true));
        String alter = "ALTER TABLE \"qa\".\"auto_solo\" ALTER COLUMN \"id\" ";
        List<String> on = TableDiff.alterStatements(plain, read, pg);
        assertEquals(alter + "ADD GENERATED BY DEFAULT AS IDENTITY", on.getFirst());
        assertTrue(on.size() == 2 && on.getLast().startsWith("SELECT setval("), on.toString());
        assertEquals(List.of(alter + "DROP IDENTITY"), TableDiff.alterStatements(read, plain, pg));
        assertEquals(List.of(), TableDiff.alterStatements(read, read, pg));
        String next = "nextval('qa.auto_solo_id_seq'::regclass)";
        assertEquals(List.of(alter + "DROP DEFAULT"), TableDiff.alterStatements(
                soloId(id("id", "int4", next, true)), soloId(id("id", "int4", next, false)), pg));
        // Una identity che cambia in un tipo che non può esserlo la rifiuta il server: qui non si toglie da sola.
        List<String> retyped = TableDiff.alterStatements(read, soloId(id("id", "text", "", true)), pg);
        assertTrue(retyped.stream().noneMatch(s -> s.contains("IDENTITY")), retyped.toString());
    }

    @Test
    void autoSuMysqlSiMetteESiToglie() {
        PluginDdlDialect mysql = dialect("mysql");
        TableSpec plain = soloId(id("id", "INT", "", false));
        TableSpec auto = soloId(id("id", "INT", "", true));
        assertEquals(List.of("ALTER TABLE `qa`.`auto_solo` MODIFY COLUMN `id` INT NOT NULL AUTO_INCREMENT"),
                TableDiff.alterStatements(plain, auto, mysql));
        assertEquals(List.of("ALTER TABLE `qa`.`auto_solo` MODIFY COLUMN `id` INT NOT NULL"),
                TableDiff.alterStatements(auto, plain, mysql));
    }

    /** Dove le istruzioni non lo direbbero al database, il progettista si ferma prima di applicare. */
    @Test
    void autoCheNonSiPuoScrivereEUnProblema() {
        PluginDdlDialect pg = dialect("postgresql");
        for (ColumnSpec c : List.of(id(null, "TEXT", "", true), id(null, "INTEGER", "7", true))) {
            assertEquals(1, TableValidation.autoIncrementProblems(null, soloId(c), pg).size(), c.toString());
        }
        assertEquals(List.of(), TableValidation.autoIncrementProblems(null, soloId(id(null, "BIGSERIAL", "", true)), pg));
        TableSpec auto = soloId(id(null, "INTEGER", "", true));
        for (String engine : List.of("h2", "duckdb", "oracle", "sqlserver", "trino")) {
            assertEquals(1, TableValidation.autoIncrementProblems(null, auto, dialect(engine)).size(), engine);
        }
        // Su SQLite la chiave INTEGER prende il valore dal rowid, ma una tabella che c'è non cambia.
        PluginDdlDialect lite = dialect("sqlite");
        assertEquals(List.of(), TableValidation.autoIncrementProblems(null, auto, lite));
        TableSpec was = soloId(id("id", "INTEGER", "", false));
        TableSpec is = soloId(id("id", "INTEGER", "", true));
        assertEquals(1, TableValidation.autoIncrementProblems(was, is, lite).size());
        assertEquals(1, TableValidation.autoIncrementProblems(is, was, lite).size());
        // Ciò che non cambia non è un problema, su nessun motore.
        assertEquals(List.of(), TableValidation.autoIncrementProblems(is, is, dialect("oracle")));
    }
}
