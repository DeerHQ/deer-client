package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.AdminStatement;
import deer.client.db.jobs.JobSchedule;
import deer.client.db.jobs.JobSpec;
import deer.client.db.jobs.JobStep;
import deer.client.db.jobs.ServerJobs;
import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.time.format.TextStyle;
import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.DatePicker;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/** Il modulo di un job del server: dati generali, passi in ordine e pianificazioni. */
final class ServerJobForm {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ServerJobs jobs;
    private final ServerJobsWindow window;
    private final ServerJobs.Options options;
    private final JobSpec current;
    private final Consumer<String> openInEditor;

    private final TextField name = new TextField();
    private final ComboBox<String> owner = new ComboBox<>();
    private final ComboBox<String> category = new ComboBox<>();
    private final TextField description = new TextField();
    private final CheckBox enabled = new CheckBox(I18n.t("jobs.enabled"));
    private final ComboBox<Integer> startStep = new ComboBox<>();
    private final ListView<JobStep> steps = new ListView<>();
    private final ListView<JobSchedule> schedules = new ListView<>();
    private final Label error = new Label();
    private Stage stage;

    // Editor del passo scelto.
    private final TextField stepName = new TextField();
    private final ComboBox<String> stepType = new ComboBox<>();
    private final TextField database = new TextField();
    private final ComboBox<String> proxy = new ComboBox<>();
    private final TextArea command = new TextArea();
    private final ComboBox<JobStep.Action> onSuccess = new ComboBox<>();
    private final TextField successStep = new TextField();
    private final ComboBox<JobStep.Action> onFailure = new ComboBox<>();
    private final TextField failureStep = new TextField();
    private final Label programWarning = new Label();

    // Editor della pianificazione scelta.
    private final TextField scheduleName = new TextField();
    private final ComboBox<JobSchedule.Kind> kind = new ComboBox<>();
    private final TextField every = new TextField();
    private final List<CheckBox> days = new ArrayList<>();
    private final TextField dayOfMonth = new TextField();
    private final ComboBox<Integer> ordinal = new ComboBox<>();
    private final DatePicker startDate = new DatePicker();
    private final TextField startTime = new TextField();
    private final DatePicker endDate = new DatePicker();
    private final TextField endTime = new TextField();
    private final TextField repeatMinutes = new TextField();
    private final TextField calendar = new TextField();
    private final CheckBox scheduleEnabled = new CheckBox(I18n.t("jobs.enabled"));
    private final TextArea nextRuns = new TextArea();

    ServerJobForm(AppContext app, ConnectionProfile profile, ServerJobs jobs, ServerJobsWindow window,
            ServerJobs.Options options, JobSpec current, Consumer<String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.jobs = jobs;
        this.window = window;
        this.options = options;
        this.current = current;
        this.openInEditor = openInEditor;
    }

    void show() {
        owner.getItems().setAll(options.owners());
        category.getItems().setAll(options.categories());
        category.setEditable(true);
        enabled.setSelected(current == null || current.enabled());
        if (current != null) {
            name.setText(current.name());
            // Dove il job ha un passo solo, il motore non sa rinominarlo né cambiargli proprietario.
            name.setDisable(!options.multipleSteps());
            owner.setValue(current.owner());
            owner.setDisable(!options.multipleSteps());
            category.setValue(current.category());
            description.setText(current.description());
            steps.getItems().setAll(current.steps());
            schedules.getItems().setAll(current.schedules());
        }
        GridPane general = grid();
        row(general, "objects.name", name);
        row(general, "jobs.owner", owner);
        row(general, "jobs.category", category);
        row(general, "jobs.description", description);
        row(general, "jobs.startStep", startStep);
        general.add(enabled, 1, general.getRowCount());

        TabPane tabs = new TabPane(new Tab(I18n.t("jobs.general"), general),
                new Tab(I18n.t("jobs.steps"), stepsPane()), new Tab(I18n.t("jobs.schedules"), schedulesPane()));
        tabs.setTabClosingPolicy(TabPane.TabClosingPolicy.UNAVAILABLE);
        VBox.setVgrow(tabs, Priority.ALWAYS);
        error.setWrapText(true);
        Button next = new Button(I18n.t("jobs.continue"));
        next.setDefaultButton(true);
        next.setOnAction(e -> save());
        Button cancel = new Button(I18n.t("admin.run.close"));
        cancel.setCancelButton(true);
        cancel.setOnAction(e -> stage.hide());
        VBox root = new VBox(8, tabs, error, new HBox(8, next, cancel));
        root.setPadding(new Insets(10));
        stage = AdminWindows.open(I18n.t("jobs.form.title", profile.name()), root, 900, 640);
    }

    // ------------------------------------------------------------------ passi

    private Node stepsPane() {
        stepType.getItems().setAll(options.stepTypes());
        proxy.getItems().setAll(options.proxies());
        proxy.getItems().addFirst("");
        named(onSuccess, a -> flowText(a));
        named(onFailure, a -> flowText(a));
        onSuccess.getItems().setAll(JobStep.Action.values());
        onFailure.getItems().setAll(JobStep.Action.values());
        A11y.name(steps, I18n.t("jobs.steps"));
        named(steps, JobStep::name);
        steps.setPrefWidth(200);
        programWarning.setText(I18n.t("jobs.programWarning"));
        programWarning.setWrapText(true);
        programWarning.getStyleClass().add("notify-warning");
        programWarning.visibleProperty().bind(javafx.beans.binding.Bindings.createBooleanBinding(
                () -> options.programTypes().contains(stepType.getValue()), stepType.valueProperty()));
        GridPane form = grid();
        row(form, "objects.name", stepName);
        row(form, "jobs.type", stepType);
        if (options.multipleSteps()) {
            row(form, "jobs.database", database);
            row(form, "jobs.proxy", proxy);
        }
        row(form, "jobs.command", command);
        if (options.multipleSteps()) {
            row(form, "jobs.onSuccess", new HBox(6, onSuccess, successStep));
            row(form, "jobs.onFailure", new HBox(6, onFailure, failureStep));
        }
        form.add(programWarning, 1, form.getRowCount());
        successStep.setPrefColumnCount(3);
        failureStep.setPrefColumnCount(3);
        A11y.name(successStep, I18n.t("jobs.onSuccess"));
        A11y.name(failureStep, I18n.t("jobs.onFailure"));
        steps.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> showStep());
        Button add = button("jobs.add", () -> {
            if (!options.multipleSteps() && !steps.getItems().isEmpty()) {
                return;
            }
            steps.getItems().add(new JobStep(I18n.t("jobs.step") + " " + (steps.getItems().size() + 1),
                    options.stepTypes().isEmpty() ? "" : options.stepTypes().stream()
                            .filter(t -> t.equals("TSQL") || t.equals("PLSQL_BLOCK")).findFirst()
                            .orElse(options.stepTypes().getFirst()),
                    "", "", "", JobStep.Flow.SUCCESS, JobStep.Flow.FAILURE, 0, 0, ""));
            steps.getSelectionModel().selectLast();
        });
        Button apply = button("jobs.apply", this::applyStep);
        Button remove = button("jobs.remove", () -> remove(steps));
        Button up = button("jobs.up", () -> move(-1));
        Button down = button("jobs.down", () -> move(1));
        FlowPane bar = options.multipleSteps() ? new FlowPane(6, 6, add, apply, remove, up, down)
                : new FlowPane(6, 6, add, apply);
        startStep.setDisable(!options.multipleSteps());
        steps.getItems().addListener((javafx.collections.ListChangeListener<JobStep>) c -> startSteps());
        startSteps();
        if (current != null) {
            startStep.setValue(current.startStep());
        }
        HBox box = new HBox(8, steps, form);
        HBox.setHgrow(form, Priority.ALWAYS);
        VBox pane = new VBox(8, bar, box);
        pane.setPadding(new Insets(8));
        VBox.setVgrow(box, Priority.ALWAYS);
        if (!steps.getItems().isEmpty()) {
            steps.getSelectionModel().selectFirst();
        }
        return pane;
    }

    private void startSteps() {
        Integer value = startStep.getValue();
        startStep.getItems().setAll(java.util.stream.IntStream.rangeClosed(1, Math.max(1, steps.getItems().size()))
                .boxed().toList());
        startStep.setValue(value == null || value > steps.getItems().size() ? 1 : value);
    }

    private void showStep() {
        JobStep s = steps.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        stepName.setText(s.name());
        stepType.setValue(s.type());
        database.setText(s.database());
        proxy.setValue(s.proxy());
        command.setText(s.command());
        onSuccess.setValue(s.onSuccess().action());
        successStep.setText(String.valueOf(s.onSuccess().step()));
        onFailure.setValue(s.onFailure().action());
        failureStep.setText(String.valueOf(s.onFailure().step()));
    }

    private void applyStep() {
        int i = steps.getSelectionModel().getSelectedIndex();
        if (i < 0) {
            return;
        }
        JobStep old = steps.getItems().get(i);
        steps.getItems().set(i, new JobStep(stepName.getText().strip(), stepType.getValue(), command.getText(),
                database.getText().strip(), proxy.getValue(), flow(onSuccess, successStep),
                flow(onFailure, failureStep), old.retries(), old.retryMinutes(), old.outputFile()));
        steps.getSelectionModel().select(i);
    }

    private static JobStep.Flow flow(ComboBox<JobStep.Action> action, TextField step) {
        return new JobStep.Flow(action.getValue(), action.getValue() == JobStep.Action.GO_TO ? number(step) : 0);
    }

    /** I salti restano sui numeri di passo: dopo uno spostamento vanno ricontrollati. */
    private void move(int by) {
        applyStep();
        int i = steps.getSelectionModel().getSelectedIndex();
        int j = i + by;
        if (i >= 0 && j >= 0 && j < steps.getItems().size()) {
            JobStep s = steps.getItems().remove(i);
            steps.getItems().add(j, s);
            steps.getSelectionModel().select(j);
        }
    }

    private static <T> void remove(ListView<T> list) {
        int i = list.getSelectionModel().getSelectedIndex();
        if (i >= 0) {
            list.getItems().remove(i);
        }
    }

    // ------------------------------------------------------------------ pianificazioni

    private Node schedulesPane() {
        kind.getItems().setAll(options.kinds());
        named(kind, k -> {
            String key = "jobs.kind." + k.name();
            return I18n.t(key);
        });
        ordinal.getItems().setAll(1, 2, 4, 8, 16);
        named(ordinal, o -> {
            String key = "jobs.ordinal." + o;
            return I18n.t(key);
        });
        A11y.name(schedules, I18n.t("jobs.schedules"));
        named(schedules, s -> s.name().isEmpty() ? s.calendar() : s.name());
        schedules.setPrefWidth(200);
        FlowPane week = new FlowPane(6, 4);
        for (DayOfWeek d : DayOfWeek.values()) {
            CheckBox box = new CheckBox(d.getDisplayName(TextStyle.SHORT, I18n.locale()));
            days.add(box);
            week.getChildren().add(box);
        }
        GridPane form = grid();
        row(form, "objects.name", scheduleName);
        row(form, "jobs.type", kind);
        if (options.multipleSteps()) {
            row(form, "jobs.every", every);
            row(form, "jobs.weekdays", week);
            row(form, "jobs.dayOfMonth", dayOfMonth);
            row(form, "jobs.ordinal", ordinal);
        } else {
            row(form, "jobs.calendar", calendar);
            calendar.setPromptText("FREQ=DAILY;BYHOUR=2");
        }
        row(form, "jobs.startDate", startDate);
        row(form, "jobs.startTime", startTime);
        if (options.multipleSteps()) {
            row(form, "jobs.endDate", endDate);
            row(form, "jobs.endTime", endTime);
            row(form, "jobs.repeatMinutes", repeatMinutes);
            form.add(scheduleEnabled, 1, form.getRowCount());
        }
        nextRuns.setEditable(false);
        nextRuns.setPrefRowCount(10);
        A11y.name(nextRuns, I18n.t("jobs.nextRuns"));
        row(form, "jobs.nextRuns", nextRuns);
        schedules.getSelectionModel().selectedIndexProperty().addListener((o, a, b) -> showSchedule());
        Button add = button("jobs.add", () -> {
            if (!options.multipleSteps() && !schedules.getItems().isEmpty()) {
                return;
            }
            schedules.getItems().add(new JobSchedule("", options.multipleSteps()
                    ? name.getText() + " " + (schedules.getItems().size() + 1) : "", true,
                    options.multipleSteps() ? JobSchedule.Kind.DAILY : JobSchedule.Kind.CALENDAR, 1, Set.of(), 1, 1,
                    LocalDate.now(), LocalTime.of(2, 0), null, null, 0,
                    options.multipleSteps() ? "" : "FREQ=DAILY;BYHOUR=2;BYMINUTE=0;BYSECOND=0", List.of()));
            schedules.getSelectionModel().selectLast();
        });
        Button apply = button("jobs.apply", () -> {
            applySchedule();
            preview();
        });
        Button remove = button("jobs.remove", () -> remove(schedules));
        ComboBox<JobSchedule> shared = new ComboBox<>();
        shared.getItems().setAll(options.schedules());
        shared.setPromptText(I18n.t("jobs.attach"));
        A11y.name(shared, I18n.t("jobs.attach"));
        named(shared, s -> s.name() + " (" + String.join(", ", s.jobs()) + ")");
        shared.valueProperty().addListener((o, a, s) -> {
            if (s != null && schedules.getItems().stream().noneMatch(x -> x.id().equals(s.id()))) {
                if (!options.multipleSteps()) {
                    schedules.getItems().clear();
                }
                schedules.getItems().add(s);
                schedules.getSelectionModel().selectLast();
            }
        });
        HBox box = new HBox(8, schedules, form);
        HBox.setHgrow(form, Priority.ALWAYS);
        VBox pane = new VBox(8, new FlowPane(6, 6, add, apply, remove, shared), box);
        pane.setPadding(new Insets(8));
        VBox.setVgrow(box, Priority.ALWAYS);
        if (!schedules.getItems().isEmpty()) {
            schedules.getSelectionModel().selectFirst();
        }
        return pane;
    }

    private void showSchedule() {
        JobSchedule s = schedules.getSelectionModel().getSelectedItem();
        if (s == null) {
            return;
        }
        scheduleName.setText(s.name());
        kind.setValue(s.kind());
        every.setText(String.valueOf(s.every()));
        int i = 0;
        for (DayOfWeek d : DayOfWeek.values()) {
            days.get(i++).setSelected(s.days().contains(d));
        }
        dayOfMonth.setText(String.valueOf(s.dayOfMonth()));
        ordinal.setValue(s.ordinal() == 0 ? 1 : s.ordinal());
        startDate.setValue(s.startDate());
        startTime.setText(s.startTime().toString());
        endDate.setValue(s.endDate() != null && s.endDate().getYear() < 9999 ? s.endDate() : null);
        endTime.setText(s.endTime().toString());
        repeatMinutes.setText(String.valueOf(s.repeatSeconds() / 60));
        calendar.setText(s.calendar());
        scheduleEnabled.setSelected(s.enabled());
        preview();
    }

    private void applySchedule() {
        int i = schedules.getSelectionModel().getSelectedIndex();
        if (i < 0) {
            return;
        }
        JobSchedule old = schedules.getItems().get(i);
        Set<DayOfWeek> chosen = EnumSet.noneOf(DayOfWeek.class);
        for (int d = 0; d < days.size(); d++) {
            if (days.get(d).isSelected()) {
                chosen.add(DayOfWeek.values()[d]);
            }
        }
        try {
            int shown = old.repeatSeconds() / 60;
            // I campi non toccati tengono il valore letto, che può avere i secondi o una data «mai».
            schedules.getItems().set(i, new JobSchedule(old.id(), scheduleName.getText().strip(),
                    scheduleEnabled.isSelected() || !options.multipleSteps(), kind.getValue(), number(every), chosen,
                    number(dayOfMonth), ordinal.getValue(), startDate.getValue(),
                    LocalTime.parse(startTime.getText().strip()),
                    endDate.getValue() == null && old.endDate() != null && old.endDate().getYear() >= 9999
                            ? old.endDate() : endDate.getValue(),
                    LocalTime.parse(endTime.getText().strip()),
                    number(repeatMinutes) == shown ? old.repeatSeconds() : number(repeatMinutes) * 60,
                    calendar.getText().strip(), old.jobs()));
            error.setText("");
        } catch (DateTimeParseException e) {
            error.setText(I18n.t("jobs.badTime"));
        }
        schedules.getSelectionModel().select(i);
    }

    private void preview() {
        JobSchedule s = schedules.getSelectionModel().getSelectedItem();
        nextRuns.clear();
        if (s != null) {
            window.read(c -> jobs.nextRuns(c, s, 10), runs -> nextRuns.setText(runs.isEmpty() ? I18n.t("jobs.noRuns")
                    : String.join("\n", runs.stream().map(ServerJobsWindow::when).toList())));
        }
    }

    // ------------------------------------------------------------------ salvataggio

    private void save() {
        applyStep();
        error.setText("");
        applySchedule();
        if (!error.getText().isEmpty()) {
            return;
        }
        JobSpec wanted = new JobSpec(name.getText().strip(), owner.getValue(), category.getValue(),
                description.getText(), enabled.isSelected(), startStep.getValue(), steps.getItems(),
                schedules.getItems());
        List<AdminStatement> statements;
        try {
            statements = jobs.save(current, wanted);
        } catch (IllegalArgumentException e) {
            error.setText(Fx.message(e));
            return;
        }
        if (current != null) {
            for (JobSchedule s : wanted.schedules()) {
                boolean changed = current.schedules().stream()
                        .anyMatch(old -> old.id().equals(s.id()) && !s.id().isEmpty() && old.differs(s));
                if (changed && s.jobs().size() > 1 && !Fx.confirm(I18n.t("jobs.sharedTitle"),
                        I18n.t("jobs.shared", s.name(), String.join("\n", s.jobs())))) {
                    return;
                }
            }
        }
        AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("jobs.form.title", wanted.name()), null,
                null, () -> statements, List.of()), openInEditor, () -> {
                    stage.hide();
                    window.refresh();
                });
    }

    // ------------------------------------------------------------------ pezzi comuni

    private static int number(TextField field) {
        String text = field.getText().strip();
        return text.matches("\\d{1,6}") ? Integer.parseInt(text) : 0;
    }

    private static String flowText(JobStep.Action action) {
        String key = "jobs.flow." + action.name();
        return I18n.t(key);
    }

    private static <T> ListCell<T> cell(Function<T, String> text) {
        return new ListCell<>() {
            @Override
            protected void updateItem(T item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : text.apply(item));
            }
        };
    }

    private static <T> void named(ComboBox<T> box, Function<T, String> text) {
        box.setCellFactory(l -> cell(text));
        box.setButtonCell(cell(text));
    }

    private static <T> void named(ListView<T> list, Function<T, String> text) {
        list.setCellFactory(l -> cell(text));
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(6);
        g.setPadding(new Insets(8));
        return g;
    }

    private static void row(GridPane grid, String key, Node field) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(field);
        A11y.name(field, label.getText());
        grid.addRow(grid.getRowCount(), label, field);
        GridPane.setHgrow(field, Priority.ALWAYS);
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }
}
