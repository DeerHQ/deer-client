package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Node;
import javafx.scene.control.Tab;
import javafx.scene.layout.Pane;
import org.junit.jupiter.api.Test;

class LateNodesTest {
    private static Pane hidden() {
        Pane pane = new Pane();
        pane.setVisible(false);
        return pane;
    }

    @Test
    void unNodoNascostoEntraAlSuoPostoQuandoSiMostra() {
        Pane first = hidden();
        Pane second = new Pane();
        Pane third = hidden();
        Pane fourth = hidden();
        ObservableList<Node> children = FXCollections.observableArrayList();

        LateNodes.add(children, first, second, third, fourth);
        assertEquals(List.of(second), children);

        fourth.setVisible(true);
        assertEquals(List.of(second, fourth), children);
        first.setVisible(true);
        third.setVisible(true);
        assertEquals(List.of(first, second, third, fourth), children);
    }

    @Test
    void unaVoltaEntratoRestaAncheSeSiNasconde() {
        Pane bar = hidden();
        ObservableList<Node> children = FXCollections.observableArrayList();
        LateNodes.add(children, bar);

        bar.setVisible(true);
        bar.setVisible(false);
        bar.setVisible(true);

        assertEquals(List.of(bar), children);
    }

    @Test
    void trovaIlSuoPostoAncheTraNodiAggiuntiDaAltri() {
        Pane before = new Pane();
        Pane late = hidden();
        Pane after = new Pane();
        Pane other = new Pane();
        ObservableList<Node> children = FXCollections.observableArrayList();
        LateNodes.add(children, before, late, after);
        children.add(children.indexOf(after), other);

        late.setVisible(true);

        assertEquals(List.of(before, late, other, after), children);
    }

    @Test
    void ilContenutoDiUnaSchedaNonSceltaSiRiprendeQuandoServe() {
        Pane content = new Pane();
        Tab tab = new Tab("Output", content);

        LateNodes.untilSelected(tab);
        assertNull(tab.getContent());
        assertSame(content, LateNodes.content(tab));

        LateNodes.enter(tab);
        assertSame(content, tab.getContent());
        Pane replaced = new Pane();
        tab.setContent(replaced);
        LateNodes.enter(tab);
        assertSame(replaced, tab.getContent(), "un contenuto messo dopo non si tocca");
    }
}
