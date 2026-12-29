package deer.client.driver.live;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import deer.client.db.MetaKind;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import java.util.List;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** Il DDL di una tabella di Oracle si riesegue senza errori e dà gli stessi indici. */
@Tag(LiveEngine.TAG)
class LiveOracleDdlTest {
    /** Ogni gruppo crea DC_FATTURE: l'indice del vincolo è nato con lui, prima di lui, dentro di lui, o è la tabella. */
    private static final List<List<String>> TABLES = List.of(
            List.of("CREATE TABLE dc_fatture (id NUMBER(9), codice VARCHAR2(20), nota CLOB, "
                    + "CONSTRAINT dc_fatture_pk PRIMARY KEY (id), CONSTRAINT dc_fatture_uq UNIQUE (codice))",
                    "CREATE INDEX dc_fatture_ix ON dc_fatture (codice, id)",
                    "CREATE UNIQUE INDEX dc_fatture_ux ON dc_fatture (UPPER(codice))",
                    "COMMENT ON TABLE dc_fatture IS 'Fatture'"),
            List.of("CREATE TABLE dc_fatture (id NUMBER(9), anno NUMBER(4))",
                    "CREATE INDEX dc_fatture_ix ON dc_fatture (id, anno)",
                    "ALTER TABLE dc_fatture ADD CONSTRAINT dc_fatture_pk PRIMARY KEY (id) USING INDEX dc_fatture_ix"),
            List.of("CREATE TABLE dc_fatture (id NUMBER(9), CONSTRAINT dc_fatture_pk PRIMARY KEY (id) "
                    + "USING INDEX (CREATE UNIQUE INDEX dc_fatture_ix ON dc_fatture (id)))"),
            List.of("CREATE TABLE dc_fatture (id NUMBER(9), anno NUMBER(4), CONSTRAINT dc_fatture_pk PRIMARY KEY (id)) "
                    + "ORGANIZATION INDEX", "CREATE INDEX dc_fatture_ix ON dc_fatture (anno)"));

    private static void exec(DatabaseSession s, String sql) {
        s.execute(sql, ExecutionOptions.DEFAULT.confirm()).join();
    }

    private static List<List<Object>> structure(DatabaseSession s) {
        return LiveEngine.rows(s, "SELECT i.index_name, i.index_type, i.uniqueness, c.constraint_name, "
                + "c.constraint_type FROM user_indexes i LEFT JOIN user_constraints c "
                + "ON c.table_name = i.table_name AND c.index_name = i.index_name "
                + "WHERE i.table_name = 'DC_FATTURE' AND i.index_type <> 'LOB' ORDER BY 1, 4");
    }

    @Test
    void ilDdlDiUnaTabellaNonRipeteGliIndiciDeiVincoli() throws Exception {
        LiveEngine engine = LiveEngine.require();
        assumeTrue(engine.id().equals("oracle"), "DBMS_METADATA è di Oracle");
        try (DatabaseSession s = engine.open()) {
            exec(s, "DROP TABLE IF EXISTS dc_fatture PURGE");
            for (List<String> create : TABLES) {
                try {
                    create.forEach(sql -> exec(s, sql));
                    List<List<Object>> before = structure(s);
                    assertFalse(before.isEmpty());
                    String ddl = s.metadata().ddl(engine.node(MetaKind.TABLE, "DC_FATTURE")).join();
                    exec(s, "DROP TABLE dc_fatture PURGE");
                    for (String sql : ScriptRunner.statements(ddl, s.plugin().flavor())) {
                        exec(s, sql);
                    }
                    assertEquals(before, structure(s), ddl);
                } finally {
                    exec(s, "DROP TABLE IF EXISTS dc_fatture PURGE");
                }
            }
        }
    }
}
