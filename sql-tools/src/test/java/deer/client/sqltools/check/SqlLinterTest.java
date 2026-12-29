package deer.client.sqltools.check;

import static org.junit.jupiter.api.Assertions.assertEquals;

import deer.client.sql.SqlFlavor;
import deer.client.sqltools.check.SqlLinter.Rule;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SqlLinterTest {
    private final FakeCatalog catalog = new FakeCatalog()
            .table(null, "clienti", "id", "nome", "citta")
            .table(null, "ordini", "id", "cliente_id", "importo")
            .notNull("clienti", "id", "nome")
            .notNull("ordini", "id")
            .indexed("clienti", "id", "nome");

    private List<Diagnostic> lint(String sql) {
        return lint(sql, EnumSet.allOf(Rule.class), SqlFlavor.POSTGRESQL);
    }

    private List<Diagnostic> lint(String sql, Set<Rule> rules, SqlFlavor flavor) {
        return new SqlLinter(rules, catalog).lint(sql, flavor);
    }

    private static String rules(List<Diagnostic> d) {
        return String.join(",", d.stream().map(Diagnostic::rule).toList());
    }

    @Test
    void unaQueryPulitaNonHaAvvisi() {
        assertEquals("", rules(lint("SELECT c.nome FROM clienti c JOIN ordini o ON o.cliente_id = c.id "
                + "WHERE c.citta IS NULL ORDER BY c.nome")));
    }

    @Test
    void selectAsteriscoSegnalaMaNonInCountNeInExists() {
        String sql = "SELECT * FROM clienti";
        List<Diagnostic> d = lint(sql);
        assertEquals("select-star", rules(d));
        assertEquals("*", sql.substring(d.getFirst().start(), d.getFirst().end()));
        assertEquals("select-star", rules(lint("SELECT c.* FROM clienti c")));
        assertEquals("", rules(lint("SELECT count(*), 2 * 3 FROM clienti")));
        assertEquals("", rules(lint("SELECT nome FROM clienti c WHERE EXISTS (SELECT * FROM ordini o "
                + "WHERE o.cliente_id = c.id)")));
    }

    @Test
    void updateEDeleteSenzaWhere() {
        assertEquals("missing-where", rules(lint("UPDATE clienti SET citta = 'X'")));
        assertEquals("missing-where", rules(lint("DELETE FROM ordini")));
        assertEquals("", rules(lint("DELETE FROM ordini WHERE id = 1")));
        assertEquals("", rules(lint("UPDATE clienti SET citta = (SELECT max(citta) FROM clienti WHERE id = 2) "
                + "WHERE id = 1")));
        assertEquals("", rules(lint("SELECT nome FROM clienti WHERE id = 1 FOR UPDATE")));
    }

    @Test
    void updateEDeleteSenzaWhereDentroLeCte() {
        String sql = """
                WITH rimossi(id) AS NOT MATERIALIZED (DELETE FROM ordini RETURNING id),
                     aggiornati AS (UPDATE clienti SET citta = 'X' RETURNING id),
                     filtrati AS (DELETE FROM clienti WHERE id = 1 RETURNING id)
                SELECT id FROM rimossi WHERE id = 2;
                """;
        var diagnostics = lint(sql);
        assertEquals("missing-where,missing-where", rules(diagnostics));
        assertEquals(List.of("DELETE FROM ordini", "UPDATE clienti"),
                diagnostics.stream().map(d -> sql.substring(d.start(), d.end())).toList());
    }

    @Test
    void updateSenzaWhereDentroUnBloccoProcedurale() {
        String sql = "BEGIN\n  UPDATE clienti SET citta = 'X';\n  DELETE FROM ordini WHERE id = 1;\nEND;\n/";
        assertEquals("missing-where", rules(lint(sql, EnumSet.allOf(Rule.class), SqlFlavor.ORACLE)));
    }

    @Test
    void joinSenzaCondizione() {
        assertEquals("join-without-condition", rules(lint("SELECT c.nome FROM clienti c JOIN ordini o WHERE o.id = 1")));
        assertEquals("", rules(lint("SELECT c.nome FROM clienti c CROSS JOIN ordini o")));
        assertEquals("", rules(lint("SELECT c.nome FROM clienti c NATURAL JOIN ordini o")));
        assertEquals("", rules(lint("SELECT c.nome FROM clienti c JOIN ordini o USING (id)")));
    }

    @Test
    void naturalJoinNonHaBisognoDiUnaCondizione() {
        for (String type : List.of("", "INNER ", "LEFT ", "LEFT OUTER ", "RIGHT OUTER ", "FULL OUTER ")) {
            assertEquals(List.of(), lint("SELECT a.id FROM a NATURAL " + type + "JOIN b"), type);
        }
        assertEquals(1, lint("SELECT a.id FROM a LEFT OUTER JOIN b").size());
        assertEquals(1, lint("SELECT a.id FROM a NATURAL LEFT OUTER JOIN b LEFT OUTER JOIN c").size());
    }

    @Test
    void notInConSottoquerySuColonnaCheAccettaNull() {
        assertEquals("not-in-nullable", rules(lint(
                "SELECT nome FROM clienti WHERE id NOT IN (SELECT cliente_id FROM ordini)")));
        assertEquals("", rules(lint("SELECT nome FROM clienti WHERE id NOT IN (SELECT id FROM ordini)")));
        assertEquals("", rules(lint("SELECT nome FROM clienti WHERE id NOT IN (1, 2)")));
    }

    @Test
    void ugualeANullMaNonNellAssegnazione() {
        List<Diagnostic> d = lint("SELECT nome FROM clienti WHERE citta = NULL OR nome <> NULL");
        assertEquals("equals-null,equals-null", rules(d));
        assertEquals("IS NULL", d.get(0).args().getFirst());
        assertEquals("IS NOT NULL", d.get(1).args().getFirst());
        assertEquals("", rules(lint("UPDATE clienti SET citta = NULL WHERE id = 1")));
        assertEquals("equals-null", rules(lint("UPDATE clienti SET citta = NULL WHERE nome = NULL")));
    }

    @Test
    void likeConPercentualeInizialeSuColonnaConIndice() {
        List<Diagnostic> d = lint("SELECT id FROM clienti c WHERE c.nome LIKE '%ada' AND citta LIKE '%x'");
        assertEquals("leading-wildcard", rules(d));
        assertEquals(Diagnostic.Severity.INFO, d.getFirst().severity());
        assertEquals("", rules(lint("SELECT id FROM clienti WHERE nome LIKE 'ada%'")));
    }

    @Test
    void joinImplicitoConLeVirgole() {
        List<Diagnostic> senza = lint("SELECT c.nome FROM clienti c, ordini o");
        assertEquals("implicit-join", rules(senza));
        assertEquals(Diagnostic.Severity.WARNING, senza.getFirst().severity());
        List<Diagnostic> con = lint("SELECT c.nome FROM clienti c, ordini o WHERE o.cliente_id = c.id");
        assertEquals(Diagnostic.Severity.INFO, con.getFirst().severity());
        assertEquals("", rules(lint("SELECT nome, citta FROM clienti")));
    }

    @Test
    void orderByPerPosizione() {
        assertEquals("order-by-ordinal,order-by-ordinal", rules(lint("SELECT nome, citta FROM clienti ORDER BY 2, 1 DESC")));
        assertEquals("", rules(lint("SELECT nome FROM clienti ORDER BY nome LIMIT 10")));
    }

    @Test
    void orderByConUnaCostanteNonEUnaPosizione() {
        for (String sql : List.of("SELECT 1 AS id ORDER BY 1.5", "SELECT row_number() OVER (ORDER BY 1)",
                "SELECT row_number() OVER (PARTITION BY a ORDER BY 1) FROM t",
                "SELECT string_agg(a, ',' ORDER BY 1) FROM t", "SELECT rank() OVER w FROM t WINDOW w AS (ORDER BY 1)")) {
            assertEquals(List.of(), lint(sql), sql);
        }
        for (String sql : List.of("SELECT a FROM (SELECT a FROM t ORDER BY 1) x",
                "SELECT a FROM ((SELECT a FROM t) UNION (SELECT a FROM u) ORDER BY 1) x",
                "SELECT row_number() OVER (ORDER BY 1) FROM t ORDER BY 1")) {
            assertEquals(1, lint(sql).size(), sql);
        }
    }

    @Test
    void ogniRegolaSiSpegne() {
        assertEquals("", rules(lint("SELECT * FROM clienti", EnumSet.complementOf(EnumSet.of(Rule.SELECT_STAR)),
                SqlFlavor.POSTGRESQL)));
        assertEquals("", rules(lint("SELECT * FROM clienti c, ordini o", Set.of(), SqlFlavor.POSTGRESQL)));
    }

    @Test
    void ilCommentoLintIgnoreSpegneLaRegolaPerLIstruzione() {
        String sql = "-- lint:ignore select-star\nSELECT * FROM clienti;\nSELECT * FROM ordini;\n"
                + "DELETE FROM ordini /* lint:ignore missing-where, select-star */;\n"
                + "SELECT * FROM clienti c, ordini o -- lint:ignore all\n";
        List<Diagnostic> d = lint(sql);
        assertEquals("select-star", rules(d));
        assertEquals(sql.indexOf("SELECT * FROM ordini") + 7, d.getFirst().start());
    }

    @Test
    void leRigheDeiComandiDelClientNonSonoSql() {
        assertEquals("", rules(lint("@set x = NULL\nSELECT nome FROM clienti WHERE id = ${x}")));
    }

    @Test
    void leRegoleSiTrovanoPerNome() {
        assertEquals(Rule.EQUALS_NULL, Rule.byId("Equals-Null").orElseThrow());
        assertEquals(true, Rule.byId("boh").isEmpty());
    }
}
