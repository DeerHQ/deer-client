package deer.client.app.shell;

import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import java.util.List;
import java.util.function.Supplier;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.Scene;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyCombination;
import javafx.scene.layout.BorderPane;
import javafx.stage.Stage;

/**
 * Il pannello «Proprietà»: le proprietà di ciò che è scelto nella finestra,
 * l'oggetto del navigator o la cella della griglia dei risultati. Resta
 * aperto accanto alla finestra e segue la scelta.
 */
public final class PropertiesPanel {
    /**
     * Una proprietà.
     *
     * @param name il nome
     * @param value il valore, come testo
     */
    public record Prop(String name, String value) {}

    /**
     * Ciò che il pannello mostra.
     *
     * @param title di che cosa sono le proprietà
     * @param props le proprietà
     */
    public record Selection(String title, List<Prop> props) {}

    private static Stage open;
    private static TableView<Prop> openTable;

    private PropertiesPanel() {}

    /**
     * Apre il pannello, o lo porta davanti.
     *
     * @param source che cosa è scelto adesso; si chiede a intervalli brevi mentre il pannello è aperto
     */
    public static Stage show(Supplier<Selection> source) {
        if (open != null && open.isShowing()) {
            open.toFront();
            return open;
        }
        ObservableList<Prop> items = FXCollections.observableArrayList();
        TableView<Prop> table = A11y.name(new TableView<>(items), I18n.t("props.title"));
        TableColumn<Prop, String> name = new TableColumn<>(I18n.t("props.name"));
        name.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().name()));
        name.setPrefWidth(150);
        TableColumn<Prop, String> value = new TableColumn<>(I18n.t("props.value"));
        value.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().value()));
        value.setPrefWidth(280);
        table.getColumns().add(name);
        table.getColumns().add(value);
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        table.setPlaceholder(new Label(I18n.t("props.none")));
        table.setOnKeyPressed(e -> {
            if (KeyCombination.keyCombination("Shortcut+C").match(e)) {
                Prop p = table.getSelectionModel().getSelectedItem();
                if (p != null) {
                    ClipboardContent c = new ClipboardContent();
                    c.putString(p.value());
                    Clipboard.getSystemClipboard().setContent(c);
                }
            } else if (e.getCode() == KeyCode.ESCAPE) {
                table.getScene().getWindow().hide();
            }
        });
        Label header = new Label();
        header.getStyleClass().add("props-header");
        header.setWrapText(true);
        BorderPane root = new BorderPane(table);
        root.setTop(header);
        root.getStyleClass().add("properties-panel");
        Stage stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(I18n.t("props.title"));
        stage.setScene(new Scene(root, 460, 420));
        Selection[] last = new Selection[1];
        Runnable refresh = () -> {
            Selection s = source.get();
            if (s != null && !s.equals(last[0])) {
                last[0] = s;
                header.setText(s.title());
                items.setAll(s.props());
            }
        };
        // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
        FxPeriodic poll = new FxPeriodic(java.time.Duration.ofMillis(400), refresh);
        stage.setOnHidden(e -> {
            poll.stop();
            open = null;
            openTable = null;
        });
        refresh.run();
        poll.play();
        stage.show();
        open = stage;
        openTable = table;
        return stage;
    }

    /** Le proprietà mostrate: per le prove. */
    public static List<Prop> shown() {
        return openTable == null ? List.of() : List.copyOf(openTable.getItems());
    }
}
