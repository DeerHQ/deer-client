package deer.client.db.lock;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class DdlStatementTest {
    private static DdlOperation of(String sql) {
        return DdlStatement.parse(sql).orElseThrow().operation();
    }

    @Test
    void leOperazioniComuniSiRiconoscono() {
        assertEquals(DdlOperation.ADD_COLUMN, of("ALTER TABLE t ADD COLUMN a int;"));
        assertEquals(DdlOperation.ADD_COLUMN_CONSTANT, of("alter table t add a int default 0"));
        assertEquals(DdlOperation.ADD_COLUMN_EXPRESSION, of("ALTER TABLE t ADD a timestamp DEFAULT now()"));
        assertEquals(DdlOperation.ADD_FOREIGN_KEY,
                of("ALTER TABLE t ADD CONSTRAINT f FOREIGN KEY (a) REFERENCES u (id)"));
        assertEquals(DdlOperation.CREATE_INDEX, of("-- nota\nCREATE INDEX i ON s.t (a, b)"));
        assertEquals(DdlOperation.CREATE_INDEX_CONCURRENTLY, of("CREATE INDEX CONCURRENTLY i ON t (a)"));
        assertEquals("t", DdlStatement.parse("DROP INDEX i ON t").orElseThrow().object());
    }

    @Test
    void nelDubbioLEffettoNonENoto() {
        for (String sql : List.of("ALTER TABLE t ADD a int, DROP COLUMN b", "ALTER TABLE t SET (fillfactor = 70)",
                "ALTER INDEX i REBUILD", "DROP VIEW v")) {
            assertEquals(DdlOperation.OTHER, of(sql), sql);
        }
        assertTrue(LockRule.find(List.of(), DdlOperation.OTHER, 17).isEmpty());
        assertTrue(DdlStatement.parse("CREATE TABLE t (a int)").isEmpty());
        assertTrue(DdlStatement.parse("SELECT 1").isEmpty());
    }
}
