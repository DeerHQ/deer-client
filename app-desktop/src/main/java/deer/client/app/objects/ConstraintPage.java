package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.admin.ConstraintSupport;
import deer.client.db.admin.ConstraintSupport.Constraint;
import deer.client.db.admin.ConstraintSupport.Kind;
import deer.client.db.admin.ConstraintSupport.Trigger;
import deer.client.engine.MetadataService;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlWrites;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.function.Supplier;
import javafx.beans.binding.Bindings;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * La pagina Vincoli di una tabella: vincoli e trigger con il loro stato. Ogni modifica passa dalla finestra
 * dell'SQL ({@link SqlActionDialog}); prima di aggiungere, riabilitare o verificare un vincolo cerca le righe che
 * lo violano e le elenca sopra il comando.
 */
final class ConstraintPage extends VBox {
    /** Le righe in violazione mostrate per ogni vincolo. */
    private static final int SHOWN = 20;

    private final AppContext app;
    private final ConnectionProfile profile;
    private final MetaNode table;
    private final DatabasePlugin plugin;
    private final ConstraintSupport support;
    private final Supplier<CompletableFuture<MetadataService>> metadata;
    private final Runnable changed;
    private final TableView<Constraint> constraints = new TableView<>();
    private final TableView<Trigger> triggers = new TableView<>();
    private final Label state = new Label();

    ConstraintPage(AppContext app, ConnectionProfile profile, MetaNode table, DatabasePlugin plugin,
            ConstraintSupport support, Supplier<CompletableFuture<MetadataService>> metadata, Runnable changed) {
        super(6);
        this.app = app;
        this.profile = profile;
        this.table = table;
        this.plugin = plugin;
        this.support = support;
        this.metadata = metadata;
        this.changed = changed;
        setPadding(new Insets(8));
        A11y.name(constraints, I18n.t("constraints.title"));
        A11y.name(triggers, I18n.t("objects.triggers"));
        column(constraints, I18n.t("constraints.name"), Constraint::name);
        column(constraints, I18n.t("constraints.kind"), c -> c.kind().sql());
        column(constraints, I18n.t("constraints.definition"), ConstraintPage::definition);
        column(constraints, I18n.t("constraints.enabled"), c -> yesNo(c.enabled()));
        column(constraints, I18n.t("constraints.validated"), c -> yesNo(c.validated()));
        column(triggers, I18n.t("constraints.name"), Trigger::name);
        column(triggers, I18n.t("constraints.enabled"), t -> yesNo(t.enabled()));
        VBox.setVgrow(constraints, Priority.ALWAYS);
        triggers.setPrefHeight(180);

        Button addCheck = button("constraints.addCheck", () -> add(Kind.CHECK));
        Button addUnique = button("constraints.addUnique", () -> add(Kind.UNIQUE));
        Button enable = button("constraints.enable", () -> enable(selected(), true));
        Button trusting = button("constraints.enableUnchecked", () -> enable(selected(), false));
        Button disable = button("constraints.disable", () -> disable(selected()));
        Button validate = button("constraints.validate", this::validate);
        Button drop = button("constraints.drop", this::drop);
        Button enableAll = button("constraints.enableAll", () -> enable(constraints.getItems(), true));
        Button disableAll = button("constraints.disableAll", () -> disable(constraints.getItems()));
        var picked = constraints.getSelectionModel().selectedItemProperty();
        enable.disableProperty().bind(Bindings.createBooleanBinding(() -> picked.get() == null || picked.get().enabled()
                || support.enableSql(table, picked.get(), true).isEmpty(), picked));
        trusting.disableProperty().bind(enable.disableProperty());
        disable.disableProperty().bind(Bindings.createBooleanBinding(() -> picked.get() == null
                || !picked.get().enabled() || support.disableSql(table, picked.get()).isEmpty(), picked));
        validate.disableProperty().bind(Bindings.createBooleanBinding(() -> picked.get() == null
                || !picked.get().enabled() || picked.get().validated()
                || support.validateSql(table, picked.get()).isEmpty(), picked));
        drop.disableProperty().bind(picked.isNull());

        Button triggerOn = button("constraints.enable", () -> triggers(selectedTrigger(), true));
        Button triggerOff = button("constraints.disable", () -> triggers(selectedTrigger(), false));
        Button triggersOn = button("constraints.enableAll", () -> triggers(triggers.getItems(), true));
        Button triggersOff = button("constraints.disableAll", () -> triggers(triggers.getItems(), false));
        var trigger = triggers.getSelectionModel().selectedItemProperty();
        triggerOn.disableProperty().bind(Bindings.createBooleanBinding(
                () -> trigger.get() == null || trigger.get().enabled(), trigger));
        triggerOff.disableProperty().bind(Bindings.createBooleanBinding(
                () -> trigger.get() == null || !trigger.get().enabled(), trigger));

        state.getStyleClass().add("muted");
        state.setWrapText(true);
        Label triggersTitle = new Label(I18n.t("objects.triggers"));
        triggersTitle.getStyleClass().add("object-form-title");
        getChildren().addAll(new FlowPane(6, 6, addCheck, addUnique, enable, trusting, disable, validate, drop,
                enableAll, disableAll), constraints, state, triggersTitle,
                new FlowPane(6, 6, triggerOn, triggerOff, triggersOn, triggersOff), triggers);
        reload();
    }

    private void reload() {
        state.setText(I18n.t("nav.loading"));
        Fx.on(metadata.get().thenCompose(md -> md.constraints(support, table)), s -> {
            constraints.setItems(FXCollections.observableArrayList(s.constraints()));
            triggers.setItems(FXCollections.observableArrayList(s.triggers()));
            state.setText("");
        }, e -> state.setText("✗ " + Fx.message(e)));
    }

    private static <T> void column(TableView<T> view, String title, Function<T, String> value) {
        TableColumn<T, String> column = new TableColumn<>(title);
        column.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
        column.setPrefWidth(150);
        view.getColumns().add(column);
    }

    private static Button button(String key, Runnable action) {
        Button b = new Button(I18n.t(key));
        b.setOnAction(e -> action.run());
        return b;
    }

    private static String yesNo(boolean yes) {
        String key = yes ? "constraints.yes" : "constraints.no";
        return I18n.t(key);
    }

    static String definition(Constraint c) {
        if (c.kind() == Kind.CHECK) {
            return c.condition();
        }
        String columns = String.join(", ", c.columns());
        return c.kind() == Kind.FOREIGN_KEY
                ? columns + " → " + c.refTable() + " (" + String.join(", ", c.refColumns()) + ")" : columns;
    }

    private List<Constraint> selected() {
        Constraint c = constraints.getSelectionModel().getSelectedItem();
        return c == null ? List.of() : List.of(c);
    }

    private List<Trigger> selectedTrigger() {
        Trigger t = triggers.getSelectionModel().getSelectedItem();
        return t == null ? List.of() : List.of(t);
    }

    private void add(Kind kind) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        String title = kind == Kind.CHECK ? "constraints.addCheck" : "constraints.addUnique";
        dialog.setTitle(I18n.t(title));
        TextField name = new TextField();
        TextField body = new TextField();
        body.setPrefColumnCount(36);
        String label = kind == Kind.CHECK ? "constraints.condition" : "constraints.columns";
        A11y.name(name, I18n.t("constraints.name"));
        A11y.name(body, I18n.t(label));
        GridPane form = new GridPane(8, 8);
        form.addRow(0, new Label(I18n.t("constraints.name")), name);
        form.addRow(1, new Label(I18n.t(label)), body);
        dialog.getDialogPane().setContent(form);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(ButtonType.OK).disableProperty().bind(Bindings.createBooleanBinding(
                () -> name.getText().isBlank() || body.getText().isBlank(),
                name.textProperty(), body.textProperty()));
        Fx.focusOnShow(dialog, name);
        if (dialog.showAndWait().filter(ButtonType.OK::equals).isEmpty()) {
            return;
        }
        Constraint wanted = kind == Kind.CHECK
                ? Constraint.added(name.getText().strip(), kind, List.of(), body.getText().strip())
                : Constraint.added(name.getText().strip(), kind, Arrays.stream(body.getText().split(","))
                        .map(String::strip).filter(s -> !s.isEmpty()).toList(), "");
        checked(I18n.t(title), List.of(wanted), support.addSql(table, wanted));
    }

    private void enable(List<Constraint> chosen, boolean check) {
        // La chiave primaria e quelle univoche prima delle chiavi esterne che vi puntano.
        List<Constraint> off = chosen.stream().filter(c -> !c.enabled()
                && support.enableSql(table, c, check).isPresent()).sorted(Comparator.comparing(Constraint::kind))
                .toList();
        String sql = script(off.stream().map(c -> support.enableSql(table, c, check)).toList());
        String title = I18n.t("constraints.enable");
        if (check) {
            checked(title, off, sql);
        } else {
            run(title, table.qualifiedName(), null, sql);
        }
    }

    private void disable(List<Constraint> chosen) {
        String sql = script(chosen.stream().filter(Constraint::enabled)
                .sorted(Comparator.comparing(Constraint::kind).reversed())
                .map(c -> support.disableSql(table, c)).toList());
        run(I18n.t("constraints.disable"), table.qualifiedName(), null, sql);
    }

    private void validate() {
        List<Constraint> chosen = selected();
        checked(I18n.t("constraints.validate"), chosen,
                script(chosen.stream().map(c -> support.validateSql(table, c)).toList()));
    }

    private void drop() {
        selected().forEach(c -> run(I18n.t("constraints.drop"), table.qualifiedName(), null,
                support.dropSql(table, c) + ";"));
    }

    private void triggers(List<Trigger> chosen, boolean enable) {
        String title = I18n.t(enable ? "constraints.enable" : "constraints.disable");
        run(title, table.qualifiedName(), null, script(chosen.stream().filter(t -> t.enabled() != enable)
                .map(t -> support.triggerSql(table, t, enable)).toList()));
    }

    private static String script(List<Optional<String>> statements) {
        StringBuilder sql = new StringBuilder();
        statements.forEach(s -> s.ifPresent(text -> sql.append(text).append(";\n")));
        return sql.toString();
    }

    /** Cerca le righe che violano i vincoli, poi mostra il comando con sopra l'elenco. */
    private void checked(String title, List<Constraint> chosen, String sql) {
        if (sql.isEmpty()) {
            return;
        }
        List<String> names = new ArrayList<>();
        List<String> queries = new ArrayList<>();
        for (Constraint c : chosen) {
            for (String query : support.violationQueries(table, c)) {
                // La condizione la scrive l'utente: la ricerca resta una sola lettura.
                if (new SqlScriptSplitter(plugin.flavor()).split(query).size() != 1 || SqlWrites.writes(query)) {
                    state.setText(I18n.t("constraints.badCondition"));
                    return;
                }
                names.add(c.name());
                queries.add(query);
            }
        }
        state.setText(I18n.t("constraints.searching"));
        setDisable(true);
        Fx.on(metadata.get().thenCompose(md -> md.sampleRows(queries, SHOWN)), results -> {
            setDisable(false);
            state.setText("");
            StringBuilder found = new StringBuilder();
            for (int i = 0; i < results.size(); i++) {
                if (!results.get(i).isEmpty()) {
                    found.append(names.get(i)).append('\n');
                    results.get(i).forEach(row -> found.append("    ").append(row).append('\n'));
                }
            }
            if (found.isEmpty()) {
                run(title, I18n.t("constraints.noViolations"), null, sql);
            } else {
                TextArea rows = new TextArea(found.toString());
                rows.setEditable(false);
                rows.setPrefRowCount(8);
                A11y.name(rows, I18n.t("constraints.violations", SHOWN));
                run(title, I18n.t("constraints.violations", SHOWN), rows, sql);
            }
        }, e -> {
            setDisable(false);
            state.setText("✗ " + Fx.message(e));
        });
    }

    private void run(String title, String header, TextArea form, String sql) {
        if (sql.isEmpty()) {
            return;
        }
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(title, header, form, () -> sql, List.of()),
                null, () -> {
                    reload();
                    changed.run();
                });
    }
}
