package deer.client.app.notebook;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.editor.SqlCellEditor;
import deer.client.app.grid.ChartKind;
import deer.client.app.grid.ChartPanel;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.JavaFxTexts;
import deer.client.app.widgets.MarkdownNodes;
import deer.client.core.ConnectionProfile;
import deer.client.db.Aggregation;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * Una cella del notebook a schermo: un'intestazione con il tipo, i
 * comandi per spostarla e toglierla, e il contenuto. Le tre specie sono
 * {@link Sql}, {@link Markdown} e {@link Chart}; ognuna sa dare la sua
 * {@link Notebook.Cell} per il salvataggio.
 */
abstract sealed class CellView extends VBox permits CellView.Sql, CellView.Markdown, CellView.Chart {
    /** Che cosa la cella chiede al notebook. */
    interface Host {
        void changed();

        void select(CellView cell);

        void move(CellView cell, int delta);

        void remove(CellView cell);

        void run(Sql cell);

        /** La cella ha cambiato connessione: il suo vecchio risultato non è più utilizzabile. */
        void connectionChanged(Sql cell);

        /** Una cella SQL ha un nuovo nome valido da usare nei grafici. */
        void sqlRenamed(String before, String after);

        List<ConnectionProfile> profiles();

        /** I nomi delle celle SQL, nell'ordine. */
        List<String> sqlLabels();

        /** Il risultato salvato della cella SQL col nome dato. */
        Optional<Notebook.Result> resultOf(String label);

        /** Vero se quel risultato è di un testo che la cella SQL non ha più. */
        boolean outdated(String label);

        /** Il testo di una cella SQL è tornato quello del suo risultato, o non lo è più. */
        void outdatedChanged();

        /** Quante righe di ogni risultato restano nel file. */
        int savedRows();

        void openLink(String url);
    }

    final String id;
    final Host host;
    final HBox header = new HBox(6);
    private final Label kindLabel = new Label();

    CellView(String id, Host host, String kindText, String style) {
        this.id = id;
        this.host = host;
        getStyleClass().addAll("nb-cell", style);
        setSpacing(6);
        kindLabel.setText(kindText);
        kindLabel.getStyleClass().add("nb-kind");
        kindLabel.setMinWidth(Region.USE_PREF_SIZE);
        header.getStyleClass().add("nb-cell-header");
        header.setAlignment(Pos.CENTER_LEFT);
        addEventFilter(MouseEvent.MOUSE_PRESSED, e -> host.select(this));
        focusWithinProperty().addListener((o, a, b) -> {
            if (b) {
                host.select(this);
            }
        });
    }

    /** Mette nell'intestazione il tipo, i controlli dati e i comandi di spostamento. */
    final void buildHeader(Node... controls) {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Button up = Icons.only(new Button(), Icon.CHEVRON_UP, I18n.t("notebook.cell.up"));
        Button down = Icons.only(new Button(), Icon.CHEVRON_DOWN, I18n.t("notebook.cell.down"));
        Button delete = Icons.only(new Button(), Icon.TRASH, I18n.t("notebook.cell.delete"));
        up.setOnAction(e -> host.move(this, -1));
        down.setOnAction(e -> host.move(this, 1));
        delete.setOnAction(e -> host.remove(this));
        for (Button b : List.of(up, down, delete)) {
            b.getStyleClass().add("nb-tool");
        }
        header.getChildren().add(kindLabel);
        header.getChildren().addAll(controls);
        header.getChildren().addAll(spacer, up, down, delete);
        getChildren().addFirst(header);
    }

    /** La cella da salvare. */
    abstract Notebook.Cell toCell();

    /** Il nome della cella, per il lettore di schermo e i messaggi. */
    abstract String describe();

    // ================================================================== SQL

    /** Una cella SQL: connessione, nome, editor, risultato salvato. */
    static final class Sql extends CellView {
        final SqlCellEditor editor;
        final ComboBox<ConnectionProfile> connection = new ComboBox<>();
        final TextField label = new TextField();
        final Button run = Icons.with(new Button(I18n.t("notebook.cell.run")), Icon.RUN);
        private final Label summary = new Label();
        private final StackPane output = new StackPane();
        private Notebook.ConnectionRef missing;
        private Notebook.Result result;
        private boolean outdated;
        private String lastLabel;
        /** L'ultimo nome valido durante l'inserimento, anche prima che il campo perda il fuoco. */
        private String chartLabel;

        Sql(AppContext app, Host host, Notebook.Cell cell) {
            super(cell.id(), host, I18n.t("notebook.kind.sql"), "nb-sql");
            label.setText(cell.label());
            lastLabel = cell.label();
            chartLabel = cell.label();
            label.setPrefColumnCount(8);
            A11y.name(label, I18n.t("notebook.cell.label"));
            label.setTooltip(new javafx.scene.control.Tooltip(I18n.t("notebook.cell.labelTip")));
            label.textProperty().addListener((o, a, b) -> {
                boolean ok = b != null && Notebook.LABEL.matcher(b).matches() && host.sqlLabels().stream()
                        .filter(x -> x.equalsIgnoreCase(b)).count() <= 1;
                label.getStyleClass().remove("nb-invalid");
                if (!ok) {
                    label.getStyleClass().add("nb-invalid");
                } else if (!b.equals(chartLabel)) {
                    String previous = chartLabel;
                    chartLabel = b;
                    host.sqlRenamed(previous, b);
                }
                host.changed();
            });
            label.focusedProperty().addListener((o, a, focused) -> {
                if (!focused) {
                    String v = label.getText();
                    if (v == null || !Notebook.LABEL.matcher(v).matches()) {
                        label.setText(lastLabel);
                    } else {
                        lastLabel = v;
                    }
                }
            });
            A11y.name(connection, I18n.t("notebook.cell.connection"));
            connection.setPromptText(I18n.t("notebook.cell.chooseConnection"));
            connection.setItems(FXCollections.observableArrayList(host.profiles()));
            connection.setConverter(new StringConverter<>() {
                @Override
                public String toString(ConnectionProfile p) {
                    return p == null ? "" : p.name();
                }

                @Override
                public ConnectionProfile fromString(String s) {
                    return null;
                }
            });
            ConnectionProfile chosen = resolve(host.profiles(), cell.connection());
            if (chosen == null && cell.connection() != null) {
                missing = cell.connection();
                connection.setPromptText(I18n.t("notebook.cell.missingConnection",
                        missing.name() == null ? missing.id() : missing.name()));
            }
            connection.setValue(chosen);
            connection.valueProperty().addListener((o, a, b) -> {
                missing = null;
                editor().connectionChanged();
                host.connectionChanged(this);
            });
            editor = new SqlCellEditor(app, () -> Optional.ofNullable(connection.getValue()), cell.text());
            editor.setOnRun(() -> host.run(this));
            editor.area().textProperty().addListener((o, a, b) -> {
                boolean now = result != null && result.outdatedFor(b);
                if (now != outdated && !run.isDisabled()) {
                    showSummary();
                    host.outdatedChanged();
                }
                host.changed();
            });
            editor.area().setPrefHeight(Math.max(70, Math.min(320, 22 * (cell.text() == null ? 3
                    : cell.text().split("\n", -1).length + 1))));
            editor.area().setMinHeight(70);
            run.getStyleClass().addAll("accent", "nb-run");
            run.setOnAction(e -> host.run(this));
            run.setTooltip(new javafx.scene.control.Tooltip(I18n.t("notebook.cell.runTip")));
            Label nameLabel = new Label(I18n.t("notebook.cell.name"));
            A11y.labelled(nameLabel, label);
            buildHeader(run, nameLabel, label, connection);
            summary.getStyleClass().addAll("muted", "nb-summary");
            summary.setWrapText(true);
            output.getStyleClass().add("nb-output");
            getChildren().addAll(editor.area(), summary, output);
            setResult(cell.result());
        }

        private SqlCellEditor editor() {
            return editor;
        }

        /** La connessione del file: per identificativo, altrimenti per nome. */
        static ConnectionProfile resolve(List<ConnectionProfile> all, Notebook.ConnectionRef ref) {
            if (ref == null) {
                return null;
            }
            for (ConnectionProfile p : all) {
                if (p.id().equals(ref.id())) {
                    return p;
                }
            }
            for (ConnectionProfile p : all) {
                if (ref.name() != null && p.name().equals(ref.name())) {
                    return p;
                }
            }
            return null;
        }

        String label() {
            return label.getText() == null ? "" : label.getText().strip();
        }

        Optional<ConnectionProfile> profile() {
            return Optional.ofNullable(connection.getValue());
        }

        Notebook.Result result() {
            return result;
        }

        /** Mostra il risultato (quello salvato, già mascherato). */
        void setResult(Notebook.Result r) {
            this.result = r;
            output.getChildren().clear();
            showSummary();
            if (r == null) {
                return;
            }
            if (r.error() != null) {
                Label error = new Label(r.error());
                error.getStyleClass().add("nb-error-text");
                error.setWrapText(true);
                error.setMaxWidth(Double.MAX_VALUE);
                StackPane.setAlignment(error, Pos.TOP_LEFT);
                output.getChildren().add(error);
                return;
            }
            if (!r.columns().isEmpty()) {
                output.getChildren().add(table(r));
            }
        }

        /**
         * La riga sopra il risultato: quando, quante righe, quante ne vanno nel file con l'impostazione di
         * adesso, e se il testo della cella è cambiato dopo l'esecuzione.
         */
        void showSummary() {
            outdated = result != null && result.outdatedFor(editor.text());
            summary.getStyleClass().remove("nb-outdated");
            if (outdated) {
                summary.getStyleClass().add("nb-outdated");
            }
            summary.setText(result == null ? I18n.t("notebook.result.none") : NotebookExport.summary(
                    toCell().withResult(result.limited(host.savedRows()))));
        }

        boolean outdated() {
            return outdated;
        }

        /** Mostra che la cella è in esecuzione. */
        void running(boolean on) {
            run.setDisable(on);
            if (on) {
                summary.setText(I18n.t("notebook.cell.running"));
            }
        }

        private static TableView<List<String>> table(Notebook.Result r) {
            TableView<List<String>> t = JavaFxTexts.placeholder(new TableView<>());
            A11y.name(t, I18n.t("notebook.result.table"));
            t.getStyleClass().add("nb-result");
            for (int i = 0; i < r.columns().size(); i++) {
                int index = i;
                Notebook.Column c = r.columns().get(i);
                TableColumn<List<String>, String> col = new TableColumn<>(c.name());
                col.setCellValueFactory(v -> {
                    List<String> row = v.getValue();
                    String s = index < row.size() ? row.get(index) : null;
                    return new ReadOnlyStringWrapper(s == null ? "NULL" : s);
                });
                col.setPrefWidth(Math.max(80, Math.min(260, 9 * Math.max(c.name().length(), 8))));
                t.getColumns().add(col);
            }
            t.setItems(FXCollections.observableArrayList(r.rows()));
            t.setPrefHeight(Math.min(280, 30 + 25 * Math.max(1, r.rows().size())));
            t.setMinHeight(Region.USE_PREF_SIZE);
            return t;
        }

        @Override
        Notebook.Cell toCell() {
            ConnectionProfile p = connection.getValue();
            Notebook.ConnectionRef ref = p != null ? new Notebook.ConnectionRef(p.id(), p.name()) : missing;
            return new Notebook.Cell(id, Notebook.Kind.SQL, label(), ref, editor.text(), null, result);
        }

        @Override
        String describe() {
            return label();
        }
    }

    // ============================================================= Markdown

    /** Una cella di testo: Markdown in modifica, nodi JavaFX in lettura. */
    static final class Markdown extends CellView {
        final TextArea source = new TextArea();
        final ToggleButton edit = Icons.with(new ToggleButton(I18n.t("notebook.cell.edit")), Icon.EDIT);
        private final StackPane body = new StackPane();

        Markdown(Host host, Notebook.Cell cell) {
            super(cell.id(), host, I18n.t("notebook.kind.markdown"), "nb-markdown");
            source.setText(cell.text() == null ? "" : cell.text());
            source.setWrapText(true);
            source.setPrefRowCount(5);
            source.getStyleClass().add("nb-markdown-source");
            A11y.name(source, I18n.t("notebook.cell.markdownSource"));
            source.textProperty().addListener((o, a, b) -> host.changed());
            edit.getStyleClass().add("nb-tool");
            edit.setOnAction(e -> show(edit.isSelected()));
            buildHeader(edit);
            body.getStyleClass().add("nb-markdown-body");
            getChildren().add(body);
            show(source.getText().isBlank());
        }

        /** In modifica (il testo) o in lettura (il Markdown disegnato). */
        void show(boolean editing) {
            edit.setSelected(editing);
            body.getChildren().clear();
            if (editing) {
                body.getChildren().add(source);
                source.requestFocus();
            } else {
                VBox rendered = MarkdownNodes.render(source.getText(), host::openLink);
                rendered.setOnMouseClicked(e -> {
                    if (e.getClickCount() == 2) {
                        show(true);
                    }
                });
                if (rendered.getChildren().isEmpty()) {
                    Label empty = new Label(I18n.t("notebook.cell.emptyText"));
                    empty.getStyleClass().add("muted");
                    rendered.getChildren().add(empty);
                }
                body.getChildren().add(rendered);
            }
        }

        /** Vero se mostra il Markdown disegnato. */
        boolean rendered() {
            return !edit.isSelected();
        }

        @Override
        Notebook.Cell toCell() {
            return new Notebook.Cell(id, Notebook.Kind.MARKDOWN, null, null, source.getText(), null, null);
        }

        @Override
        String describe() {
            return I18n.t("notebook.kind.markdown");
        }
    }

    // =============================================================== Grafico

    /** Una cella grafico: il pannello «Grafico» della griglia sul risultato di una cella SQL. */
    static final class Chart extends CellView {
        final ComboBox<String> source = new ComboBox<>();
        final ChartPanel panel = new ChartPanel();
        private final Label outdated = new Label(I18n.t("notebook.result.outdated"));
        private Notebook.ChartSpec spec;
        private boolean loading;

        Chart(AppContext app, Host host, Notebook.Cell cell) {
            super(cell.id(), host, I18n.t("notebook.kind.chart"), "nb-chart");
            spec = cell.chart() == null ? new Notebook.ChartSpec(null, null, null, null, null) : cell.chart();
            A11y.name(source, I18n.t("notebook.chart.source"));
            source.setPromptText(I18n.t("notebook.chart.chooseSource"));
            Label of = new Label(I18n.t("notebook.chart.sourceLabel"));
            A11y.labelled(of, source);
            buildHeader(of, source);
            panel.setFileWork(app.fileWork());
            panel.setPrefHeight(340);
            panel.setMinHeight(300);
            panel.getStyleClass().add("nb-chart-panel");
            outdated.getStyleClass().addAll("muted", "nb-summary", "nb-outdated");
            outdated.setWrapText(true);
            outdated.managedProperty().bind(outdated.visibleProperty());
            getChildren().addAll(outdated, panel);
            refreshSources();
            source.setValue(spec.source());
            source.valueProperty().addListener((o, a, b) -> {
                if (!loading) {
                    spec = new Notebook.ChartSpec(b, null, null, null, null);
                    panel.setData(List.of(), List.of(), true);
                    refresh();
                    host.changed();
                }
            });
            // Ogni cambio nei controlli del pannello è un cambio del notebook.
            panel.addEventHandler(javafx.event.ActionEvent.ACTION, e -> host.changed());
            refresh();
        }

        /** Aggiorna l'elenco delle celle SQL da cui si può disegnare. */
        void refreshSources() {
            refreshSources(source.getValue());
        }

        /** Segue una rinomina senza azzerare le impostazioni del grafico. */
        void sourceRenamed(String before, String after) {
            String current = source.getValue();
            refreshSources(current != null && current.equalsIgnoreCase(before) ? after : current);
        }

        private void refreshSources(String current) {
            loading = true;
            try {
                List<String> labels = new ArrayList<>(host.sqlLabels());
                if (current != null && !labels.contains(current)) {
                    labels.add(current);
                }
                source.getItems().setAll(labels);
                source.setValue(current);
            } finally {
                loading = false;
            }
        }

        String sourceLabel() {
            return source.getValue();
        }

        /** Ridisegna dal risultato salvato della cella di origine, con le scelte salvate. */
        void refresh() {
            Notebook.ChartSpec keep = spec();
            showOutdated();
            Optional<Notebook.Result> r = keep.source() == null ? Optional.empty() : host.resultOf(keep.source());
            if (r.isEmpty() || r.get().error() != null || r.get().columns().isEmpty()) {
                spec = keep;
                panel.setData(List.of(), List.of(), true);
                return;
            }
            panel.setData(NotebookResults.columns(r.get()), NotebookResults.values(r.get()), !r.get().truncated());
            boolean known = r.get().columns().stream().anyMatch(c -> c.name().equals(keep.x()));
            if (keep.x() != null && known) {
                ChartKind kind = parse(ChartKind.class, keep.type(), ChartKind.BAR);
                Aggregation fn = parse(Aggregation.class, keep.function(), Aggregation.SUM);
                panel.configure(kind, keep.x(), keep.y(), fn);
            }
            spec = keep;
        }

        /** Dice se il grafico è disegnato sul risultato di una query che intanto è cambiata. */
        void showOutdated() {
            outdated.setVisible(source.getValue() != null && host.outdated(source.getValue()));
        }

        boolean outdated() {
            return outdated.isVisible();
        }

        private static <E extends Enum<E>> E parse(Class<E> type, String name, E fallback) {
            if (name == null) {
                return fallback;
            }
            try {
                return Enum.valueOf(type, name);
            } catch (IllegalArgumentException e) {
                return fallback;
            }
        }

        /** Le scelte di adesso: quelle del pannello se ha dati, altrimenti quelle lette dal file. */
        Notebook.ChartSpec spec() {
            ChartPanel.Configuration c = panel.configuration();
            String src = source.getValue();
            if (panel.chart() == null || c.x() == null) {
                return new Notebook.ChartSpec(src, spec.type(), spec.x(), spec.y(), spec.function());
            }
            return new Notebook.ChartSpec(src, c.kind() == null ? null : c.kind().name(), c.x(), c.y(),
                    c.function() == null ? null : c.function().name());
        }

        @Override
        Notebook.Cell toCell() {
            return new Notebook.Cell(id, Notebook.Kind.CHART, null, null, null, spec(), null);
        }

        @Override
        String describe() {
            return I18n.t("notebook.kind.chart");
        }
    }
}
