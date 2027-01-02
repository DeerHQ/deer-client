package deer.client.app.events;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.FxPeriodic;
import deer.client.app.I18n;
import deer.client.app.PluginNames;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.events.Capture;
import deer.client.db.events.EventSessions;
import deer.client.db.events.Limits;
import deer.client.db.events.SessionInfo;
import deer.client.db.events.SessionSpec;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.MenuItem;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextInputDialog;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * Le sessioni di eventi del server e ciò che registrano. Ogni istruzione che
 * modifica passa da {@link AdminRunDialog}: si vede prima, si conferma
 * nominando l'ambiente e in sola lettura non parte.
 */
public final class EventSessionsWindow {
    private static final int SHOWN = 5000;

    private final AppContext app;
    private final DatabaseSession session;
    private final ConnectionProfile profile;
    private final EventSessions api;
    private final TableView<SessionInfo> list = A11y.name(new TableView<>(), I18n.t("events.sessions"));
    private final EventDataPane data;
    private final Label status = new Label();
    private final CheckBox live = new CheckBox(I18n.t("events.live"));
    // Non una Timeline: finché gira tiene acceso l'impulso di JavaFX, 60 volte al secondo.
    private final FxPeriodic timer = new FxPeriodic(java.time.Duration.ofSeconds(2), this::tick);
    private String watched;
    private boolean reading;

    private EventSessionsWindow(AppContext app, DatabaseSession session) {
        this.app = app;
        this.session = session;
        this.profile = session.profile();
        this.api = EventRecordings.api(session);
        this.data = new EventDataPane(session.plugin().flavor());
    }

    /** Apre la finestra. */
    public static void show(AppContext app, ConnectionProfile profile) {
        show(app, profile, 0);
    }

    /** Apre la finestra e, con una sessione data, propone subito la registrazione delle sue istruzioni. */
    public static void show(AppContext app, ConnectionProfile profile, int recordSession) {
        String title = I18n.t("events.title", profile.name());
        Fx.on(app.sessions().connect(profile), s -> {
            if (recordSession == 0 && OpenWindows.front(EventSessionsWindow.class, s)) {
                return;
            }
            if (s.plugin().eventSessions().isEmpty()) {
                Fx.info(title, I18n.t("events.unsupported", PluginNames.of(s.plugin())));
                return;
            }
            Fx.on(EventRecordings.resolve(s), form -> {
                EventSessionsWindow window = new EventSessionsWindow(app, s);
                window.open(title);
                if (recordSession > 0 && !profile.readOnly()) {
                    window.quickStart(EventSessions.Template.ONE_SESSION, recordSession);
                }
            }, e -> Fx.error(title, e));
        }, e -> Fx.error(title, e));
    }

    private void open(String title) {
        column("events.list.name", SessionInfo::name);
        column("events.list.state", s -> I18n.t(s.running() ? "events.state.running" : "events.state.stopped"));
        column("events.list.origin", s -> s.system() ? I18n.t("events.origin.system")
                : s.own() ? I18n.t("events.origin.own") : "");
        list.setPlaceholder(new Label(I18n.t("events.list.none")));

        MenuButton quick = new MenuButton(I18n.t("events.quick"));
        for (EventSessions.Template t : EventSessions.Template.values()) {
            String key = "events.template." + t.name();
            MenuItem item = new MenuItem(I18n.t(key));
            item.setOnAction(e -> quickStart(t));
            quick.getItems().add(item);
        }
        Button create = button("events.new", () -> form(null, false));
        Button edit = button("events.edit", this::edit);
        Button script = button("events.script", this::script);
        Button start = button("events.start", this::start);
        Button stop = button("events.stop", this::stop);
        Button delete = button("events.delete", this::delete);
        Button refresh = button("tools.refresh", this::reload);
        Button read = button("events.read", this::read);
        Button file = button("events.openFile", this::openFile);
        Runnable enable = () -> {
            SessionInfo s = selected();
            boolean locked = s == null || s.system();
            edit.setDisable(locked);
            delete.setDisable(locked);
            start.setDisable(locked || s.running());
            stop.setDisable(locked || !s.running());
            script.setDisable(s == null);
            read.setDisable(s == null);
        };
        list.getSelectionModel().selectedItemProperty().addListener((o, a, b) -> enable.run());
        enable.run();
        live.setSelected(true);
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        Label privacy = new Label(I18n.t("events.privacy"));
        privacy.setWrapText(true);
        privacy.getStyleClass().add("muted");
        FlowPane buttons = new FlowPane(8, 8, quick, create, edit, script, start, stop, delete, refresh);
        VBox top = new VBox(8, buttons, list);
        VBox.setVgrow(list, Priority.ALWAYS);
        VBox bottom = new VBox(8, new FlowPane(8, 8, live, read, file), data);
        VBox.setVgrow(data, Priority.ALWAYS);
        SplitPane split = new SplitPane(top, bottom);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.35);
        VBox.setVgrow(split, Priority.ALWAYS);
        VBox root = new VBox(8, split, status, privacy);
        root.setPadding(new Insets(12));
        Stage stage = window(title, root, 1040, 700);
        OpenWindows.opened(stage, EventSessionsWindow.class, session);
        stage.setOnHidden(e -> {
            timer.stop();
            Fx.on(EventRecordings.stopAll(session), done -> { },
                    err -> Fx.error(I18n.t("events.title.short"), err));
        });
        timer.play();
        reload();
    }

    private static Stage window(String title, javafx.scene.Parent content, double width, double height) {
        Stage stage = new Stage();
        content.getStyleClass().add("tool-window");
        Scene scene = new Scene(content, width, height);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        stage.setScene(scene);
        stage.setTitle(title);
        stage.show();
        return stage;
    }

    private void column(String key, java.util.function.Function<SessionInfo, String> value) {
        TableColumn<SessionInfo, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        c.setPrefWidth(240);
        list.getColumns().add(c);
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private SessionInfo selected() {
        return list.getSelectionModel().getSelectedItem();
    }

    /** Legge dal server fuori dal thread JavaFX. */
    private <T> void query(MetadataService.ConnectionRead<T> read, Consumer<T> done) {
        try {
            Fx.on(session.metadata().read(read), done, e -> status.setText(Fx.message(e)));
        } catch (deer.client.db.DatabaseException e) {
            status.setText(Fx.message(e));
        }
    }

    private void reload() {
        query(c -> api.problem(c).map(ExplanationTexts::text).orElse(""), problem -> {
            if (!problem.isEmpty()) {
                status.setText(problem);
                return;
            }
            query(api::sessions, found -> {
                String keep = selected() == null ? watched : selected().name();
                list.getItems().setAll(found);
                found.stream().filter(s -> s.name().equals(keep)).findFirst()
                        .ifPresent(s -> list.getSelectionModel().select(s));
            });
        });
    }

    private void run(String titleKey, String header, List<String> sql, Runnable done) {
        AdminRunDialog.show(app, profile, AdminRunDialog.Request.of(I18n.t(titleKey), header, sql), null, () -> {
            done.run();
            reload();
        });
    }

    private void recording(String name, Limits limits) {
        EventRecordings.started(session, name, limits);
        watched = name;
        live.setSelected(true);
        status.setText(I18n.t("events.recording", name, limits.minutes(), limits.events()));
    }

    private void quickStart(EventSessions.Template template) {
        quickStart(template, 0);
    }

    private void quickStart(EventSessions.Template template, int session) {
        int id = session;
        if (template == EventSessions.Template.ONE_SESSION && session == 0) {
            TextInputDialog ask = new TextInputDialog();
            ask.setTitle(I18n.t("events.title.short"));
            ask.setHeaderText(I18n.t("events.askSession"));
            String answer = ask.showAndWait().orElse("").strip();
            if (!answer.matches("\\d{1,9}")) {
                return;
            }
            id = Integer.parseInt(answer);
        }
        String base = EventSessions.OWN_PREFIX + template.name().toLowerCase(java.util.Locale.ROOT);
        String name = base;
        for (int i = 2; exists(name); i++) {
            name = base + "_" + i;
        }
        Limits limits = Limits.DEFAULT;
        SessionSpec spec = api.template(template, name, id, 1000, limits);
        String header = I18n.t("events.run.header", limits.minutes(), limits.events(), limits.megabytes());
        if (template == EventSessions.Template.BLOCKING) {
            header += "\n" + I18n.t("events.blockingNote");
        }
        String created = name;
        run("events.run.title", header, List.of(api.createSql(spec), api.startSql(name)),
                () -> recording(created, limits));
    }

    private boolean exists(String name) {
        return list.getItems().stream().anyMatch(s -> s.name().equalsIgnoreCase(name));
    }

    private void edit() {
        SessionInfo s = selected();
        if (s != null && !s.system()) {
            query(c -> api.definition(c, s.name()), spec -> form(spec, s.running()));
        }
    }

    private void form(SessionSpec original, boolean running) {
        query(c -> List.of(api.availableEvents(c), api.availableActions(c)), offered -> {
            EventSessionForm form = new EventSessionForm(api, original, offered.get(0), offered.get(1));
            String title = original == null ? I18n.t("events.new.title") : I18n.t("events.edit.title");
            AdminRunDialog.show(app, profile, new AdminRunDialog.Request(title,
                    I18n.t(original == null ? "events.new.header" : "events.edit.header"), form, () -> {
                        SessionSpec spec = form.spec();
                        List<String> sql = new ArrayList<>();
                        if (original != null) {
                            sql.add(api.dropSql(original.name()));
                        }
                        sql.add(api.createSql(spec));
                        if (running) {
                            sql.add(api.startSql(spec.name()));
                        }
                        return AdminStatement.of(sql);
                    }, form.dependencies()), null, () -> {
                        if (running) {
                            recording(form.sessionName(), form.limits());
                        }
                        reload();
                    }).stage().setHeight(760);
        });
    }

    private void script() {
        SessionInfo s = selected();
        if (s == null) {
            return;
        }
        query(c -> api.createSql(api.definition(c, s.name())), sql -> {
            TextArea text = A11y.name(new TextArea(sql), I18n.t("events.script.title"));
            text.setEditable(false);
            text.getStyleClass().add("mono");
            VBox box = new VBox(text);
            VBox.setVgrow(text, Priority.ALWAYS);
            box.setPadding(new Insets(12));
            window(I18n.t("events.script.title"), box, 700, 460);
        });
    }

    private void start() {
        SessionInfo s = selected();
        if (s == null || s.system()) {
            return;
        }
        query(c -> api.definition(c, s.name()), spec -> {
            Limits limits = Limits.DEFAULT;
            String header = I18n.t("events.start.header", limits.minutes(), limits.events());
            String heavy = String.join(", ", spec.events().stream().map(SessionSpec.Event::name)
                    .filter(api::heavy).toList());
            if (!heavy.isEmpty()) {
                header += "\n" + I18n.t("events.heavy", heavy);
            }
            run("events.run.title", header, List.of(api.startSql(s.name())), () -> recording(s.name(), limits));
        });
    }

    private void stop() {
        SessionInfo s = selected();
        if (s == null || s.system()) {
            return;
        }
        // La memoria della sessione si perde allo spegnimento: si legge prima.
        query(c -> api.read(c, s.name(), SHOWN), capture -> {
            data.show(capture);
            run("events.stop.title", "", List.of(api.stopSql(s.name())),
                    () -> EventRecordings.stopped(session, s.name()));
        });
    }

    private void delete() {
        SessionInfo s = selected();
        if (s != null && !s.system()) {
            run("events.delete.title", I18n.t("events.delete.header"), List.of(api.dropSql(s.name())),
                    () -> EventRecordings.stopped(session, s.name()));
        }
    }

    private void read() {
        SessionInfo s = selected();
        if (s != null) {
            watched = s.name();
            query(c -> api.read(c, s.name(), SHOWN), data::show);
        }
    }

    private void openFile() {
        TextInputDialog ask = new TextInputDialog();
        ask.setTitle(I18n.t("events.title.short"));
        ask.setHeaderText(I18n.t("events.askFile"));
        String path = ask.showAndWait().orElse("").strip();
        if (!path.isEmpty()) {
            // Il file resta a video: la lettura dal vivo lo sostituirebbe.
            watched = null;
            query(c -> api.readFile(c, path, SHOWN), data::show);
        }
    }

    private void tick() {
        List<EventRecordings.Recording> mine = EventRecordings.of(session);
        for (EventRecordings.Recording r : mine) {
            query(c -> api.read(c, r.name(), SHOWN), capture -> limit(r, capture));
        }
        boolean already = mine.stream().anyMatch(r -> r.name().equals(watched));
        if (live.isSelected() && watched != null && !already && !reading
                && list.getItems().stream().anyMatch(s -> s.running() && s.name().equals(watched))) {
            reading = true;
            String name = watched;
            query(c -> api.read(c, name, SHOWN), capture -> {
                reading = false;
                data.show(capture);
            });
        }
    }

    /** Mostra la registrazione e, raggiunto il limite di durata o di righe, la spegne e lo dice. */
    private void limit(EventRecordings.Recording r, Capture capture) {
        if (!EventRecordings.of(session).contains(r)) {
            return;
        }
        if (live.isSelected() && r.name().equals(watched)) {
            data.show(capture);
        }
        boolean time = !Instant.now().isBefore(r.deadline());
        if (time || capture.processed() >= r.limits().events()) {
            data.show(capture);
            EventRecordings.stopped(session, r.name());
            Fx.on(session.admin().run(List.of(AdminStatement.of(api.stopSql(r.name()))), true, line -> {}), n -> {
                status.setText(I18n.t(time ? "events.limit.time" : "events.limit.events", r.name()));
                reload();
            }, e -> status.setText(Fx.message(e)));
        }
    }
}
