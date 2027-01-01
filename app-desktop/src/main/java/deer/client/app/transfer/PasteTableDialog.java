package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.Toast;
import deer.client.app.ui.A11y;
import deer.client.app.ui.DialogWork;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.Explanation;
import deer.client.engine.EngineProblem;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.CopiedTable;
import deer.client.transfer.PastedTable;
import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.function.Supplier;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.input.Clipboard;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * «Nuova tabella dagli appunti»: le righe copiate da Excel, Google Fogli o
 * una pagina web (tabella HTML o testo con tabulazioni) diventano una
 * tabella nuova. I tipi si suggeriscono dai valori; la finestra mostra il
 * {@code CREATE TABLE} e i primi {@code INSERT} nel dialetto della
 * connessione prima di eseguire. Le protezioni degli ambienti valgono come
 * per ogni modifica: sola lettura rifiutata, conferma negli ambienti protetti.
 * La finestra si chiude solo a lavoro riuscito.
 */
public final class PasteTableDialog {
    private static final int PREVIEW = 20;
    private static final int SQL_PREVIEW = 5;

    private PasteTableDialog() {}

    /**
     * Legge gli appunti e apre la finestra.
     *
     * @param catalog il catalogo della tabella nuova, {@code null} per quello corrente
     * @param schema lo schema della tabella nuova, {@code null} per quello corrente
     * @param created chiamato sul thread dell'interfaccia dopo la creazione
     */
    public static void show(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Runnable created) {
        show(app, profile, catalog, schema, ClipboardTables.table(Clipboard.getSystemClipboard()), created);
    }

    /** Apre la finestra con righe già lette. */
    public static void show(AppContext app, ConnectionProfile profile, String catalog, String schema,
            List<List<String>> rows, Runnable created) {
        show(app, profile, catalog, schema, CopiedTable.ofRows(rows), created);
    }

    /** Apre la finestra con ciò che c'era negli appunti. */
    public static void show(AppContext app, ConnectionProfile profile, String catalog, String schema,
            CopiedTable copied, Runnable created) {
        show(app, profile, catalog, schema, copied, "appunti", false, created);
    }

    /** Come sopra, con il nome proposto per la tabella; serve anche a «Nuova tabella da un file». */
    static void show(AppContext app, ConnectionProfile profile, String catalog, String schema, CopiedTable copied,
            String proposed, boolean fromFile, Runnable created) {
        List<List<String>> rows = copied.allRows();
        if (deer.client.app.readonly.ReadOnlyNotice.blocked("transfer")) {
            return;
        }
        if (rows.isEmpty()) {
            Fx.error(I18n.t("paste.title"), I18n.t("paste.empty"));
            return;
        }
        if (profile.readOnly()) {
            Fx.error(I18n.t("paste.title"), I18n.t("paste.readOnly", profile.name()));
            return;
        }
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        String titleKey = fromFile ? "paste.fileTitle" : "paste.title";
        String headingKey = fromFile ? "paste.fileHeader" : "paste.header";
        dialog.setTitle(I18n.t(titleKey));
        dialog.setHeaderText(I18n.t(headingKey, rows.size(), profile.name()));
        dialog.setResizable(true);
        ButtonType ok = new ButtonType(I18n.t("paste.run"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        TextField name = A11y.name(new TextField(proposed), I18n.t("paste.name"));
        CheckBox header = new CheckBox(I18n.t("paste.firstRowHeader"));
        // L'intestazione certa si usa; delle celle esatte senza intestazione la prima è un dato.
        header.setSelected(copied.hasHeader() || !copied.exact() && PastedTable.looksLikeHeader(rows));
        TableView<List<String>> preview = A11y.name(JavaFxTexts.placeholder(new TableView<>()), I18n.t("paste.preview"));
        preview.setPrefHeight(170);
        TextArea sql = A11y.name(new TextArea(), I18n.t("paste.sql"));
        sql.setEditable(false);
        sql.setPrefRowCount(10);
        Label status = new Label();
        status.setWrapText(true);
        ColumnEditor editor = new ColumnEditor();
        Runnable[] again = new Runnable[1];
        editor.load(PastedTable.of(copied, header.isSelected()), () -> again[0].run());
        header.selectedProperty().addListener((o, a, v) -> editor.load(PastedTable.of(copied, v),
                () -> again[0].run()));
        Runnable refresh = () -> {
            PastedTable t;
            try {
                t = editor.table();
            } catch (IllegalArgumentException e) {
                sql.setText("");
                status.setText(I18n.t("paste.badName", e.getMessage()));
                dialog.getDialogPane().lookupButton(ok).setDisable(true);
                return;
            }
            preview.getColumns().clear();
            for (int i = 0; i < t.columns().size(); i++) {
                int index = i;
                TableColumn<List<String>, String> col = new TableColumn<>(t.columns().get(i) + " · "
                        + t.types().get(i).sqlName());
                col.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().get(index)));
                col.setSortable(false);
                preview.getColumns().add(col);
            }
            preview.setItems(FXCollections.observableArrayList(t.rows().subList(0, Math.min(PREVIEW,
                    t.rows().size()))));
            boolean valid = !name.getText().isBlank() && !t.rows().isEmpty();
            try {
                MetaNode table = node(catalog, schema, name.getText().strip());
                sql.setText(valid ? sqlPreview(plugin, t, table) : "");
                String counts = I18n.t("paste.status", t.rows().size(), t.columns().size());
                String lossy = valid ? lossWarning(plugin, t, table) : "";
                status.setText(lossy.isEmpty() ? counts : counts + "\n" + lossy);
            } catch (IllegalArgumentException e) {
                valid = false;
                sql.setText("");
                status.setText(Fx.message(e));
            }
            dialog.getDialogPane().lookupButton(ok).setDisable(!valid);
        };
        name.textProperty().addListener((o, a, v) -> refresh.run());
        header.selectedProperty().addListener((o, a, v) -> refresh.run());
        again[0] = refresh;
        VBox form = new VBox(8, new HBox(8, new Label(I18n.t("paste.name")), name, header), preview,
                editor.pane(),
                new Label(I18n.t("paste.sql")), sql, status);
        VBox box = new VBox(8, form);
        box.setPrefWidth(720);
        dialog.getDialogPane().setContent(box);
        refresh.run();
        DialogWork work = new DialogWork(dialog, box, form, List.of(ok), refresh);
        dialog.getDialogPane().lookupButton(ok).addEventFilter(ActionEvent.ACTION, e -> {
            // La finestra si chiude solo a lavoro riuscito.
            e.consume();
            PastedTable t = editor.table();
            MetaNode table = node(catalog, schema, name.getText().strip());
            String lossy = lossWarning(plugin, t, table);
            if (lossy.isEmpty() || Fx.confirm(I18n.t("paste.title"), lossy)) {
                run(app, profile, t, table, work, created, false);
            }
        });
        dialog.showAndWait();
    }

    /** L'anteprima: il {@code CREATE TABLE} e i primi {@code INSERT}. */
    static String sqlPreview(DatabasePlugin plugin, PastedTable t, MetaNode table) {
        StringBuilder b = new StringBuilder(t.createTableSql(plugin, table)).append(";\n\n");
        for (String insert : t.insertPreview(plugin, table, SQL_PREVIEW)) {
            b.append(insert).append(";\n");
        }
        if (t.rows().size() > SQL_PREVIEW) {
            b.append(I18n.t("paste.more", t.rows().size() - SQL_PREVIEW)).append('\n');
        }
        return b.toString();
    }

    /** L'avviso delle colonne dove i valori cambierebbero, o una stringa vuota. */
    private static String lossWarning(DatabasePlugin plugin, PastedTable t, MetaNode table) {
        List<String> columns = t.lossyColumns(plugin, table);
        return columns.isEmpty() ? "" : I18n.t("paste.lossy", String.join(", ", columns));
    }

    static MetaNode node(String catalog, String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, catalog, schema, null, null, "", false);
    }

    /**
     * Crea la tabella e inserisce le righe, con le conferme della sessione.
     *
     * @return le righe inserite
     */
    public static CompletableFuture<Long> execute(AppContext app, ConnectionProfile profile, PastedTable t,
            MetaNode table, boolean confirmed) {
        return execute(app, profile, t, table, new Creation(), confirmed);
    }

    /** A che punto è la creazione: serve per fermarla e per dire se la tabella è rimasta. */
    private static final class Creation {
        private volatile DatabaseSession session;
        private volatile boolean created;
        private volatile boolean cancelled;

        void cancel() {
            cancelled = true;
            DatabaseSession s = session;
            if (s != null) {
                s.cancel();
            }
        }

        /** Fermata tra un'istruzione e l'altra, quella dopo non parte. */
        <T> CompletableFuture<T> unlessCancelled(Supplier<CompletableFuture<T>> step) {
            return cancelled ? CompletableFuture.failedFuture(new CancellationException()) : step.get();
        }
    }

    private static CompletableFuture<Long> execute(AppContext app, ConnectionProfile profile, PastedTable t,
            MetaNode table, Creation creation, boolean confirmed) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        List<List<Object>> values = t.values(plugin);
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
        return app.sessions().connect(profile).thenCompose((DatabaseSession s) -> {
            creation.session = s;
            return creation.unlessCancelled(() -> s.execute(t.createTableSql(plugin, table), exec))
                    .thenCompose(r -> {
                        creation.created = true;
                        return creation.unlessCancelled(
                                () -> s.insertBatch(table, t.columns(), values.iterator(), 500, exec));
                    })
                    .exceptionallyCompose(e -> s.clearFailure().handle((x, ignored) -> {
                        throw new CompletionException(e);
                    }));
        });
    }

    private static void run(AppContext app, ConnectionProfile profile, PastedTable t, MetaNode table,
            DialogWork work, Runnable created, boolean confirmed) {
        Creation creation = new Creation();
        String title = I18n.t("paste.title");
        var task = app.tasks().start(title, creation::cancel);
        work.start(() -> {
            if (task.cancellable()) {
                task.cancel();
            } else {
                creation.cancel();
            }
        });
        Fx.on(execute(app, profile, t, table, creation, confirmed), n -> {
            task.done(I18n.t("export.rows", n));
            work.succeeded();
            created.run();
            Toast.show(title, withTransaction(creation, I18n.t("paste.done", table.qualifiedName(), n)));
        }, e -> {
            if (Fx.unwrap(e) instanceof ConfirmationRequiredException c && !confirmed) {
                task.done("");
                work.failed("");
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    run(app, profile, t, table, work, created, true);
                }
                return;
            }
            task.failed(e);
            String message = creation.cancelled ? I18n.t("sqlaction.cancelled") : Fx.message(e);
            if (creation.created) {
                // La tabella c'è anche se le righe non sono entrate: il navigator la mostra.
                created.run();
                message += "\n" + I18n.t("copyTable.created", table.qualifiedName(), profile.name());
                // L'inserimento è una transazione sola: se non è finito, di righe non ne resta nessuna.
                if (Explanation.find(e).map(Explanation::code).orElse(null) != EngineProblem.CANCELLED_ROWS_KEPT) {
                    message += "\n" + I18n.t("paste.noRows");
                }
            }
            work.failed(withTransaction(creation, message));
        });
    }

    /** Il testo e, se la sessione ha modifiche non confermate, l'invito a chiudere la transazione. */
    private static String withTransaction(Creation creation, String text) {
        DatabaseSession s = creation.session;
        return s != null && s.transactionPending() ? text + "\n" + I18n.t("data.savedInTransaction") : text;
    }
}
