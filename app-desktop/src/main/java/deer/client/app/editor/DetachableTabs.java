package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import javafx.collections.ListChangeListener;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Le schede dei risultati che si staccano in una finestra loro e si
 * riattaccano. Il contenuto si sposta nella finestra e la scheda resta al
 * suo posto con un segnaposto: l'editor continua ad aggiornare il risultato,
 * che si vede nella finestra. Chiudere la finestra lo riattacca.
 */
public final class DetachableTabs {
    private final TabPane pane;
    private final Map<Tab, Detached> detached = new IdentityHashMap<>();

    private record Detached(Stage stage, Node content) {}

    DetachableTabs(TabPane pane) {
        this.pane = pane;
        pane.getTabs().forEach(this::install);
        pane.getTabs().addListener((ListChangeListener<Tab>) c -> {
            while (c.next()) {
                c.getAddedSubList().forEach(this::install);
            }
        });
    }

    private void install(Tab tab) {
        if (tab.getContextMenu() != null) {
            return;
        }
        MenuItem toggle = new MenuItem(I18n.t("exec.detach"));
        toggle.setOnAction(e -> {
            if (isDetached(tab)) {
                reattach(tab);
            } else {
                detach(tab);
            }
        });
        ContextMenu menu = new ContextMenu(toggle);
        menu.setOnShowing(e -> toggle.setText(isDetached(tab) ? I18n.t("exec.reattach") : I18n.t("exec.detach")));
        tab.setContextMenu(menu);
        tab.addEventHandler(Tab.CLOSED_EVENT, e -> {
            Detached window = detached.remove(tab);
            if (window != null) {
                window.stage().close();
            }
        });
    }

    /** @return vero se il contenuto della scheda è in una finestra */
    public boolean isDetached(Tab tab) {
        return detached.containsKey(tab);
    }

    /** Il contenuto della scheda, anche quando si trova nella finestra staccata. */
    Node contentOf(Tab tab) {
        Detached window = detached.get(tab);
        return window == null ? tab.getContent() : window.content();
    }

    /** @return le schede staccate */
    public List<Tab> detachedTabs() {
        return List.copyOf(detached.keySet());
    }

    /** Sposta il contenuto della scheda in una finestra nuova. */
    public void detach(Tab tab) {
        deer.client.app.ui.LateNodes.enter(tab);
        if (isDetached(tab) || tab.getContent() == null) {
            return;
        }
        Node content = tab.getContent();
        Button back = Icons.with(new Button(I18n.t("exec.reattach")), Icon.CHEVRON_DOWN);
        back.setOnAction(e -> reattach(tab));
        VBox placeholder = new VBox(new Label(I18n.t("exec.detached")), back);
        placeholder.getStyleClass().add("detached-placeholder");
        ExecutionStyles.apply(placeholder);
        tab.setContent(placeholder);
        Stage stage = new Stage();
        BorderPane root = new BorderPane(content);
        root.getStyleClass().add("detached-results");
        Scene scene = new Scene(root, 900, 520);
        ExecutionStyles.style(scene);
        stage.setScene(scene);
        stage.setTitle(tab.getText() + " — Deer Client");
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
        stage.setOnHidden(e -> {
            if (detached.remove(tab) != null) {
                root.setCenter(null);
                tab.setContent(content);
            }
        });
        detached.put(tab, new Detached(stage, content));
        stage.show();
    }

    /** Rimette il contenuto nella scheda e chiude la finestra. */
    public void reattach(Tab tab) {
        Detached window = detached.get(tab);
        if (window != null) {
            window.stage().hide();
        }
        if (pane.getTabs().contains(tab)) {
            pane.getSelectionModel().select(tab);
        }
    }

    /** Riattacca tutto: quando l'editor si chiude. */
    public void reattachAll() {
        for (Tab t : List.copyOf(detached.keySet())) {
            reattach(t);
        }
    }
}
