package deer.client.app.features;

import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Il pannello «Calcola», come in DBeaver: le statistiche ({@link Aggregates})
 * dei valori selezionati nella griglia. Si aggiorna con
 * {@link #setValues(List)} a ogni cambio di selezione; il menu contestuale
 * copia un valore o tutto.
 *
 * <p>Le statistiche sono una sola fermata del fuoco: il lettore di schermo
 * le legge come un testo, Maiusc+F10 o il tasto Menu aprono il menu che
 * copia tutto e {@code Ctrl+C} copia tutto senza aprirlo. Il menu di una
 * singola riga resta quello del clic destro.
 */
public final class AggregatePanel extends VBox {
    private final Label title = new Label(I18n.t("features.aggregate.title"));
    private final List<Label> names = new ArrayList<>();
    private final List<Label> values = new ArrayList<>();
    private final GridPane grid;
    private Aggregates.Result result = Aggregates.Result.EMPTY;

    /** Un pannello vuoto. */
    public AggregatePanel() {
        getStyleClass().add("aggregate-panel");
        title.getStyleClass().add("feature-subtitle");
        GridPane grid = new GridPane();
        grid.setHgap(12);
        grid.setVgap(3);
        String[] labels = {I18n.t("features.aggregate.count"), I18n.t("features.aggregate.distinct"),
            I18n.t("features.aggregate.nulls"), I18n.t("features.aggregate.sum"), I18n.t("features.aggregate.average"),
            I18n.t("features.aggregate.min"), I18n.t("features.aggregate.max")};
        for (int i = 0; i < labels.length; i++) {
            Label name = new Label(labels[i]);
            name.getStyleClass().add("aggregate-name");
            Label value = new Label();
            value.getStyleClass().add("aggregate-value");
            value.setMaxWidth(Double.MAX_VALUE);
            int index = i;
            ContextMenu menu = new ContextMenu();
            MenuItem copyOne = new MenuItem(I18n.t("features.aggregate.copyValue"));
            copyOne.setOnAction(e -> FeatureSupport.copy(values.get(index).getText()));
            MenuItem copyAll = new MenuItem(I18n.t("features.aggregate.copyAll"));
            copyAll.setOnAction(e -> FeatureSupport.copy(text()));
            menu.getItems().addAll(copyOne, copyAll);
            value.setContextMenu(menu);
            name.setContextMenu(menu);
            GridPane.setHgrow(value, Priority.ALWAYS);
            grid.addRow(i, name, value);
            names.add(name);
            values.add(value);
        }
        // Dalla tastiera: la griglia prende il fuoco, si legge come testo e si copia tutta.
        grid.getStyleClass().add("aggregate-grid");
        grid.setFocusTraversable(true);
        grid.setAccessibleRole(javafx.scene.AccessibleRole.TEXT);
        grid.setAccessibleRoleDescription(title.getText());
        ContextMenu gridMenu = new ContextMenu();
        MenuItem copyGrid = new MenuItem(I18n.t("features.aggregate.copyAll"));
        copyGrid.setOnAction(e -> FeatureSupport.copy(text()));
        gridMenu.getItems().add(copyGrid);
        deer.client.app.ui.A11y.contextMenuKey(grid, at -> gridMenu.show(grid, at.getX(), at.getY()));
        javafx.scene.input.KeyCombination copyKey = new javafx.scene.input.KeyCodeCombination(
                javafx.scene.input.KeyCode.C, javafx.scene.input.KeyCombination.SHORTCUT_DOWN);
        grid.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            if (copyKey.match(e)) {
                FeatureSupport.copy(text());
                e.consume();
            }
        });
        grid.setOnMousePressed(e -> grid.requestFocus());
        this.grid = grid;
        setSpacing(6);
        setPadding(new Insets(8));
        getChildren().addAll(title, grid);
        show(result);
    }

    /** Ricalcola con questi valori. */
    public void setValues(List<?> selected) {
        show(Aggregates.compute(selected));
    }

    /** Svuota il pannello. */
    public void clear() {
        show(Aggregates.Result.EMPTY);
    }

    /** Le statistiche mostrate ora. */
    public Aggregates.Result result() {
        return result;
    }

    /** Le statistiche come testo, una per riga: nome, tabulazione, valore. */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            sb.append(names.get(i).getText()).append('\t').append(values.get(i).getText()).append('\n');
        }
        return sb.toString();
    }

    private void show(Aggregates.Result r) {
        result = r;
        set(0, Long.toString(r.count()));
        set(1, Long.toString(r.distinct()));
        set(2, Long.toString(r.nulls()));
        set(3, opt(r.sum()));
        set(4, opt(r.average()));
        set(5, opt(r.min()));
        set(6, opt(r.max()));
        // Ciò che il lettore di schermo legge quando la griglia ha il fuoco: «Conteggio 3, Somma 12, …».
        StringBuilder spoken = new StringBuilder();
        for (int i = 0; i < names.size(); i++) {
            spoken.append(i == 0 ? "" : ", ").append(names.get(i).getText()).append(' ')
                    .append(values.get(i).getText());
        }
        grid.setAccessibleText(spoken.toString());
    }

    private void set(int i, String text) {
        Label v = values.get(i);
        v.setText(text.isEmpty() ? "—" : text);
        v.getStyleClass().remove("muted");
        if (text.isEmpty()) {
            v.getStyleClass().add("muted");
        }
    }

    private static String opt(Optional<?> value) {
        return value.map(Aggregates::format).orElse("");
    }
}
