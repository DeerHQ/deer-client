package deer.client.app.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import javafx.scene.Group;
import javafx.scene.Node;
import javafx.scene.layout.Pane;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Rectangle;
import org.junit.jupiter.api.Test;

class NodeCachesTest {
    @Test
    void spegne_la_cache_dei_nodi_che_la_hanno_accesa_e_li_conta() {
        Rectangle deep = new Rectangle(10, 10);
        deep.setCache(true);
        StackPane viewport = new StackPane(deep);
        viewport.setCache(true);
        Rectangle plain = new Rectangle(10, 10);
        Group root = new Group(new StackPane(viewport), plain);

        assertEquals(2, NodeCaches.turnOff(root));

        assertFalse(viewport.isCache());
        assertFalse(deep.isCache());
        assertFalse(plain.isCache());
        assertEquals(0, NodeCaches.turnOff(root), "la seconda volta non c'è più niente da spegnere");
    }

    @Test
    void spegne_la_cache_anche_della_radice() {
        Rectangle root = new Rectangle(10, 10);
        root.setCache(true);

        assertEquals(1, NodeCaches.turnOff(root));
        assertFalse(root.isCache());
    }

    @Test
    void fuori_da_una_scena_non_parcheggia_e_non_tocca_le_cache() {
        Pane park = NodeCaches.park();
        StackPane content = new StackPane();
        content.setCache(true);

        NodeCaches.release(content, park);
        NodeCaches.release(null, park);

        assertTrue(park.getChildren().isEmpty());
        assertTrue(content.isCache(), "senza una scena che allinei i nodi spegnere la cache non libera niente");
    }

    @Test
    void il_parcheggio_non_dispone_e_non_disegna_i_figli() {
        Pane park = NodeCaches.park();
        Region child = new Region();
        child.setPrefSize(300, 200);
        child.resize(40, 30);
        park.getChildren().add(child);

        park.layout();

        assertEquals(40, child.getWidth());
        assertEquals(30, child.getHeight());
        assertFalse(park.isManaged());
        assertTrue(park.isMouseTransparent());
        assertEquals(0, park.getOpacity());
        assertNotNull(park.getClip());
        // Visibile: JavaFX non allinea i nodi nascosti, e le cache non tornerebbero.
        assertTrue(park.isVisible());
    }

    @Test
    void alla_chiusura_di_una_finestra_spegne_le_cache_e_ricorda_quali_erano() {
        StackPane viewport = new StackPane();
        viewport.setCache(true);
        Rectangle plain = new Rectangle(10, 10);
        Group root = new Group(new StackPane(viewport), plain);

        List<Node> cached = NodeCaches.turnOffAll(root);

        assertEquals(List.of(viewport), cached);
        assertFalse(viewport.isCache());
        assertTrue(NodeCaches.turnOffAll(root).isEmpty(), "la seconda volta non c'è più niente da spegnere");
    }

    @Test
    void se_la_finestra_torna_riaccende_le_cache_spente_e_non_ne_accende_altre() {
        StackPane stays = new StackPane();
        stays.setCache(true);
        StackPane leaves = new StackPane();
        leaves.setCache(true);
        Rectangle plain = new Rectangle(10, 10);
        Group root = new Group(stays, leaves, plain);
        List<Node> cached = NodeCaches.turnOffAll(root);

        // Si riaccendono i nodi ancora nella scena della finestra: qui nessuna scena, né prima né dopo.
        NodeCaches.turnOn(cached, null);

        assertTrue(stays.isCache());
        assertTrue(leaves.isCache());
        assertFalse(plain.isCache(), "chi non aveva la cache non la riceve");
        assertEquals(2, cached.size());
    }
}
