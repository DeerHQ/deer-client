package deer.client.app.features;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.builder.QueryModel.Table;
import java.util.List;
import org.junit.jupiter.api.Test;

class CostruttoreTabelleOmonimeTest {
    private static MetaNode node(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    private static Table table(String schema, String name) {
        return new Table(name, schema, name, List.of());
    }

    private static final MetaNode EST = node(null, "est", "reparti");
    private static final MetaNode PUBBLICO = node(null, "public", "reparti");
    private static final List<MetaNode> CATALOGO = List.of(EST, PUBBLICO);

    private static java.util.Optional<MetaNode> find(Table t, List<MetaNode> catalog, String current) {
        return QueryBuilderView.catalogTable(t, catalog, current, SqlFlavor.POSTGRESQL);
    }

    @Test
    void senzaSchemaValeQuelloInCuiLaConnessioneCerca() {
        assertEquals(PUBBLICO, find(table(null, "reparti"), CATALOGO, "public").orElseThrow());
        assertEquals(EST, find(table(null, "reparti"), CATALOGO, "est").orElseThrow());
    }

    @Test
    void seNonSiSaQualeLeggeIlServerNonSiSceglie() {
        assertTrue(find(table(null, "reparti"), CATALOGO, null).isEmpty());
        assertTrue(find(table(null, "reparti"), CATALOGO, "ovest").isEmpty());
        assertTrue(find(table(null, "reparti"), List.of(EST, node(null, "public", "Reparti")), "public").isEmpty());
    }

    @Test
    void loSchemaScrittoVinceSuQuelloDellaConnessione() {
        assertEquals(EST, find(table("est", "reparti"), CATALOGO, "public").orElseThrow());
    }

    @Test
    void unaTabellaSolaNonHaBisognoDelloSchema() {
        assertEquals(EST, find(table(null, "reparti"), List.of(EST), null).orElseThrow());
        assertEquals("altra", find(table(null, "altra"), CATALOGO, "public").orElseThrow().name());
    }

    @Test
    void senzaSchemiContaIlDatabase() {
        List<MetaNode> due = List.of(node("a", null, "t"), node("b", null, "t"));
        assertEquals("b", QueryBuilderView.catalogTable(table(null, "t"), due, "b", SqlFlavor.MYSQL).orElseThrow()
                .catalog());
        assertTrue(QueryBuilderView.catalogTable(table(null, "t"), due, null, SqlFlavor.MYSQL).isEmpty());
    }
}
