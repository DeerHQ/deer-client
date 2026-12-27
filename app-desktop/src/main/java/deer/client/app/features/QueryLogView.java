package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.collections.transformation.FilteredList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ContextMenu;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableRow;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;

/**
 * Il log delle query della sessione, come il «Query Manager» di DBeaver:
 * ora, connessione, istruzione su una riga, durata, righe ed esito, dalla più
 * recente. Si filtra per testo e per errori; il menu copia il SQL o lo apre
 * nell'editor. {@link #add(QueryLogEntry)} si può chiamare da qualsiasi thread.
 */
public final class QueryLogView extends BorderPane {
    /** Quante istruzioni si tengono al più; le più vecchie escono. */
    public static final int DEFAULT_MAX_ENTRIES = 5_000;
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final Consumer<QueryLogEntry> onOpenInEditor;
    private final ObservableList<QueryLogEntry> entries = FXCollections.observableArrayList();
    private final FilteredList<QueryLogEntry> filtered = new FilteredList<>(entries);
    private final TableView<QueryLogEntry> table = A11y.name(new TableView<>(filtered), I18n.t("access.queryLogTable"));
    private final TextField filter = new TextField();
    private final CheckBox onlyErrors = new CheckBox(I18n.t("features.log.onlyErrors"));
    private final Label count = new Label();
    private volatile int maxEntries = DEFAULT_MAX_ENTRIES;
    /** Le istruzioni non ancora mostrate, dalla più recente; solo sul thread JavaFX. */
    private final java.util.ArrayDeque<QueryLogEntry> arrived = new java.util.ArrayDeque<>();
    private final deer.client.app.ui.Paced pace = new deer.client.app.ui.Paced(this::showArrived, () -> 100);

    /**
     * Un log vuoto.
     *
     * @param onOpenInEditor riceve l'istruzione da aprire nell'editor SQL
     */
    public QueryLogView(Consumer<QueryLogEntry> onOpenInEditor) {
        this.onOpenInEditor = onOpenInEditor;
        build();
    }

    /** Aggiunge un'istruzione in cima; da qualsiasi thread. */
    public void add(QueryLogEntry entry) {
        Fx.later(() -> {
            arrived.addFirst(entry);
            if (arrived.size() > maxEntries) {
                arrived.removeLast();
            }
            pace.request();
        });
    }

    /** Mette in cima le istruzioni arrivate, tutte insieme: uno script ne esegue migliaia di seguito. */
    private void showArrived() {
        entries.addAll(0, List.copyOf(arrived));
        arrived.clear();
        int max = maxEntries;
        if (entries.size() > max) {
            entries.remove(max, entries.size());
        }
        updateCount();
    }

    /** Svuota il log; da qualsiasi thread. */
    public void clear() {
        Fx.later(() -> {
            arrived.clear();
            entries.clear();
            updateCount();
        });
    }

    /** Cambia quante istruzioni si tengono al più. */
    public void setMaxEntries(int max) {
        maxEntries = Math.max(1, max);
    }

    /** Le istruzioni, dalla più recente; da chiamare sul thread dell'interfaccia. */
    public List<QueryLogEntry> entries() {
        pace.now();
        return List.copyOf(entries);
    }

    private void build() {
        getStyleClass().add("query-log");
        filter.setPromptText(I18n.t("features.log.filter"));
        filter.textProperty().addListener((o, a, b) -> refilter());
        onlyErrors.selectedProperty().addListener((o, a, b) -> refilter());
        count.getStyleClass().add("muted");
        Button clear = FeatureSupport.button(I18n.t("features.log.clear"), null, this::clear);
        deer.client.app.ui.Icons.with(clear, deer.client.app.ui.Icon.TRASH);
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox.setHgrow(filter, Priority.SOMETIMES);
        filter.setPrefWidth(260);
        HBox bar = new HBox(8, filter, onlyErrors, spacer, count, clear);
        bar.setAlignment(Pos.CENTER_LEFT);
        bar.setPadding(new Insets(4, 6, 4, 6));
        bar.getStyleClass().add("feature-toolbar");
        setTop(bar);

        TableColumn<QueryLogEntry, QueryLogEntry> result = new TableColumn<>("");
        result.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue()));
        result.setCellFactory(c -> new TableCell<>() {
            {
                // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
                deer.client.app.ui.A11y.readGraphic(this);
            }

            @Override
            protected void updateItem(QueryLogEntry e, boolean empty) {
                super.updateItem(e, empty);
                getStyleClass().removeAll("log-ok", "log-error");
                if (empty || e == null) {
                    setText(null);
                    setTooltip(null);
                    return;
                }
                setText(e.success() ? "✔" : "✖");
                getStyleClass().add(e.success() ? "log-ok" : "log-error");
                setTooltip(e.success() ? null : new Tooltip(e.error()));
            }
        });
        result.setPrefWidth(30);
        result.setSortable(false);
        table.getColumns().add(result);
        table.getColumns().add(text(I18n.t("features.log.col.time"),
                e -> TIME.format(e.time().atZone(ZoneId.systemDefault())), 70));
        table.getColumns().add(text(I18n.t("features.log.col.connection"), QueryLogEntry::connection, 140));
        TableColumn<QueryLogEntry, String> sql = text(I18n.t("features.log.col.sql"), QueryLogEntry::oneLine, 420);
        sql.getStyleClass().add("log-sql");
        table.getColumns().add(sql);
        TableColumn<QueryLogEntry, String> duration = text(I18n.t("features.log.col.duration"),
                QueryLogEntry::durationText, 80);
        duration.getStyleClass().add("cell-number");
        table.getColumns().add(duration);
        TableColumn<QueryLogEntry, String> rows = text(I18n.t("features.log.col.rows"),
                e -> e.rows() < 0 ? "" : Long.toString(e.rows()), 70);
        rows.getStyleClass().add("cell-number");
        table.getColumns().add(rows);
        table.setPlaceholder(new deer.client.app.ui.EmptyState(deer.client.app.ui.Icon.HISTORY,
                I18n.t("features.log.empty"), I18n.t("features.log.emptyText")).compact());
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_LAST_COLUMN);

        MenuItem copy = new MenuItem(I18n.t("features.log.copySql"));
        copy.setOnAction(e -> copySelected());
        MenuItem open = new MenuItem(I18n.t("features.log.openInEditor"));
        open.setOnAction(e -> {
            QueryLogEntry entry = table.getSelectionModel().getSelectedItem();
            if (entry != null) {
                onOpenInEditor.accept(entry);
            }
        });
        ContextMenu menu = new ContextMenu(copy, open);
        menu.setOnShowing(e -> {
            boolean none = table.getSelectionModel().getSelectedItems().isEmpty();
            copy.setDisable(none);
            open.setDisable(table.getSelectionModel().getSelectedItems().size() != 1);
        });
        table.setContextMenu(menu);
        table.getSelectionModel().setSelectionMode(javafx.scene.control.SelectionMode.MULTIPLE);
        table.setRowFactory(t -> {
            TableRow<QueryLogEntry> row = new TableRow<>() {
                @Override
                protected void updateItem(QueryLogEntry e, boolean empty) {
                    super.updateItem(e, empty);
                    setTooltip(empty || e == null ? null : sqlTooltip(e.sql()));
                }
            };
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    onOpenInEditor.accept(row.getItem());
                }
            });
            return row;
        });
        // Invio fa come il doppio clic; Maiusc+F10 e il tasto Menu aprono il menu.
        A11y.onEnter(table, () -> {
            if (table.getSelectionModel().getSelectedItems().size() == 1) {
                onOpenInEditor.accept(table.getSelectionModel().getSelectedItem());
            }
        });
        A11y.contextMenuKey(table);
        setCenter(table);
        updateCount();
    }

    /** L'istruzione com'è scritta, con le sue righe; di una lunghissima solo l'inizio. */
    private static Tooltip sqlTooltip(String sql) {
        Tooltip tooltip = new Tooltip(sql.length() > 2000 ? sql.substring(0, 2000) + "…" : sql);
        // Una riga lunga va a capo invece di uscire dallo schermo.
        tooltip.setWrapText(true);
        tooltip.setMaxWidth(800);
        return tooltip;
    }

    private void copySelected() {
        FeatureSupport.copy(script(table.getSelectionModel().getSelectedItems().stream()
                .map(QueryLogEntry::sql).toList()));
    }

    /**
     * Le istruzioni una dopo l'altra, ognuna chiusa dal suo punto e virgola. Dopo un commento di riga il
     * punto e virgola va a capo, o farebbe parte del commento.
     */
    static String script(List<String> statements) {
        List<String> parts = new ArrayList<>(statements.size());
        for (String sql : statements) {
            String s = sql.strip();
            // Il log non dice il motore: si legge sia con «#» che commenta sia senza. Nel dubbio si va a
            // capo, che in entrambi i casi resta uno script valido.
            Ending standard = ending(s, SqlFlavor.STANDARD);
            Ending hash = ending(s, SqlFlavor.MYSQL);
            boolean lineComment = standard.lineComment() || hash.lineComment();
            // Con una barra inversa fra apici una delle due letture non vede la fine della stringa: se
            // nessuna finisce con un commento di riga basta l'altra.
            boolean terminated = standard.terminated() && hash.terminated()
                    || !lineComment && (standard.terminated() || hash.terminated());
            parts.add(terminated ? s : s + (lineComment ? "\n;" : ";"));
        }
        return String.join("\n", parts);
    }

    /**
     * Come finisce un'istruzione.
     *
     * @param terminated l'ultima cosa che non è un commento è il punto e virgola
     * @param lineComment finisce con un commento di riga
     */
    private record Ending(boolean terminated, boolean lineComment) {}

    private static Ending ending(String sql, SqlFlavor flavor) {
        Token code = null;
        Token last = null;
        for (Token t : new SqlLexer(flavor).tokenize(sql)) {
            if (t.type() == TokenType.WHITESPACE) {
                continue;
            }
            last = t;
            if (t.type() != TokenType.COMMENT) {
                code = t;
            }
        }
        return new Ending(code != null && code.type() == TokenType.SEMICOLON,
                last != null && last.type() == TokenType.COMMENT && !last.text().startsWith("/*"));
    }

    private void refilter() {
        String f = filter.getText();
        boolean errors = onlyErrors.isSelected();
        filtered.setPredicate(e -> e.matches(f, errors));
        updateCount();
    }

    private void updateCount() {
        count.setText(I18n.t("features.log.count", filtered.size(), entries.size()));
    }

    private static TableColumn<QueryLogEntry, String> text(String title,
            java.util.function.Function<QueryLogEntry, String> value, double width) {
        TableColumn<QueryLogEntry, String> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        col.setPrefWidth(width);
        col.setSortable(false);
        return col;
    }
}
