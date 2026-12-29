package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * I casi in cui il contesto dato dalla grammatica del dialetto corregge le
 * regole sui token. Ogni test mostra anche che cosa proponevano le regole,
 * con un dialetto senza grammatica.
 */
class SqlCompleterGrammarTest {
    private static final TableRef ORDINI = new TableRef("public", "ordini", TableRef.Kind.TABLE);
    private static final TableRef CLIENTI = new TableRef("public", "clienti", TableRef.Kind.TABLE);

    private static final CatalogView CATALOG = new CatalogView() {
        @Override
        public List<String> schemas() {
            return List.of("public");
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            return List.of(ORDINI, CLIENTI);
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return Map.of(
                    "ordini", List.of(new ColumnRef("id", "integer"), new ColumnRef("cliente_id", "integer"),
                            new ColumnRef("totale", "numeric")),
                    "clienti", List.of(new ColumnRef("id", "integer"), new ColumnRef("nome", "text")))
                    .getOrDefault(table.name(), List.of());
        }
    };

    private final SqlCompleter completer = new SqlCompleter();

    private List<String> labels(String marked, SqlFlavor flavor) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return completer.complete(text, caret, flavor, CATALOG).stream().map(Completion::label).toList();
    }

    private List<String> columns(String marked, SqlFlavor flavor) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return completer.complete(text, caret, flavor, CATALOG).stream()
                .filter(c -> c.kind() == Completion.Kind.COLUMN).map(Completion::label).toList();
    }

    @Test
    void inUnaSottoqueryLAliasInternoNascondeQuelloEsterno() {
        String text = "select * from ordini x where x.id in (select x.| from clienti x)";
        assertEquals(List.of("id", "nome"), labels(text, SqlFlavor.POSTGRESQL));
        assertEquals(List.of("cliente_id", "id", "totale"), labels(text, SqlFlavor.STANDARD));
    }

    @Test
    void leTabelleDiUnaSottoqueryDopoIlCursoreNonEntranoNellaQueryEsterna() {
        String text = "select |, (select max(totale) from ordini) from clienti";
        assertFalse(columns(text, SqlFlavor.POSTGRESQL).contains("totale"));
        assertEquals(List.of("id", "nome"), columns(text, SqlFlavor.POSTGRESQL));
        assertTrue(columns(text, SqlFlavor.STANDARD).contains("totale"));
    }

    @Test
    void unAliasDefinitoDopoIlCursoreSuUnaTabellaDerivataDaLeSueColonne() {
        String text = "select s.| from (select id, totale as somma from ordini) s";
        assertEquals(List.of("id", "somma"), labels(text, SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), labels(text, SqlFlavor.STANDARD));
    }

    @Test
    void leCteSiPropongonoComeTabelleEDannoLeLoroColonne() {
        String from = "with recenti as (select id, totale from ordini) select * from rec|";
        assertEquals(List.of("recenti"), labels(from, SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), labels(from, SqlFlavor.STANDARD));
        String alias = "with recenti as (select o.* from ordini o) select r.| from recenti r";
        assertEquals(List.of("cliente_id", "id", "totale"), labels(alias, SqlFlavor.SQLITE));
        assertEquals(List.of(), labels(alias, SqlFlavor.MYSQL));
    }

    @Test
    void inUnBloccoProceduraleOgniIstruzioneVedeLeSueTabelle() {
        String text = """
                BEGIN
                  IF EXISTS (SELECT 1 FROM ordini o WHERE o.totale > 0) THEN
                    DELETE FROM clienti WHERE |
                  END IF;
                END;
                /""";
        List<String> grammar = columns(text, SqlFlavor.ORACLE);
        assertEquals(List.of("id", "nome"), grammar);
        assertTrue(columns(text, SqlFlavor.STANDARD).contains("totale"));
    }

    @Test
    void inUnBloccoProceduraleSiPropongonoLeParoleChiaveDelBlocco() {
        String text = "BEGIN\n  UPDATE ordini SET totale = 0;\n  |";
        List<String> labels = labels(text, SqlFlavor.ORACLE);
        assertTrue(labels.containsAll(List.of("END", "IF", "EXCEPTION")), labels.toString());
    }

    @Test
    void leParoleChiaveSonoQuelleCheLaGrammaticaAccetta() {
        List<String> labels = labels("select * from ordini o |", SqlFlavor.POSTGRESQL);
        assertTrue(labels.containsAll(List.of("WHERE", "GROUP BY", "LEFT JOIN")), labels.toString());
        assertFalse(labels.contains("INSERT INTO"), labels.toString());
        assertTrue(labels("select * from ordini o |", SqlFlavor.STANDARD).contains("INSERT INTO"));
    }

    @Test
    void unaFaccinaNellaStringaNonSpostaIlCompletamentoDellaColonna() {
        for (String word : List.of("x", "😀")) {
            String sql = "SELECT '" + word + "', v.b FROM (SELECT 21 AS buono) v;";
            List<String> labels = new SqlCompleter()
                    .complete(sql, sql.indexOf(" FROM"), SqlFlavor.SQLITE, CatalogView.EMPTY)
                    .stream().map(Completion::label).toList();
            assertEquals(List.of("buono"), labels, sql);
        }
    }
}
