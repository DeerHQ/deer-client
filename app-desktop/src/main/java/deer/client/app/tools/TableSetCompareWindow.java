package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.DatabaseSession;
import deer.client.engine.TableSetCompare;
import deer.client.engine.TableSetCompare.Item;
import deer.client.engine.TableSetCompare.Outcome;
import deer.client.engine.TableSetCompare.Status;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BiConsumer;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.cell.CheckBoxTableCell;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * Il confronto dei dati di molte tabelle: abbinate per nome e correggibili, con filtro, colonne escluse e
 * tolleranze per tabella, un riepilogo unico e uno script nell'ordine delle chiavi per le sole tabelle spuntate.
 */
public final class TableSetCompareWindow {
    private final AppContext app;
    private final BiConsumer<ConnectionProfile, String> openInEditor;
    private final Source left;
    private final Source right;
    private final TableView<Line> lines = new TableView<>();
    private final ComboBox<MetaNode> pair = new ComboBox<>();
    private final TextField keys = new TextField();
    private final TextField filter = new TextField();
    private final TextField excluded = new TextField();
    private final TextField tolerance = new TextField();
    private final TextField seconds = new TextField();
    private final Button load = new Button(I18n.t("datasets.load"));
    private final Button run = new Button(I18n.t("datacompare.run"));
    private final Button resume = new Button(I18n.t("datasets.resume"));
    private final Button cancel = new Button(I18n.t("datacompare.cancel"));
    private final Button script = new Button(I18n.t("datacompare.script"));
    private final Label summary = new Label();
    private final Label status = new Label();
    private TableSetCompare running;
    private DatabaseSession rightSession;
    private ConnectionProfile rightProfile;
    private boolean filling;

    /** Una tabella dell'elenco, con le scelte e l'esito. */
    private static final class Line {
        final MetaNode table;
        final BooleanProperty selected = new SimpleBooleanProperty(true);
        MetaNode other;
        String keys = "";
        String filter = "";
        String excluded = "";
        String tolerance = "";
        String seconds = "";
        Outcome outcome;

        Line(MetaNode table, MetaNode other) {
            this.table = table;
            this.other = other;
        }

        Item item() {
            return new Item(table, other, selected.get(), Item.names(keys), filter, Item.names(excluded),
                    tolerance.isBlank() ? BigDecimal.ZERO : new BigDecimal(tolerance.strip().replace(',', '.')),
                    seconds.isBlank() ? 0 : Long.parseLong(seconds.strip()));
        }
    }

    private TableSetCompareWindow(AppContext app, ConnectionProfile profile,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        this.app = app;
        this.openInEditor = openInEditor;
        left = new Source(I18n.t("datacompare.left"), profile);
        right = new Source(I18n.t("datacompare.right"), profile);
    }

    /** Apre la finestra, con la connessione data su entrambi i lati. */
    public static Stage show(AppContext app, ConnectionProfile profile,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        TableSetCompareWindow already = OpenWindows.find(TableSetCompareWindow.class, profile).orElse(null);
        if (already != null) {
            return already.stage;
        }
        TableSetCompareWindow w = new TableSetCompareWindow(app, profile, openInEditor);
        w.stage = ToolWindow.open(I18n.t("datasets.title"), w.build(), 1100, 760);
        OpenWindows.opened(w.stage, w, profile);
        w.stage.setOnHidden(e -> w.stop());
        return w.stage;
    }

    private Stage stage;

    private VBox build() {
        lines.setEditable(true);
        TableColumn<Line, Boolean> chosen = new TableColumn<>(I18n.t("datasets.chosen"));
        chosen.setCellValueFactory(c -> c.getValue().selected);
        chosen.setCellFactory(CheckBoxTableCell.forTableColumn(chosen));
        chosen.setEditable(true);
        lines.getColumns().add(chosen);
        column("datasets.leftTable", 220, l -> l.table.qualifiedName());
        column("datasets.rightTable", 220, l -> l.other == null ? "—" : l.other.qualifiedName());
        column("datasets.outcome", 230, TableSetCompareWindow::outcomeText);
        column("datasets.rows", 150, l -> l.outcome == null || l.outcome.leftRows() < 0 ? ""
                : l.outcome.leftRows() + " / " + l.outcome.rightRows());
        column("datasets.differences", 180, l -> l.outcome == null || l.outcome.result() == null ? ""
                : I18n.t("datasets.counts", l.outcome.result().onlyLeft(), l.outcome.result().onlyRight(),
                        l.outcome.result().different()));
        A11y.name(lines, I18n.t("datasets.title"));
        VBox.setVgrow(lines, Priority.ALWAYS);

        pair.setConverter(TableNames.converter(pair));
        GridPane detail = new GridPane();
        detail.setHgap(8);
        detail.setVgap(6);
        String[] labels = {"datasets.rightTable", "datacompare.keys", "datasets.filter", "datasets.excluded",
            "datasets.tolerance", "datasets.seconds"};
        var fields = List.of(pair, keys, filter, excluded, tolerance, seconds);
        for (int i = 0; i < labels.length; i++) {
            String key = labels[i];
            Label l = new Label(I18n.t(key));
            l.setLabelFor(fields.get(i));
            detail.add(l, i % 2 * 2, i / 2);
            detail.add(fields.get(i), i % 2 * 2 + 1, i / 2);
            GridPane.setHgrow(fields.get(i), Priority.ALWAYS);
        }
        pair.setMaxWidth(Double.MAX_VALUE);
        detail.setDisable(true);
        lines.getSelectionModel().selectedItemProperty().addListener((o, a, line) -> {
            detail.setDisable(line == null);
            if (line != null) {
                filling = true;
                pair.setValue(line.other);
                keys.setText(line.keys);
                filter.setText(line.filter);
                excluded.setText(line.excluded);
                tolerance.setText(line.tolerance);
                seconds.setText(line.seconds);
                filling = false;
            }
        });
        pair.valueProperty().addListener((o, a, b) -> edited(l -> l.other = b));
        keys.textProperty().addListener((o, a, b) -> edited(l -> l.keys = b));
        filter.textProperty().addListener((o, a, b) -> edited(l -> l.filter = b));
        excluded.textProperty().addListener((o, a, b) -> edited(l -> l.excluded = b));
        tolerance.textProperty().addListener((o, a, b) -> edited(l -> l.tolerance = b));
        seconds.textProperty().addListener((o, a, b) -> edited(l -> l.seconds = b));

        load.setOnAction(e -> load());
        run.setOnAction(e -> compare(false));
        resume.setOnAction(e -> compare(true));
        cancel.setOnAction(e -> stop());
        script.setOnAction(e -> showScript());
        busy(false);
        run.setDisable(true);
        HBox sources = new HBox(8, left.pane(), right.pane(), load);
        sources.setAlignment(Pos.CENTER_LEFT);
        HBox buttons = new HBox(8, run, resume, cancel, script,
                deer.client.app.help.Help.button(deer.client.app.help.HelpTopic.DATA_COMPARE));
        summary.setWrapText(true);
        summary.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        summary.getStyleClass().add("feature-subtitle");
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        var plain = deer.client.app.admin.ProtectedRead.badge(() -> new ConnectionProfile[] {left.profile.getValue(), right.profile.getValue()});
        left.profile.valueProperty().addListener((o, a, b) -> deer.client.app.admin.ProtectedRead.refresh(plain));
        right.profile.valueProperty().addListener((o, a, b) -> deer.client.app.admin.ProtectedRead.refresh(plain));
        VBox root = new VBox(8, plain, sources, lines, detail, buttons, summary, status);
        root.setPadding(new Insets(8));
        return root;
    }

    private void column(String titleKey, double width, java.util.function.Function<Line, String> value) {
        TableColumn<Line, String> c = new TableColumn<>(I18n.t(titleKey));
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(value.apply(v.getValue())));
        c.setPrefWidth(width);
        c.setEditable(false);
        lines.getColumns().add(c);
    }

    private static String outcomeText(Line l) {
        if (l.outcome == null) {
            return "";
        }
        String key = "datasets.status." + l.outcome.status().name();
        String text = I18n.t(key);
        return l.outcome.error() == null ? text : text + ": " + Fx.message(l.outcome.error());
    }

    /** Cambiare una scelta toglie l'esito di quella tabella: non corrisponde più. */
    private void edited(java.util.function.Consumer<Line> change) {
        Line line = lines.getSelectionModel().getSelectedItem();
        if (filling || line == null) {
            return;
        }
        change.accept(line);
        line.outcome = null;
        lines.refresh();
        summarize(null);
    }

    private void load() {
        ConnectionProfile lp = left.profile.getValue();
        ConnectionProfile rp = right.profile.getValue();
        if (lp == null || rp == null) {
            status.setText(I18n.t("datasets.choose"));
            return;
        }
        status.setText(I18n.t("nav.loading"));
        lines.getItems().clear();
        pair.getItems().clear();
        summary.setText("");
        run.setDisable(true);
        Fx.on(tables(lp).thenCombine(tables(rp), (a, b) -> List.of(a, b)), both -> {
            List<MetaNode> mine = left.filtered(both.get(0));
            List<MetaNode> theirs = right.filtered(both.get(1));
            pair.getItems().add(null);
            pair.getItems().addAll(theirs);
            for (MetaNode t : mine) {
                lines.getItems().add(new Line(t, match(t, theirs)));
            }
            lines.getItems().forEach(l -> l.selected.addListener(o -> summarize(null)));
            run.setDisable(lines.getItems().isEmpty());
            resume.setDisable(lines.getItems().isEmpty());
            status.setText(I18n.t("datasets.loaded", lines.getItems().size()));
        }, e -> status.setText("✗ " + Fx.message(e)));
    }

    /** La tabella con lo stesso nome, preferendo lo stesso schema; se la scelta non è una sola, nessuna. */
    private static MetaNode match(MetaNode table, List<MetaNode> others) {
        List<MetaNode> same = others.stream().filter(o -> o.name().equalsIgnoreCase(table.name())).toList();
        if (same.size() > 1) {
            same = same.stream().filter(o -> Objects.equals(o.schema(), table.schema())).toList();
        }
        return same.size() == 1 ? same.getFirst() : null;
    }

    private CompletableFuture<List<MetaNode>> tables(ConnectionProfile p) {
        return app.sessions().connect(p).thenCompose(s -> {
            try {
                return s.metadata().search("*", Set.of(MetaKind.TABLE), 0);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }).thenApply(nodes -> nodes.stream().filter(n -> n.kind() == MetaKind.TABLE).toList());
    }

    private void compare(boolean again) {
        List<Line> all = List.copyOf(lines.getItems());
        List<Item> items;
        try {
            items = all.stream().map(Line::item).toList();
        } catch (NumberFormatException e) {
            status.setText("✗ " + I18n.t("datasets.badNumber", e.getMessage()));
            return;
        }
        List<Outcome> done = again ? all.stream().map(l -> l.outcome).filter(Objects::nonNull).toList() : List.of();
        all.forEach(l -> l.outcome = null);
        lines.refresh();
        summary.setText("");
        TableSetCompare compare = new TableSetCompare();
        running = compare;
        busy(true);
        Instant started = Instant.now();
        ConnectionProfile lp = left.profile.getValue();
        ConnectionProfile rp = right.profile.getValue();
        int[] count = {0};
        var work = app.sessions().connect(lp).thenCombine(app.sessions().connect(rp),
                (a, b) -> new DatabaseSession[] {a, b}).thenCompose(s -> {
                    rightSession = s[1];
                    rightProfile = rp;
                    String pair = lp.id() + "|" + rp.id();
                    var file = app.platform().directories().data().resolve("compare-resume.properties");
                    return CompletableFuture.supplyAsync(() -> {
                        try {
                            return again && done.isEmpty() ? CompareResume.load(file, pair, items) : done;
                        } catch (java.io.IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }, app.background()).thenCompose(kept -> compare.run(s[0], s[1], items, kept,
                            o -> javafx.application.Platform.runLater(() -> {
                                all.get(count[0]).outcome = o;
                                count[0]++;
                                status.setText(I18n.t("datasets.progress", count[0], all.size()));
                                lines.refresh();
                            }))).thenApplyAsync(outcomes -> {
                                try {
                                    CompareResume.save(file, pair, outcomes);
                                } catch (java.io.IOException e) {
                                    throw new java.io.UncheckedIOException(e);
                                }
                                return outcomes;
                            }, app.background());
                });
        Fx.on(work, outcomes -> {
            for (int i = 0; i < outcomes.size(); i++) {
                all.get(i).outcome = outcomes.get(i);
            }
            busy(false);
            lines.refresh();
            status.setText("");
            summarize(outcomes.stream().filter(o -> o.finished() && o.readAt().isBefore(started))
                    .map(Outcome::readAt).min(Instant::compareTo).orElse(null));
        }, e -> {
            busy(false);
            status.setText("✗ " + Fx.message(e));
        });
    }

    /** Il riepilogo: uguale solo se tutte le tabelle dell'elenco sono state confrontate e lo sono. */
    private void summarize(Instant oldest) {
        List<Outcome> outcomes = new ArrayList<>();
        for (Line l : lines.getItems()) {
            outcomes.add(l.outcome);
        }
        script.setDisable(lines.getItems().stream().noneMatch(l -> l.selected.get() && l.outcome != null
                && l.outcome.result() != null && l.outcome.rightInfo() != null));
        if (outcomes.stream().allMatch(Objects::isNull)) {
            summary.setText("");
            return;
        }
        List<Outcome> known = outcomes.stream().filter(Objects::nonNull).toList();
        boolean equal = known.size() == outcomes.size() && TableSetCompare.allEqual(known);
        String text = I18n.t("datasets.summary", number(known, Status.EQUAL), number(known, Status.DIFFERENT),
                number(known, Status.NOT_COMPARABLE) + number(known, Status.UNPAIRED),
                number(known, Status.FAILED), number(known, Status.SKIPPED),
                number(known, Status.PENDING) + outcomes.size() - known.size());
        String verdict = equal ? "datasets.allEqual" : "datasets.notEqual";
        text = I18n.t(verdict) + " " + text + "\n"
                + I18n.t(running != null && running.coherent() ? "datasets.coherent" : "datasets.snapshot");
        if (oldest != null) {
            LocalTime at = LocalTime.ofInstant(oldest, ZoneId.systemDefault()).truncatedTo(ChronoUnit.SECONDS);
            text += " " + I18n.t("datasets.resumed", at.toString());
        }
        summary.setText(text);
    }

    private static long number(List<Outcome> outcomes, Status status) {
        return outcomes.stream().filter(o -> o.status() == status).count();
    }

    private void showScript() {
        List<Outcome> chosen = lines.getItems().stream().filter(l -> l.selected.get() && l.outcome != null)
                .map(l -> l.outcome).toList();
        // Lo script porta i valori di una connessione nell'altra.
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(left.profile.getValue(), rightProfile)) {
            return;
        }
        String sql;
        try {
            sql = TableSetCompare.script(chosen, rightSession);
        } catch (IllegalArgumentException e) {
            Fx.error(I18n.t("datacompare.script"), e);
            return;
        }
        ConnectionProfile target = rightProfile;
        SqlActionDialog.show(app, target, new SqlActionDialog.Request(I18n.t("datacompare.scriptTitle"),
                I18n.t("datasets.scriptHeader", target.name()), null, () -> sql, List.of()),
                text -> openInEditor.accept(target, text), null);
    }

    private void stop() {
        if (running != null) {
            running.cancel();
        }
    }

    private void busy(boolean on) {
        run.setDisable(on);
        load.setDisable(on);
        resume.setDisable(on || lines.getItems().isEmpty());
        cancel.setDisable(!on);
        lines.setEditable(!on);
        if (on) {
            script.setDisable(true);
            lines.getSelectionModel().clearSelection();
        } else if (lines.getItems().isEmpty()) {
            script.setDisable(true);
        }
    }

    /** La connessione e lo schema di un lato. */
    private final class Source {
        private final String title;
        final ComboBox<ConnectionProfile> profile = new ComboBox<>();
        final TextField schema = new TextField();

        Source(String title, ConnectionProfile initial) {
            this.title = title;
            profile.setItems(FXCollections.observableArrayList(app.sqlConnections()));
            profile.setConverter(new StringConverter<>() {
                @Override
                public String toString(ConnectionProfile p) {
                    return p == null ? "" : p.name();
                }

                @Override
                public ConnectionProfile fromString(String s) {
                    return null;
                }
            });
            profile.setValue(initial);
            // Con un'altra connessione l'elenco e gli esiti non valgono più.
            profile.valueProperty().addListener((o, a, b) -> reset());
            schema.textProperty().addListener((o, a, b) -> reset());
            schema.setPromptText(I18n.t("datasets.schema"));
            A11y.name(profile, title + " · " + I18n.t("datacompare.connection"));
            A11y.name(schema, title + " · " + I18n.t("datasets.schema"));
        }

        private void reset() {
            lines.getItems().clear();
            summary.setText("");
            run.setDisable(true);
            resume.setDisable(true);
            script.setDisable(true);
        }

        HBox pane() {
            HBox box = new HBox(6, new Label(title), profile, schema);
            box.setAlignment(Pos.CENTER_LEFT);
            return box;
        }

        List<MetaNode> filtered(List<MetaNode> tables) {
            String wanted = schema.getText().strip();
            return wanted.isEmpty() ? tables : tables.stream().filter(t -> wanted.equalsIgnoreCase(t.schema())
                    || wanted.equalsIgnoreCase(t.catalog())).toList();
        }
    }
}
