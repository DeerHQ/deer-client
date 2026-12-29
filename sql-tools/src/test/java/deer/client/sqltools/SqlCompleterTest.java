package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class SqlCompleterTest {
    private static final TableRef ORDINI = new TableRef("public", "ordini", TableRef.Kind.TABLE);
    private static final TableRef CLIENTI = new TableRef("public", "clienti", TableRef.Kind.TABLE);
    private static final TableRef TOTALI = new TableRef("public", "v_totali", TableRef.Kind.VIEW);
    private static final TableRef FATTURE = new TableRef("vendite", "fatture", TableRef.Kind.TABLE);

    /** Un catalogo finto con due schemi. */
    private static final CatalogView CATALOG = new CatalogView() {
        @Override
        public List<String> schemas() {
            return List.of("public", "vendite");
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            if ("vendite".equals(schemaOrNull)) {
                return List.of(FATTURE);
            }
            return schemaOrNull == null || schemaOrNull.equals("public") ? List.of(ORDINI, CLIENTI, TOTALI) : List.of();
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return Map.of(
                    "ordini", List.of(new ColumnRef("id", "integer"), new ColumnRef("cliente_id", "integer"),
                            new ColumnRef("totale", "numeric"), new ColumnRef("DataOrdine", "date")),
                    "clienti", List.of(new ColumnRef("id", "integer"), new ColumnRef("nome", "text")),
                    "fatture", List.of(new ColumnRef("numero", "text"), new ColumnRef("importo", "numeric")),
                    "v_totali", List.of(new ColumnRef("totale", "numeric")))
                    .getOrDefault(table.name(), List.of());
        }
    };

    private final SqlCompleter completer = new SqlCompleter();

    /** Completa il testo nel punto segnato da {@code |}. */
    private List<Completion> at(String marked, SqlFlavor flavor) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return completer.complete(text, caret, flavor, CATALOG);
    }

    private List<Completion> at(String marked) {
        return at(marked, SqlFlavor.POSTGRESQL);
    }

    private static List<String> labels(List<Completion> completions) {
        return completions.stream().map(Completion::label).toList();
    }

    private static Completion find(List<Completion> completions, String label) {
        return completions.stream().filter(c -> c.label().equals(label)).findFirst().orElseThrow();
    }

    @Test
    void dopoFromProponeTabelleVisteESchemi() {
        List<Completion> out = at("select * from |");
        assertEquals(List.of("clienti", "ordini", "v_totali", "public", "vendite"), labels(out));
        assertEquals(Completion.Kind.VIEW, find(out, "v_totali").kind());
        assertEquals(Completion.Kind.SCHEMA, find(out, "vendite").kind());
    }

    @Test
    void ilPrefissoFiltraESostituisceLaParolaParziale() {
        String text = "select * from ORd where 1 = 1";
        List<Completion> out = completer.complete(text, 16, SqlFlavor.POSTGRESQL, CATALOG);
        assertEquals(List.of("ordini"), labels(out));
        assertEquals(14, out.getFirst().replaceStart());
        assertEquals(17, out.getFirst().replaceEnd());
    }

    @Test
    void dopoJoinUpdateIntoETableProponeTabelle() {
        for (String text : List.of("select * from ordini o join |", "update |", "insert into |", "alter table |")) {
            assertTrue(labels(at(text)).contains("ordini"), text);
        }
    }

    @Test
    void dopoUnoSchemaProponeLeSueTabelle() {
        List<Completion> out = at("select * from vendite.f|");
        assertEquals(List.of("fatture"), labels(out));
        assertEquals("select * from vendite.".length(), out.getFirst().replaceStart());
    }

    @Test
    void dopoUnAliasProponeLeColonneAncheSeIlFromVieneDopo() {
        List<Completion> out = at("select o.| from ordini o");
        assertEquals(List.of("cliente_id", "DataOrdine", "id", "totale"), labels(out));
        assertEquals("\"DataOrdine\"", find(out, "DataOrdine").insertText());
        assertEquals("integer · ordini", find(out, "id").detail());
    }

    @Test
    void risolveAliasConAsEConSchema() {
        assertEquals(List.of("totale"), labels(at("select a.tot| from ordini as a")));
        assertEquals(List.of("importo", "numero"), labels(at("select f.| from vendite.fatture f")));
        assertEquals(List.of("id", "nome"), labels(at("select * from ordini o join clienti c on c.| = o.cliente_id")));
    }

    @Test
    void ilNomeDellaTabellaVaComeQualificatore() {
        assertEquals(List.of("id", "nome"), labels(at("select clienti.| from clienti")));
        assertEquals(List.of("importo", "numero"), labels(at("select vendite.fatture.| from vendite.fatture")));
    }

    @Test
    void nelleEspressioniProponeColonneFunzioniEParoleChiave() {
        List<Completion> out = at("select | from ordini o join clienti c on c.id = o.cliente_id");
        List<String> labels = labels(out);
        assertTrue(labels.containsAll(List.of("totale", "nome", "COUNT", "COALESCE", "CURRENT_TIMESTAMP", "CASE")),
                labels.toString());
        assertEquals(Completion.Kind.COLUMN, out.getFirst().kind());
        assertEquals("COUNT(", find(out, "COUNT").insertText());
    }

    @Test
    void inWhereOrderByESetProponeLeColonne() {
        assertTrue(labels(at("select * from ordini where tot|")).contains("totale"));
        assertTrue(labels(at("select * from ordini order by |")).contains("totale"));
        assertTrue(labels(at("update clienti set n|")).contains("nome"));
        assertTrue(labels(at("insert into clienti (|")).contains("nome"));
    }

    @Test
    void ilPrefissoIdenticoVienePrima() {
        List<Completion> out = at("select * from ordini where in|");
        assertEquals("IN", out.getFirst().label());
        out = at("select * from ordini where id|");
        assertEquals("id", out.getFirst().label());
    }

    @Test
    void leParoleChiaveSeguonoIlCasoDiChiScrive() {
        assertEquals("select", find(at("sel|"), "SELECT").insertText());
        assertEquals("SELECT", find(at("SEL|"), "SELECT").insertText());
        assertEquals("SELECT", find(at("|"), "SELECT").insertText());
        assertEquals("group by", find(at("select * from ordini gr|"), "GROUP BY").insertText());
    }

    @Test
    void allInizioPropostaAncheIModelli() {
        assertTrue(at("sel|").stream().anyMatch(c -> c.kind() == Completion.Kind.SNIPPET));
    }

    @Test
    void nienteDentroStringheCommentiNumeriEParametri() {
        assertEquals(List.of(), at("select 'ab|c' from ordini"));
        assertEquals(List.of(), at("select 'abc| from ordini"));
        assertEquals(List.of(), at("select 1 -- from |"));
        assertEquals(List.of(), at("select /* from | */ 1"));
        assertEquals(List.of(), at("select $$ from |$$", SqlFlavor.POSTGRESQL));
        assertEquals(List.of(), at("select 12|"));
        assertEquals(List.of(), at("select * from t where a = :par|"));
    }

    @Test
    void analizzaSoloLIstruzioneSottoIlCursore() {
        List<Completion> out = at("select * from clienti c; select c.| from ordini c; select 'x;y'");
        assertEquals(List.of("cliente_id", "DataOrdine", "id", "totale"), labels(out));
        out = at("select 'a;b', o.| from ordini o");
        assertFalse(out.isEmpty());
    }

    @Test
    void conGliApiciInversiQuotaConGliApiciInversi() {
        List<Completion> out = at("select o.| from ordini o", SqlFlavor.MYSQL);
        assertEquals("DataOrdine", find(out, "DataOrdine").insertText());
        CatalogView reserved = new CatalogView() {
            @Override
            public List<String> schemas() {
                return List.of();
            }

            @Override
            public List<TableRef> tables(String schemaOrNull) {
                return List.of(new TableRef(null, "select", TableRef.Kind.TABLE));
            }

            @Override
            public List<ColumnRef> columns(TableRef table) {
                return List.of();
            }
        };
        assertEquals("`select`",
                completer.complete("select * from ", 14, SqlFlavor.MYSQL, reserved).getFirst().insertText());
    }

    @Test
    void inOracleSonoLeMinuscoleARichiedereLeVirgolette() {
        List<Completion> out = at("select o.| from ordini o", SqlFlavor.ORACLE);
        assertEquals("\"id\"", find(out, "id").insertText());
    }

    @Test
    void unaColonnaCheSiChiamaComeUnValoreDelServerVaTraVirgolette() {
        String sql = "SELECT cur FROM (SELECT '2000-01-01' AS \"current_date\") v;";
        assertEquals("`current_date`", find(completer.complete(sql, 10, SqlFlavor.SQLITE, CatalogView.EMPTY),
                "current_date").insertText());
        assertEquals("\"current_date\"", find(completer.complete(sql, 10, SqlFlavor.POSTGRESQL, CatalogView.EMPTY),
                "current_date").insertText());
        String oracle = "SELECT SYS FROM (SELECT 1 AS \"SYSDATE\" FROM dual) v";
        assertEquals("\"SYSDATE\"", find(completer.complete(oracle, 10, SqlFlavor.ORACLE, CatalogView.EMPTY),
                "SYSDATE").insertText());
        assertEquals("sysdate", find(completer.complete(oracle.toLowerCase(java.util.Locale.ROOT), 10,
                SqlFlavor.POSTGRESQL, CatalogView.EMPTY), "sysdate").insertText());
    }

    @Test
    void unIdentificatoreQuotatoParzialeSiCompletaQuotato() {
        List<Completion> out = at("select o.\"Dat| from ordini o");
        assertEquals(List.of("DataOrdine"), labels(out));
        assertEquals("\"DataOrdine\"", out.getFirst().insertText());
        assertEquals("select o.".length(), out.getFirst().replaceStart());
    }

    @Test
    void unAliasSconosciutoNonProponeNulla() {
        assertEquals(List.of(), at("select x.| from ordini o"));
    }
}
