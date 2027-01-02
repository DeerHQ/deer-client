package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.sqleditor.WritingPreferences;
import deer.client.app.ui.A11y;
import java.nio.file.Path;
import java.util.function.Predicate;
import javafx.application.Platform;
import javafx.beans.value.ChangeListener;
import javafx.collections.ListChangeListener;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.HBox;

/**
 * La disposizione delle schede degli editor, dalle preferenze: una riga
 * (quella del {@link TabPane}), più righe che vanno a capo, o un elenco
 * verticale a sinistra. Nelle ultime due l'intestazione del TabPane si
 * nasconde e le schede si scelgono dalla nuova vista; il contenuto resta nel
 * TabPane.
 */
public final class EditorTabsLayout extends BorderPane {
    private static final String HIDDEN = "editor-tabs-hidden-header";
    private final TabPane tabs;
    private final Predicate<Tab> close;
    private final Path configDir;
    private final FlowPane flow = new FlowPane(2, 2);
    private final ListView<Tab> list = A11y.name(new ListView<>(), I18n.t("tabsLayout.list"));
    private final Runnable listener = () -> Platform.runLater(this::apply);
    private final ChangeListener<String> titleChanged = (o, a, b) -> rebuild();
    private String layout = "single";

    /**
     * @param tabs le schede degli editor
     * @param close chiude una scheda come il pulsante ×; falso se ha rifiutato
     * @param configDir la cartella di configurazione, per le preferenze
     */
    public EditorTabsLayout(TabPane tabs, Predicate<Tab> close, Path configDir) {
        this.tabs = tabs;
        this.close = close;
        this.configDir = configDir;
        setCenter(tabs);
        getStyleClass().add("editor-tabs-layout");
        flow.getStyleClass().add("editor-tabs-flow");
        list.getStyleClass().add("editor-tabs-list");
        list.setPrefWidth(200);
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(Tab t, boolean empty) {
                super.updateItem(t, empty);
                setText(empty || t == null ? null : t.getText());
            }
        });
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> {
            if (b != null && tabs.getSelectionModel().getSelectedItem() != b) {
                tabs.getSelectionModel().select(b);
            }
        });
        tabs.getTabs().addListener((ListChangeListener<Tab>) c -> {
            while (c.next()) {
                c.getAddedSubList().forEach(t -> t.textProperty().addListener(titleChanged));
                c.getRemoved().forEach(t -> t.textProperty().removeListener(titleChanged));
            }
            rebuild();
        });
        tabs.getTabs().forEach(t -> t.textProperty().addListener(titleChanged));
        tabs.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> rebuild());
        WritingPreferences.addListener(listener);
        apply();
    }

    /** @return la disposizione corrente: {@code single}, {@code wrap} o {@code vertical} */
    public String arrangement() {
        return layout;
    }

    /** Rilegge la disposizione dalle preferenze. */
    public void apply() {
        layout = WritingPreferences.load(configDir).tabLayout();
        setTop(null);
        setLeft(null);
        tabs.getStyleClass().remove(HIDDEN);
        if (layout.equals("wrap")) {
            setTop(flow);
            tabs.getStyleClass().add(HIDDEN);
        } else if (layout.equals("vertical")) {
            setLeft(list);
            tabs.getStyleClass().add(HIDDEN);
        }
        rebuild();
    }

    private void rebuild() {
        if (layout.equals("wrap")) {
            flow.getChildren().clear();
            for (Tab t : tabs.getTabs()) {
                flow.getChildren().add(chip(t));
            }
        } else if (layout.equals("vertical")) {
            list.getItems().setAll(tabs.getTabs());
            list.getSelectionModel().select(tabs.getSelectionModel().getSelectedItem());
            list.refresh();
        }
    }

    private HBox chip(Tab t) {
        Label title = new Label(t.getText());
        HBox box = new HBox(4, title);
        box.setAlignment(Pos.CENTER_LEFT);
        box.setUserData(t);
        box.getStyleClass().add("editor-tab-chip");
        if (t == tabs.getSelectionModel().getSelectedItem()) {
            box.getStyleClass().add("selected");
        }
        if (t.isClosable()) {
            Button x = new Button("×");
            x.getStyleClass().add("editor-tab-chip-close");
            x.setAccessibleText(I18n.t("tabsLayout.close", t.getText()));
            x.setOnAction(e -> close.test(t));
            box.getChildren().add(x);
        }
        box.setOnMouseClicked(e -> tabs.getSelectionModel().select(t));
        return box;
    }

    /** @return quante schede mostra la vista a più righe o l'elenco */
    public int shown() {
        return layout.equals("wrap") ? flow.getChildren().size() : layout.equals("vertical")
                ? list.getItems().size() : tabs.getTabs().size();
    }
}
