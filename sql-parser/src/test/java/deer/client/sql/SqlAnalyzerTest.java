package deer.client.sql;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.CompletionContext.Kind;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.Test;

class SqlAnalyzerTest {
    /** Analizza il testo nel punto segnato da {@code |}. */
    static SqlAnalysis at(SqlFlavor flavor, String marked) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return SqlAnalyzer.forFlavor(flavor).analyze(text, caret);
    }

    static CompletionContext context(SqlFlavor flavor, String marked) {
        return at(flavor, marked).completion();
    }

    /** I nomi visibili della prima sorgente non vuota. */
    static List<String> innermost(CompletionContext c) {
        return c.scopes().stream().filter(s -> !s.isEmpty()).findFirst().orElse(List.of()).stream()
                .map(TableReference::visibleName).toList();
    }

    static String corpus(String name) throws IOException {
        try (InputStream in = SqlAnalyzerTest.class.getResourceAsStream("corpus/" + name + ".sql")) {
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    /** Ogni istruzione del corpus si analizza senza errori di sintassi. */
    static void corpusSenzaErrori(SqlFlavor flavor, String name, int atLeast) throws IOException {
        String text = corpus(name);
        List<SqlStatement> statements = new SqlScriptSplitter(flavor).split(text);
        assertTrue(statements.size() >= atLeast, "istruzioni: " + statements.size());
        for (SqlStatement s : statements) {
            SqlAnalysis a = SqlAnalyzer.forFlavor(flavor).analyze(text, s.start());
            assertEquals(List.of(), a.errors(), s.text());
            assertFalse(a.statement().text().isEmpty(), s.text());
        }
    }

    // --- Scelta dell'analizzatore ---------------------------------------------------------------

    @Test
    void iDialettiConGrammaticaHannoLAnalisiCompleta() {
        assertTrue(SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL).hasGrammar());
        assertTrue(SqlAnalyzer.forFlavor(SqlFlavor.ORACLE).hasGrammar());
        assertTrue(SqlAnalyzer.forFlavor(SqlFlavor.SQLITE).hasGrammar());
        assertFalse(SqlAnalyzer.forFlavor(SqlFlavor.MYSQL).hasGrammar());
        assertFalse(SqlAnalyzer.forFlavor(SqlFlavor.STANDARD).hasGrammar());
    }

    @Test
    void senzaGrammaticaRestaIlLexerELaDecisioneAlChiamante() {
        SqlAnalysis a = at(SqlFlavor.MYSQL, "select 1; delete from t|");
        assertEquals("delete from t", a.statement().text());
        assertEquals(StatementKind.DESTRUCTIVE, a.kind());
        assertEquals(Kind.UNKNOWN, a.completion().kind());
    }

    // --- Istruzione, tipo e tabelle -----------------------------------------------------------

    @Test
    void trovaLIstruzioneSottoIlCursoreEIlSuoTipo() {
        SqlAnalysis a = at(SqlFlavor.POSTGRESQL, "select 1;\nupdate ordini set totale = 0 where id = |1;\nselect 2");
        assertEquals("update ordini set totale = 0 where id = 1", a.statement().text());
        assertEquals(StatementKind.DML, a.kind());
        assertEquals(StatementKind.DESTRUCTIVE, at(SqlFlavor.POSTGRESQL, "delete from ordini|").kind());
        assertEquals(StatementKind.QUERY, at(SqlFlavor.POSTGRESQL, "with x as (select 1) select * from x|").kind());
        assertEquals(StatementKind.DDL, at(SqlFlavor.SQLITE, "create table t (a int)|").kind());
        assertEquals(StatementKind.DESTRUCTIVE, at(SqlFlavor.ORACLE, "alter table t drop column a|").kind());
    }

    @Test
    void elencaLeTabelleConAliasCteETabelleDerivate() {
        SqlAnalysis a = at(SqlFlavor.POSTGRESQL, """
                with recenti as (select id, totale from ordini)
                select |* from recenti r join vendite.clienti as c on c.id = r.id,
                  (select x.* from extra x) d""");
        List<TableReference> t = a.tables();
        assertTrue(t.stream().anyMatch(r -> r.name().equals("ordini") && r.kind() == TableReference.Kind.TABLE));
        TableReference recenti = t.stream().filter(r -> "r".equals(r.alias())).findFirst().orElseThrow();
        assertEquals(TableReference.Kind.CTE, recenti.kind());
        assertEquals(List.of("id", "totale"), recenti.columns());
        TableReference clienti = t.stream().filter(r -> "c".equals(r.alias())).findFirst().orElseThrow();
        assertEquals("vendite", clienti.schema());
        assertEquals("clienti", clienti.name());
        TableReference d = t.stream().filter(r -> "d".equals(r.alias())).findFirst().orElseThrow();
        assertEquals(TableReference.Kind.DERIVED, d.kind());
        assertEquals("extra", d.expands().getFirst().name());
    }

    @Test
    void lePosizioniDelleTabelleSonoNelloScript() {
        String text = "select 1;\nselect * from ordini o";
        SqlAnalysis a = SqlAnalyzer.forFlavor(SqlFlavor.POSTGRESQL).analyze(text, text.indexOf('*'));
        TableReference o = a.tables().getFirst();
        assertEquals("ordini o", text.substring(o.start(), o.end()));
    }

    // --- Contesto al cursore, comune ------------------------------------------------------------

    @Test
    void dopoFromEJoinSiAspettaUnaTabella() {
        for (SqlFlavor f : List.of(SqlFlavor.POSTGRESQL, SqlFlavor.ORACLE, SqlFlavor.SQLITE)) {
            assertEquals(Kind.TABLE, context(f, "select * from |").kind(), f.name());
            assertEquals(Kind.TABLE, context(f, "select * from a join |").kind(), f.name());
            assertEquals(Kind.TABLE, context(f, "update |").kind(), f.name());
            assertEquals(Kind.TABLE, context(f, "insert into |").kind(), f.name());
            assertEquals(Kind.TABLE, context(f, "delete from |").kind(), f.name());
        }
    }

    @Test
    void dopoUnoSchemaSiAspettaUnaSuaTabella() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL, "select * from vendite.fa|");
        assertEquals(Kind.TABLE, c.kind());
        assertEquals(List.of("vendite"), c.qualifier());
    }

    @Test
    void dopoUnAliasSiAspettaUnaSuaColonna() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL, "select o.| from ordini o");
        assertEquals(Kind.COLUMN, c.kind());
        assertEquals(List.of("o"), c.qualifier());
        assertEquals(List.of("o"), innermost(c));
    }

    @Test
    void nelleClausoleSiAspettaUnaColonnaDelleTabelleDellaQuery() {
        assertEquals(Kind.COLUMN, context(SqlFlavor.POSTGRESQL, "select * from ordini where |").kind());
        assertEquals(Kind.COLUMN, context(SqlFlavor.POSTGRESQL, "select * from ordini order by |").kind());
        assertEquals(List.of("ordini"), innermost(context(SqlFlavor.POSTGRESQL, "select * from ordini order by |")));
        assertEquals(List.of("clienti"), innermost(context(SqlFlavor.POSTGRESQL, "update clienti set n|")));
        assertEquals(List.of("clienti"), innermost(context(SqlFlavor.POSTGRESQL, "insert into clienti (|")));
        assertEquals(List.of("t"), innermost(context(SqlFlavor.SQLITE, "create index i on t (|")));
    }

    @Test
    void dopoUnNomeDiTabellaSiAspettanoLeParoleChiaveGiuste() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL, "select * from ordini gr|");
        assertEquals(Kind.KEYWORD, c.kind());
        assertTrue(c.keywords().containsAll(List.of("GROUP", "WHERE", "JOIN", "ORDER", "LIMIT")), c.keywords().toString());
        assertFalse(c.keywords().contains("SELECT"), c.keywords().toString());
        assertFalse(c.keywords().contains("VALUES"), c.keywords().toString());
    }

    @Test
    void allInizioEDopoUnTerminatoreSiComincia() {
        assertEquals(Kind.START, context(SqlFlavor.POSTGRESQL, "|").kind());
        assertEquals(Kind.START, context(SqlFlavor.POSTGRESQL, "select 1;\n|").kind());
        assertTrue(context(SqlFlavor.POSTGRESQL, "|").keywords().contains("SELECT"));
    }

    @Test
    void unNomeNuovoNonSiCompleta() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL, "create table |");
        assertEquals(Kind.NEW_NAME, c.kind());
        assertEquals(List.of("IF"), c.keywords());
    }

    @Test
    void dentroStringheECommentiNonSiPropone() {
        assertEquals(Kind.NONE, context(SqlFlavor.POSTGRESQL, "select 'ab|c' from t").kind());
        assertEquals(Kind.NONE, context(SqlFlavor.POSTGRESQL, "select 1 -- from |").kind());
        assertEquals(Kind.NONE, context(SqlFlavor.POSTGRESQL, "select $$ from |$$").kind());
        assertEquals(Kind.NONE, context(SqlFlavor.ORACLE, "select q'[ from |]' from dual").kind());
        assertEquals(Kind.NONE, context(SqlFlavor.POSTGRESQL, "select 12|").kind());
    }

    @Test
    void sottoqueryAnnidateVedonoPrimaLeProprieSorgenti() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL,
                "select * from ordini x where x.id in (select x.| from clienti x)");
        assertEquals("clienti", c.scopes().getFirst().getFirst().name());
        assertEquals("ordini", c.scopes().get(1).getFirst().name());
    }

    @Test
    void leTabelleDopoIlCursoreContanoSoloNellaLoroQuery() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL, "select |, (select max(totale) from ordini) from clienti");
        assertEquals(Kind.COLUMN, c.kind());
        assertEquals(List.of("clienti"), innermost(c));
    }

    @Test
    void leCteSiPossonoNominareEDannoLeLoroColonne() {
        CompletionContext c = context(SqlFlavor.POSTGRESQL, "with recenti as (select id, totale from ordini) select * from |");
        assertEquals(Kind.TABLE, c.kind());
        assertEquals("recenti", c.ctes().getFirst().name());
        c = context(SqlFlavor.POSTGRESQL, "with recenti (a, b) as (select id, totale from ordini) select r.| from recenti r");
        assertEquals(List.of("a", "b"), c.scopes().getFirst().getFirst().columns());
    }

    // --- Un dialetto alla volta -------------------------------------------------------------------

    @Test
    void ilCorpusDelDialettoConDollariSiAnalizzaSenzaErrori() throws IOException {
        corpusSenzaErrori(SqlFlavor.POSTGRESQL, "postgresql", 25);
    }

    @Test
    void ilCorpusDelDialettoConBlocchiSiAnalizzaSenzaErrori() throws IOException {
        corpusSenzaErrori(SqlFlavor.ORACLE, "oracle", 20);
    }

    @Test
    void ilCorpusDelDialettoConQuadreSiAnalizzaSenzaErrori() throws IOException {
        corpusSenzaErrori(SqlFlavor.SQLITE, "sqlite", 20);
    }

    @Test
    void conIDollariCastReturningEOnConflict() {
        SqlFlavor pg = SqlFlavor.POSTGRESQL;
        assertEquals(List.of("t"), innermost(context(pg, "select a::text, b::numeric(10, 2)[] from t where |")));
        assertEquals(List.of("t"), innermost(context(pg, "insert into t (a) values (1) returning |")));
        assertEquals(List.of("t"), innermost(context(pg, "insert into t (a) values (1) on conflict (|")));
        assertEquals(Kind.COLUMN, context(pg, "select * from t where a ilike '%x' and |").kind());
        assertEquals(Kind.COLUMN, context(pg, "select array[1, 2], a[1], | from t").kind());
        assertEquals(Kind.COLUMN, context(pg, "do $$ begin end $$; select | from t").kind());
    }

    @Test
    void conBlocchiProceduraliConnectByEJoinEsterni() {
        SqlFlavor ora = SqlFlavor.ORACLE;
        String block = """
                DECLARE
                    v NUMBER;
                BEGIN
                    IF EXISTS (SELECT 1 FROM ordini o WHERE o.totale > 0) THEN
                        DELETE FROM clienti WHERE |
                    END IF;
                END;
                /
                SELECT * FROM altro;
                """;
        SqlAnalysis a = at(ora, block);
        assertEquals(Kind.COLUMN, a.completion().kind());
        assertEquals(List.of("clienti"), innermost(a.completion()));
        assertTrue(a.statement().text().startsWith("DECLARE"));
        assertEquals(List.of("emp"), innermost(context(ora, "select * from emp start with mgr is null connect by prior |")));
        assertEquals(Kind.COLUMN, context(ora, "select * from a, b where a.id = b.|(+)").kind());
        assertEquals(List.of("ordini"), innermost(context(ora, """
                CREATE OR REPLACE PACKAGE BODY p AS
                    PROCEDURE chiudi (p_id IN NUMBER) IS
                    BEGIN
                        UPDATE ordini SET stato = 'chiuso' WHERE |
                    END chiudi;
                END p;
                /""")));
        CompletionContext keywords = context(ora, "BEGIN\n  NULL;\n|");
        assertTrue(keywords.keywords().containsAll(List.of("END", "IF", "EXCEPTION")), keywords.keywords().toString());
    }

    @Test
    void conQuadreApiciInversiUpsertEPragma() {
        SqlFlavor lite = SqlFlavor.SQLITE;
        CompletionContext c = context(lite, "select [o].| from [ordini] as [o]");
        assertEquals(Kind.COLUMN, c.kind());
        assertEquals(List.of("o"), c.qualifier());
        assertEquals("ordini", c.scopes().getFirst().getFirst().name());
        assertEquals(List.of("n"), innermost(context(lite, "select `n`.| from `note` `n`")));
        assertEquals(List.of("t"),
                innermost(context(lite, "insert into t (a) values (1) on conflict (a) do update set |")));
        assertEquals(Kind.TABLE, context(lite, "insert or replace into |").kind());
        assertEquals(Kind.TABLE, context(lite, "replace into |").kind());
        assertTrue(context(lite, "select * from t where a |").keywords().contains("GLOB"));
        assertEquals(StatementKind.OTHER, at(lite, "pragma foreign_keys = on|").kind());
    }

    @Test
    void nessunaPosizioneDelCursoreFaFallireLAnalisi() throws IOException {
        for (String[] d : new String[][] {{"postgresql"}, {"oracle"}, {"sqlite"}}) {
            SqlFlavor flavor = switch (d[0]) {
                case "postgresql" -> SqlFlavor.POSTGRESQL;
                case "oracle" -> SqlFlavor.ORACLE;
                default -> SqlFlavor.SQLITE;
            };
            String text = corpus(d[0]);
            SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(flavor);
            for (int caret = 0; caret <= text.length(); caret++) {
                analyzer.analyze(text, caret);
                // Anche il testo troncato al cursore, come mentre si scrive.
                analyzer.analyze(text.substring(0, caret), caret);
            }
        }
    }

    // --- Prestazioni --------------------------------------------------------------------------------

    @Test
    void suUnoScriptDiCinquemilaRigheSiAnalizzaSoloLIstruzioneCorrente() throws IOException {
        misura(SqlFlavor.POSTGRESQL, "postgresql", "select o.id from ordini o where o.");
        misura(SqlFlavor.ORACLE, "oracle", "BEGIN\n  UPDATE ordini o SET o.stato = 1 WHERE o.");
        misura(SqlFlavor.SQLITE, "sqlite", "select o.id from [ordini] o where o.");
    }

    private static void misura(SqlFlavor flavor, String corpus, String tail) throws IOException {
        String block = corpus(corpus);
        StringBuilder sb = new StringBuilder();
        while (sb.toString().lines().count() < 5000) {
            sb.append(block).append('\n');
        }
        String script = sb + tail;
        long lines = script.lines().count();
        SqlAnalyzer analyzer = SqlAnalyzer.forFlavor(flavor);
        for (int i = 0; i < 20; i++) {
            analyzer.analyze(script, script.length());
        }
        int runs = 50;
        long t0 = System.nanoTime();
        CompletionContext c = null;
        for (int i = 0; i < runs; i++) {
            c = analyzer.analyze(script, script.length()).completion();
        }
        double ms = (System.nanoTime() - t0) / 1e6 / runs;
        System.out.printf("analisi di uno script di %d righe (%s): %.2f ms per tasto%n", lines, flavor.name(), ms);
        assertEquals(Kind.COLUMN, c.kind());
        assertEquals(List.of("o"), c.qualifier());
        assertTrue(ms < 250, "troppo lento: " + ms + " ms");
    }
}
