package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.Toast;
import deer.client.app.objects.SqlActionDialog;
import deer.client.app.privacy.Masking;
import deer.client.app.ui.A11y;
import deer.client.app.ui.DialogWork;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.TableCopy;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Predicate;
import javafx.collections.FXCollections;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * «Copia tabella in…»: una tabella in un'altra connessione (o in un altro
 * schema), con una finestra sola invece della procedura completa di
 * trasferimento. Si sceglie la connessione e lo schema di destinazione, un
 * nome nuovo se serve e se copiare solo la struttura o anche i dati. Usa il
 * motore di copia di sempre ({@link TableCopy}): {@code CREATE TABLE} nel
 * dialetto di destinazione, mostrato prima, righe a blocchi da 500 in una
 * transazione, conferma negli ambienti protetti. Si apre anche trascinando
 * una tabella del navigator su uno schema di un'altra connessione.
 */
public final class CopyTableDialog {
    private static final int BATCH = 500;

    private CopyTableDialog() {}

    /**
     * Una tabella trascinata dal navigator.
     *
     * @param profileId la connessione d'origine
     * @param node la tabella
     */
    public record Dragged(String profileId, MetaNode node) {}

    /**
     * Legge il testo che il navigator mette nel trascinamento di una tabella:
     * id del profilo, catalogo, schema, nome e tipo separati da tabulazioni.
     *
     * @param text il contenuto del trascinamento
     */
    public static Optional<Dragged> decode(String text) {
        String[] p = text == null ? new String[0] : text.split("\t", -1);
        if (p.length < 5) {
            return Optional.empty();
        }
        MetaKind kind;
        try {
            kind = MetaKind.valueOf(p[4]);
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
        if (kind != MetaKind.TABLE && kind != MetaKind.VIEW) {
            return Optional.empty();
        }
        return Optional.of(new Dragged(p[0], new MetaNode(kind, p[3], p[1].isEmpty() ? null : p[1],
                p[2].isEmpty() ? null : p[2], null, null, "", false)));
    }

    /**
     * Che cosa copiare dove.
     *
     * @param target la connessione di destinazione
     * @param table la tabella di destinazione
     * @param withData vero per copiare anche le righe
     */
    public record Plan(ConnectionProfile target, MetaNode table, boolean withData) {}

    /**
     * Apre la finestra.
     *
     * @param target la connessione proposta, o {@code null}
     * @param catalog il catalogo proposto, o {@code null}
     * @param schema lo schema proposto, o {@code null}
     * @param done chiamato sul thread dell'interfaccia con la connessione di destinazione, dopo la copia
     */
    public static void show(AppContext app, ConnectionProfile source, MetaNode table, ConnectionProfile target,
            String catalog, String schema, java.util.function.Consumer<ConnectionProfile> done) {
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("transfer")) {
            return;
        }
        String title = I18n.t("copyTable.title", table.qualifiedName());
        Fx.on(app.sessions().connect(source).thenCompose(s -> {
            try {
                return s.metadata().tableInfo(table);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), info -> dialog(app, source, table, info, target, catalog, schema, done), e -> Fx.error(title, e));
    }

    private static void dialog(AppContext app, ConnectionProfile source, MetaNode table, TableInfo info,
            ConnectionProfile proposed, String catalog, String schema,
            java.util.function.Consumer<ConnectionProfile> done) {
        String title = I18n.t("copyTable.title", table.qualifiedName());
        List<ConnectionProfile> targets = app.sqlConnections().stream().filter(p -> !p.readOnly()).toList();
        if (targets.isEmpty()) {
            Fx.error(title, I18n.t("copyTable.noTargets"));
            return;
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(I18n.t("copyTable.header", source.name(), info.columns().size()));
        dialog.setResizable(true);
        ButtonType ok = new ButtonType(I18n.t("copyTable.run"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        ComboBox<ConnectionProfile> target = A11y.name(new ComboBox<>(FXCollections.observableArrayList(targets)),
                I18n.t("copyTable.target"));
        target.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        TextField catalogField = A11y.name(new TextField(Objects.toString(catalog, "")), I18n.t("copyTable.catalog"));
        TextField schemaField = A11y.name(new TextField(Objects.toString(schema, "")), I18n.t("copyTable.schema"));
        schemaField.setPromptText(I18n.t("tools.copy.schemaHint"));
        TextField name = A11y.name(new TextField(table.name()), I18n.t("copyTable.name"));
        ToggleGroup what = new ToggleGroup();
        RadioButton structure = new RadioButton(I18n.t("copyTable.structure"));
        RadioButton data = new RadioButton(I18n.t("copyTable.withData"));
        structure.setToggleGroup(what);
        data.setToggleGroup(what);
        data.setSelected(true);
        TextArea sql = A11y.name(new TextArea(), I18n.t("copyTable.sql"));
        sql.setEditable(false);
        sql.setPrefRowCount(8);
        Runnable refresh = () -> {
            Optional<Plan> plan = plan(target.getValue(), catalogField.getText(), schemaField.getText(),
                    name.getText(), data.isSelected());
            dialog.getDialogPane().lookupButton(ok).setDisable(plan.isEmpty() || plan.get().target().id().equals(
                    source.id()) && sameTable(plan.get().table(), table));
            sql.setText(plan.map(p -> preview(app, source, table, info, p)).orElse(""));
        };
        target.valueProperty().addListener((o, a, v) -> refresh.run());
        for (TextField f : List.of(catalogField, schemaField, name)) {
            f.textProperty().addListener((o, a, v) -> refresh.run());
        }
        what.selectedToggleProperty().addListener((o, a, v) -> refresh.run());
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        grid.addRow(0, new Label(I18n.t("copyTable.target")), target);
        grid.addRow(1, new Label(I18n.t("copyTable.catalog")), catalogField);
        grid.addRow(2, new Label(I18n.t("copyTable.schema")), schemaField);
        grid.addRow(3, new Label(I18n.t("copyTable.name")), name);
        grid.addRow(4, structure, data);
        Label note = new Label(I18n.t("copyTable.note"));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        VBox box = new VBox(8, grid, new Label(I18n.t("copyTable.sql")), sql, note);
        box.setPrefWidth(640);
        dialog.getDialogPane().setContent(box);
        target.setValue(proposed != null && targets.contains(proposed) ? proposed
                : targets.stream().filter(p -> !p.id().equals(source.id())).findFirst().orElse(targets.getFirst()));
        refresh.run();
        DialogWork work = new DialogWork(dialog, box, grid, List.of(ok), refresh);
        dialog.getDialogPane().lookupButton(ok).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            // La finestra si chiude solo a copia riuscita.
            e.consume();
            plan(target.getValue(), catalogField.getText(), schemaField.getText(), name.getText(), data.isSelected())
                    .ifPresent(p -> run(app, source, table, info, p, work, done, false));
        });
        dialog.showAndWait();
    }

    private static boolean sameTable(MetaNode a, MetaNode b) {
        return a.name().equalsIgnoreCase(b.name()) && Objects.equals(a.schema(), b.schema())
                && Objects.equals(a.catalog(), b.catalog());
    }

    static Optional<Plan> plan(ConnectionProfile target, String catalog, String schema, String name,
            boolean withData) {
        if (target == null || name == null || name.isBlank()) {
            return Optional.empty();
        }
        return Optional.of(new Plan(target, TableCopy.tableNode(blankToNull(catalog), blankToNull(schema),
                name.strip()), withData));
    }

    /** Il DDL di destinazione e, con i dati, da dove si leggono le righe. */
    static String preview(AppContext app, ConnectionProfile source, MetaNode table, TableInfo info, Plan plan) {
        DatabasePlugin targetPlugin = app.plugins().byId(plan.target().driverId()).orElseThrow();
        DatabasePlugin sourcePlugin = app.plugins().byId(source.driverId()).orElseThrow();
        String create = TableCopy.createTableSql(info, plan.table(), targetPlugin) + ";";
        if (!plan.withData()) {
            return create + "\n";
        }
        String cols = String.join(", ", copiedColumns(source, table, info).stream()
                .map(targetPlugin::quoteIdentifier).toList());
        return create + "\n\n" + I18n.t("copyTable.insertPreview", targetPlugin.qualified(plan.table()), cols,
                source.name(), sourcePlugin.qualified(table), BATCH) + "\n";
    }

    /**
     * Le colonne di cui si copiano i valori: tutte tranne quelle che il
     * mascheramento della connessione d'origine segna come sensibili, che nella
     * destinazione restano vuote.
     */
    static List<String> copiedColumns(ConnectionProfile source, MetaNode table, TableInfo info) {
        List<String> all = info.columns().stream().map(ColumnDef::name).toList();
        var sensitive = Masking.sensitiveColumns(source, table.qualifiedName(), all);
        return sensitive.isEmpty() ? all : all.stream().filter(c -> !sensitive.contains(c)).toList();
    }

    /**
     * Esegue la copia: crea la tabella e, se richiesto, copia le righe.
     *
     * @return le righe copiate (0 per la sola struttura)
     */
    public static CompletableFuture<Long> execute(AppContext app, ConnectionProfile source, MetaNode table,
            TableInfo info, Plan plan, TableCopy copy, boolean confirmed) {
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
        return app.sessions().connect(source).thenCompose(src -> app.sessions().connect(plan.target())
                .thenCompose((DatabaseSession dst) -> {
                    if (!plan.withData()) {
                        return copy.create(dst, plan.table(), info, exec).thenApply(r -> 0L);
                    }
                    List<String> columns = copiedColumns(source, table, info);
                    if (columns.isEmpty()) {
                        return CompletableFuture.<Long>failedFuture(new IllegalStateException(
                                I18n.t("copyTable.allMasked")));
                    }
                    return copy.run(src, dst, new TableCopy.Mapping(table, plan.table(), columns, columns), info,
                            BATCH, exec);
                }));
    }

    /** La sessione aspetta la risposta dal thread JavaFX prima di creare la tabella. */
    public static Predicate<DatabaseSession> askImplicitCommit(AppContext app) {
        return target -> app.questions().ask(() -> Fx.confirm(I18n.t("editor.confirm.title"),
                SqlActionDialog.confirmRun(app, target.profile()) + "\n\n" + I18n.t("editor.commitsPending"))).join();
    }

    private static void run(AppContext app, ConnectionProfile source, MetaNode table, TableInfo info, Plan plan,
            DialogWork work, java.util.function.Consumer<ConnectionProfile> done, boolean confirmed) {
        // La seconda passata (confermata) ha già avuto il suo sì.
        if (!confirmed && !deer.client.app.admin.ProtectedRead.confirmLeaving(source)) {
            return;
        }
        TableCopy copy = new TableCopy(ChangedValues.ask(app), askImplicitCommit(app));
        String title = I18n.t("copyTable.title", table.qualifiedName());
        var task = app.tasks().start(title, copy::cancel);
        javafx.animation.Timeline timer = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.millis(300), e -> {
                    String rows = I18n.t("export.rows", copy.copied());
                    task.progress(-1, rows);
                    if (task.cancellable()) {
                        work.progress(rows);
                    }
                }));
        timer.setCycleCount(javafx.animation.Animation.INDEFINITE);
        timer.play();
        work.start(() -> {
            if (task.cancellable()) {
                task.cancel();
            } else {
                copy.cancel();
            }
        });
        Fx.on(execute(app, source, table, info, plan, copy, confirmed), n -> {
            timer.stop();
            task.done(I18n.t("export.rows", n));
            work.succeeded();
            done.accept(plan.target());
            Toast.show(title, withTransaction(app, plan, plan.withData() ? I18n.t("copyTable.done",
                    plan.table().qualifiedName(), plan.target().name(), n) : I18n.t("copyTable.doneStructure",
                            plan.table().qualifiedName(), plan.target().name())));
        }, e -> {
            timer.stop();
            if (Fx.unwrap(e) instanceof ConfirmationRequiredException c && !confirmed) {
                task.done("");
                work.failed("");
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    run(app, source, table, info, plan, work, done, true);
                }
                return;
            }
            boolean cancelled = Fx.cancelled(e);
            if (cancelled) {
                task.cancelled("");
            } else {
                task.failed(e);
            }
            if (copy.created()) {
                // La tabella c'è anche se le righe non sono entrate: il navigator la mostra.
                done.accept(plan.target());
            }
            String created = copy.created() ? "\n" + I18n.t("copyTable.created", plan.table().qualifiedName(),
                    plan.target().name()) : "";
            work.failed(cancelled ? "" : withTransaction(app, plan, Fx.message(e) + created));
        });
    }

    /** Il testo e, se la destinazione ha modifiche non confermate, l'invito a chiudere la transazione. */
    private static String withTransaction(AppContext app, Plan plan, String text) {
        return app.sessions().session(plan.target().id()).filter(DatabaseSession::transactionPending).isPresent()
                ? text + "\n" + I18n.t("data.savedInTransaction") : text;
    }

    private static String blankToNull(String s) {
        return s == null || s.isBlank() ? null : s.strip();
    }
}
