package deer.client.sqltools.builder;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import deer.client.sqltools.builder.QueryModel.Aggregate;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.JoinType;
import deer.client.sqltools.builder.QueryModel.Operator;
import deer.client.sqltools.builder.QueryModel.Order;
import deer.client.sqltools.builder.QueryModel.Table;
import java.util.List;
import org.junit.jupiter.api.Test;

class CostruttoreQueryTest {
    private static final QueryDialect BACKTICK = QueryDialect.of(s -> "`" + s.replace("`", "``") + "`",
            s -> "'" + s.replace("\\", "\\\\").replace("'", "''") + "'",
            (sql, n) -> n <= 0 ? sql : sql + "\nLIMIT " + n);

    private static QueryModel clientiOrdini() {
        return QueryModel.empty()
                .withTable(new Table("c", null, "clienti", List.of("id", "nome", "citta")))
                .withTable(new Table("o", null, "ordini", List.of("id", "cliente_id", "importo")))
                .withJoins(List.of(new Join(JoinType.LEFT, "c", "id", "o", "cliente_id")));
    }

    @Test
    void senzaColonneScritteLaQueryEUnSelectAsterisco() {
        QueryModel m = QueryModel.empty().withTable(new Table("clienti", null, "clienti", List.of()));
        assertEquals("SELECT *\nFROM \"clienti\"", QuerySql.generate(m, QueryDialect.standard()));
    }

    @Test
    void ilJoinEIlGroupByNasconoDalDisegno() {
        QueryModel m = clientiOrdini()
                .withColumns(List.of(Column.of("c", "nome"), new Column("o", "importo", Aggregate.SUM, "totale"),
                        new Column("o", "*", Aggregate.COUNT_ROWS, "ordini")))
                .withConditions(List.of(new Condition("c", "citta", Operator.EQ, "L'Aquila", false),
                        new Condition("o", "importo", Operator.GT, "10", false)))
                .withOrderBy(List.of(new Order("o", "importo", Aggregate.SUM, true)))
                .withLimit(5);
        String sql = QuerySql.generate(m, QueryDialect.standard());
        assertEquals("""
                SELECT
                    c."nome",
                    SUM(o."importo") AS "totale",
                    COUNT(*) AS "ordini"
                FROM "clienti" c
                    LEFT JOIN "ordini" o ON c."id" = o."cliente_id"
                WHERE c."citta" = 'L''Aquila'
                    AND o."importo" > 10
                GROUP BY c."nome"
                ORDER BY SUM(o."importo") DESC
                FETCH FIRST 5 ROWS ONLY""", sql);
    }

    @Test
    void ilDialettoDecideVirgoletteEscapeELimite() {
        QueryModel m = clientiOrdini().withColumns(List.of(Column.of("c", "nome")))
                .withConditions(List.of(new Condition("c", "nome", Operator.LIKE, "a\\'b%", false)))
                .withLimit(10);
        String sql = QuerySql.generate(m, BACKTICK);
        assertTrue(sql.contains("FROM `clienti` c"), sql);
        assertTrue(sql.contains("LEFT JOIN `ordini` o ON c.`id` = o.`cliente_id`"), sql);
        assertTrue(sql.contains("c.`nome` LIKE 'a\\\\''b%'"), sql);
        assertTrue(sql.endsWith("\nLIMIT 10"), sql);
    }

    @Test
    void ilJoinScrittoAlContrarioSiGiraConIlTipo() {
        QueryModel m = QueryModel.empty()
                .withTable(new Table("o", null, "ordini", List.of()))
                .withTable(new Table("c", null, "clienti", List.of()))
                .withJoins(List.of(new Join(JoinType.LEFT, "c", "id", "o", "cliente_id")));
        String sql = QuerySql.generate(m, QueryDialect.standard());
        assertTrue(sql.contains("RIGHT JOIN \"clienti\" c ON c.\"id\" = o.\"cliente_id\""), sql);
    }

    @Test
    void unaTabellaSenzaCollegamentiEntraConCrossJoin() {
        QueryModel m = clientiOrdini().withTable(new Table("p", "s", "prodotti", List.of()));
        assertTrue(QuerySql.generate(m, QueryDialect.standard()).contains("CROSS JOIN \"s\".\"prodotti\" p"));
    }

    @Test
    void inENullSiScrivonoComeOperatoriVeri() {
        QueryModel m = QueryModel.empty().withTable(new Table("t", null, "t", List.of()))
                .withConditions(List.of(new Condition("t", "a", Operator.IN, "1, 'x,y', 'O''Hara'", false),
                        new Condition("t", "b", Operator.IS_NULL, "", false),
                        new Condition("t", "c", Operator.GE, "CURRENT_DATE", true)));
        String sql = QuerySql.generate(m, QueryDialect.standard());
        assertTrue(sql.contains("t.\"a\" IN (1, 'x,y', 'O''Hara')"), sql);
        assertTrue(sql.contains("AND t.\"b\" IS NULL"), sql);
        assertTrue(sql.contains("AND t.\"c\" >= CURRENT_DATE"), sql);
    }

    @Test
    void iCodiciDiTestoConservanoGliZeriAncheNegliElenchi() {
        QueryModel m = QueryModel.empty().withTable(new Table("c", null, "clienti", List.of("cap", "id")))
                .withConditions(List.of(new Condition("c", "cap", Operator.EQ, "00186", false),
                        new Condition("c", "cap", Operator.IN, "00186, 01E3, '01,02', D'Angelo", false),
                        new Condition("c", "id", Operator.GT, "10", false)));
        String sql = QuerySql.generate(m, QueryDialect.standard(), c -> c.column().equals("cap"));
        assertTrue(sql.contains("WHERE c.\"cap\" = '00186'"), sql);
        assertTrue(sql.contains("AND c.\"cap\" IN ('00186', '01E3', '01,02', 'D''Angelo')"), sql);
        assertTrue(sql.contains("AND c.\"id\" > 10"), sql);
    }

    @Test
    void suUnaColonnaDiTestoUnEspressioneRestaSql() {
        QueryModel m = QueryModel.empty().withTable(new Table("c", null, "clienti", List.of("cap")))
                .withConditions(List.of(new Condition("c", "cap", Operator.EQ, "'00186'", true),
                        new Condition("c", "cap", Operator.IN, "SELECT cap FROM sedi", true)));
        String sql = QuerySql.generate(m, QueryDialect.standard(), c -> true);
        assertTrue(sql.contains("WHERE c.\"cap\" = '00186'"), sql);
        assertTrue(sql.contains("AND c.\"cap\" IN (SELECT cap FROM sedi)"), sql);
    }

    @Test
    void gliAliasCheSonoParoleChiaveSiQuotano() {
        QueryModel m = QueryModel.empty().withTable(new Table("order", null, "ordini", List.of()))
                .withColumns(List.of(Column.of("order", "id")));
        assertTrue(QuerySql.generate(m, QueryDialect.standard()).contains("\"order\".\"id\""));
        assertEquals("o2", QueryModel.empty().withTable(new Table("o", null, "ordini", List.of()))
                .freeAlias("ordini"));
        assertEquals("ro", QueryModel.empty().freeAlias("righe_ordine"));
        assertEquals("on2", QueryModel.empty().freeAlias("order_notes"));
        assertEquals("of2", QueryModel.empty().freeAlias("order_files"));
    }

    @Test
    void unaQueryGenerataSiRiapreUgualeNelCostruttore() {
        QueryModel m = clientiOrdini()
                .withColumns(List.of(Column.of("c", "nome"), new Column("o", "importo", Aggregate.SUM, "totale")))
                .withConditions(List.of(new Condition("c", "citta", Operator.NE, "Roma", false),
                        new Condition("o", "importo", Operator.IS_NOT_NULL, "", false)))
                .withOrderBy(List.of(new Order("c", "nome", Aggregate.NONE, false)))
                .withDistinct(true)
                .withLimit(20);
        for (SqlFlavor flavor : List.of(SqlFlavor.STANDARD, SqlFlavor.POSTGRESQL, SqlFlavor.SQLITE)) {
            String sql = QuerySql.generate(m, QueryDialect.of(s -> "\"" + s + "\"",
                    s -> "'" + s.replace("'", "''") + "'", (q, n) -> q + "\nLIMIT " + n));
            QueryParser.Result r = QueryParser.parse(sql, flavor);
            assertTrue(r.model().isPresent(), flavor.name() + ": " + r.problem() + " " + r.detail() + "\n" + sql);
            QueryModel back = r.model().orElseThrow();
            assertEquals(m.columns(), back.columns());
            assertEquals(m.joins(), back.joins());
            assertEquals(m.conditions(), back.conditions());
            assertEquals(m.orderBy(), back.orderBy());
            assertEquals(20, back.limit());
            assertTrue(back.distinct());
            assertEquals(List.of("clienti", "ordini"), back.tables().stream().map(Table::name).toList());
        }
    }

    @Test
    void iLatiDiUnUguaglianzaRestanoComeSonoScritti() {
        for (String join : List.of("INNER JOIN", "LEFT JOIN", "RIGHT JOIN", "FULL OUTER JOIN")) {
            String sql = again("SELECT c.codice FROM clienti c " + join
                    + " ordini o ON o.codice = c.codice AND c.anno = o.anno", SqlFlavor.POSTGRESQL);
            assertTrue(sql.contains(join + " \"ordini\" o ON o.\"codice\" = c.\"codice\" AND c.\"anno\" = o.\"anno\""),
                    sql);
        }
    }

    @Test
    void ilLimiteSiRiconosceNelleTreForme() {
        assertEquals(7, QueryParser.parse("SELECT TOP (7) a FROM t", SqlFlavor.STANDARD).model().orElseThrow()
                .limit());
        assertEquals(8, QueryParser.parse("SELECT a FROM t FETCH FIRST 8 ROWS ONLY", SqlFlavor.STANDARD).model()
                .orElseThrow().limit());
        assertEquals(9, QueryParser.parse("select a from t limit 9;", SqlFlavor.SQLITE).model().orElseThrow()
                .limit());
    }

    @Test
    void leQueryCheIlCostruttoreNonDisegnaSiRifiutanoColMotivo() {
        assertEquals(QueryParser.Problem.SET_OPERATION,
                QueryParser.parse("SELECT a FROM t UNION SELECT b FROM u", SqlFlavor.STANDARD).problem());
        assertEquals(QueryParser.Problem.COMPLEX_CONDITION,
                QueryParser.parse("SELECT t.a FROM t JOIN u ON t.id = u.id OR t.b = u.b", SqlFlavor.STANDARD).problem());
        assertEquals(QueryParser.Problem.SUBQUERY,
                QueryParser.parse("SELECT x.a FROM (SELECT a FROM t) x", SqlFlavor.POSTGRESQL).problem());
        assertEquals(QueryParser.Problem.AMBIGUOUS_COLUMN,
                QueryParser.parse("SELECT a FROM t JOIN u ON t.id = u.id", SqlFlavor.STANDARD).problem());
        assertEquals(QueryParser.Problem.GROUP_BY,
                QueryParser.parse("SELECT a, COUNT(*) FROM t GROUP BY b", SqlFlavor.STANDARD).problem());
        assertEquals(QueryParser.Problem.EXPRESSION,
                QueryParser.parse("SELECT UPPER(a) FROM t", SqlFlavor.STANDARD).problem());
        assertEquals(QueryParser.Problem.NOT_SELECT,
                QueryParser.parse("DELETE FROM t", SqlFlavor.STANDARD).problem());
        assertEquals(QueryParser.Problem.HAVING,
                QueryParser.parse("SELECT a, COUNT(*) FROM t GROUP BY a HAVING a > 1",
                        SqlFlavor.STANDARD).problem());
    }

    @Test
    void orAnnidatiHavingESottoqueryTornanoUguali() {
        String where = "t WHERE (t.\"a\" = 1 OR (t.\"b\" = 2 AND t.\"c\" IS NULL))"
                + " AND t.\"d\" IN (SELECT d FROM u WHERE x IN (1, 2))";
        // Come in ogni query del costruttore, il nome della tabella torna fra virgolette.
        assertEquals("\"t\"" + where.substring(1),
                again("SELECT a FROM " + where, SqlFlavor.SQLITE).replaceAll("\\s+", " "));
        String sql = QuerySql.generate(QueryParser.parse("SELECT a, COUNT(*) FROM t GROUP BY a "
                + "HAVING (COUNT(*) > 1 OR SUM(b) < 3)", SqlFlavor.SQLITE).model().orElseThrow(),
                QueryDialect.standard());
        assertTrue(sql.contains("HAVING (COUNT(*) > 1\n    OR SUM(t.\"b\") < 3)"), sql);
    }

    @Test
    void lOrdinamentoPerEtichettaTornaAllaColonna() {
        QueryModel m = QueryParser.parse("SELECT c.nome AS n FROM clienti c ORDER BY n DESC", SqlFlavor.STANDARD)
                .model().orElseThrow();
        assertEquals(List.of(new Order("c", "nome", Aggregate.NONE, true)), m.orderBy());
    }

    @Test
    void daSqlINumeriSenzaApiciRestanoNumeriAncheSuUnaColonnaDiTesto() {
        for (String where : List.of("= 00186", "= '00186'", "IN (00186, 'A00186')", "IN ('00186', 'A00186')")) {
            QueryModel parsed = QueryParser.parse("SELECT nome FROM clienti WHERE cap " + where, SqlFlavor.SQLITE)
                    .model().orElseThrow();
            QueryModel resolved = parsed.withConditions(parsed.conditions().stream()
                    .map(QueryParser::onTextColumn).toList());
            String sql = QuerySql.generate(resolved, QueryDialect.standard(), c -> true);
            assertTrue(sql.endsWith("\"cap\" " + where), sql);
        }
    }

    @Test
    void unaStringaCheSembraUnNumeroRestaUnaStringa() {
        QueryModel m = QueryParser.parse("SELECT a FROM t WHERE codice = '007'", SqlFlavor.STANDARD).model()
                .orElseThrow();
        assertEquals("'007'", m.conditions().getFirst().value());
        assertTrue(m.conditions().getFirst().expression());
        assertTrue(QuerySql.generate(m, QueryDialect.standard()).contains("t.\"codice\" = '007'"));
    }

    /** Il {@code WHERE} e il limite della query riletta e riscritta: devono dire la stessa cosa. */
    private static String again(String sql, SqlFlavor flavor) {
        return QuerySql.generate(QueryParser.parse(sql, flavor).model().orElseThrow(), QueryDialect.standard())
                .replaceFirst("(?s).*?\nFROM ", "");
    }

    @Test
    void unLimiteDiZeroRigheNonSparisce() {
        for (String sql : List.of("SELECT id FROM t LIMIT 0", "SELECT id FROM t FETCH FIRST 0 ROWS ONLY",
                "SELECT TOP 0 id FROM t", "SELECT TOP 5 PERCENT id FROM t")) {
            assertEquals(QueryParser.Problem.LIMIT, QueryParser.parse(sql, SqlFlavor.STANDARD).problem(), sql);
        }
        assertEquals(QueryParser.Problem.LIMIT,
                QueryParser.parse("SELECT id FROM t ORDER BY id LIMIT 0", SqlFlavor.POSTGRESQL).problem());
    }

    @Test
    void iValoriDiUnaListaRestanoComeSonoScritti() {
        for (String list : List.of("'001', '1'", "'', ' a '", "1, 2.50, 007", "'a,b', 'O''Hara', 3")) {
            assertEquals("\"t\"\nWHERE t.\"nome\" IN (" + list + ")",
                    again("SELECT id FROM t WHERE nome IN (" + list + ")", SqlFlavor.SQLITE));
        }
        assertEquals("\"t\"\nWHERE t.\"nome\" IN (E'a', 'b')",
                again("SELECT id FROM t WHERE nome IN (E'a', 'b')", SqlFlavor.POSTGRESQL));
        assertEquals("\"t\"\nWHERE t.\"nome\" IN ('a\\\\b', 'c')",
                again("SELECT id FROM t WHERE nome IN ('a\\\\b', 'c')", SqlFlavor.MYSQL));
    }

    @Test
    void unValoreConPrefissoOVuotoRestaComeScritto() {
        for (String value : List.of("E'a'", "N'a'", "''", "' '", "' a '", "'001'", "'a\\b'")) {
            assertEquals("\"t\"\nWHERE t.\"nome\" = " + value,
                    again("SELECT id FROM t WHERE nome = " + value, SqlFlavor.POSTGRESQL));
        }
    }

    @Test
    void unaListaScrittaDallUtenteTraApiciEDiStringhe() {
        QueryModel m = QueryModel.empty().withTable(new Table("t", null, "t", List.of()));
        assertTrue(QuerySql.generate(m.withConditions(List.of(
                new Condition("t", "a", Operator.IN, " Roma , O'Brien, '01' ,2", false))), QueryDialect.standard())
                .endsWith("IN ('Roma', 'O''Brien', '01', 2)"));
        assertTrue(QuerySql.generate(m.withConditions(List.of(
                new Condition("t", "a", Operator.IN, "SELECT 'x' FROM u", true))), QueryDialect.standard())
                .endsWith("IN (SELECT 'x' FROM u)"));
    }

    @Test
    void iNomiSenzaVirgolettePrendonoLeMaiuscoleDelDialetto() {
        String sql = "SELECT Nome, \"Nome\" FROM Lista";
        assertEquals(List.of("nome", "Nome"), QueryParser.parse(sql, SqlFlavor.POSTGRESQL).model().orElseThrow()
                .columns().stream().map(Column::column).toList());
        assertEquals(List.of("NOME", "Nome"), QueryParser.parse(sql, SqlFlavor.ORACLE).model().orElseThrow()
                .columns().stream().map(Column::column).toList());
    }

    @Test
    void ilCatalogoDaLeMaiuscoleDellaColonna() {
        assertEquals("NOME", CatalogNames.match("nome", List.of("ID", "NOME"), SqlFlavor.STANDARD).orElseThrow());
        assertEquals("nome", CatalogNames.match("nome", List.of("nome", "Nome"), SqlFlavor.POSTGRESQL).orElseThrow());
        assertEquals("altro", CatalogNames.match("altro", List.of("nome"), SqlFlavor.POSTGRESQL).orElseThrow());
        assertTrue(CatalogNames.match("Nome", List.of("NOME", "Nome"), SqlFlavor.STANDARD).isEmpty());
        QueryModel m = QueryParser.parse("SELECT id FROM Lista WHERE nome = 'a' ORDER BY nome", SqlFlavor.STANDARD)
                .model().orElseThrow();
        QueryModel known = m.replaceTable(m.tables().getFirst().withColumns(List.of("ID", "NOME")));
        assertEquals("""
                SELECT
                    Lista."ID"
                FROM "Lista" Lista
                WHERE Lista."NOME" = 'a'
                ORDER BY Lista."NOME\"""", QuerySql.generate(CatalogNames.resolve(known, SqlFlavor.STANDARD)
                .orElseThrow(), QueryDialect.standard()));
        assertTrue(CatalogNames.resolve(m.replaceTable(m.tables().getFirst()
                .withColumns(List.of("ID", "NOME", "nome"))), SqlFlavor.STANDARD).isEmpty());
    }

    @Test
    void unCrossJoinCheIlDisegnoSposterebbeSiRifiuta() {
        String on = " ON n.id = v.negozio AND m.id = v.mese";
        for (String sql : List.of("SELECT n.id, m.id FROM negozi n CROSS JOIN mesi m LEFT JOIN vendite v" + on,
                "SELECT n.id, m.id FROM negozi n CROSS JOIN mesi m FULL JOIN vendite v ON n.id = v.negozio",
                "SELECT * FROM negozi n CROSS JOIN mesi m JOIN vendite v" + on)) {
            assertEquals(QueryParser.Problem.CROSS_JOIN, QueryParser.parse(sql, SqlFlavor.POSTGRESQL).problem(), sql);
        }
    }

    @Test
    void unCrossJoinCheRestaAlSuoPostoSiRiapre() {
        for (String sql : List.of("SELECT n.id, m.id FROM negozi n CROSS JOIN mesi m",
                "SELECT * FROM negozi n CROSS JOIN mesi m LEFT JOIN vendite v ON m.id = v.mese",
                "SELECT n.id FROM negozi n LEFT JOIN vendite v ON n.id = v.negozio CROSS JOIN mesi m",
                "SELECT n.id FROM negozi n CROSS JOIN mesi m JOIN vendite v ON n.id = v.negozio")) {
            assertTrue(QueryParser.parse(sql, SqlFlavor.SQLITE).model().isPresent(), sql);
        }
    }
}
