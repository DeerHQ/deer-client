package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Che cosa la sessione può leggere a blocchi in una transazione sua: nel dubbio, niente. */
class PlainReadTest {
    @ParameterizedTest
    @ValueSource(strings = {
            "SELECT * FROM t",
            "select * from t;",
            "SELECT * FROM righe ORDER BY id",
            "SELECT id, testo FROM fetch_righe WHERE id <= 5000 ORDER BY id",
            "SELECT t.*, t.nome AS n FROM public.\"Tabella\" t ORDER BY t.id DESC NULLS LAST, 2",
            "-- tutte\nSELECT id FROM t /* commento */ WHERE nome ILIKE 'a%' AND (x IS NOT NULL OR y IN (1, -2))",
            "SELECT id FROM t WHERE NOT attivo AND n NOT BETWEEN 1 AND 10 LIMIT ALL OFFSET 5",
            "SELECT id FROM t LIMIT 5000",
            "SELECT id FROM t WHERE a <= 1 AND b >= 2 AND c <> 3 AND d != 4 AND e = 'l''ora'",
    })
    void unaLetturaSemplicePassa(String sql) {
        assertTrue(PlainRead.matches(sql, 200), sql);
    }

    @ParameterizedTest
    @ValueSource(strings = {
            "",
            "SELECT 1",
            "SELECT * FROM t LIMIT 200",
            "SELECT nextval('s') FROM t",
            "SELECT pg_advisory_lock(id) FROM t",
            "SELECT * FROM genera()",
            "SELECT * FROM t WHERE f(id) > 0",
            "SELECT * FROM t ORDER BY random()",
            "SELECT \"setval\"('s', 1) FROM t",
            "SELECT public.f(id) FROM t",
            "SELECT id::regclass FROM t",
            "SELECT * INTO copia FROM t",
            "SELECT * FROM t FOR UPDATE",
            "SELECT * FROM t WHERE id > 0 FOR SHARE",
            "SELECT * FROM t FOR NO KEY UPDATE",
            "SELECT * FROM t; DELETE FROM t",
            "SELECT * FROM t; SELECT * FROM t",
            "SELECT * FROM t;;",
            "SELECT * FROM t\nDELETE FROM t",
            "WITH d AS (DELETE FROM t RETURNING *) SELECT * FROM d",
            "WITH c AS (SELECT * FROM t) SELECT * FROM c",
            "SELECT * FROM (SELECT * FROM t) x",
            "SELECT * FROM t WHERE id IN (SELECT id FROM u)",
            "SELECT * FROM t WHERE EXISTS (SELECT 1 FROM u)",
            "SELECT * FROM t, u",
            "SELECT * FROM t JOIN u ON t.id = u.id",
            "SELECT * FROM t UNION SELECT * FROM u",
            "SELECT DISTINCT nome FROM t",
            "SELECT count(*) FROM t",
            "SELECT nome FROM t GROUP BY nome",
            "SELECT * FROM t WHERE id = ?",
            "SELECT * FROM t WHERE id = $1",
            "SELECT * FROM t WHERE nome = E'a\\'b'",
            "EXPLAIN ANALYZE SELECT * FROM t",
            "EXPLAIN SELECT * FROM t",
            "TABLE t",
            "VALUES (1)",
            "SHOW search_path",
            "SET search_path = a",
            "COPY t TO STDOUT",
            "UPDATE t SET a = 1",
            "DECLARE c CURSOR FOR SELECT * FROM t",
            "SELECT * FROM t WHERE nome = 'non chiusa",
            "SELECT * FROM t WHERE nome = $$x$$",
    })
    void tuttoIlRestoResta(String sql) {
        assertFalse(PlainRead.matches(sql, 200), sql);
    }

    @Test
    void diceLaTabellaELeColonneDaControllareNelCatalogo() {
        PlainRead.Target target = PlainRead
                .target("SELECT t.H, \"T\".\"Nome\" FROM Public.\"T\" WHERE t.id > 1 ORDER BY a.b, c", 200)
                .orElseThrow();
        assertEquals("Public.\"T\"", target.table());
        assertEquals(List.of("h", "Nome", "id", "b"), target.columns());
        assertEquals(new PlainRead.Target("t", List.of()), PlainRead.target("SELECT * FROM t", 200).orElseThrow());
        assertTrue(PlainRead.target("SELECT ABS(id) FROM t", 200).isEmpty());
    }
}
