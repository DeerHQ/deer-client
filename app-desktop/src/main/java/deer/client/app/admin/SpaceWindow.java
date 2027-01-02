package deer.client.app.admin;

import deer.client.analysis.growth.SpaceForecast;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.Automation;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.ServerView;
import deer.client.db.admin.SpaceDialect;
import deer.client.db.admin.SpaceFile;
import deer.client.engine.MetadataService;
import deer.client.engine.TextRows;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.beans.Observable;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * «Spazio»: file e contenitori con la previsione di quando si riempiono, gli
 * oggetti che li occupano, gli elenchi di log, temporaneo e undo, e le azioni
 * sui file, ognuna con l'anteprima di {@link AdminRunDialog}.
 */
public final class SpaceWindow {
    private static final int MAX_ROWS = 5000;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final SpaceDialect space;
    private final TableView<SpaceFile> files = A11y.name(new TableView<>(), I18n.t("admin.space.files"));
    private final TableView<List<String>> detail = A11y.name(new TableView<>(), I18n.t("admin.space.detail"));
    private final Label forecast = wrapped();
    private final Label status = wrapped();
    private Stage stage;
    /** La scelta per cui si è chiesta l'ultima previsione. */
    private long asked;

    private SpaceWindow(AppContext app, ConnectionProfile profile, SpaceDialect space) {
        this.app = app;
        this.profile = profile;
        this.space = space;
    }

    /** Apre la finestra della connessione. */
    public static void show(AppContext app, ConnectionProfile profile) {
        if (OpenWindows.front(SpaceWindow.class, profile)) {
            return;
        }
        DatabasePlugin plugin = RoleEditor.plugin(app, profile).orElseThrow();
        SpaceWindow w = new SpaceWindow(app, profile, plugin.admin().space().orElseThrow());
        w.build();
        OpenWindows.opened(w.stage, w, profile);
    }

    private void build() {
        TabPane tabs = new TabPane();
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        tabs.getTabs().add(new Tab(I18n.t("admin.space.files"), filesPane()));
        for (ServerView v : space.reports()) {
            tabs.getTabs().add(reportTab(v));
        }
        if (space.reclaimSql(0).isPresent()) {
            tabs.getTabs().add(new Tab(I18n.t("admin.space.rebuild"), rebuildPane()));
        }
        if (space.statisticsSql("").isPresent()) {
            tabs.getTabs().add(SpaceStatistics.tab(app, profile, space, this::rows));
        }
        VBox.setVgrow(tabs, Priority.ALWAYS);
        stage = AdminWindows.open(I18n.t("admin.space.title", profile.name()), new VBox(tabs), 1100, 700);
        loadFiles();
    }

    // ------------------------------------------------------------------ file

    private VBox filesPane() {
        column("admin.space.container", SpaceFile::container, 130);
        column("admin.space.file", SpaceFile::name, 220);
        column("admin.space.kind", f -> f.kind().name(), 80);
        column("admin.space.size", f -> mb(f.sizeBytes()), 90);
        column("admin.space.used", f -> mb(f.usedBytes()), 90);
        column("admin.space.free", f -> mb(f.freeBytes()), 90);
        column("admin.space.growth", f -> !f.autogrow() ? I18n.t("admin.space.off")
                : f.percent() ? f.growth() + "%" : mb(f.growth()), 100);
        column("admin.space.max", f -> f.maxBytes() < 0 ? I18n.t("admin.space.unlimited") : mb(f.maxBytes()), 90);
        column("admin.space.state", SpaceFile::state, 130);
        files.getSelectionModel().selectedItemProperty().addListener((o, a, f) -> forecast(f));
        detail.setPlaceholder(new Label(I18n.t("admin.space.detailEmpty")));

        FlowPane bar = new FlowPane(8, 6);
        bar.getChildren().add(button("tools.refresh", this::loadFiles));
        bar.getChildren().add(button("admin.space.occupants",
                () -> selected().ifPresent(f -> query(space.occupantsSql(f.container()), detail))));
        bar.getChildren().add(button("admin.space.map", () -> selected().ifPresent(f -> space.fileMapSql(f)
                .ifPresentOrElse(sql -> query(sql, detail),
                        () -> status.setText(I18n.t("admin.space.notHere"))))));
        if (!profile.readOnly()) {
            bar.getChildren().addAll(
                    button("admin.space.add", () -> selected().ifPresent(this::addFile)),
                    button("admin.space.resize", () -> selected().ifPresent(this::resize)),
                    button("admin.space.autogrowth", () -> selected().ifPresent(this::growth)),
                    button("admin.space.shrink", () -> selected().ifPresent(this::shrink)),
                    button("admin.space.remove", () -> selected().ifPresent(this::remove)),
                    button("admin.space.newContainer", this::newContainer));
            for (SpaceDialect.ContainerAction action : space.containerActions()) {
                String key = "admin.space.action." + action.name();
                bar.getChildren().add(button(key, () -> selected().ifPresent(f -> run(I18n.t(key),
                        f.container(), null, () -> space.containerSql(action, f.container()), List.of()))));
            }
            if (!space.shrinkDatabaseSql(false).isEmpty()) {
                bar.getChildren().add(button("admin.space.shrinkDatabase", this::shrinkDatabase));
            }
        }
        SplitPane split = new SplitPane(files, detail);
        split.setOrientation(Orientation.VERTICAL);
        VBox.setVgrow(split, Priority.ALWAYS);
        VBox box = new VBox(8, bar, split, forecast, status);
        box.setPadding(new Insets(10));
        return box;
    }

    private void loadFiles() {
        status.setText(I18n.t("admin.grants.loading"));
        CompletableFuture<List<SpaceFile>> f = read(space::files);
        Fx.on(f, list -> {
            SpaceFile before = files.getSelectionModel().getSelectedItem();
            files.getItems().setAll(list);
            list.stream().filter(x -> before != null && x.name().equals(before.name())).findFirst()
                    .ifPresent(x -> files.getSelectionModel().select(x));
            status.setText(I18n.t("admin.view.count", list.size()));
        }, e -> status.setText(Fx.message(e)));
    }

    private void forecast(SpaceFile file) {
        long mine = ++asked;
        forecast.setText("");
        if (file == null || file.kind() != SpaceFile.Kind.DATA) {
            return;
        }
        String container = file.container();
        // La capacità del contenitore è la somma di quelle dei suoi file; uno senza limite basta.
        List<SpaceFile> same = files.getItems().stream().filter(x -> x.container().equals(container)).toList();
        long capacity = same.stream().anyMatch(x -> x.capacityBytes() < 0) ? -1
                : same.stream().mapToLong(SpaceFile::capacityBytes).sum();
        Automation automation = Automation.of(app);
        String id = profile.id();
        CompletableFuture<SpaceForecast> f = CompletableFuture.supplyAsync(() -> {
            try {
                return SpaceForecast.of(automation.growth().spaceSeries(id, container), capacity);
            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, app.background());
        Fx.on(f, r -> {
            if (mine == asked) {
                forecast.setText(describe(container, r));
            }
        }, e -> forecast.setText(Fx.message(e)));
    }

    private static String describe(String container, SpaceForecast f) {
        return switch (f.outcome()) {
            case TOO_LITTLE -> I18n.t("admin.space.forecast.tooLittle", container, SpaceForecast.MIN_POINTS,
                    SpaceForecast.MIN_DAYS);
            case UNLIMITED -> I18n.t("admin.space.forecast.unlimited", container);
            case NOT_GROWING -> I18n.t("admin.space.forecast.flat", container);
            case ESTIMATE -> f.latest() < 0
                    ? I18n.t("admin.space.forecast.open", container, f.days(), f.earliest())
                    : I18n.t("admin.space.forecast.range", container, f.days(), f.earliest(), f.latest());
        };
    }

    // ------------------------------------------------------------------ azioni

    private void addFile(SpaceFile sibling) {
        TextField path = field(sibling.path());
        TextField size = field("100");
        TextField growth = field("100");
        TextField max = field("");
        max.setPromptText(I18n.t("admin.space.unlimited"));
        GridPane form = form("admin.space.path", path, "admin.space.sizeMb", size, "admin.space.growthMb", growth,
                "admin.space.maxMb", max);
        run(I18n.t("admin.space.add"), sibling.container(), form, () -> space.addFileSql(sibling,
                required(path), number(size, 1), number(growth, 0), maximum(max)),
                List.of(path.textProperty(), size.textProperty(), growth.textProperty(), max.textProperty()));
    }

    private void resize(SpaceFile file) {
        TextField size = field(Long.toString(megabytes(file.sizeBytes()) + 100));
        run(I18n.t("admin.space.resize"), file.name(), form("admin.space.sizeMb", size),
                () -> space.resizeSql(file, number(size, megabytes(file.sizeBytes()) + 1)),
                List.of(size.textProperty()));
    }

    private void growth(SpaceFile file) {
        TextField growth = field(Long.toString(file.autogrow() && !file.percent() ? megabytes(file.growth()) : 100));
        TextField max = field(file.maxBytes() < 0 || !file.autogrow() ? "" : Long.toString(megabytes(
                file.maxBytes())));
        max.setPromptText(I18n.t("admin.space.unlimited"));
        run(I18n.t("admin.space.autogrowth"), file.name(), form("admin.space.growthMb", growth,
                "admin.space.maxMb", max), () -> space.growthSql(file, number(growth, 0), maximum(max)),
                List.of(growth.textProperty(), max.textProperty()));
    }

    /** Prima di ridurre si chiede al server fin dove si può arrivare, per dire quanto si riavrà. */
    private void shrink(SpaceFile file) {
        status.setText(I18n.t("admin.grants.loading"));
        CompletableFuture<OptionalLong> f = read(c -> space.minimumBytes(c, file));
        Fx.on(f, min -> {
            status.setText("");
            long target = min.isPresent() ? megabytes(min.getAsLong()) + 1 : megabytes(file.sizeBytes());
            TextField size = field(Long.toString(target));
            CheckBox tail = new CheckBox(I18n.t("admin.space.tailOnly"));
            GridPane fields = form("admin.space.sizeMb", size);
            VBox box = new VBox(8, wrapped(min.isPresent()
                    ? I18n.t("admin.space.reclaimable", mb(Math.max(0, file.sizeBytes() - min.getAsLong())))
                    : I18n.t("admin.space.reclaimUnknown")), wrapped(I18n.t("admin.space.shrinkWarning")), fields);
            if (space.supportsTailOnly()) {
                box.getChildren().add(tail);
            }
            run(I18n.t("admin.space.shrink"), file.name(), box,
                    () -> space.shrinkSql(file, tail.isSelected() ? 0 : number(size, 1), tail.isSelected()),
                    List.of(size.textProperty(), tail.selectedProperty()));
        }, e -> status.setText(Fx.message(e)));
    }

    private void shrinkDatabase() {
        long free = files.getItems().stream().mapToLong(f -> Math.max(0, f.freeBytes())).sum();
        CheckBox tail = new CheckBox(I18n.t("admin.space.tailOnly"));
        VBox box = new VBox(8, wrapped(I18n.t("admin.space.reclaimable", mb(free))),
                wrapped(I18n.t("admin.space.shrinkWarning")), tail);
        run(I18n.t("admin.space.shrinkDatabase"), profile.name(), box,
                () -> space.shrinkDatabaseSql(tail.isSelected()), List.of(tail.selectedProperty()));
    }

    private void remove(SpaceFile file) {
        run(I18n.t("admin.space.remove"), file.name(),
                wrapped(I18n.t("admin.space.removeNote", mb(file.sizeBytes()), mb(file.usedBytes()))),
                () -> space.removeSql(file), List.of());
    }

    private void newContainer() {
        ComboBox<SpaceDialect.ContainerKind> kind = new ComboBox<>();
        kind.getItems().setAll(space.containerKinds());
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(SpaceDialect.ContainerKind k) {
                if (k == null) {
                    return "";
                }
                String key = "admin.space.containerKind." + k.name();
                return I18n.t(key);
            }

            @Override
            public SpaceDialect.ContainerKind fromString(String s) {
                return null;
            }
        });
        kind.getSelectionModel().selectFirst();
        TextField name = field("");
        TextField path = field(files.getItems().isEmpty() ? "" : files.getItems().getFirst().path());
        TextField size = field("100");
        TextField growth = field("100");
        GridPane form = form("admin.space.kind", kind, "objects.name", name, "admin.space.path", path,
                "admin.space.sizeMb", size, "admin.space.growthMb", growth);
        run(I18n.t("admin.space.newContainer"), profile.name(), form, () -> space.createContainerSql(
                kind.getValue(), required(name), required(path), number(size, 1), number(growth, 0)),
                List.of(kind.valueProperty(), name.textProperty(), path.textProperty(), size.textProperty(),
                        growth.textProperty()));
    }

    private void run(String action, String target, javafx.scene.Node form, Supplier<List<String>> sql,
            List<Observable> dependencies) {
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(action + " · " + target,
                I18n.t("admin.space.header"), form, () -> AdminStatement.of(sql.get()), dependencies), null,
                this::loadFiles);
    }

    // ------------------------------------------------------------------ elenchi e ricostruzione

    private Tab reportTab(ServerView view) {
        TableView<List<String>> table = A11y.name(new TableView<>(), ExplanationTexts.text(view.title()));
        String help = view.help().message().isEmpty() ? "" : ExplanationTexts.text(view.help());
        Label note = wrapped(help);
        Runnable load = () -> Fx.on(rows(view.sql()), r -> {
            AdminWindow.fill(table, r);
            note.setText(I18n.t("admin.view.count", r.rows().size()) + (help.isEmpty() ? "" : "\n" + help));
        }, e -> note.setText(Fx.message(e) + (help.isEmpty() ? "" : "\n" + help)));
        VBox box = new VBox(8, button("tools.refresh", load), table, note);
        VBox.setVgrow(table, Priority.ALWAYS);
        box.setPadding(new Insets(10));
        Tab tab = new Tab(ExplanationTexts.text(view.title()), box);
        tab.selectedProperty().addListener((o, a, on) -> {
            if (on) {
                load.run();
            }
        });
        return tab;
    }

    private VBox rebuildPane() {
        TableView<List<String>> table = A11y.name(new TableView<>(), I18n.t("admin.space.rebuild"));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        TextField threshold = field("100");
        TextField tablespace = field("");
        Label note = wrapped(I18n.t("admin.space.rebuildNote"));
        Button search = button("admin.space.search", () -> {
            try {
                Fx.on(rows(space.reclaimSql(number(threshold, 0)).orElseThrow()), r -> AdminWindow.fill(table, r),
                        e -> note.setText(Fx.message(e)));
            } catch (IllegalArgumentException e) {
                note.setText(e.getMessage());
            }
        });
        Button script = button("admin.space.script", () -> script(List.copyOf(
                table.getSelectionModel().getSelectedItems()), tablespace.getText(), note));
        FlowPane bar = new FlowPane(8, 6, new Label(I18n.t("admin.space.threshold")), threshold,
                new Label(I18n.t("admin.space.tablespace")), tablespace, search);
        if (!profile.readOnly()) {
            bar.getChildren().add(script);
        }
        VBox box = new VBox(8, bar, table, note);
        VBox.setVgrow(table, Priority.ALWAYS);
        box.setPadding(new Insets(10));
        return box;
    }

    private void script(List<List<String>> chosen, String tablespace, Label note) {
        if (chosen.isEmpty()) {
            return;
        }
        CompletableFuture<List<String>> f = read(c -> {
                    List<String> out = new ArrayList<>();
                    for (List<String> row : chosen) {
                        out.addAll(space.rebuildSql(c, row, tablespace));
                    }
                    return out;
                });
        Fx.on(f, sql -> AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(
                I18n.t("admin.space.script"), I18n.t("admin.space.rebuildNote"), sql), null, null),
                e -> note.setText(Fx.message(e)));
    }

    // ------------------------------------------------------------------ utilità

    private <T> CompletableFuture<T> read(MetadataService.ConnectionRead<T> work) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(work);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private CompletableFuture<TextRows> rows(String sql) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().query(sql, MAX_ROWS);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void query(String sql, TableView<List<String>> into) {
        status.setText(I18n.t("admin.grants.loading"));
        Fx.on(rows(sql), r -> {
            AdminWindow.fill(into, r);
            status.setText(I18n.t("admin.view.count", r.rows().size()));
        }, e -> status.setText(Fx.message(e)));
    }

    private java.util.Optional<SpaceFile> selected() {
        SpaceFile f = files.getSelectionModel().getSelectedItem();
        if (f == null) {
            status.setText(I18n.t("admin.space.pick"));
        }
        return java.util.Optional.ofNullable(f);
    }

    private void column(String key, Function<SpaceFile, String> value, double width) {
        TableColumn<SpaceFile, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(value.apply(v.getValue())));
        c.setPrefWidth(width);
        files.getColumns().add(c);
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static TextField field(String text) {
        return new TextField(text);
    }

    /** Un modulo di coppie: chiave dell'etichetta e controllo. */
    private static GridPane form(Object... pairs) {
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        for (int i = 0; i < pairs.length; i += 2) {
            String key = (String) pairs[i];
            javafx.scene.control.Control control = (javafx.scene.control.Control) pairs[i + 1];
            A11y.name(control, I18n.t(key));
            grid.addRow(i / 2, new Label(I18n.t(key)), control);
            GridPane.setHgrow(control, Priority.ALWAYS);
        }
        return grid;
    }

    private static Label wrapped(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        return l;
    }

    private static Label wrapped() {
        return wrapped("");
    }

    private static String required(TextField field) {
        if (field.getText().isBlank()) {
            throw new IllegalArgumentException(I18n.t("admin.space.missing"));
        }
        return field.getText().strip();
    }

    private static long number(TextField field, long min) {
        try {
            long value = Long.parseLong(field.getText().strip());
            if (value >= min) {
                return value;
            }
        } catch (NumberFormatException e) {
            // Sotto: lo stesso avviso di un numero troppo piccolo.
        }
        throw new IllegalArgumentException(I18n.t("admin.space.badNumber", min));
    }

    private static long maximum(TextField field) {
        return field.getText().isBlank() ? -1 : number(field, 1);
    }

    private static long megabytes(long bytes) {
        return (bytes + 1024 * 1024 - 1) / (1024 * 1024);
    }

    private static String mb(long bytes) {
        return bytes < 0 ? "?" : String.format(I18n.locale(), "%,.1f MB", bytes / (1024.0 * 1024.0));
    }
}
