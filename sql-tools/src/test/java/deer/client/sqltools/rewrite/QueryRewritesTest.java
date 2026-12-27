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
}
