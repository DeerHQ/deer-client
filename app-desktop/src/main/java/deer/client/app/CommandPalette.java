package deer.client.app;

import deer.client.app.ui.A11y;
import deer.client.app.ui.KeyText;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.TextField;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.stage.StageStyle;

/** Command palette: scrivi parte del nome di un comando, Invio lo esegue. */
final class CommandPalette {
    private final Map<String, Runnable> commands = new LinkedHashMap<>();
    private final Map<String, KeyCombination> keys = new HashMap<>();

    void register(String name, Runnable action) {
        commands.put(name, action);
    }

    /** Registra un comando con la sua scorciatoia, mostrata accanto al nome. */
    void register(String name, KeyCombination key, Runnable action) {
        commands.put(name, action);
        if (key != null) {
            keys.put(name, key);
        } else {
            keys.remove(name);
        }
    }

    /** I comandi registrati, con la loro scorciatoia: per la ricerca ovunque. */
    Map<String, Runnable> commands() {
        return java.util.Collections.unmodifiableMap(commands);
    }

    /** La scorciatoia mostrata accanto a un comando, o {@code null}. */
    KeyCombination key(String name) {
        return keys.get(name);
    }

    /** Quanti comandi sono registrati. */
    int size() {
        return commands.size();
    }

    void show() {
        Stage stage = new Stage(StageStyle.UTILITY);
        stage.initOwner(Fx.owner());
        stage.setTitle(I18n.t("palette.title"));
        TextField query = new TextField();
        query.setPromptText(I18n.t("palette.hint"));
        FilteredList<String> items = new FilteredList<>(FXCollections.observableArrayList(commands.keySet()));
        ListView<String> list = A11y.name(new ListView<>(items), I18n.t("access.paletteList"));
        list.setCellFactory(v -> new ListCell<>() {
            private final Label name = new Label();
            private final Label key = new Label();
            private final HBox row;

            {
                Region spacer = new Region();
                HBox.setHgrow(spacer, Priority.ALWAYS);
                key.getStyleClass().add("palette-key");
                row = new HBox(8, name, spacer, key);
            }

            @Override
            protected void updateItem(String item, boolean empty) {
                super.updateItem(item, empty);
                A11y.name(this, empty ? null : item);
                if (empty || item == null) {
                    setGraphic(null);
                    return;
                }
                name.setText(item);
                KeyCombination k = keys.get(item);
                key.setText(k == null ? "" : KeyText.of(k));
                setGraphic(row);
            }
        });
        query.textProperty().addListener((o, a, b) -> {
            String q = b.toLowerCase(Locale.ROOT);
            items.setPredicate(s -> s.toLowerCase(Locale.ROOT).contains(q));
            list.getSelectionModel().selectFirst();
        });
        Runnable runSelected = () -> {
            String chosen = list.getSelectionModel().getSelectedItem();
            stage.close();
            if (chosen != null) {
                commands.get(chosen).run();
            }
        };
        query.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DOWN) {
                list.getSelectionModel().selectNext();
                e.consume();
            } else if (e.getCode() == KeyCode.UP) {
                list.getSelectionModel().selectPrevious();
                e.consume();
            } else if (e.getCode() == KeyCode.ENTER) {
                runSelected.run();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                stage.close();
            }
        });
        list.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) {
                runSelected.run();
            }
        });
        // Con il fuoco sull'elenco, Invio fa come il doppio clic.
        deer.client.app.ui.A11y.onEnter(list, runSelected);
        list.getSelectionModel().selectFirst();
        VBox root = new VBox(8, query, list);
        root.getStyleClass().add("palette-root");
        VBox.setVgrow(list, Priority.ALWAYS);
        Scene scene = new Scene(root, 560, 380);
        scene.getStylesheets().addAll(Fx.owner().getScene().getStylesheets());
        stage.setScene(scene);
        stage.show();
        query.requestFocus();
    }
}
