package deer.client.app.tools;

import deer.client.analysis.deadlock.Deadlocks;
import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.deadlock.DeadlockDialect;
import deer.client.db.deadlock.DeadlockReport;
import deer.client.engine.MetadataService;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.geometry.Orientation;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.SplitPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * I deadlock già avvenuti: quelli che il server ricorda, o quelli di un file,
 * anche senza connessione. Legge soltanto.
 */
public final class DeadlockWindow {
    /** Un rapporto più grande non è un rapporto di deadlock. */
    private static final long MAX_FILE = 16L * 1024 * 1024;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final TableView<Deadlocks.Group> groups = A11y.name(new TableView<>(), I18n.t("deadlock.list"));
    private final ComboBox<DeadlockReport> cases = A11y.name(new ComboBox<>(), I18n.t("deadlock.case"));
    private final ScrollPane drawing = new ScrollPane();
    private final TextArea selected = A11y.name(new TextArea(), I18n.t("deadlock.selected"));
    private final TextArea text = A11y.name(new TextArea(), I18n.t("deadlock.tab.text"));
    private final Label status = new Label();
    private final Button read = new Button(I18n.t("deadlock.read"));
    private final Button save = new Button(I18n.t("deadlock.save"));
    private Stage stage;

    private DeadlockWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    /**
     * Apre la finestra.
     *
     * @param profile la connessione da cui leggere, o {@code null} per i soli file
     */
    public static void show(AppContext app, ConnectionProfile profile) {
        Object key = profile == null ? "" : profile.id();
        if (OpenWindows.front(DeadlockWindow.class, key)) {
            return;
        }
        DeadlockWindow window = new DeadlockWindow(app, profile);
        window.open();
        OpenWindows.opened(window.stage, DeadlockWindow.class, key);
    }

    private void open() {
        column("deadlock.column.last", 190, g -> g.last());
        column("deadlock.column.count", 60, g -> String.valueOf(g.cases().size()));
        column("deadlock.column.first", 190, g -> g.first());
        column("deadlock.column.database", 110, g -> String.join(", ", g.latest().databases()));
        column("deadlock.column.victim", 100, g -> String.join(", ", g.latest().victims()));
        column("deadlock.column.objects", 380, g -> String.join(", ", g.latest().objects()));
        groups.setPlaceholder(new Label(I18n.t("deadlock.empty")));
        groups.getSelectionModel().selectedItemProperty().addListener((o, a, g) -> {
            cases.getItems().setAll(g == null ? List.of() : g.cases());
            cases.getSelectionModel().selectFirst();
        });
        cases.setConverter(new StringConverter<>() {
            @Override
            public String toString(DeadlockReport r) {
                return r == null ? "" : r.time() + " · " + I18n.t("deadlock.session", String.join(", ", r.victims()));
            }

            @Override
            public DeadlockReport fromString(String s) {
                return null;
            }
        });
        cases.valueProperty().addListener((o, a, r) -> showCase(r));
        selected.setEditable(false);
        selected.setPrefRowCount(4);
        text.setEditable(false);
        SplitPane graph = new SplitPane(drawing, selected);
        graph.setOrientation(Orientation.VERTICAL);
        graph.setDividerPositions(0.8);
        Tab graphTab = new Tab(I18n.t("deadlock.tab.graph"), graph);
        Tab textTab = new Tab(I18n.t("deadlock.tab.text"), text);
        TabPane tabs = new TabPane(graphTab, textTab);
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        SplitPane split = new SplitPane(groups, new VBox(6,
                new HBox(8, new Label(I18n.t("deadlock.case")), cases), tabs));
        split.setOrientation(Orientation.VERTICAL);
        split.setDividerPositions(0.3);
        VBox.setVgrow(tabs, Priority.ALWAYS);

        Button openFile = new Button(I18n.t("deadlock.open"));
        openFile.setOnAction(e -> openFile());
        save.setOnAction(e -> saveFile());
        save.setDisable(true);
        Optional<DatabasePlugin> plugin = profile == null ? Optional.empty() : app.plugins().byId(profile.driverId());
        read.setDisable(plugin.flatMap(DatabasePlugin::deadlocks).isEmpty());
        read.setOnAction(e -> readServer());
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        VBox root = new VBox(10, new HBox(8, read, openFile, save), split, status);
        VBox.setVgrow(split, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        stage = ToolWindow.open(I18n.t("deadlock.title"), root, 1060, 720);
        if (!read.isDisabled()) {
            readServer();
        } else if (profile != null) {
            status.setText(I18n.t("deadlock.unsupported", profile.name()));
        } else {
            status.setText(I18n.t("deadlock.offline"));
        }
    }

    private void column(String key, double width, Function<Deadlocks.Group, String> value) {
        TableColumn<Deadlocks.Group, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(width);
        groups.getColumns().add(c);
    }

    private void showCase(DeadlockReport report) {
        save.setDisable(report == null);
        selected.clear();
        drawing.setContent(report == null ? null : DeadlockGraph.draw(report, selected::setText));
        text.setText(report == null ? "" : DeadlockTexts.text(report));
    }

    private void fill(List<DeadlockReport> reports) {
        groups.getItems().setAll(Deadlocks.group(reports));
        groups.getSelectionModel().selectFirst();
    }

    private void readServer() {
        read.setDisable(true);
        status.setText(I18n.t("deadlock.reading"));
        Fx.on(app.sessions().connect(profile), session -> {
            DeadlockDialect dialect = session.plugin().deadlocks().orElseThrow();
            MetadataService metadata;
            try {
                metadata = session.metadata();
            } catch (DatabaseException e) {
                failed(Fx.message(e));
                return;
            }
            Fx.on(metadata.read((connection, plugin) -> {
                List<DeadlockReport> reports = new ArrayList<>();
                for (String document : dialect.read(connection)) {
                    try {
                        reports.addAll(dialect.parse(document));
                    } catch (IllegalArgumentException e) {
                        // Un evento illeggibile non nasconde gli altri.
                    }
                }
                return dialect.resolve(connection, reports);
            }), reports -> {
                read.setDisable(false);
                fill(reports);
                String oldest = reports.stream().map(DeadlockReport::time).min(String::compareTo).orElse("");
                status.setText(reports.isEmpty() ? I18n.t("deadlock.none")
                        : I18n.t("deadlock.count", reports.size(), oldest));
            }, error -> failed(Fx.message(error) + " " + ExplanationTexts.text(dialect.permissionHelp())));
        }, error -> failed(Fx.message(error)));
    }

    private void failed(String message) {
        read.setDisable(false);
        status.setText(I18n.t("deadlock.failed", message));
    }

    private static FileChooser chooser() {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().addAll(
                new FileChooser.ExtensionFilter(I18n.t("deadlock.fileType"), "*.xdl", "*.xml"),
                new FileChooser.ExtensionFilter(I18n.t("deadlock.fileAll"), "*.*"));
        return chooser;
    }

    private void openFile() {
        File file = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser(), stage);
        if (file != null) {
            load(file.toPath());
        }
    }

    /** Legge un file senza toccare la connessione. */
    void load(Path file) {
        List<DeadlockDialect> dialects = app.plugins().all().stream()
                .flatMap(p -> p.deadlocks().stream()).toList();
        Fx.on(CompletableFuture.supplyAsync(() -> parse(file, dialects)), reports -> {
            fill(reports);
            status.setText(I18n.t("deadlock.opened", file.getFileName(), reports.size()));
        }, error -> Fx.error(I18n.t("deadlock.title"), I18n.t("deadlock.badFile", file.getFileName(),
                Fx.message(error))));
    }

    private static List<DeadlockReport> parse(Path file, List<DeadlockDialect> dialects) {
        try {
            if (Files.size(file) > MAX_FILE) {
                throw new IllegalArgumentException(I18n.t("deadlock.tooBig"));
            }
            byte[] bytes = Files.readAllBytes(file);
            // Gli strumenti di Windows salvano anche in UTF-16, con il BOM.
            boolean wide = bytes.length > 1 && (bytes[0] & 0xFF) + (bytes[1] & 0xFF) == 0xFF + 0xFE;
            String document = new String(bytes, wide ? StandardCharsets.UTF_16 : StandardCharsets.UTF_8);
            IllegalArgumentException refused = new IllegalArgumentException(I18n.t("deadlock.noReader"));
            for (DeadlockDialect dialect : dialects) {
                try {
                    return dialect.parse(document);
                } catch (IllegalArgumentException e) {
                    refused = e;
                }
            }
            throw refused;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private void saveFile() {
        DeadlockReport report = cases.getValue();
        // Le istruzioni possono contenere dati riservati: si dice prima di scrivere.
        if (report == null || !Fx.confirm(I18n.t("deadlock.save"), I18n.t("deadlock.saveWarning"))) {
            return;
        }
        FileChooser chooser = chooser();
        chooser.setInitialFileName("deadlock.xdl");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return Files.writeString(file.toPath(), report.document());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }), path -> status.setText(I18n.t("deadlock.saved", path.getFileName())),
                error -> Fx.error(I18n.t("deadlock.save"), error));
    }
}
