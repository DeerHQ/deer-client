package deer.client.sqltools.rewrite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import org.junit.jupiter.api.Test;

class QueryRewritesTest {

    private static String rewritten(String sql) {
        List<Rewrite> found = QueryRewrites.propose(sql, SqlFlavor.POSTGRESQL);
        assertEquals(1, found.size(), sql);
        assertEquals(Rewrite.Kind.NOT_IN_TO_NOT_EXISTS, found.getFirst().kind());
        return found.getFirst().apply(sql);
    }

    private static void nothing(String sql) {
        assertTrue(QueryRewrites.propose(sql, SqlFlavor.POSTGRESQL).isEmpty(), sql);
    }

    @Test
    void notInConUnaSottoqueryDiventaNotExists() {
        assertEquals("SELECT * FROM clienti c WHERE NOT EXISTS (SELECT 1 FROM ordini o WHERE o.cliente_id = c.id)",
                rewritten("SELECT * FROM clienti c WHERE c.id NOT IN (SELECT o.cliente_id FROM ordini o)"));
    }

    @Test
    void ilFiltroDellaSottoqueryRestaTraParentesi() {
        assertEquals("SELECT * FROM clienti c WHERE c.attivo AND NOT EXISTS (SELECT 1 FROM ordini o "
                + "WHERE (o.importo > 10 OR o.stato = 'x') AND o.cliente_id = c.id) ORDER BY 1",
                rewritten("SELECT * FROM clienti c WHERE c.attivo AND c.id NOT IN (SELECT o.cliente_id FROM ordini o "
                        + "WHERE o.importo > 10 OR o.stato = 'x') ORDER BY 1"));
    }

    @Test
    void leColonneSenzaTabellaPrendonoQuellaDelLoroFrom() {
        assertEquals("select * from clienti where not_used = 1 and NOT EXISTS (SELECT 1 FROM public.ordini "
                + "WHERE public.ordini.cliente_id = clienti.id)",
                rewritten("select * from clienti where not_used = 1 and id not in (select distinct cliente_id "
                        + "from public.ordini)"));
        assertEquals("DELETE FROM clienti AS c WHERE NOT EXISTS (SELECT 1 FROM ordini AS o WHERE o.cliente_id = c.id)",
                rewritten("DELETE FROM clienti AS c WHERE id NOT IN (SELECT cliente_id FROM ordini AS o)"));
    }

    @Test
    void unElencoDiValoriNonSiTocca() {
        nothing("SELECT * FROM clienti WHERE id NOT IN (1, 2, 3)");
        nothing("SELECT * FROM clienti WHERE nome = 'x NOT IN (SELECT y FROM z)'");
    }

    @Test
    void unaSottoqueryNonSempliceNonSiTocca() {
        nothing("SELECT * FROM clienti c WHERE c.id NOT IN (SELECT o.cliente_id FROM ordini o GROUP BY 1)");
        nothing("SELECT * FROM clienti c WHERE c.id NOT IN (SELECT o.cliente_id FROM ordini o LIMIT 5)");
        nothing("SELECT * FROM clienti c WHERE c.id NOT IN (SELECT max(o.cliente_id) FROM ordini o)");
        nothing("SELECT * FROM clienti c WHERE c.id NOT IN (SELECT a FROM x UNION SELECT b FROM y)");
        nothing("SELECT * FROM clienti c WHERE c.id + 1 NOT IN (SELECT o.cliente_id FROM ordini o)");
        nothing("SELECT * FROM clienti c WHERE lower(c.nome) NOT IN (SELECT o.nome FROM ordini o)");
    }

    @Test
    void senzaSapereDiCheTabellaSonoLeColonneNonSiPropone() {
        // Due tabelle fuori: «id» potrebbe essere dell'una o dell'altra.
        nothing("SELECT * FROM clienti c JOIN sedi s ON s.cliente_id = c.id WHERE id NOT IN "
                + "(SELECT o.cliente_id FROM ordini o)");
        // Due tabelle dentro, colonna senza tabella.
        nothing("SELECT * FROM clienti c WHERE c.id NOT IN (SELECT cliente_id FROM ordini o, righe r)");
        // La stessa tabella fuori e dentro senza alias: «clienti.id» dentro indicherebbe quella interna.
        nothing("SELECT * FROM clienti WHERE id NOT IN (SELECT capo_id FROM clienti)");
        nothing("SELECT * FROM clienti WHERE clienti.id NOT IN (SELECT capo_id FROM clienti)");
    }

    @Test
    void piuDiUnaNellaStessaQuery() {
        String sql = "SELECT * FROM a WHERE a.x NOT IN (SELECT b.x FROM b) AND a.y NOT IN (SELECT c.y FROM c)";
        List<Rewrite> found = QueryRewrites.propose(sql, SqlFlavor.STANDARD);
        assertEquals(2, found.size());
        assertEquals("SELECT * FROM a WHERE a.x NOT IN (SELECT b.x FROM b) AND "
                + "NOT EXISTS (SELECT 1 FROM c WHERE c.y = a.y)", found.get(1).apply(sql));
    }

    private static String of(Rewrite.Kind kind, String sql) {
        return QueryRewrites.propose(sql, SqlFlavor.POSTGRESQL).stream().filter(w -> w.kind() == kind).findFirst()
                .orElseThrow(() -> new AssertionError(kind + ": " + sql)).apply(sql);
    }

    @Test
    void inDiventaExistsEJoin() {
        String sql = "SELECT c.nome FROM clienti c WHERE c.attivo AND c.id IN (SELECT o.cliente_id FROM ordini o)";
        assertEquals("SELECT c.nome FROM clienti c WHERE c.attivo AND EXISTS (SELECT 1 FROM ordini o "
                + "WHERE o.cliente_id = c.id)", of(Rewrite.Kind.IN_TO_EXISTS, sql));
        assertEquals("SELECT c.nome FROM clienti c JOIN (SELECT DISTINCT o.cliente_id AS dc_key FROM ordini o) "
                + "dc_in ON dc_in.dc_key = c.id WHERE c.attivo", of(Rewrite.Kind.IN_TO_JOIN, sql));
        nothing("SELECT * FROM a WHERE NOT (a.x IN (SELECT b.x FROM b))");
        nothing("SELECT * FROM a WHERE a.x IN (SELECT b.x FROM b) IS FALSE");
    }

    @Test
    void existsConUnSoloLegameDiventaIn() {
        assertEquals("SELECT * FROM clienti c WHERE c.id IN (SELECT o.cliente_id FROM ordini o WHERE o.totale > 5)",
                of(Rewrite.Kind.EXISTS_TO_IN, "SELECT * FROM clienti c WHERE EXISTS (SELECT 1 FROM ordini o "
                        + "WHERE o.cliente_id = c.id AND o.totale > 5)"));
        // Un aggregato restituisce sempre una riga, e una colonna senza tabella può essere di fuori.
        nothing("SELECT * FROM c WHERE EXISTS (SELECT count(*) FROM o WHERE o.x = c.id)");
        nothing("SELECT * FROM c WHERE EXISTS (SELECT 1 FROM o WHERE o.x = c.id AND attivo = 1)");
    }

    @Test
    void orDiventaUnionAllSenzaRipetereRighe() {
        assertEquals("SELECT x FROM t WHERE a = 1\nUNION ALL\nSELECT x FROM t WHERE (b = 2) AND "
                + "CASE WHEN a = 1 THEN 1 ELSE 0 END = 0",
                of(Rewrite.Kind.OR_TO_UNION_ALL, "SELECT x FROM t WHERE a = 1 OR b = 2"));
        nothing("SELECT count(*) FROM t WHERE a = 1 OR b = 2");
        nothing("SELECT x FROM t WHERE a = 1 OR b = 2 ORDER BY 1");
        nothing("SELECT DISTINCT x FROM t WHERE a = 1 OR b = 2");
    }
}
