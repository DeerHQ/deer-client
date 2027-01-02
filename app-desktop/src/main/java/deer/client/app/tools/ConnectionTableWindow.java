package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.ShellSettings;
import deer.client.app.ui.OpenWindows;
import deer.client.connections.BulkEdit;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.core.Secret;
import deer.client.engine.ConnectAttempt;
import deer.client.engine.RouteSecrets;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Le connessioni in tabella: filtro, ordinamento, modifica in blocco con
 * anteprima e annullamento, prova di più connessioni. La prova non chiede mai
 * password e non ritenta: una password sbagliata ripetuta blocca l'account.
 */
public final class ConnectionTableWindow {
    private static final int PARALLEL = 4;

    private final AppContext app;
    private final Runnable changed;
    private final javafx.collections.ObservableList<ConnectionProfile> items = FXCollections.observableArrayList();
    private final TableView<ConnectionProfile> table = new TableView<>();
    private final Map<String, String> outcomes = new ConcurrentHashMap<>();
    private final Button undo = new Button(I18n.t("conntable.undo"));
    private List<ConnectionProfile> previous = List.of();
    private final Consumer<ConnectionProfile> forget;
    private volatile ConnectionMemory.Data memory = ConnectionMemory.Data.EMPTY;
    private ExecutorService testing;

    private ConnectionTableWindow(AppContext app, Runnable changed, Consumer<ConnectionProfile> forget) {
        this.forget = forget;
        this.app = app;
        this.changed = changed;
    }

    /** @param forget toglie un profilo già confermato */
    public static void show(AppContext app, Runnable changed, Consumer<ConnectionProfile> forget) {
        if (!OpenWindows.front(ConnectionTableWindow.class)) {
            new ConnectionTableWindow(app, changed, forget).open();
        }
    }

    private void open() {
        items.setAll(app.connections().all());
        FilteredList<ConnectionProfile> filtered = new FilteredList<>(items);
        SortedList<ConnectionProfile> sorted = new SortedList<>(filtered);
        sorted.comparatorProperty().bind(table.comparatorProperty());
        table.setItems(sorted);
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        table.setAccessibleText(I18n.t("conntable.title"));
        Map<String, Long> used = ShellSettings.current().get().lastUsed();
        DateTimeFormatter date = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT)
                .withZone(ZoneId.systemDefault());
        column("conn.name", ConnectionProfile::name);
        column("conn.driver", ConnectionProfile::driverId);
        column("conntable.server", p -> p.host().isEmpty() ? "" : p.host() + ":" + p.port());
        column("conntable.database", ConnectionProfile::database);
        column("conn.environment", p -> p.environment().name());
        column("conn.folder", ConnectionProfile::folder);
        column("conntable.readOnly", p -> p.readOnly() ? "✓" : "");
        column("conntable.lastUsed", p -> used.containsKey(p.id())
                ? date.format(Instant.ofEpochMilli(used.get(p.id()))) : "");
        column("conntable.outcome", p -> outcomes.containsKey(p.id()) ? outcomes.get(p.id())
                : memory.tests().containsKey(p.id()) ? memory.tests().get(p.id()).outcome() : "");
        column("conntable.version", p -> memory.tests().containsKey(p.id())
                ? memory.tests().get(p.id()).version() : "");
        column("conntable.autoOpen", p -> memory.autoOpen().contains(p.id()) ? "✓" : "");
        Fx.on(app.inBackground(() -> ConnectionMemory.read(app)), data -> {
            memory = data;
            table.refresh();
        }, e -> Fx.error(I18n.t("conntable.title"), e));

        TextField search = new TextField();
        search.setPromptText(I18n.t("conntable.filter"));
        CheckBox duplicates = new CheckBox(I18n.t("conntable.duplicates"));
        CheckBox unused = new CheckBox(I18n.t("conntable.unused"));
        Runnable filter = () -> {
            Set<String> twins = new HashSet<>();
            BulkEdit.duplicates(items).forEach(group -> group.forEach(p -> twins.add(p.id())));
            String text = search.getText().strip().toLowerCase(Locale.ROOT);
            filtered.setPredicate(p -> (!duplicates.isSelected() || twins.contains(p.id()))
                    && (!unused.isSelected() || !used.containsKey(p.id()))
                    && String.join(" ", p.name(), p.driverId(), p.host(), p.database(), p.user(),
                            p.environment().name(), p.folder()).toLowerCase(Locale.ROOT).contains(text));
        };
        search.textProperty().addListener(o -> filter.run());
        duplicates.setOnAction(e -> filter.run());
        unused.setOnAction(e -> filter.run());

        ComboBox<Environment> environment = new ComboBox<>(FXCollections.observableArrayList(Environment.values()));
        environment.setPromptText(I18n.t("conn.environment"));
        TextField folder = new TextField();
        folder.setPromptText(I18n.t("conn.folder"));
        CheckBox setFolder = new CheckBox(I18n.t("conntable.setFolder"));
        ComboBox<String> readOnly = new ComboBox<>(FXCollections.observableArrayList("✓", "✗"));
        readOnly.setPromptText(I18n.t("conntable.readOnly"));
        TextField host = field("conn.host");
        TextField port = field("conn.port");
        TextField database = field("conntable.database");
        TextField user = field("conn.user");
        ComboBox<String> autoCommit = new ComboBox<>(FXCollections.observableArrayList("✓", "✗"));
        autoCommit.setPromptText(I18n.t("conntable.autoCommit"));
        Button apply = new Button(I18n.t("conntable.apply"));
        apply.setOnAction(e -> {
            Integer number = null;
            if (!port.getText().isBlank()) {
                if (!port.getText().strip().matches("\\d{1,5}")) {
                    Fx.info(I18n.t("conntable.title"), I18n.t("conntable.badPort"));
                    return;
                }
                number = Integer.parseInt(port.getText().strip());
            }
            edit(new BulkEdit(environment.getValue(), setFolder.isSelected() ? folder.getText().strip() : null,
                    readOnly.getValue() == null ? null : readOnly.getValue().equals("✓"), written(host), number,
                    written(database), written(user),
                    autoCommit.getValue() == null ? null : autoCommit.getValue().equals("✓")));
        });
        Button autoOpen = new Button(I18n.t("conntable.autoOpenToggle"));
        autoOpen.setOnAction(e -> toggleAutoOpen(List.copyOf(table.getSelectionModel().getSelectedItems())));
        Button delete = new Button(I18n.t("conntable.delete"));
        delete.setOnAction(e -> delete(List.copyOf(table.getSelectionModel().getSelectedItems())));
        undo.setDisable(true);
        undo.setOnAction(e -> {
            save(previous);
            previous = List.of();
            undo.setDisable(true);
        });
        Button test = new Button(I18n.t("conn.test"));
        test.setOnAction(e -> test(List.copyOf(table.getSelectionModel().getSelectedItems())));
        Button stop = new Button(I18n.t("conntable.stop"));
        stop.setOnAction(e -> stop());

        FlowPane top = new FlowPane(8, 8, search, duplicates, unused);
        FlowPane bottom = new FlowPane(8, 8, environment, setFolder, folder, readOnly, host, port, database,
                user, autoCommit, apply, undo, test, stop, autoOpen, delete);
        VBox root = new VBox(8, top, table, bottom);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(I18n.t("conntable.title"), root, 960, 560);
        stage.setOnHidden(e -> stop());
        OpenWindows.opened(stage, ConnectionTableWindow.class);
    }

    private void column(String key, Function<ConnectionProfile, String> value) {
        TableColumn<ConnectionProfile, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(d -> new ReadOnlyStringWrapper(value.apply(d.getValue())));
        c.setPrefWidth(110);
        table.getColumns().add(c);
    }

    private static TextField field(String key) {
        TextField field = new TextField();
        field.setPromptText(I18n.t(key));
        field.setAccessibleText(I18n.t(key));
        field.setPrefColumnCount(10);
        return field;
    }

    private static String written(TextField field) {
        return field.getText().isBlank() ? null : field.getText().strip();
    }

    private void toggleAutoOpen(List<ConnectionProfile> chosen) {
        if (chosen.isEmpty()) {
            return;
        }
        boolean add = !chosen.stream().allMatch(p -> memory.autoOpen().contains(p.id()));
        List<String> ids = chosen.stream().map(ConnectionProfile::id).toList();
        Fx.on(app.inBackground(() -> ConnectionMemory.update(app, data -> data.autoOpen(ids, add))), data -> {
            memory = data;
            table.refresh();
        }, e -> Fx.error(I18n.t("conntable.title"), e));
    }

    private void delete(List<ConnectionProfile> chosen) {
        if (chosen.isEmpty()) {
            return;
        }
        String names = chosen.stream().map(ConnectionProfile::name).collect(Collectors.joining("\n"));
        if (!Fx.confirm(I18n.t("conn.deleteTitle"), I18n.t("conntable.deleteText", chosen.size(), names))) {
            return;
        }
        chosen.forEach(forget);
        previous = List.of();
        undo.setDisable(true);
        items.setAll(app.connections().all());
    }

    private void edit(BulkEdit change) {
        List<ConnectionProfile> chosen = List.copyOf(table.getSelectionModel().getSelectedItems());
        List<ConnectionProfile> next = change.apply(chosen);
        if (next.isEmpty()) {
            Fx.info(I18n.t("conntable.title"), I18n.t("conntable.nothing"));
            return;
        }
        List<ConnectionProfile> before = new ArrayList<>();
        StringBuilder preview = new StringBuilder();
        int protectedLost = 0;
        for (ConnectionProfile n : next) {
            ConnectionProfile o = chosen.stream().filter(p -> p.id().equals(n.id())).findFirst().orElseThrow();
            before.add(o);
            preview.append(n.name()).append(": ").append(describe(o)).append(" → ").append(describe(n)).append('\n');
            if (o.environment() == Environment.PROD && n.environment() != Environment.PROD) {
                protectedLost++;
            }
        }
        if (!Fx.confirm(I18n.t("conntable.apply"), preview.toString())
                || protectedLost > 0 && !Fx.confirm(I18n.t("conntable.apply"),
                        I18n.t("conntable.leaveProd", protectedLost))) {
            return;
        }
        save(next);
        previous = before;
        undo.setDisable(false);
    }

    private static String describe(ConnectionProfile p) {
        return String.join(" / ", p.environment().name(), p.folder(), p.user() + "@" + p.host() + ":" + p.port(),
                p.database()) + (p.readOnly() ? " / " + I18n.t("conntable.readOnly") : "")
                + (p.autoCommit() ? " / " + I18n.t("conntable.autoCommit") : "");
    }

    private void save(List<ConnectionProfile> profiles) {
        app.inBackground(() -> {
            for (ConnectionProfile p : profiles) {
                app.connections().save(p);
            }
            return true;
        }).whenComplete((done, e) -> Fx.later(() -> {
            if (e != null) {
                Fx.error(I18n.t("conntable.title"), e);
            }
            items.setAll(app.connections().all());
            changed.run();
        }));
    }

    private void test(List<ConnectionProfile> chosen) {
        stop();
        ExecutorService pool = Executors.newFixedThreadPool(PARALLEL, Thread.ofPlatform().daemon().factory());
        testing = pool;
        for (ConnectionProfile p : chosen) {
            outcomes.put(p.id(), I18n.t("conn.testing"));
            pool.execute(() -> {
                String result = tested(p);
                Fx.later(() -> {
                    if (testing == pool) {
                        outcomes.put(p.id(), result);
                        table.refresh();
                        remember(p.id(), result);
                    }
                });
            });
        }
        pool.shutdown();
        table.refresh();
    }

    /** L'esito e la versione restano per la prossima volta. */
    private void remember(String id, String result) {
        Fx.on(app.inBackground(() -> ConnectionMemory.update(app, data -> data.tested(id, result))),
                data -> {
                    memory = data;
                    table.refresh();
                }, e -> Fx.error(I18n.t("conntable.title"), e));
    }

    private void stop() {
        if (testing != null) {
            testing.shutdownNow();
            testing = null;
            outcomes.values().removeIf(I18n.t("conn.testing")::equals);
            table.refresh();
        }
    }

    /** Solo le connessioni dirette con password salvata, o senza password: le altre si provano a mano. */
    private String tested(ConnectionProfile p) {
        try {
            if (ConnectionMemory.needsGesture(app, p)) {
                return I18n.t("conntable.manual");
            }
            ConnectionProfile target = app.networkProfiles().resolve(app.policy().apply(p)).profile();
            Secret saved = app.credentials().password(p).orElse(null);
            try (Secret pw = saved == null ? Secret.of("") : saved; RouteSecrets none = RouteSecrets.ofSsh(null)) {
                return "✓ " + app.connectionFactory().testRoute(target, pw, none, new ConnectAttempt());
            }
        } catch (Exception e) {
            return "✗ " + Fx.message(e);
        }
    }
}
