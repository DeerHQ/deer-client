package deer.client.engine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.IndexDetail;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.driver.sqlite.SqlitePlugin;
import java.sql.Types;
import java.util.List;
import org.junit.jupiter.api.Test;

/** Confronto di schemi e script di migrazione, senza database. */
class ConfrontoSchemiTest {
    private static MetaNode table(String name, String schema) {
        return new MetaNode(MetaKind.TABLE, name, null, schema, null, null, "", false);
    }

    private static ColumnDef col(String name, String type, int size, boolean nullable, String def) {
        return new ColumnDef(name, type, type.startsWith("VAR") ? Types.VARCHAR : Types.INTEGER, size, 0, nullable,
                def, false, "", 1);
    }

    /** Un plugin con la sintassi standard di {@link DatabasePlugin}, come PostgreSQL o H2. */
    private static DatabasePlugin standard() {
        return new StandardPlugin();
    }

    private static final class StandardPlugin implements DatabasePlugin {
        @Override
        public String id() {
            return "standard";
        }

        @Override
        public String displayName() {
            return "Standard";
        }

        @Override
        public int defaultPort() {
            return 0;
        }

        @Override
        public boolean fileBased() {
            return false;
        }

        @Override
        public deer.client.sql.SqlFlavor flavor() {
            return deer.client.sql.SqlFlavor.STANDARD;
        }

        @Override
        public deer.client.db.DriverSource driverSource() {
            return new deer.client.db.DriverSource.Bundled("x");
        }

        @Override
        public String jdbcUrl(deer.client.core.ConnectionProfile profile) {
            return "jdbc:x";
        }
    }

    private static final TableInfo CLIENTI = new TableInfo(table("clienti", "app"), List.of(
            col("id", "INTEGER", 0, false, null), col("nome", "VARCHAR", 50, false, "'x'")), List.of("id"),
            List.of(), List.of(new IndexDef("clienti_nome", true, List.of("nome"))), "");

    @Test
    void tabelleColonneChiaviEIndiciDiversiSiTrovanoSenzaContareLeMaiuscole() {
        TableInfo source = new TableInfo(table("CLIENTI", "dev"), List.of(
                col("ID", "integer", 0, false, null), col("nome", "VARCHAR", 100, true, "'x'"),
                col("email", "VARCHAR", 200, true, null)), List.of("id"),
                List.of(new ForeignKeyDef("fk", List.of("email"), "dev", "contatti", List.of("email"), null, null)),
                List.of(new IndexDef("altro_nome", false, List.of("email"))), "");
        TableInfo nuova = new TableInfo(table("contatti", "dev"), List.of(col("email", "VARCHAR", 200, false, null)),
                List.of("email"), List.of(), List.of(), "");
        TableInfo vecchia = new TableInfo(table("vecchia", "app"), List.of(col("id", "INTEGER", 0, true, null)),
                List.of(), List.of(), List.of(), "");

        SchemaDiffResult diff = SchemaDiff.compare(List.of(source, nuova), List.of(CLIENTI, vecchia));
        assertEquals(List.of("contatti"), diff.added().stream().map(t -> t.table().name()).toList());
        assertEquals(List.of("vecchia"), diff.removed().stream().map(t -> t.table().name()).toList());
        SchemaDiffResult.TableDiff clienti = diff.changed().getFirst();
        assertEquals("clienti", clienti.name());
        assertEquals(List.of("email"), clienti.addedColumns().stream().map(ColumnDef::name).toList());
        assertTrue(clienti.removedColumns().isEmpty());
        SchemaDiffResult.ColumnChange nome = clienti.changedColumns().getFirst();
        assertTrue(nome.typeChanged() && nome.nullableChanged() && !nome.defaultChanged());
        assertEquals(1, clienti.changedColumns().size(), "ID e id sono la stessa colonna");
        assertFalse(clienti.primaryKeyChanged());
        assertEquals(1, clienti.addedForeignKeys().size());
        assertEquals(List.of("altro_nome"), clienti.addedIndexes().stream().map(IndexDef::name).toList());
        assertEquals(List.of("clienti_nome"), clienti.removedIndexes().stream().map(IndexDef::name).toList());

        assertTrue(SchemaDiff.compare(List.of(CLIENTI), List.of(CLIENTI)).isEmpty());
    }

    /** Due indici unici con la stessa colonna e condizioni diverse sono indici diversi. */
    @Test
    void laCondizioneDiUnIndiceSiConfrontaESiRiscrive() {
        String id = standard().id();
        TableInfo source = withIndex("dev", new IndexDetail(id, "", "", "\"stato\" = 'A'::\"dev\".\"stato\""));
        assertTrue(SchemaDiff.compare(List.of(source), List.of(withIndex("app", new IndexDetail(id, "", "",
                "\"stato\" = 'A'::\"app\".\"stato\"")))).isEmpty(), "lo stesso tipo, ognuno nel suo schema");
        for (IndexDetail other : java.util.Arrays.asList(null, new IndexDetail(id, "", "",
                "\"stato\" = 'a'::\"app\".\"stato\""))) {
            String script = MigrationScript.generate(SchemaDiff.compare(List.of(source),
                    List.of(withIndex("app", other))), standard());
            assertTrue(script.contains("DROP INDEX \"app\".\"clienti_nome\";"), script);
            assertTrue(script.contains("CREATE UNIQUE INDEX \"clienti_nome\" ON \"app\".\"clienti\" (\"nome\") "
                    + "WHERE \"stato\" = 'A'::\"app\".\"stato\";"), script);
        }

        String foreign = MigrationScript.generate(SchemaDiff.compare(List.of(withIndex("dev",
                new IndexDetail("un-altro", "", "", "stato = 'A'"))), List.of(CLIENTI)), standard());
        assertFalse(foreign.contains("DROP INDEX") || foreign.contains("CREATE UNIQUE INDEX"), foreign);
        assertTrue(foreign.contains("-- ") && foreign.contains("UNIQUE (nome) WHERE stato = 'A'"), foreign);
    }

    private static TableInfo withIndex(String schema, IndexDetail detail) {
        return new TableInfo(table("clienti", schema), CLIENTI.columns(), CLIENTI.primaryKey(), List.of(),
                List.of(new IndexDef("clienti_nome", true, List.of("nome"), detail)), "");
    }

    @Test
    void loScriptRispettaLOrdineDelleDipendenze() {
        TableInfo source = new TableInfo(table("clienti", "dev"), List.of(col("id", "INTEGER", 0, false, null),
                col("nome", "VARCHAR", 100, false, "'x'"), col("contatto", "VARCHAR", 200, true, null)),
                List.of("id"), List.of(new ForeignKeyDef("fk_contatto", List.of("contatto"), "dev", "contatti",
                        List.of("email"), null, "CASCADE")), List.of(), "");
        TableInfo contatti = new TableInfo(table("contatti", "dev"), List.of(col("email", "VARCHAR", 200, false,
                null)), List.of("email"), List.of(), List.of(), "");
        SchemaDiffResult diff = SchemaDiff.compare(List.of(source, contatti), List.of(CLIENTI));
        String script = MigrationScript.generate(diff, standard());

        assertTrue(script.contains("DROP INDEX \"app\".\"clienti_nome\";"), script);
        assertTrue(script.contains("CREATE TABLE \"app\".\"contatti\" (\n    \"email\" VARCHAR(200) NOT NULL,"),
                script);
        assertTrue(script.contains("ALTER TABLE \"app\".\"clienti\" ADD COLUMN \"contatto\" VARCHAR(200);"), script);
        assertTrue(script.contains("ALTER TABLE \"app\".\"clienti\" ALTER COLUMN \"nome\" SET DATA TYPE VARCHAR(100);"),
                script);
        assertTrue(script.contains("ALTER TABLE \"app\".\"clienti\" ADD CONSTRAINT \"fk_contatto\" FOREIGN KEY "
                + "(\"contatto\") REFERENCES \"app\".\"contatti\" (\"email\") ON DELETE CASCADE;"), script);
        assertTrue(script.indexOf("DROP INDEX") < script.indexOf("CREATE TABLE"), script);
        assertTrue(script.indexOf("CREATE TABLE") < script.indexOf("ADD COLUMN"), script);
        assertTrue(script.indexOf("ADD COLUMN") < script.indexOf("ADD CONSTRAINT"), script);
    }

    @Test
    void leTabelleNuoveSiCreanoPrimaQuellePuntate() {
        TableInfo a = new TableInfo(table("a", null), List.of(col("b_id", "INTEGER", 0, true, null)), List.of(),
                List.of(new ForeignKeyDef("", List.of("b_id"), null, "b", List.of("id"), null, null)), List.of(), "");
        TableInfo b = new TableInfo(table("b", null), List.of(col("id", "INTEGER", 0, false, null)), List.of("id"),
                List.of(), List.of(), "");
        assertEquals(List.of("b", "a"), MigrationScript.dependencyOrder(List.of(a, b)).stream()
                .map(t -> t.table().name()).toList());
        String script = MigrationScript.generate(SchemaDiff.compare(List.of(), List.of(a, b)), standard());
        assertTrue(script.indexOf("DROP TABLE \"a\"") < script.indexOf("DROP TABLE \"b\""), script);
    }

    @Test
    void suSqliteCioCheAlterTableNonSaDiventaUnCommento() {
        TableInfo target = new TableInfo(table("clienti", null), List.of(col("id", "INTEGER", 0, false, null),
                col("nome", "VARCHAR", 50, true, null), col("vecchia", "INTEGER", 0, true, null)), List.of("id"),
                List.of(), List.of(), "");
        TableInfo source = new TableInfo(table("clienti", null), List.of(col("id", "INTEGER", 0, false, null),
                col("nome", "VARCHAR", 80, true, null), col("nuova", "INTEGER", 0, true, null)), List.of("id"),
                List.of(), List.of(), "commento");
        String script = MigrationScript.generate(SchemaDiff.compare(List.of(source), List.of(target)),
                new SqlitePlugin());
        assertTrue(script.contains("ALTER TABLE \"clienti\" ADD COLUMN \"nuova\" INTEGER;"), script);
        assertTrue(script.contains("ALTER TABLE \"clienti\" DROP COLUMN \"vecchia\";"), script);
        assertTrue(script.contains("-- SQLite non sa cambiare il tipo della colonna «nome» in VARCHAR(80)"), script);
        assertTrue(script.contains("-- Ricostruisci la tabella \"clienti\""), script);
        assertFalse(new SqlitePlugin().createTableSql(source).contains("COMMENT ON"));
    }

    @Test
    void schemiUgualiDannoUnoScriptVuoto() {
        String script = MigrationScript.generate(SchemaDiff.compare(List.of(CLIENTI), List.of(CLIENTI)), standard());
        assertTrue(script.contains("Gli schemi sono uguali"), script);
    }
}
