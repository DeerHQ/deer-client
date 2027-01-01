package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ExplanationTexts;
import deer.client.app.shell.BackgroundTasks;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.RowSink;
import deer.client.db.TableInfo;
import deer.client.engine.BoundStatement;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.RowChange;
import deer.client.transfer.ConvertedRows;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.ImportComparison;
import deer.client.transfer.ImportMode;
import deer.client.transfer.ImportOptions;
import deer.client.transfer.ImportType;
import deer.client.transfer.RecordReader;
import java.io.IOException;
import java.sql.Types;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.layout.VBox;

/**
 * La prova di un'importazione: legge tutto il file e la tabella senza scrivere, dice quante righe sono nuove,
 * cambiate, uguali e scartate, mostra i valori che cambiano e le istruzioni; solo con un sì scrive, in una
 * transazione, esattamente quello che ha mostrato.
 */
final class ImportTrial {
    private static final int SHOWN = 1000;
    private static final int SQL_SHOWN = 20;

    private ImportTrial() {}

    /** Ciò che serve per mostrare l'esito e poi scrivere. */
    private record Trial(ImportComparison.Result result, List<String> columns, List<String> header,
            List<BoundStatement> statements) {}

    static void run(AppContext app, ConnectionProfile profile, MetaNode table, TableInfo info,
            ImportCsvDialog.Source source, CsvImportPlan plan, List<ImportType> types, ImportOptions options,
            ImportMode mode, List<String> key) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        String title = I18n.t("import.title", table.qualifiedName());
        AtomicBoolean cancelled = new AtomicBoolean();
        BackgroundTasks.Task task = app.tasks().startWithCancellationRequest(title, () -> cancelled.set(true));
        List<String> columns = plan.mappedTargets();
        CompletableFuture<ImportComparison> file = CompletableFuture.supplyAsync(
                () -> readFile(app, info, source, plan, types, options, mode, key, cancelled), app.background());
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), false)
                .withWholeValues(true);
        String select = "SELECT " + String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList())
                + " FROM " + plugin.qualified(table);
        CompletableFuture<Trial> trial = file.thenCompose(comparison -> {
            CompletableFuture<?> existing = key.isEmpty() ? CompletableFuture.completedFuture(null)
                    : app.sessions().connect(profile).thenCompose((DatabaseSession s) -> s.stream(select, exec,
                            sink(comparison, cancelled)));
            return existing.thenApplyAsync(x -> {
                ImportComparison.Result result = comparison.result();
                return new Trial(result, columns, plan.header(),
                        statements(plugin, info, columns, key, result, SQL_SHOWN));
            }, app.background());
        });
        Fx.on(trial, done -> {
            task.done("");
            show(app, profile, table, info, key, done);
        }, e -> {
            if (cancelled.get()) {
                task.cancelled("");
                return;
            }
            task.failed(e);
            Throwable cause = Fx.unwrap(e);
            Fx.error(title, cause instanceof IllegalStateException ? I18n.t("import.tooMany",
                    ImportComparison.MAX_ROWS) : Fx.message(e));
        });
    }

    private static ImportComparison readFile(AppContext app, TableInfo info, ImportCsvDialog.Source source,
            CsvImportPlan plan, List<ImportType> types, ImportOptions options, ImportMode mode, List<String> key,
            AtomicBoolean cancelled) {
        List<String> columns = plan.mappedTargets();
        List<ImportType> mapped = new ArrayList<>();
        Set<Integer> padded = new HashSet<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnDef c = info.column(columns.get(i)).orElseThrow();
            mapped.add(types.get(plan.targetColumns().indexOf(columns.get(i))));
            if (c.jdbcType() == Types.CHAR || c.jdbcType() == Types.NCHAR) {
                padded.add(i);
            }
        }
        ImportComparison comparison = new ImportComparison(columns, mapped, key, padded, mode);
        try (RecordReader reader = ImportCsvDialog.openRows(app, source)) {
            ConvertedRows rows = plan.convert(reader, types, options);
            rows.onRejected(r -> comparison.reject(r.line(), r.fields(), r.reason()));
            while (rows.hasNext()) {
                if (cancelled.get()) {
                    throw new java.util.concurrent.CancellationException();
                }
                List<Object> values = rows.next();
                comparison.add(rows.line(), rows.fields(), values);
            }
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return comparison;
    }

    private static RowSink sink(ImportComparison comparison, AtomicBoolean cancelled) {
        return new RowSink() {
            @Override
            public void start(List<ColumnInfo> columns) {
                // Le colonne sono quelle chieste.
            }

            @Override
            public void row(List<Object> values) throws IOException {
                if (cancelled.get()) {
                    throw new IOException("cancelled");
                }
                comparison.existing(new ArrayList<>(values));
            }

            @Override
            public void end() {
                // Niente da chiudere.
            }
        };
    }

    /** Le istruzioni di ciò che si scriverebbe: prima gli aggiornamenti, poi gli inserimenti. */
    private static List<BoundStatement> statements(DatabasePlugin plugin, TableInfo info, List<String> columns,
            List<String> key, ImportComparison.Result result, int limit) {
        DataEditor editor = new DataEditor(plugin, info, key);
        List<BoundStatement> out = new ArrayList<>();
        try {
            for (ImportComparison.Update u : result.updates()) {
                if (out.size() >= limit) {
                    return out;
                }
                out.add(editor.statement(new RowChange.Update(u.key(), u.values())));
            }
            for (List<Object> row : result.inserts()) {
                if (out.size() >= limit) {
                    return out;
                }
                Map<String, Object> values = new LinkedHashMap<>();
                for (int i = 0; i < columns.size(); i++) {
                    values.put(columns.get(i), row.get(i));
                }
                out.add(editor.statement(new RowChange.Insert(values)));
            }
        } catch (deer.client.db.DatabaseException e) {
            throw new java.util.concurrent.CompletionException(e);
        }
        return out;
    }

    private static void show(AppContext app, ConnectionProfile profile, MetaNode table, TableInfo info,
            List<String> key, Trial trial) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        ImportComparison.Result r = trial.result();
        String title = I18n.t("import.title", table.qualifiedName());
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(I18n.t("import.counts", r.added(), r.changed(), r.unchanged(), r.rejected().size())
                + "\n" + I18n.t("import.willWrite", r.inserts().size(), r.updates().size()));
        dialog.setResizable(true);
        ButtonType write = new ButtonType(I18n.t("import.run"), ButtonBar.ButtonData.OK_DONE);
        ButtonType saveRejected = new ButtonType(I18n.t("import.rejected.save"), ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().addAll(write, ButtonType.CLOSE);
        boolean readOnly = profile.readOnly() || deer.client.core.ReadOnlyMode.isOn();
        dialog.getDialogPane().lookupButton(write).setDisable(readOnly
                || r.inserts().isEmpty() && r.updates().isEmpty());
        VBox content = new VBox(8);
        content.setPrefWidth(720);
        if (!r.repeatedKeys().isEmpty()) {
            Label repeated = new Label(I18n.t("import.repeatedKeys",
                    String.join("; ", r.repeatedKeys().stream().limit(10).toList())));
            repeated.setWrapText(true);
            content.getChildren().add(repeated);
        }
        TableView<ImportComparison.Change> changes = A11y.name(JavaFxTexts.placeholder(new TableView<>(
                FXCollections.observableArrayList(r.changes().subList(0, Math.min(SHOWN, r.changes().size()))))),
                I18n.t("import.changes"));
        column(changes, "import.change.row", c -> Long.toString(c.line()));
        column(changes, "import.key", ImportComparison.Change::key);
        column(changes, "import.tableColumn", ImportComparison.Change::column);
        column(changes, "import.change.before", c -> String.valueOf(c.before()));
        column(changes, "import.change.after", c -> String.valueOf(c.after()));
        changes.setPrefHeight(220);
        content.getChildren().addAll(new Label(I18n.t("import.changes")), changes);
        if (!r.rejected().isEmpty()) {
            TextArea rejected = A11y.name(new TextArea(String.join("\n", r.rejected().stream().limit(50)
                    .map(x -> x.line() + ": " + ExplanationTexts.text(x.reason())).toList())),
                    I18n.t("import.rejected.list"));
            rejected.setEditable(false);
            rejected.setPrefRowCount(5);
            content.getChildren().addAll(new Label(I18n.t("import.rejected.list")), rejected);
            dialog.getDialogPane().getButtonTypes().add(1, saveRejected);
        }
        TextArea sql = A11y.name(new TextArea(DataEditor.preview(trial.statements(), plugin::valueLiteral)),
                I18n.t("paste.sql"));
        sql.setEditable(false);
        sql.setPrefRowCount(6);
        content.getChildren().addAll(new Label(I18n.t("paste.sql")), sql);
        dialog.getDialogPane().setContent(content);
        if (!r.rejected().isEmpty()) {
            // Salvare gli scarti non chiude l'esito.
            dialog.getDialogPane().lookupButton(saveRejected).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
                e.consume();
                ImportFiles.saveRejected(app, title, trial.header(), r.rejected());
            });
        }
        if (dialog.showAndWait().orElse(ButtonType.CLOSE) == write) {
            write(app, profile, table, info, key, trial, false);
        }
    }

    private static void column(TableView<ImportComparison.Change> table, String titleKey,
            java.util.function.Function<ImportComparison.Change, String> value) {
        TableColumn<ImportComparison.Change, String> column = new TableColumn<>(I18n.t(titleKey));
        column.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        column.setPrefWidth(140);
        table.getColumns().add(column);
    }

    private static void write(AppContext app, ConnectionProfile profile, MetaNode table, TableInfo info,
            List<String> key, Trial trial, boolean confirmed) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        String title = I18n.t("import.title", table.qualifiedName());
        ImportComparison.Result r = trial.result();
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
        AtomicBoolean cancelled = new AtomicBoolean();
        BackgroundTasks.Task task = app.tasks().startWithCancellationRequest(title, () -> cancelled.set(true));
        CompletableFuture<DatabaseSession> connected = app.sessions().connect(profile);
        CompletableFuture<Long> written = connected.thenCompose(s -> {
            // Solo inserimenti: il caricamento a blocchi. Con aggiornamenti: tutto nella stessa transazione.
            if (r.updates().isEmpty()) {
                return s.insertRows(table, trial.columns(), r.inserts().iterator(), 500, exec, null, cancelled::get)
                        .thenApply(n -> n.inserted());
            }
            return CompletableFuture.supplyAsync(() -> statements(plugin, info, trial.columns(), key, r,
                    Integer.MAX_VALUE), app.background())
                    .thenCompose(list -> s.apply(list, exec, cancelled::get)).thenApply(Integer::longValue);
        });
        Fx.on(written, n -> {
            task.done("");
            deer.client.app.grid.TableChanges.changed(profile.id(), table);
            String text = I18n.t("import.written", n, table.qualifiedName());
            if (connected.join().transactionPending()) {
                text += "\n" + I18n.t("data.savedInTransaction");
            }
            Fx.info(title, text);
        }, e -> {
            if (Fx.unwrap(e) instanceof ConfirmationRequiredException c && !confirmed) {
                task.done("");
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    write(app, profile, table, info, key, trial, true);
                }
                return;
            }
            if (cancelled.get()) {
                task.cancelled(Fx.message(e));
            } else {
                task.failed(e);
            }
            Fx.error(title, e);
        });
    }
}
