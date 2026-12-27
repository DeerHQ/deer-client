package deer.client.app.grid;

import deer.client.analysis.keys.VirtualKey;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.widgets.ValueFormats;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.animation.PauseTransition;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TitledPane;
import javafx.scene.input.MouseButton;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

/**
 * Il pannello «Riferimenti» della griglia: per la riga scelta, le righe di
 * altre tabelle che la puntano con una chiave esterna (vera o virtuale), una
 * sezione per chiave con il conteggio. Aprendo una sezione le righe si
 * leggono in una piccola griglia; un doppio clic apre quella riga, «Apri»
 * apre tutte le righe in un editor. Le query le esegue chi ospita la vista,
 * con il dialetto e i valori legati ai segnaposto ({@link ReferenceQueries}).
 */
public final class ReferencesPanel extends BorderPane {
    /** Le righe lette al massimo per sezione. */
    public static final int MAX_ROWS = 100;

    /** Chi conosce i riferimenti e legge le righe. */
    public interface Source {
        /** I riferimenti in entrata della tabella delle righe mostrate. */
        List<Reference> incoming();

        /** Quante righe puntano ai valori dati. */
        CompletableFuture<Long> count(Reference reference, List<Object> values);

        /** Le righe che puntano ai valori dati, al più {@code limit}. */
        CompletableFuture<ExecutionResult.Rows> rows(Reference reference, List<Object> values, int limit);

        /** Apre una riga d'arrivo (doppio clic). */
        void openRow(Reference reference, List<ColumnInfo> columns, List<Object> row);

        /** Apre tutte le righe d'arrivo in un editor. */
        void openAll(Reference reference, List<Object> values);
    }

    private final VBox sections = new VBox(4);
    private final Label info = new Label();
    private final PauseTransition debounce = new PauseTransition(Duration.millis(250));
    private Source source;
    private Function<String, Object> currentRow;
    private int generation;

    public ReferencesPanel() {
        getStyleClass().addAll("grid-side-panel", "references-panel");
        Label title = new Label(I18n.t("grid.refs.title"));
        title.getStyleClass().add("grid-panel-title");
        title.setGraphic(Icons.get(Icon.FOREIGN_KEY));
        info.getStyleClass().add("muted");
        info.setWrapText(true);
        info.setPadding(new Insets(0, 8, 4, 8));
        setTop(new VBox(title, info));
        ScrollPane scroll = new ScrollPane(sections);
        scroll.setFitToWidth(true);
        setCenter(scroll);
        setMinWidth(220);
        debounce.setOnFinished(e -> reload());
        A11y.name(this, I18n.t("grid.refs.title"));
    }

    /** Imposta chi legge i riferimenti; {@code null} svuota il pannello. */
    public void setSource(Source source) {
        this.source = source;
        reload();
    }

    /**
     * La riga scelta, come funzione dal nome di una colonna al suo valore
     * ({@code null} se la colonna non c'è); {@code null} se non c'è riga.
     */
    public void showRow(Function<String, Object> row) {
        this.currentRow = row;
        debounce.playFromStart();
    }

    /** Le sezioni mostrate, per le prove. */
    public List<TitledPane> sections() {
        return sections.getChildren().stream().filter(TitledPane.class::isInstance).map(TitledPane.class::cast)
                .toList();
    }

    /** Rilegge subito i conteggi per la riga scelta. */
    public void reload() {
        debounce.stop();
        generation++;
        sections.getChildren().clear();
        if (source == null) {
            info.setText(I18n.t("grid.refs.unavailable"));
            return;
        }
        List<Reference> refs = source.incoming();
        if (refs.isEmpty()) {
            info.setText(I18n.t("grid.refs.none"));
            return;
        }
        if (currentRow == null) {
            info.setText(I18n.t("grid.refs.pickRow"));
            return;
        }
        info.setText(I18n.t("grid.refs.count", refs.size()));
        int gen = generation;
        for (Reference ref : refs) {
            List<Object> values = new ArrayList<>();
            boolean complete = true;
            for (String c : ref.columns()) {
                Object v = currentRow.apply(c);
                complete &= v != null;
                values.add(v);
            }
            sections.getChildren().add(section(ref, values, complete, gen));
        }
    }

    private TitledPane section(Reference ref, List<Object> values, boolean complete, int gen) {
        String base = ref.targetQualifiedName() + " (" + String.join(", ", ref.targetColumns()) + ")"
                + (VirtualKey.isVirtual(ref.name()) ? " · " + I18n.t("grid.vkey.virtual") : "");
        TitledPane pane = new TitledPane();
        pane.setText(base + " · …");
        pane.setExpanded(false);
        pane.setAnimated(false);
        TableView<List<Object>> table = A11y.name(new TableView<>(), base);
        table.setPrefHeight(180);
        table.setPlaceholder(new Label(I18n.t("nav.loading")));
        Button open = Icons.with(new Button(I18n.t("grid.refs.openAll")), Icon.EXTERNAL);
        open.setOnAction(e -> source.openAll(ref, values));
        open.setDisable(!complete);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label hint = new Label(I18n.t("grid.refs.doubleClick"));
        hint.getStyleClass().add("muted");
        HBox bar = new HBox(6, hint, spacer, open);
        bar.setAlignment(Pos.CENTER_LEFT);
        VBox content = new VBox(4, table, bar);
        pane.setContent(content);
        if (!complete) {
            pane.setText(base + " · 0");
            pane.setDisable(true);
            return pane;
        }
        Fx.on(source.count(ref, values), n -> {
            if (gen == generation) {
                pane.setText(base + " · " + n);
                pane.getStyleClass().removeAll("refs-empty", "refs-some");
                pane.getStyleClass().add(n == 0 ? "refs-empty" : "refs-some");
            }
        }, e -> pane.setText(base + " · ✗ " + Fx.message(e)));
        boolean[] loaded = {false};
        pane.expandedProperty().addListener((o, a, b) -> {
            if (b && !loaded[0]) {
                loaded[0] = true;
                Fx.on(source.rows(ref, values, MAX_ROWS), rows -> fill(table, ref, rows),
                        e -> table.setPlaceholder(new Label("✗ " + Fx.message(e))));
            }
        });
        return pane;
    }

    private void fill(TableView<List<Object>> table, Reference ref, ExecutionResult.Rows rows) {
        table.getColumns().clear();
        List<ColumnInfo> cols = rows.columns();
        for (int i = 0; i < cols.size(); i++) {
            int index = i;
            TableColumn<List<Object>, Object> c = new TableColumn<>(cols.get(i).label());
            c.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(index < cd.getValue().size()
                    ? cd.getValue().get(index) : null));
            c.setCellFactory(x -> new TableCell<>() {
                @Override
                protected void updateItem(Object item, boolean empty) {
                    super.updateItem(item, empty);
                    getStyleClass().remove("cell-null");
                    if (empty) {
                        setText(null);
                    } else if (item == null) {
                        setText("[NULL]");
                        getStyleClass().add("cell-null");
                    } else {
                        setText(ValueFormats.oneLine(GridValues.text(item)));
                    }
                }
            });
            c.setPrefWidth(Math.max(70, Math.min(200, cols.get(i).label().length() * 9 + 30)));
            table.getColumns().add(c);
        }
        table.getItems().setAll(rows.rows());
        table.setPlaceholder(new Label(I18n.t("grid.refs.noRows")));
        table.setRowFactory(t -> {
            javafx.scene.control.TableRow<List<Object>> row = new javafx.scene.control.TableRow<>();
            row.setOnMouseClicked(e -> {
                if (e.getButton() == MouseButton.PRIMARY && e.getClickCount() == 2 && row.getItem() != null) {
                    source.openRow(ref, cols, row.getItem());
                }
            });
            return row;
        });
        if (rows.hasMore()) {
            table.setTooltip(new javafx.scene.control.Tooltip(I18n.t("grid.refs.more", MAX_ROWS)));
        }
    }
}
