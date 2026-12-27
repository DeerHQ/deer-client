package deer.client.sqltools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.sql.SqlFlavor;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class SqlCompleterJoinTest {
    private static final TableRef CLIENTI = new TableRef("public", "clienti", TableRef.Kind.TABLE);
    private static final TableRef ORDINI = new TableRef("public", "ordini", TableRef.Kind.TABLE);
    private static final TableRef RIGHE = new TableRef("public", "righe_ordine", TableRef.Kind.TABLE);
    private static final TableRef PRODOTTI = new TableRef("magazzino", "prodotti", TableRef.Kind.TABLE);

    /** clienti ← ordini ← righe_ordine → magazzino.prodotti. */
    private static final CatalogView CATALOG = new CatalogView() {
        @Override
        public List<String> schemas() {
            return List.of("public", "magazzino");
        }

        @Override
        public List<TableRef> tables(String schemaOrNull) {
            if ("magazzino".equals(schemaOrNull)) {
                return List.of(PRODOTTI);
            }
            return schemaOrNull == null || schemaOrNull.equals("public") ? List.of(CLIENTI, ORDINI, RIGHE) : List.of();
        }

        @Override
        public List<ColumnRef> columns(TableRef table) {
            return List.of(new ColumnRef("id", "integer"));
        }

        @Override
        public List<ForeignKeyRef> foreignKeys(TableRef table) {
            return Map.of(
                    "ordini", List.of(new ForeignKeyRef(List.of("cliente_id"), null, "clienti", List.of("id"))),
                    "righe_ordine", List.of(
                            new ForeignKeyRef(List.of("ordine_id"), "public", "ordini", List.of("id")),
                            new ForeignKeyRef(List.of("prodotto_id"), "magazzino", "prodotti", List.of("id"))))
                    .getOrDefault(table.name(), List.of());
        }
    };

    private List<Completion> at(String marked) {
        return at(marked, CATALOG);
    }

    private List<Completion> at(String marked, CatalogView catalog) {
        int caret = marked.indexOf('|');
        String text = marked.substring(0, caret) + marked.substring(caret + 1);
        return new SqlCompleter(java.util.Map.of("STRING_AGG", "concatena")).complete(text, caret, SqlFlavor.POSTGRESQL, catalog);
    }

    private static List<String> joins(List<Completion> out) {
        return out.stream().filter(c -> c.kind() == Completion.Kind.JOIN).map(Completion::insertText).toList();
    }

    @Test
    void dopoJoinProponeLaTabellaPuntataDallaChiaveEsterna() {
        List<String> joins = joins(at("select * from ordini o join |"));
        assertTrue(joins.contains("clienti c ON c.id = o.cliente_id"), joins.toString());
    }

    @Test
    void dopoJoinProponeAncheLeTabelleCheLaPuntano() {
        List<String> joins = joins(at("select * from clienti c join |"));
        assertEquals(List.of("ordini o ON o.cliente_id = c.id"), joins);
    }

    @Test
    void leProposteDiJoinVengonoPrimaDelleTabelle() {
        List<Completion> out = at("select * from clienti c join |");
        assertEquals(Completion.Kind.JOIN, out.getFirst().kind());
        assertTrue(out.stream().anyMatch(c -> c.kind() == Completion.Kind.TABLE));
    }

    @Test
    void laTabellaDiUnAltroSchemaSiQualificaEdEvitaAliasGiaUsati() {
        List<String> joins = joins(at("select * from righe_ordine r join ordini o on o.id = r.ordine_id join p|"));
        assertTrue(joins.contains("magazzino.prodotti p ON p.id = r.prodotto_id"), joins.toString());
    }

    /** Un motore senza schemi: la chiave dice l'altro database solo quando esce dal suo. */
    @Test
    void laChiaveVersoUnAltroDatabaseNonProponeLaTabellaOmonimaDiQuesto() {
        TableRef centro = new TableRef(null, "centro", TableRef.Kind.TABLE);
        TableRef figlia = new TableRef(null, "figlia", TableRef.Kind.TABLE);
        CatalogView catalog = new CatalogView() {
            @Override
            public List<String> schemas() {
                return List.of("qui", "altro");
            }

            @Override
            public List<TableRef> tables(String schemaOrNull) {
                return schemaOrNull == null ? List.of(centro, figlia) : List.of();
            }

            @Override
            public List<ColumnRef> columns(TableRef table) {
                return List.of(new ColumnRef("id", "int"));
            }

            @Override
            public List<ForeignKeyRef> foreignKeys(TableRef table) {
                return table.equals(figlia)
                        ? List.of(new ForeignKeyRef(List.of("ref"), "altro", "centro", List.of("id"))) : List.of();
            }
        };
        assertEquals(List.of(), joins(at("select * from centro c join |", catalog)));
        assertEquals(List.of("altro.centro c ON c.id = f.ref"), joins(at("select * from figlia f join |", catalog)));
    }

    @Test
    void ilPrefissoFiltraLeProposteDiJoin() {
        assertEquals(List.of(), joins(at("select * from clienti c join x|")));
        assertEquals(1, joins(at("select * from clienti c join ORD|")).size());
    }

    @Test
    void senzaTabellePrimaDelJoinNonCiSonoProposteDiJoin() {
        assertEquals(List.of(), joins(at("select * from |")));
    }

    @Test
    void lAliasNonCoincideConUnaParolaChiaveNeConUnAliasUsato() {
        Set<String> used = new HashSet<>(Set.of("o"));
        assertEquals("o2", SqlCompleter.alias("ordini", used));
        assertEquals("oi", SqlCompleter.alias("order_items", new HashSet<>()));
        assertFalse(Set.of("on", "as", "or").contains(SqlCompleter.alias("on_air", new HashSet<>())));
        assertEquals("at2", SqlCompleter.alias("audit_trail", new HashSet<>()));
    }

    /** Il solo nome sarebbe la tabella omonima dello schema corrente. */
    @Test
    void chiScriveLoSchemaLoTrovaAncheNellaTabellaDelJoin() {
        TableRef lotti = new TableRef("magazzino", "lotti", TableRef.Kind.TABLE);
        TableRef inVetrina = new TableRef("public", "prodotti", TableRef.Kind.TABLE);
        for (String refSchema : new String[] {"magazzino", null}) {
            CatalogView catalog = keys(Map.of("magazzino", List.of(PRODOTTI, lotti), "public", List.of(inVetrina)),
                    lotti, new ForeignKeyRef(List.of("prodotto"), refSchema, "prodotti", List.of("id")));
            assertEquals(List.of("magazzino.prodotti p ON p.id = l.prodotto"),
                    joins(in(catalog, "select * from magazzino.lotti l join |")));
            assertEquals(List.of("magazzino.lotti l ON l.prodotto = p.id"),
                    joins(in(catalog, "select * from magazzino.prodotti p join |")));
            assertEquals(List.of(), joins(in(catalog, "select * from prodotti p join |")));
        }
    }

    /** Dove lo schema è il database, il catalogo non lo dice: vale quello scritto. */
    @Test
    void unCatalogoSenzaSchemiTieneIlDatabaseScritto() {
        TableRef lotti = new TableRef(null, "lotti", TableRef.Kind.TABLE);
        TableRef prodotti = new TableRef(null, "prodotti", TableRef.Kind.TABLE);
        CatalogView catalog = keys(Map.of("magazzino", List.of(prodotti, lotti), "public", List.of(prodotti, lotti)),
                lotti, new ForeignKeyRef(List.of("prodotto"), null, "prodotti", List.of("id")));
        assertEquals(List.of("magazzino.prodotti p ON p.id = l.prodotto"),
                joins(in(catalog, "select * from magazzino.lotti l join |")));
        assertEquals(List.of("prodotti p ON p.id = l.prodotto"), joins(in(catalog, "select * from lotti l join |")));
    }

    /** Un catalogo con le tabelle di ogni schema e una sola chiave esterna; senza schema vale «public». */
    private static CatalogView keys(Map<String, List<TableRef>> tables, TableRef from, ForeignKeyRef key) {
        return new CatalogView() {
            @Override
            public List<String> schemas() {
                return List.copyOf(tables.keySet());
            }

            @Override
            public List<TableRef> tables(String schemaOrNull) {
                return tables.getOrDefault(schemaOrNull == null ? "public" : schemaOrNull, List.of());
            }

            @Override
            public List<ColumnRef> columns(TableRef table) {
                return List.of(new ColumnRef("id", "integer"));
            }

            @Override
            public List<ForeignKeyRef> foreignKeys(TableRef table) {
                return table.equals(from) ? List.of(key) : List.of();
            }
        };
    }

    private static List<Completion> in(CatalogView catalog, String marked) {
        int caret = marked.indexOf('|');
        return new SqlCompleter().complete(marked.substring(0, caret) + marked.substring(caret + 1), caret,
                SqlFlavor.POSTGRESQL, catalog);
    }
}
