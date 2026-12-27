package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class SelectShapeTest {

    private static SelectShape of(String sql) {
        return SelectShape.of(sql, SqlFlavor.POSTGRESQL);
    }

    @Test
    void unaLetturaSenzaLimiteDaUnaTabellaEIllimitata() {
        SelectShape s = of("SELECT * FROM ordini WHERE importo > 10");
        assertTrue(s.select());
        assertTrue(s.unbounded());
        assertEquals(List.of(new SelectShape.TableName(null, "ordini")), s.tables());
    }

    @Test
    void limitTopFetchERownumContanoComeLimite() {
        assertTrue(of("SELECT * FROM t LIMIT 10").limited());
        assertTrue(SelectShape.of("SELECT TOP 10 * FROM t", SqlFlavor.STANDARD).limited());
        assertTrue(of("SELECT * FROM t FETCH FIRST 5 ROWS ONLY").limited());
        assertTrue(SelectShape.of("SELECT * FROM t WHERE ROWNUM <= 5", SqlFlavor.ORACLE).limited());
        assertFalse(of("SELECT * FROM t").limited());
    }

    @Test
    void unLimiteDentroUnaSottoqueryNonLimitaLaLettura() {
        SelectShape s = of("SELECT * FROM t WHERE id IN (SELECT id FROM u LIMIT 3)");
        assertFalse(s.limited());
        assertEquals(List.of(new SelectShape.TableName(null, "t")), s.tables());
    }

    @Test
    void aggregatiERaggruppamentiNonSonoLettureIllimitate() {
        assertTrue(of("SELECT COUNT(*) FROM ordini").aggregated());
        assertTrue(of("SELECT count(*) AS n, max(importo) massimo FROM ordini").aggregated());
        assertTrue(of("SELECT cliente_id, SUM(importo) FROM ordini GROUP BY cliente_id").aggregated());
        assertFalse(of("SELECT cliente_id, importo FROM ordini").aggregated());
        assertFalse(of("SELECT COUNT(*) FROM ordini").unbounded());
    }

    @Test
    void tabelleDiJoinEVirgolaConSchema() {
        SelectShape s = of("SELECT c.nome FROM vendite.clienti c JOIN ordini o ON o.cliente_id = c.id, \"Righe\" r");
        assertEquals(List.of(new SelectShape.TableName("vendite", "clienti"), new SelectShape.TableName(null, "ordini"),
                new SelectShape.TableName(null, "Righe")), s.tables());
    }

    @Test
    void conWithSiGuardaLaLetturaFinaleEUnaFunzioneNonETabella() {
        SelectShape s = of("WITH x AS (SELECT * FROM grande) SELECT * FROM x");
        assertTrue(s.select());
        assertEquals(List.of(new SelectShape.TableName(null, "x")), s.tables());
        assertEquals(List.of(), of("SELECT * FROM generate_series(1, 10)").tables());
    }

    @Test
    void leModificheNonSonoLetture() {
        assertFalse(of("UPDATE t SET a = 1").select());
        assertFalse(of("WITH d AS (DELETE FROM t RETURNING *) SELECT * FROM d").select());
        assertFalse(of("").select());
    }
}
