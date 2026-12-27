package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.widgets.ValueFormats;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * «Confronta»: due righe, o due risultati con le stesse colonne, fianco a
 * fianco, con le celle diverse evidenziate. Le righe di due risultati si
 * accoppiano per le colonne chiave scelte dall'utente
 * ({@link RowComparison#compare}).
 */
public final class CompareView {
    /** La classe di stile delle celle diverse. */
    public static final String DIFF = "compare-diff";

    private CompareView() {}

    /**
     * Apre il confronto di due righe con le stesse colonne: una riga per
     * colonna, con i due valori accanto.
     */
    public static Stage showRows(List<String> names, List<Object> left, List<Object> right, String leftTitle,
            String rightTitle) {
        Set<Integer> diff = RowComparison.differing(left, right);
        List<Integer> indexes = new ArrayList<>();
        for (int i = 0; i < names.size(); i++) {
            indexes.add(i);
        }
        TableView<Integer> table = A11y.name(
                JavaFxTexts.placeholder(new TableView<>(FXCollections.observableArrayList(indexes))),
                I18n.t("grid.compare.title"));
        TableColumn<Integer, Object> name = new TableColumn<>(I18n.t("object.column"));
        name.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(names.get(cd.getValue())));
        name.setPrefWidth(180);
        table.getColumns().add(name);
        table.getColumns().add(valueColumn(leftTitle, i -> i < left.size() ? left.get(i) : null, diff::contains));
        table.getColumns().add(valueColumn(rightTitle, i -> i < right.size() ? right.get(i) : null, diff::contains));
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        CheckBox onlyDiff = new CheckBox(I18n.t("grid.compare.onlyDiff"));
        onlyDiff.setOnAction(e -> table.getItems().setAll(indexes.stream()
                .filter(i -> !onlyDiff.isSelected() || diff.contains(i)).toList()));
        Label summary = new Label(diff.isEmpty() ? I18n.t("grid.compare.same")
                : I18n.t("grid.compare.rowsDiffer", diff.size()));
        return window(I18n.t("grid.compare.title"), table, new HBox(12, summary, onlyDiff));
    }

    /** Apre il confronto di due risultati già accoppiati. */
    public static Stage showResults(RowComparison.Result result, String leftTitle, String rightTitle) {
        TableView<RowComparison.Pair> table = A11y.name(JavaFxTexts.placeholder(new TableView<>(
                FXCollections.observableArrayList(result.pairs()))), I18n.t("grid.compare.title"));
        TableColumn<RowComparison.Pair, Object> status = new TableColumn<>(I18n.t("grid.compare.status"));
        status.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(statusText(cd.getValue().status())));
        status.setPrefWidth(110);
        table.getColumns().add(status);
        for (int i = 0; i < result.columns().size(); i++) {
            int c = i;
            int r = result.rightIndex().get(i);
            TableColumn<RowComparison.Pair, Object> group = new TableColumn<>(result.columns().get(i));
            group.getColumns().add(pairColumn(leftTitle, p -> p.left() == null ? Missing.INSTANCE
                    : c < p.left().size() ? p.left().get(c) : null, p -> p.differing().contains(c)));
            group.getColumns().add(pairColumn(rightTitle, p -> p.right() == null || r < 0 ? Missing.INSTANCE
                    : r < p.right().size() ? p.right().get(r) : null, p -> p.differing().contains(c)));
            table.getColumns().add(group);
        }
        CheckBox onlyDiff = new CheckBox(I18n.t("grid.compare.onlyDiff"));
        onlyDiff.setOnAction(e -> table.getItems().setAll(result.pairs().stream()
                .filter(p -> !onlyDiff.isSelected() || !p.same()).toList()));
        Label summary = new Label(I18n.t("grid.compare.resultSummary",
                result.count(RowComparison.Status.SAME), result.count(RowComparison.Status.DIFFERENT),
                result.count(RowComparison.Status.ONLY_LEFT), result.count(RowComparison.Status.ONLY_RIGHT)));
        return window(I18n.t("grid.compare.title"), table, new HBox(12, summary, onlyDiff));
    }

    /** Un valore che manca perché la riga c'è solo dall'altra parte. */
    private enum Missing {
        INSTANCE;

        @Override
        public String toString() {
            return "—";
        }
    }

    private static String statusText(RowComparison.Status s) {
        return switch (s) {
            case SAME -> I18n.t("grid.compare.statusSame");
            case DIFFERENT -> I18n.t("grid.compare.statusDifferent");
            case ONLY_LEFT -> I18n.t("grid.compare.statusOnlyLeft");
            case ONLY_RIGHT -> I18n.t("grid.compare.statusOnlyRight");
        };
    }

    private static TableColumn<Integer, Object> valueColumn(String title, Function<Integer, Object> value,
            java.util.function.Predicate<Integer> differs) {
        TableColumn<Integer, Object> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        c.setCellFactory(x -> new DiffCell<>(differs));
        c.setPrefWidth(260);
        return c;
    }

    private static TableColumn<RowComparison.Pair, Object> pairColumn(String title,
            Function<RowComparison.Pair, Object> value, java.util.function.Predicate<RowComparison.Pair> differs) {
        TableColumn<RowComparison.Pair, Object> c = new TableColumn<>(title);
        c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        c.setCellFactory(x -> new DiffCell<>(differs));
        c.setPrefWidth(110);
        c.setSortable(false);
        return c;
    }

    /** Una cella che si evidenzia quando la riga dice che è diversa. */
    private static final class DiffCell<S> extends TableCell<S, Object> {
        private final java.util.function.Predicate<S> differs;

        DiffCell(java.util.function.Predicate<S> differs) {
            this.differs = differs;
        }

        @Override
        protected void updateItem(Object item, boolean empty) {
            super.updateItem(item, empty);
            getStyleClass().removeAll(DIFF, "cell-null");
            S row = empty || getTableRow() == null ? null : getTableRow().getItem();
            if (empty || row == null) {
                setText(null);
                return;
            }
            setText(item == null ? "[NULL]" : ValueFormats.oneLine(GridValues.text(item)));
            if (item == null) {
                getStyleClass().add("cell-null");
            }
            if (differs.test(row)) {
                getStyleClass().add(DIFF);
            }
        }
    }

    private static Stage window(String title, TableView<?> table, HBox bar) {
        bar.setPadding(new Insets(6, 8, 6, 8));
        BorderPane root = new BorderPane(table);
        root.setTop(bar);
        root.getStyleClass().add("compare-view");
        Stage stage = new Stage();
        stage.initOwner(Fx.mainWindow());
        stage.setTitle(title);
        Scene scene = new Scene(root, 900, 560);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().setAll(Fx.mainWindow().getScene().getStylesheets());
        }
        stage.setScene(scene);
        stage.show();
        return stage;
    }

    /**
     * Chiede le colonne chiave con cui accoppiare le righe di due risultati.
     *
     * @param columns le colonne comuni
     * @param suggested quelle da proporre spuntate
     * @return le chiavi scelte (anche nessuna: si confronta per posizione), se l'utente conferma
     */
    public static Optional<List<String>> chooseKeys(List<String> columns, List<String> suggested) {
        Dialog<List<String>> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.compare.keysTitle"));
        d.setHeaderText(I18n.t("grid.compare.keysHeader"));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        List<CheckBox> boxes = new ArrayList<>();
        VBox list = new VBox(4);
        for (String c : columns) {
            CheckBox b = new CheckBox(c);
            b.setMnemonicParsing(false);
            b.setSelected(suggested.stream().anyMatch(s -> s.equalsIgnoreCase(c)));
            boxes.add(b);
            list.getChildren().add(b);
        }
        ScrollPane scroll = new ScrollPane(list);
        scroll.setFitToWidth(true);
        scroll.setPrefSize(320, 260);
        d.getDialogPane().setContent(scroll);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResultConverter(b -> b == ButtonType.OK
                ? boxes.stream().filter(CheckBox::isSelected).map(CheckBox::getText).toList() : null);
        return d.showAndWait();
    }
}
