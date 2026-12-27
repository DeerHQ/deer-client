package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.ColumnDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.MigrationScript;
import deer.client.engine.SchemaDiff;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Lo script di migrazione tiene valori predefiniti e tipi, su MySQL e MariaDB. */
@Tag(LiveEngine.TAG)
class LiveSchemaMigrationTest {
    private static final String COLUMNS = String.join(", ",
            "id INT PRIMARY KEY",
            "cifre VARCHAR(5) DEFAULT '001'",
            "testo VARCHAR(20) NOT NULL DEFAULT 'ciao'",
            "apice VARCHAR(32) DEFAULT 'L''estate \\\\ \"qui\"'",
            "vuoto VARCHAR(5) DEFAULT ''",
            "spazi VARCHAR(5) DEFAULT ' x '",
            "nullo VARCHAR(5) DEFAULT 'NULL'",
            "orologio VARCHAR(30) DEFAULT 'CURRENT_TIMESTAMP'",
            "giorno DATE DEFAULT '2026-04-15'",
            "durata TIME(6) DEFAULT '-01:02:03.5'",
            "istante DATETIME(3) DEFAULT CURRENT_TIMESTAMP(3)",
            "aggiornato DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)",
            "ritocco DATETIME NULL ON UPDATE CURRENT_TIMESTAMP",
            "esatto VARCHAR(10) CHARACTER SET latin1 COLLATE latin1_bin DEFAULT 'Sì'",
            "prolisso TEXT COLLATE utf8mb4_bin",
            "costo DECIMAL(17,4) DEFAULT 1.2",
            "positivo DECIMAL(10,2) UNSIGNED DEFAULT 1.5",
            "vero BOOLEAN DEFAULT TRUE",
            "bit_a BIT(5) DEFAULT b'101'",
            "byte_a VARBINARY(8) DEFAULT 'ab'",
            "breve TINYTEXT",
            "calcolato VARCHAR(40) DEFAULT (concat('a''\\\\', 1 + 2))",
            "stato ENUM('uno','due','l''ultimo, forse') NOT NULL",
            "colori SET('rosso','verde','blu') DEFAULT 'rosso,blu'");

    @Test
    void laTabellaMigrataAccettaEDaGliStessiValori() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("mysql", "mariadb").contains(engine.id()), "solo MySQL e MariaDB");
        try (DatabaseSession s = engine.open()) {
            try {
                for (String db : List.of("dc_migra_a", "dc_migra_b")) {
                    LiveEngine.attempt(s, "DROP DATABASE " + db);
                    run(s, "CREATE DATABASE " + db);
                }
                run(s, "CREATE TABLE dc_migra_a.t (" + COLUMNS + ")",
                        "INSERT INTO dc_migra_a.t (id, stato) VALUES (1, 'due')");

                migrate(s);
                run(s, "INSERT INTO dc_migra_b.t (id, stato) VALUES (1, 'due')");
                assertSameRow(s);
                assertSameAttributes(s);

                // La tabella c'è già, con altri predefiniti e altri valori ammessi lunghi quanto quelli giusti.
                run(s, "DROP TABLE dc_migra_b.t", "CREATE TABLE dc_migra_b.t (" + COLUMNS.replace("'001'", "'1'")
                        .replace("'ciao'", "'CIAO'").replace("DEFAULT CURRENT_TIMESTAMP(3)", "").replace("'uno'", "'UNO'")
                        .replace(" ON UPDATE CURRENT_TIMESTAMP(3)", "").replace("NULL ON UPDATE CURRENT_TIMESTAMP", "NULL")
                        .replace(" CHARACTER SET latin1 COLLATE latin1_bin", "").replace(" COLLATE utf8mb4_bin", "")
                        .replace("(concat('a''\\\\', 1 + 2))", "'a'") + ")");
                migrate(s);
                run(s, "INSERT INTO dc_migra_b.t (id, stato) VALUES (1, 'due')");
                assertSameRow(s);
                assertSameAttributes(s);
            } finally {
                LiveEngine.attempt(s, "DROP DATABASE dc_migra_a");
                LiveEngine.attempt(s, "DROP DATABASE dc_migra_b");
            }
        }
    }

    /** Il progettista cambia solo l'obbligatorietà, ma il server riscrive la colonna intera. */
    @Test
    void cambiandoLObbligatorietaIlRestoDellaColonnaResta() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(List.of("mysql", "mariadb").contains(engine.id()), "solo MySQL e MariaDB");
        try (DatabaseSession s = engine.open()) {
            try {
                LiveEngine.attempt(s, "DROP DATABASE dc_migra_a");
                // Le collation di database e tabella sono diverse: una colonna può avere l'una, l'altra o la sua.
                run(s, "CREATE DATABASE dc_migra_a COLLATE utf8mb4_unicode_ci", "CREATE TABLE dc_migra_a.t (" + COLUMNS
                        + ", del_database VARCHAR(9) COLLATE utf8mb4_unicode_ci) COLLATE utf8mb4_general_ci");
                MetaNode node = new MetaNode(MetaKind.TABLE, "t", "dc_migra_a", null, null, null, "", false);
                TableInfo table = s.metadata().tableToEdit(node).join();
                assertEquals(table.columns(), s.metadata().schemaModel("dc_migra_a", null)
                        .thenCompose(s.metadata()::tablesToEdit).join().getFirst().columns());
                // MariaDB dà un predefinito suo a una data con ON UPDATE che diventa obbligatoria.
                String sql = "SELECT COLUMN_NAME, COLUMN_TYPE, EXTRA, COLLATION_NAME, IF(COLUMN_NAME = 'ritocco'"
                        + " OR COLUMN_DEFAULT IS NULL OR COLUMN_DEFAULT = 'NULL', '', COLUMN_DEFAULT)"
                        + " FROM information_schema.COLUMNS WHERE TABLE_SCHEMA = 'dc_migra_a' ORDER BY ORDINAL_POSITION";
                List<List<Object>> before = LiveEngine.rows(s, sql);
                for (ColumnDef c : table.columns().subList(1, table.columns().size())) {
                    run(s, s.plugin().alterColumnSql(node, c, new ColumnDef(c.name(), c.typeName(), c.jdbcType(),
                            c.size(), c.scale(), !c.nullable(), c.defaultValue(), c.autoIncrement(), c.comment(),
                            c.ordinal(), c.generated(), c.generation())));
                }
                assertEquals(before, LiveEngine.rows(s, sql));
                List<ColumnDef> after = s.metadata().tableToEdit(node).join().columns();
                for (int i = 1; i < after.size(); i++) {
                    assertEquals(!table.columns().get(i).nullable(), after.get(i).nullable(), after.get(i).name());
                }
            } finally {
                LiveEngine.attempt(s, "DROP DATABASE dc_migra_a");
            }
        }
    }

    private static void migrate(DatabaseSession s) throws Exception {
        var diff = SchemaDiff.compare(tables(s, "dc_migra_a"), tables(s, "dc_migra_b"));
        assertFalse(diff.isEmpty());
        String script = MigrationScript.generate(diff, s.plugin(), "dc_migra_b", null);
        run(s, Arrays.stream(script.replaceAll("(?m)^--.*$", "").split(";\n")).map(String::strip)
                .filter(sql -> !sql.isEmpty()).toArray(String[]::new));
        var after = SchemaDiff.compare(tables(s, "dc_migra_a"), tables(s, "dc_migra_b"));
        assertTrue(after.isEmpty(), () -> script + after);
    }

    private static List<TableInfo> tables(DatabaseSession s, String db) throws Exception {
        return s.metadata().schemaModel(db, null).thenCompose(s.metadata()::comparableTables).join();
    }

    /** Tutte le colonne tranne l'istante, che è quello dell'inserimento. */
    private static void assertSameRow(DatabaseSession s) {
        String columns = "id, HEX(cifre), HEX(testo), HEX(apice), HEX(vuoto), HEX(spazi), nullo, orologio, giorno,"
                + " CAST(durata AS CHAR), istante IS NULL, costo, positivo, vero, bit_a + 0, HEX(byte_a), breve,"
                + " HEX(calcolato), HEX(esatto), stato, colori";
        assertEquals(LiveEngine.rows(s, "SELECT " + columns + " FROM dc_migra_a.t"),
                LiveEngine.rows(s, "SELECT " + columns + " FROM dc_migra_b.t"));
    }

    /** Ciò che una riga non dice: gli aggiornamenti automatici e le collation, chiesti al server. */
    private static void assertSameAttributes(DatabaseSession s) {
        String sql = "SELECT COLUMN_NAME, EXTRA, CHARACTER_SET_NAME, COLLATION_NAME FROM information_schema.COLUMNS"
                + " WHERE TABLE_SCHEMA = '%s' ORDER BY ORDINAL_POSITION";
        List<List<Object>> source = LiveEngine.rows(s, sql.formatted("dc_migra_a"));
        assertTrue(source.toString().toLowerCase(Locale.ROOT).contains("on update current_timestamp(3)"));
        assertTrue(source.toString().contains("latin1_bin"));
        assertEquals(source, LiveEngine.rows(s, sql.formatted("dc_migra_b")));
    }

    private static void run(DatabaseSession s, String... statements) {
        for (String sql : statements) {
            s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
        }
    }
}
