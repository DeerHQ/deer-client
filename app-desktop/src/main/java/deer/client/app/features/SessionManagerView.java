package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.widgets.ValueFormats;
import deer.client.db.ColumnInfo;
import deer.client.db.ExecutionResult;
import java.time.LocalTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

/**
 * Il monitor delle sessioni del server, come il «Session Manager» di
 * DBeaver: la tabella delle sessioni data da un {@link SessionSource}, con
 * aggiornamento a mano o automatico ogni N secondi, un filtro, il dettaglio
 * della sessione scelta e i pulsanti per annullarne la query o terminarla,
 * dopo una conferma. Va chiusa con {@link #dispose()} per fermare
 * l'aggiornamento automatico.
 */
public final class SessionManagerView extends BorderPane {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("HH:mm:ss");

    private final SessionSource source;
    private final ObservableList<List<Object>> visible = FXCollections.observableArrayList();
    private final TableView<List<Object>> table = A11y.name(new TableView<>(visible), I18n.t("access.sessionsTable"));
    private final TextArea detail = FeatureSupport.codeArea();
    private final TextField filter = new TextField();
    private final CheckBox auto = new CheckBox(I18n.t("features.sessions.auto"));
    private final Spinner<Integer> seconds = new Spinner<>(1, 3600, 5);
    private final Button refreshButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.sessions.refresh")), deer.client.app.ui.Icon.REFRESH);
    private final Button cancelButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.sessions.cancelQuery")), deer.client.app.ui.Icon.STOP);
    private final Button terminateButton = deer.client.app.ui.Icons.with(new Button(I18n.t("features.sessions.terminate")), deer.client.app.ui.Icon.CLOSE);
    private final Label status = new Label();
    private final Button planButton = new Button(I18n.t("features.sessions.plan"));
    private final HBox sessionActions = new HBox(8);
    private final ComboBox<String> column = new ComboBox<>();
    private final ComboBox<String> groupBy = new ComboBox<>();
    private final ComboBox<String> rankBy = new ComboBox<>();
    /** Un filtro per colonna, per nome: restano fra un aggiornamento e l'altro. */
    private final Map<String, String> columnFilters = new LinkedHashMap<>();
    private List<ColumnInfo> read = List.of();
    private boolean choosing;
    private List<Object> detailed;
    private final Button livePlanButton = new Button(I18n.t("plan.live.menu"));
    private java.util.function.Consumer<String> livePlan;
    /** Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo. */
    private FxPeriodic timer;
    private List<ColumnInfo> columns = List.of();
    private List<List<Object>> all = List.of();
    private boolean loading;
    private boolean disposed;

    /** Il monitor delle sessioni date da {@code source}. Non legge nulla finché non si aggiorna. */
    public SessionManagerView(SessionSource source) {
        this.source = source;
        build();
    }

    /** Rilegge le sessioni; se una lettura è già in corso non ne parte un'altra. */
    public void refresh() {
        if (loading || disposed) {
            return;
        }
        loading = true;
        refreshButton.setDisable(true);
        status.setText(I18n.t("features.sessions.loading"));
        CompletableFuture<ExecutionResult.Rows> f;
        try {
            f = source.list();
        } catch (RuntimeException e) {
            f = CompletableFuture.failedFuture(e);
        }
        Fx.on(f, rows -> {
            loading = false;
            refreshButton.setDisable(false);
            show(rows);
        }, e -> {
            loading = false;
            refreshButton.setDisable(false);
            status.setText(I18n.t("features.sessions.error", Fx.message(e)));
        });
    }

    /** Aggiorna da solo ogni {@code everySeconds} secondi; 0 o meno spegne l'aggiornamento automatico. */
    public void setAutoRefresh(int everySeconds) {
        if (everySeconds > 0) {
            seconds.getValueFactory().setValue(everySeconds);
            auto.setSelected(true);
        } else {
            auto.setSelected(false);
        }
    }

    /** Aggiunge il pulsante del piano dal vivo della sessione scelta, col suo identificatore. */
    public void onLivePlan(java.util.function.Consumer<String> open) {
        livePlan = open;
        livePlanButton.setVisible(true);
        livePlanButton.setManaged(true);
    }

    /** Aggiunge un pulsante sulla sessione scelta, che riceve il suo identificatore. */
    public void addSessionAction(String label, java.util.function.Consumer<String> open) {
        Button button = new Button(label);
        button.setMinWidth(Region.USE_PREF_SIZE);
        button.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        button.setOnAction(e -> {
            List<Object> row = table.getSelectionModel().getSelectedItem();
            if (row != null && !row.isEmpty() && row.getFirst() != null) {
                open.accept(String.valueOf(row.getFirst()));
            }
        });
        sessionActions.getChildren().add(button);
    }

    /** Ferma l'aggiornamento automatico; da chiamare quando la vista si chiude. */
    public void dispose() {
        disposed = true;
        stopTimer();
    }

    private void build() {
        getStyleClass().add("session-manager");
        filter.setPromptText(I18n.t("features.sessions.filter"));
        filter.setPrefWidth(220);
        filter.textProperty().addListener((o, a, b) -> {
            if (choosing) {
                return;
            }
            String name = chosen(column);
            if (name != null) {
                columnFilters.put(name, b);
            }
            applyFilter();
        });
        column.setAccessibleText(I18n.t("features.sessions.filterColumn"));
        groupBy.setAccessibleText(I18n.t("features.sessions.groupBy"));
        rankBy.setAccessibleText(I18n.t("features.sessions.rankBy"));
        column.valueProperty().addListener((o, a, b) -> {
            if (choosing) {
                return;
            }
            // Passando da una colonna all'altra il campo mostra il filtro di quella scelta.
            choosing = true;
            String name = chosen(column);
            filter.setText(name == null ? "" : columnFilters.getOrDefault(name, ""));
            choosing = false;
            applyFilter();
        });
        groupBy.valueProperty().addListener((o, a, b) -> {
            if (!choosing) {
                applyFilter();
            }
        });
        rankBy.valueProperty().addListener((o, a, b) -> {
            if (!choosing) {
                applyFilter();
            }
        });
        planButton.setOnAction(e -> showPlan());
        seconds.setEditable(true);
        seconds.setPrefWidth(75);
        auto.selectedProperty().addListener((o, a, b) -> restartTimer());
        seconds.valueProperty().addListener((o, a, b) -> restartTimer());
        refreshButton.setOnAction(e -> refresh());
        cancelButton.setOnAction(e -> kill(false));
        terminateButton.setOnAction(e -> kill(true));
        terminateButton.getStyleClass().add("danger");
        status.getStyleClass().add("muted");
        livePlanButton.setVisible(false);
        livePlanButton.setManaged(false);
        livePlanButton.setMinWidth(Region.USE_PREF_SIZE);
        livePlanButton.setOnAction(e -> {
            List<Object> row = table.getSelectionModel().getSelectedItem();
            if (row != null && !row.isEmpty() && row.getFirst() != null) {
                livePlan.accept(String.valueOf(row.getFirst()));
            }
        });
        livePlanButton.disableProperty().bind(table.getSelectionModel().selectedItemProperty().isNull());
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        Label secondsLabel = new Label(I18n.t("features.sessions.seconds"));
        // «secondi» sta dopo la casella numerica: è la sua etichetta, non quella del filtro che segue.
        secondsLabel.setLabelFor(seconds);
        filter.setAccessibleText(I18n.t("features.sessions.filter"));
        for (Region r : List.of(refreshButton, auto, seconds, secondsLabel, cancelButton, terminateButton)) {
            r.setMinWidth(Region.USE_PREF_SIZE);
        }
        status.setMinWidth(0);
        HBox.setHgrow(filter, Priority.SOMETIMES);
        HBox top = new HBox(8, refreshButton, auto, seconds, secondsLabel, filter, spacer, livePlanButton,
                cancelButton, terminateButton);
        top.setAlignment(Pos.CENTER_LEFT);
        HBox choices = new HBox(8, new Label(I18n.t("features.sessions.filterColumn")), column,
                new Label(I18n.t("features.sessions.groupBy")), groupBy,
                new Label(I18n.t("features.sessions.rankBy")), rankBy, planButton, sessionActions);
        choices.setAlignment(Pos.CENTER_LEFT);
        planButton.setVisible(source.hasPlan());
        planButton.setManaged(source.hasPlan());
        VBox bar = new VBox(4, top, choices, status);
        bar.setPadding(new Insets(4, 6, 4, 6));
        bar.getStyleClass().add("feature-toolbar");
        setTop(bar);

        table.setPlaceholder(new Label(I18n.t("features.sessions.empty")));
        table.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> selected(b));
        detail.setWrapText(true);
        detail.setAccessibleText(I18n.t("access.sessionDetail"));
        SplitPane split = new SplitPane(table, detail);
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.65);
        setCenter(split);
        updateButtons();
    }

    private void restartTimer() {
        stopTimer();
        if (auto.isSelected() && !disposed) {
            Integer s = seconds.getValue();
            timer = new FxPeriodic(java.time.Duration.ofSeconds(s == null ? 5 : Math.max(1, s)), this::refresh);
            timer.play();
        }
    }

    private void stopTimer() {
        if (timer != null) {
            timer.stop();
            timer = null;
        }
    }

    private void show(ExecutionResult.Rows rows) {
        if (!rows.columns().equals(read)) {
            read = List.copyOf(rows.columns());
            offerChoices();
        }
        all = rows.rows();
        applyFilter();
        String updated = I18n.t("features.sessions.updated", all.size(), LocalTime.now().format(TIME));
        status.setText(source.notice().isEmpty() ? updated : updated + " · " + source.notice());
    }

    /** Le voci delle tre caselle, dalle colonne lette; la scelta di prima resta se c'è ancora. */
    private void offerChoices() {
        choosing = true;
        List<String> names = read.stream().map(ColumnInfo::label).toList();
        offer(column, I18n.t("features.sessions.anyColumn"), names, null);
        offer(groupBy, I18n.t("features.sessions.noGroup"),
                read.stream().filter(c -> c.typeName().equals("group")).map(ColumnInfo::label).toList(), null);
        List<String> ranks = read.stream().filter(c -> c.typeName().equals("rank")).map(ColumnInfo::label).toList();
        offer(rankBy, I18n.t("features.sessions.noRank"), ranks, ranks.isEmpty() ? null : ranks.getFirst());
        columnFilters.keySet().retainAll(names);
        choosing = false;
    }

    private static void offer(ComboBox<String> box, String none, List<String> names, String first) {
        String before = box.getValue();
        List<String> items = new ArrayList<>();
        items.add(none);
        items.addAll(names);
        box.getItems().setAll(items);
        box.setValue(before != null && items.contains(before) ? before : first != null ? first : none);
    }

    /** La voce scelta, o {@code null} per la prima («nessuna»). */
    private static String chosen(ComboBox<String> box) {
        return box.getSelectionModel().getSelectedIndex() <= 0 ? null : box.getValue();
    }

    private void applyFilter() {
        Optional<String> selectedId = selectedId();
        List<List<Object>> rows = chosen(column) == null ? SessionRows.filter(all, filter.getText()) : all;
        for (var f : columnFilters.entrySet()) {
            int i = SessionRows.indexOf(read, f.getKey());
            String text = f.getValue().strip().toLowerCase(java.util.Locale.ROOT);
            if (i >= 0 && !text.isEmpty()) {
                rows = rows.stream().filter(r -> SessionRows.cell(r, i).toLowerCase(java.util.Locale.ROOT)
                        .contains(text)).toList();
            }
        }
        List<ColumnInfo> shown = read;
        int by = SessionRows.indexOf(read, chosen(groupBy));
        if (by >= 0) {
            List<Integer> sums = new ArrayList<>();
            shown = new ArrayList<>(List.of(read.get(by), new ColumnInfo(I18n.t("features.sessions.count"), "rank",
                    java.sql.Types.NUMERIC)));
            for (int i = 0; i < read.size(); i++) {
                if (read.get(i).typeName().equals("rank")) {
                    sums.add(i);
                    shown.add(read.get(i));
                }
            }
            rows = SessionActivity.group(rows, by, sums);
        }
        int rank = SessionRows.indexOf(shown, chosen(rankBy));
        if (rank >= 0) {
            rows = rows.stream().sorted((a, b) -> SessionActivity.descending(a.get(rank), b.get(rank))).toList();
        }
        rebuild(shown);
        visible.setAll(rows);
        selectedId.ifPresent(this::select);
        updateButtons();
    }

    private void rebuild(List<ColumnInfo> shown) {
        if (shown.equals(columns)) {
            return;
        }
        columns = List.copyOf(shown);
        table.getColumns().clear();
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            TableColumn<List<Object>, String> col = new TableColumn<>(columns.get(i).label());
            col.setCellValueFactory(cd -> {
                List<Object> r = cd.getValue();
                Object v = index < r.size() ? r.get(index) : null;
                return new ReadOnlyStringWrapper(v == null ? "" : ValueFormats.cellText(v, 200));
            });
            if (columns.get(i).typeName().equals("rank")) {
                col.setComparator((a, b) -> SessionActivity.descending(b, a));
            }
            boolean query = i == SessionRows.queryColumn(columns);
            col.setPrefWidth(query ? 420 : Math.max(70, Math.min(260, columns.get(i).label().length() * 9 + 30)));
            table.getColumns().add(col);
        }
    }

    private void showPlan() {
        selectedId().ifPresent(id -> {
            CompletableFuture<String> f;
            try {
                f = source.plan(id);
            } catch (RuntimeException e) {
                f = CompletableFuture.failedFuture(e);
            }
            Fx.on(f, detail::setText, e -> detail.setText(Fx.message(e)));
        });
    }

    private void select(String id) {
        int idx = idIndex();
        for (List<Object> r : visible) {
            if (SessionRows.cell(r, idx).equals(id)) {
                table.getSelectionModel().select(r);
                return;
            }
        }
    }

    private void selected(List<Object> row) {
        String text = row == null ? "" : SessionRows.detail(columns, row);
        // Un aggiornamento riseleziona la stessa riga: senza cambi il testo (o il piano) resta.
        if (row == null || !row.equals(detailed)) {
            detailed = row;
            detail.setText(text);
        }
        updateButtons();
    }

    private int idIndex() {
        return SessionRows.indexOf(columns, source.idColumn().orElse(null));
    }

    private Optional<String> selectedId() {
        List<Object> row = table.getSelectionModel().getSelectedItem();
        int idx = idIndex();
        if (row == null || idx < 0) {
            return Optional.empty();
        }
        String id = SessionRows.cell(row, idx);
        return id.isEmpty() ? Optional.empty() : Optional.of(id);
    }

    private void updateButtons() {
        Optional<String> id = selectedId();
        planButton.setDisable(id.isEmpty());
        cancelButton.setDisable(id.filter(source::canCancel).isEmpty());
        terminateButton.setDisable(id.filter(source::canTerminate).isEmpty());
    }

    private void kill(boolean terminate) {
        Optional<String> id = selectedId();
        if (id.filter(terminate ? source::canTerminate : source::canCancel).isEmpty()
                || deer.client.app.readonly.ReadOnlyNotice.blocked("session")) {
            return;
        }
        String title = terminate ? I18n.t("features.sessions.terminate") : I18n.t("features.sessions.cancelQuery");
        String question = terminate ? I18n.t("features.sessions.terminateConfirm", id.get())
                : I18n.t("features.sessions.cancelConfirm", id.get());
        if (!Fx.confirm(title, question)) {
            return;
        }
        CompletableFuture<Void> f;
        try {
            f = terminate ? source.terminate(id.get()) : source.cancel(id.get());
        } catch (RuntimeException e) {
            f = CompletableFuture.failedFuture(e);
        }
        Fx.on(f, v -> refresh(), e -> Fx.error(title, e));
    }
}
