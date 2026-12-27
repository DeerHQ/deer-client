package deer.client.app.grid;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import org.junit.jupiter.api.Test;

/**
 * I figli di un'intestazione della griglia: l'etichetta che JavaFX
 * toglie e rimette a ogni cambio delle colonne visibili non si muove. Conta
 * l'identità, non l'uguaglianza: qui stringhe distinte al posto dei nodi.
 */
class IntestazioneFermaTest {
    private final ObservableList<String> real = FXCollections.observableArrayList();
    private final SteadyHeaderTableSkin.KeptFirst<String> children = new SteadyHeaderTableSkin.KeptFirst<>(real);
    private final List<String> changes = new ArrayList<>();

    IntestazioneFermaTest() {
        real.addListener((ListChangeListener<String>) c -> {
            while (c.next()) {
                changes.add((c.wasRemoved() ? "-" + c.getRemovedSize() : "") + (c.wasAdded() ? "+" + c.getAddedSize() : ""));
            }
        });
    }

    @Test
    void svuotareERimettereLaStessaEtichettaNonLaMuove() {
        String label = new String("label");
        children.add(label);
        changes.clear();

        children.clear();
        children.add(label);

        assertEquals(List.of(label), real);
        assertTrue(changes.isEmpty(), "nessun cambiamento: " + changes);
    }

    @Test
    void laFrecciaDellOrdinamentoSeNeVaEdEntraQuellaNuova() {
        String label = new String("label");
        String arrow = new String("arrow");
        String other = new String("other");
        children.add(label);
        children.add(arrow);
        changes.clear();

        // Come TableColumnHeader.updateSortGrid: svuota, rimette l'etichetta, poi la freccia se serve.
        children.clear();
        children.add(label);
        assertEquals(List.of(label), real);
        children.add(other);

        assertEquals(List.of(label, other), real);
        assertEquals(List.of("-1", "+1"), changes);
    }

    @Test
    void unAltroPrimoFiglioSvuotaDavvero() {
        String label = new String("label");
        String other = new String("other");
        children.add(label);

        children.clear();
        children.add(other);

        assertEquals(List.of(other), real);
    }

    @Test
    void chiLeggeDopoLoSvuotamentoVedeLaListaVuota() {
        children.add("etichetta");

        children.clear();
        assertEquals(1, real.size());
        children.flush();

        assertTrue(real.isEmpty());
    }

    @Test
    void svuotareUnaListaVuotaERiempirlaFunziona() {
        String label = new String("label");

        children.clear();
        children.add(label);

        assertEquals(List.of(label), real);
    }
}
