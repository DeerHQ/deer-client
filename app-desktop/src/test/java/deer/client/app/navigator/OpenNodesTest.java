package deer.client.app.navigator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.scene.control.TreeItem;
import org.junit.jupiter.api.Test;

/** Che cosa resta aperto e scelto quando un ramo del navigator si rilegge. */
class OpenNodesTest {

    private static TreeItem<NavValue> item(MetaKind kind, String name, String table, String detail) {
        return new TreeItem<>(new NavValue.Meta(null, new MetaNode(kind, name, null, "s", table, null, detail, false)));
    }

    private static TreeItem<NavValue> table(String name) {
        return item(MetaKind.TABLE, name, null, "");
    }

    private static TreeItem<NavValue> root(List<TreeItem<NavValue>> children) {
        TreeItem<NavValue> root = item(MetaKind.SCHEMA, "s", null, "");
        root.getChildren().addAll(children);
        return root;
    }

    @Test
    void siRiapronoINodiDiPrimaCheEsistonoAncora() {
        TreeItem<NavValue> a = table("a");
        TreeItem<NavValue> columns = item(MetaKind.FOLDER, "Colonne", "a", "");
        TreeItem<NavValue> city = item(MetaKind.COLUMN, "citta", "a", "text");
        columns.getChildren().add(city);
        a.getChildren().add(columns);
        columns.setExpanded(true);
        a.setExpanded(true);
        TreeItem<NavValue> gone = table("tolta");
        gone.setExpanded(true);
        OpenNodes nodes = OpenNodes.of(root(List.of(a, table("chiusa"), gone)), Set.of(city), i -> null);
        assertTrue(nodes.hasSelection());

        TreeItem<NavValue> again = table("a");
        Map<TreeItem<NavValue>, OpenNodes> open = nodes.openIn(List.of(table("chiusa"), again, table("nuova")));
        assertEquals(Set.of(again), open.keySet());
        OpenNodes below = open.get(again).openIn(List.of(item(MetaKind.FOLDER, "Colonne", "a", ""))).values()
                .iterator().next();
        // Il tipo della colonna è cambiato: è sempre la stessa colonna.
        TreeItem<NavValue> changed = item(MetaKind.COLUMN, "citta", "a", "varchar(80)");
        assertEquals(List.of(changed), below.selectedIn(List.of(item(MetaKind.COLUMN, "id", "a", "text"), changed)));
        assertEquals(List.of(), below.selectedIn(List.of(item(MetaKind.COLUMN, "id", "a", "text"))));
    }

    @Test
    void conPiuFunzioniDelloStessoNomeRestaSceltaQuellaGiusta() {
        TreeItem<NavValue> one = item(MetaKind.FUNCTION, "f", null, "(integer)");
        OpenNodes nodes = OpenNodes.of(root(List.of(one, item(MetaKind.FUNCTION, "f", null, "(text)"))), Set.of(one), i -> null);
        TreeItem<NavValue> same = item(MetaKind.FUNCTION, "f", null, "(integer)");
        assertEquals(List.of(same), nodes.selectedIn(List.of(item(MetaKind.FUNCTION, "f", null, "(text)"), same)));
    }

    @Test
    void unSecondoAggiornamentoRicordaCioCheIlPrimoNonHaAncoraRiaperto() {
        TreeItem<NavValue> a = table("a");
        a.setExpanded(true);
        OpenNodes first = OpenNodes.of(root(List.of(a)), Set.of(a), i -> null);
        TreeItem<NavValue> loading = root(List.of());
        loading.setExpanded(true);
        TreeItem<NavValue> parent = root(List.of(loading));
        OpenNodes second = OpenNodes.of(parent, Set.of(), i -> i == loading ? first : null);
        assertTrue(second.hasSelection());
        assertEquals(first, second.openIn(List.of(root(List.of()))).values().iterator().next());
        second.forgetSelection();
        assertFalse(second.hasSelection());
    }
}
