package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.ExecutionOptions;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.ConvertedRows;
import deer.client.transfer.ImportComparison;
import deer.client.transfer.ImportOptions;
import deer.client.transfer.ImportType;
import deer.client.transfer.RecordReader;
import deer.client.transfer.XlsxReader;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.GridPane;

/**
 * Più fogli di un file Excel in una volta, ognuno nella sua tabella: prima quelle a cui le altre puntano
 * con una chiave esterna, poi le tabelle nuove, una alla volta.
 */
final class SheetsImport {

    private SheetsImport() {}

    private record Target(String label, MetaNode table, boolean create) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** Un foglio pronto da scrivere nella sua tabella. */
    private record Job(String sheet, MetaNode table, TableInfo info) {}

    private record Outcome(StringBuilder text, List<String> rejectedSheets, Map<String, List<String>> headers,
            Map<String, List<ImportComparison.Rejected>> rejected) {}

    static void show(AppContext app, ConnectionProfile profile, MetaNode table, Path file, List<String> sheets) {
        String title = I18n.t("import.title", file.getFileName());
        MetaNode folder = MetaNode.folder(MetaKind.TABLE, "", table.catalog(), table.schema(), null);
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().children(folder);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.<List<MetaNode>>failedFuture(e);
            }
        }),
                tables -> choose(app, profile, table, file, sheets, tables, title), e -> Fx.error(title, e));
    }

    private static void choose(AppContext app, ConnectionProfile profile, MetaNode near, Path file,
            List<String> sheets, List<MetaNode> tables, String title) {
        Target skip = new Target("—", null, false);
        Target create = new Target(I18n.t("import.sheets.new"), null, true);
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(4);
        List<ComboBox<Target>> combos = new ArrayList<>();
        for (int i = 0; i < sheets.size(); i++) {
            ComboBox<Target> combo = A11y.name(new ComboBox<>(), sheets.get(i));
            combo.getItems().addAll(skip, create);
            Target chosen = skip;
            for (MetaNode t : tables) {
                Target target = new Target(t.name(), t, false);
                combo.getItems().add(target);
                if (CsvImportPlan.normalize(t.name()).equals(CsvImportPlan.normalize(sheets.get(i)))) {
                    chosen = target;
                }
            }
            combo.setValue(chosen);
            combos.add(combo);
            grid.addRow(i, new Label(sheets.get(i)), combo);
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(title);
        dialog.setHeaderText(I18n.t("import.sheets.header"));
        dialog.setResizable(true);
        ScrollPane scroll = new ScrollPane(grid);
        scroll.setPrefSize(520, 320);
        dialog.getDialogPane().setContent(scroll);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().orElse(ButtonType.CANCEL) != ButtonType.OK) {
            return;
        }
        Map<String, MetaNode> existing = new LinkedHashMap<>();
        List<String> created = new ArrayList<>();
        for (int i = 0; i < sheets.size(); i++) {
            Target t = combos.get(i).getValue();
            if (t.create()) {
                created.add(sheets.get(i));
            } else if (t.table() != null) {
                existing.put(sheets.get(i), t.table());
            }
        }
        Runnable then = () -> createNext(app, profile, near, file, created, 0);
        if (existing.isEmpty()) {
            then.run();
            return;
        }
        if (profile.readOnly() || deer.client.core.ReadOnlyMode.isOn()) {
            Fx.error(title, I18n.t("import.sheets.readOnly"));
            return;
        }
        Fx.on(app.sessions().connect(profile).thenComposeAsync(s -> {
            List<Job> jobs = new ArrayList<>();
            CompletableFuture<Void> all = CompletableFuture.completedFuture(null);
            for (var e : existing.entrySet()) {
                all = all.thenCompose(v -> {
                    try {
                        return s.metadata().tableInfo(e.getValue())
                                .thenAccept(info -> jobs.add(new Job(e.getKey(), e.getValue(), info)));
                    } catch (deer.client.db.DatabaseException ex) {
                        return CompletableFuture.failedFuture(ex);
                    }
                });
            }
            return all.thenApply(v -> ordered(jobs));
        }, app.background()), jobs -> {
            String order = String.join("\n", jobs.stream()
                    .map(j -> "· " + j.sheet() + " → " + j.table().name()).toList());
            if (!Fx.confirm(title, I18n.t("import.sheets.confirm", order))) {
                return;
            }
            Outcome outcome = new Outcome(new StringBuilder(), new ArrayList<>(), new LinkedHashMap<>(),
                    new LinkedHashMap<>());
            write(app, profile, file, jobs, 0, false, outcome, title, then);
        }, e -> Fx.error(title, e));
    }

    private static List<Job> ordered(List<Job> jobs) {
        Map<String, Set<String>> parents = new LinkedHashMap<>();
        Map<String, Job> byTable = new LinkedHashMap<>();
        for (Job j : jobs) {
            // Due fogli nella stessa tabella restano entrambi.
            byTable.put(j.table().name() + "\n" + j.sheet(), j);
        }
        for (var entry : byTable.entrySet()) {
            Set<String> needed = new HashSet<>();
            for (ForeignKeyDef fk : entry.getValue().info().foreignKeys()) {
                byTable.forEach((key, other) -> {
                    if (other.table().name().equalsIgnoreCase(fk.refTable())
                            && !other.table().name().equalsIgnoreCase(entry.getValue().table().name())) {
                        needed.add(key);
                    }
                });
            }
            parents.put(entry.getKey(), needed);
        }
        return parentsFirst(parents).stream().map(byTable::get).toList();
    }

    /** L'ordine in cui scrivere: ognuno dopo ciò da cui dipende; in un giro di dipendenze resta l'ordine dato. */
    static List<String> parentsFirst(Map<String, Set<String>> parents) {
        List<String> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        parents.keySet().forEach(k -> visit(k, parents, seen, out));
        return out;
    }

    private static void visit(String key, Map<String, Set<String>> parents, Set<String> seen, List<String> out) {
        if (!seen.add(key)) {
            return;
        }
        parents.getOrDefault(key, Set.of()).forEach(p -> visit(p, parents, seen, out));
        out.add(key);
    }

    private static void write(AppContext app, ConnectionProfile profile, Path file, List<Job> jobs, int index,
            boolean confirmed, Outcome outcome, String title, Runnable then) {
        if (index == jobs.size()) {
            finish(app, outcome, title, then);
            return;
        }
        Job job = jobs.get(index);
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return XlsxReader.open(file, job.sheet());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()).thenCompose(reader -> insert(app, profile, job, plugin, reader, confirmed, outcome)
                .whenCompleteAsync((v, e) -> ImportCsvDialog.closeQuietly(reader), app.background())),
                v -> write(app, profile, file, jobs, index + 1, confirmed, outcome, title, then), e -> {
                    if (e instanceof ConfirmationRequiredException c && !confirmed) {
                        if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                            write(app, profile, file, jobs, index, true, outcome, title, then);
                        }
                        return;
                    }
                    // Ciò che è già stato confermato resta: si dice quali tabelle.
                    Fx.error(title, I18n.t("import.sheets.failed", job.sheet(), Fx.message(e),
                            outcome.text().isEmpty() ? "—" : outcome.text().toString()));
                });
    }

    private static CompletableFuture<Void> insert(AppContext app, ConnectionProfile profile, Job job,
            DatabasePlugin plugin, RecordReader reader, boolean confirmed, Outcome outcome) {
        try {
            List<String> header = reader.next();
            if (header == null) {
                return CompletableFuture.completedFuture(null);
            }
            List<String> targets = job.info().columns().stream().map(c -> c.name()).toList();
            CsvImportPlan plan = CsvImportPlan.propose(header, targets);
            if (plan.mappedTargets().isEmpty()) {
                return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("import.noMapping")));
            }
            List<ImportType> types = job.info().columns().stream().map(c -> ImportCsvDialog.typeOf(c, plugin))
                    .toList();
            ConvertedRows rows = plan.convert(reader, types, ImportOptions.proposedFor(reader));
            List<ImportComparison.Rejected> rejected = new ArrayList<>();
            rows.onRejected(r -> {
                if (rejected.size() < ImportComparison.MAX_ROWS) {
                    rejected.add(r);
                }
            });
            ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(),
                    confirmed);
            return app.sessions().connect(profile)
                    .thenCompose(s -> s.insertRows(job.table(), rows.columns(), rows, 500, exec, null))
                    .thenAccept(n -> {
                        deer.client.app.grid.TableChanges.changed(profile.id(), job.table());
                        outcome.text().append(I18n.t("import.done", n.inserted(), job.table().qualifiedName()))
                                .append('\n');
                        if (rows.rejectedRows() > 0) {
                            outcome.text().append(I18n.t("import.rejected", rows.rejectedRows())).append('\n');
                            outcome.rejectedSheets().add(job.sheet());
                            outcome.headers().put(job.sheet(), plan.header());
                            outcome.rejected().put(job.sheet(), rejected);
                        }
                    });
        } catch (IOException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private static void finish(AppContext app, Outcome outcome, String title, Runnable then) {
        Fx.info(title, outcome.text().toString().strip());
        for (String sheet : outcome.rejectedSheets()) {
            List<ImportComparison.Rejected> rows = outcome.rejected().get(sheet);
            String message = sheet + ": " + I18n.t("import.rejected", rows.size()) + "\n" + rows.stream().limit(10)
                    .map(r -> "· " + ExplanationTexts.text(r.reason()))
                    .collect(java.util.stream.Collectors.joining("\n"));
            ImportFiles.offerRejected(app, title, message, outcome.headers().get(sheet), rows);
        }
        then.run();
    }

    private static void createNext(AppContext app, ConnectionProfile profile, MetaNode near, Path file,
            List<String> sheets, int index) {
        if (index < sheets.size()) {
            FileTable.read(app, profile, near.catalog(), near.schema(), file, sheets.get(index),
                    () -> createNext(app, profile, near, file, sheets, index + 1));
        }
    }
}
