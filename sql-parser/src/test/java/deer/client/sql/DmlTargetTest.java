package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class DmlTargetTest {

    @Test
    void unUpdateSemplicePrendeTabellaECondizione() {
        DmlTarget t = DmlTarget.parse("UPDATE ordini SET importo = importo * 2 WHERE cliente_id = 1;",
                SqlFlavor.SQLITE).orElseThrow();
        assertEquals("UPDATE", t.verb());
        assertEquals("ordini", t.table());
        assertEquals("cliente_id = 1", t.where());
        assertEquals("SELECT * FROM ordini\nWHERE cliente_id = 1", t.selectSql());
    }

    @Test
    void schemaVirgoletteEAliasRestanoComeScritti() {
        DmlTarget t = DmlTarget.parse("update \"vendite\".\"Ordini\" as o set stato = 'x' where o.id in (1, 2)",
                SqlFlavor.POSTGRESQL).orElseThrow();
        assertEquals("\"vendite\".\"Ordini\"", t.table());
        assertEquals("o", t.alias());
        assertEquals("SELECT * FROM \"vendite\".\"Ordini\" o\nWHERE o.id in (1, 2)", t.selectSql());
    }

    @Test
    void unDeleteConESenzaFrom() {
        assertEquals("id > 10", DmlTarget.parse("DELETE FROM ordini WHERE id > 10", SqlFlavor.STANDARD)
                .orElseThrow().where());
        assertEquals("ordini", DmlTarget.parse("DELETE ordini WHERE id = 1", SqlFlavor.STANDARD)
                .orElseThrow().table());
        DmlTarget all = DmlTarget.parse("DELETE FROM ordini", SqlFlavor.STANDARD).orElseThrow();
        assertEquals("", all.where());
        assertEquals("SELECT * FROM ordini", all.selectSql());
    }

    @Test
    void laParolaWhereDentroUnaSottoqueryNonConta() {
        DmlTarget t = DmlTarget.parse("UPDATE t SET a = (SELECT max(b) FROM u WHERE u.k = 1) WHERE id = 3",
                SqlFlavor.STANDARD).orElseThrow();
        assertEquals("id = 3", t.where());
    }

    @Test
    void joinFromUsingReturningELimitSiRifiutano() {
        assertTrue(DmlTarget.parse("UPDATE t SET a = u.a FROM u WHERE t.id = u.id", SqlFlavor.POSTGRESQL).isEmpty());
        assertTrue(DmlTarget.parse("DELETE FROM t USING u WHERE t.id = u.id", SqlFlavor.POSTGRESQL).isEmpty());
        assertTrue(DmlTarget.parse("DELETE FROM t WHERE id = 1 RETURNING *", SqlFlavor.POSTGRESQL).isEmpty());
        assertTrue(DmlTarget.parse("UPDATE t SET a = 1 WHERE id > 1 ORDER BY id LIMIT 3", SqlFlavor.MYSQL)
                .isEmpty());
        assertTrue(DmlTarget.parse("UPDATE t JOIN u ON t.id = u.id SET t.a = 1", SqlFlavor.MYSQL).isEmpty());
        assertTrue(DmlTarget.parse("UPDATE t SET a = 1 WHERE CURRENT OF c", SqlFlavor.POSTGRESQL).isEmpty());
    }

    @Test
    void cioCheNonEUnaModificaNonSiRiconosce() {
        assertTrue(DmlTarget.parse("SELECT * FROM t", SqlFlavor.STANDARD).isEmpty());
        assertTrue(DmlTarget.parse("INSERT INTO t VALUES (1)", SqlFlavor.STANDARD).isEmpty());
        assertTrue(DmlTarget.parse("MERGE INTO t USING u ON (1=1) WHEN MATCHED THEN DELETE", SqlFlavor.STANDARD)
                .isEmpty());
        assertTrue(DmlTarget.parse("", SqlFlavor.STANDARD).isEmpty());
        assertTrue(DmlTarget.parse("UPDATE t WHERE id = 1", SqlFlavor.STANDARD).isEmpty());
    }
}
