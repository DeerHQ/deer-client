package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.admin.AdminRunDialog;
import deer.client.app.privacy.Masking;
import deer.client.app.privacy.Presentation;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.core.JsonFileStore;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminStatement;
import deer.client.engine.DatabaseSession;
import deer.client.engine.SensitiveRules;
import deer.client.engine.SensitiveScan;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.Spinner;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/**
 * La ricerca dei dati personali: parte solo col pulsante, mostra per colonna
 * tipo, percentuale e sicurezza (mai i valori), e dal risultato accende il
 * mascheramento, salva il rapporto e, dove il motore le ha, le etichette di
 * riservatezza.
 */
public final class SensitiveScanDialog {

    /** Le regole dell'utente, nel file {@code sensitive-rules.json}. */
    public record UserRules(int format, String rules) {}

    private record Line(SensitiveScan.Column column, SensitiveScan.Finding finding) {}

    private SensitiveScanDialog() {}

    public static void show(AppContext app, ConnectionProfile profile, MetaNode selected) {
        String title = I18n.t("sensitive.title", Presentation.scrub(profile.name()));
        Fx.on(app.sessions().connect(profile), s -> open(app, s, title, selected), e -> Fx.error(title, e));
    }

    private static void open(AppContext app, DatabaseSession session, String title, MetaNode selected) {
        if (OpenWindows.front(SensitiveScanDialog.class, session)) {
            return;
        }
        ConnectionProfile profile = session.profile();
        ComboBox<MetaNode> container = Containers.combo();
        Fx.on(Containers.of(app.sessions().metadataCache(profile.id()), session), list -> {
            container.getItems().setAll(list);
            container.getSelectionModel().select(Containers.indexFor(list, selected));
        }, err -> Fx.error(title, err));
        Spinner<Integer> rows = A11y.name(new Spinner<>(1, 100_000, 500), I18n.t("sensitive.rows"));
        rows.setEditable(true);
        rows.setPrefWidth(110);
        TextArea custom = A11y.name(new TextArea(), I18n.t("sensitive.custom"));
        custom.setPromptText(I18n.t("sensitive.customHint"));
        custom.setPrefRowCount(3);
        JsonFileStore<UserRules> store = new JsonFileStore<>(
                app.platform().directories().config().resolve("sensitive-rules.json"), UserRules.class);
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return store.read().map(UserRules::rules).orElse("");
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), text -> {
            if (custom.getText().isEmpty()) {
                custom.setText(text);
            }
        }, err -> Fx.error(title, err));

        TableView<Line> table = A11y.name(new TableView<>(), I18n.t("sensitive.results"));
        table.setPlaceholder(new Label(I18n.t("sensitive.empty")));
        table.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        column(table, "sensitive.col.table", l -> l.column().table().qualifiedName());
        column(table, "sensitive.col.column", l -> l.column().column());
        column(table, "sensitive.col.type", l -> l.finding() == null ? state(l.column()) : rule(l.finding()));
        column(table, "sensitive.col.percent", l -> l.finding() == null ? "" : l.finding().percent() + "%");
        column(table, "sensitive.col.confidence", l -> l.finding() == null ? "" : confidence(l.finding()));
        column(table, "sensitive.col.values", l -> l.column().checked() ? String.valueOf(l.column().values()) : "");
        table.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);

        Label status = new Label();
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");
        Button run = new Button(I18n.t("sensitive.run"));
        run.setDefaultButton(true);
        Button cancel = new Button(I18n.t("export.cancel"));
        cancel.setDisable(true);
        Button mask = new Button(I18n.t("sensitive.mask"));
        mask.setDisable(true);
        Button report = new Button(I18n.t("sensitive.report"));
        report.setDisable(true);
        Button labels = new Button(I18n.t("sensitive.labels"));
        labels.setDisable(true);
        var admin = session.plugin().admin();
        boolean hasLabels = admin.labelsQuery().isPresent();
        labels.setVisible(hasLabels);
        labels.setManaged(hasLabels);
        List<SensitiveScan.Column> scanned = new ArrayList<>();
        SensitiveScan[] job = new SensitiveScan[1];

        run.setOnAction(e -> {
            MetaNode c = container.getValue();
            if (c == null) {
                return;
            }
            List<SensitiveRules.Rule> rules = new ArrayList<>(SensitiveRules.builtIn());
            try {
                rules.addAll(SensitiveRules.custom(custom.getText()));
            } catch (IllegalArgumentException bad) {
                status.setText(I18n.t("sensitive.badRule", bad.getMessage()));
                return;
            }
            String text = custom.getText();
            Fx.on(FileTurns.submit(app.writes(), store.file(), () -> {
                store.write(new UserRules(1, text));
                return null;
            }), done -> { }, err -> Fx.error(title, err));
            SensitiveScan scan = new SensitiveScan(session);
            job[0] = scan;
            scanned.clear();
            table.getItems().clear();
            run.setDisable(true);
            mask.setDisable(true);
            report.setDisable(true);
            labels.setDisable(true);
            cancel.setDisable(false);
            status.setText(I18n.t("sensitive.running", rows.getValue()));
            Fx.on(scan.run(c.catalog(), c.schema(), rows.getValue(), rules, read -> Fx.later(() -> {
                if (job[0] == scan) {
                    read.forEach(col -> table.getItems().addAll(lines(col)));
                }
            })), all -> {
                run.setDisable(false);
                cancel.setDisable(true);
                scanned.addAll(all);
                boolean found = all.stream().anyMatch(col -> !col.findings().isEmpty());
                mask.setDisable(!found);
                labels.setDisable(!found);
                report.setDisable(all.isEmpty());
                status.setText(I18n.t("sensitive.done",
                        all.stream().filter(col -> !col.findings().isEmpty()).count(),
                        all.stream().filter(col -> !col.checked()).count(), rows.getValue()));
            }, err -> {
                run.setDisable(false);
                cancel.setDisable(true);
                status.setText(Fx.message(err));
            });
        });
        cancel.setOnAction(e -> {
            if (job[0] != null) {
                job[0].cancel();
            }
        });
        mask.setOnAction(e -> {
            List<String> patterns = new ArrayList<>(Masking.patterns(profile.id()));
            List<SensitiveScan.Column> chosen = chosen(table);
            chosen.forEach(col -> patterns.add((col.table().name() + "." + col.column())
                    .toLowerCase(java.util.Locale.ROOT)));
            Masking.keep(profile.id(), patterns);
            Masking.saveLater(app.writes());
            status.setText(I18n.t("sensitive.masked", chosen.size()));
        });
        labels.setOnAction(e -> {
            List<AdminStatement> statements = new ArrayList<>();
            for (Line l : selectedOrAll(table)) {
                if (l.finding() != null) {
                    admin.labelSql(l.column().table(), l.column().column(), I18n.t("sensitive.labelName"),
                            rule(l.finding())).ifPresent(sql -> statements.add(AdminStatement.of(sql)));
                }
            }
            // Una colonna con due tipi ha un'etichetta sola: vale l'ultima.
            if (!statements.isEmpty()) {
                AdminRunDialog.show(app, profile, new AdminRunDialog.Request(I18n.t("sensitive.labels"),
                        I18n.t("sensitive.labelsHeader"), null, () -> statements, List.of()),
                        sql -> { }, () -> { });
            }
        });
        report.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.setInitialFileName("sensitive.csv");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV", "*.csv"));
            java.io.File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, report.getScene().getWindow());
            if (file != null) {
                report.setDisable(true);
                Fx.on(report(app, session, job[0], List.copyOf(scanned), file.toPath()), done -> {
                    report.setDisable(false);
                    status.setText(I18n.t("sensitive.saved", file.getName()));
                }, err -> {
                    report.setDisable(false);
                    Fx.error(title, err);
                });
            }
        });

        Label hint = new Label(I18n.t("sensitive.hint"));
        hint.setWrapText(true);
        HBox top = new HBox(8, new Label(I18n.t("tools.container")), container,
                new Label(I18n.t("sensitive.rows")), rows, run, cancel);
        VBox root = new VBox(10, hint, top, new Label(I18n.t("sensitive.custom")), custom, table,
                new HBox(8, mask, labels, report), status);
        VBox.setVgrow(table, Priority.ALWAYS);
        root.setPadding(new Insets(12));
        Stage stage = ToolWindow.open(title, root, 920, 620);
        OpenWindows.opened(stage, SensitiveScanDialog.class, session);
        stage.setOnHidden(e -> cancel.fire());
    }

    private static void column(TableView<Line> table, String key, Function<Line, String> value) {
        TableColumn<Line, String> c = new TableColumn<>(I18n.t(key));
        c.setCellValueFactory(cd -> new ReadOnlyStringWrapper(value.apply(cd.getValue())));
        table.getColumns().add(c);
    }

    private static List<Line> lines(SensitiveScan.Column col) {
        return col.findings().isEmpty() ? List.of(new Line(col, null))
                : col.findings().stream().map(f -> new Line(col, f)).toList();
    }

    private static List<Line> selectedOrAll(TableView<Line> table) {
        var selected = table.getSelectionModel().getSelectedItems();
        return List.copyOf(selected.isEmpty() ? table.getItems() : selected);
    }

    private static List<SensitiveScan.Column> chosen(TableView<Line> table) {
        return selectedOrAll(table).stream().filter(l -> l.finding() != null).map(Line::column).distinct().toList();
    }

    private static String rule(SensitiveScan.Finding f) {
        if (List.of("email", "phone", "iban", "card", "taxCode").contains(f.rule())) {
            String key = "sensitive.rule." + f.rule();
            return I18n.t(key);
        }
        return f.rule();
    }

    private static String confidence(SensitiveScan.Finding f) {
        String key = "sensitive.confidence." + f.confidence().name();
        return I18n.t(key);
    }

    private static String state(SensitiveScan.Column col) {
        String key = "sensitive.status." + col.status().name();
        return I18n.t(key);
    }

    /** Il rapporto: le colonne trovate o non controllate, chi può leggerle e le etichette salvate sul server. */
    private static CompletableFuture<Void> report(AppContext app, DatabaseSession session, SensitiveScan scan,
            List<SensitiveScan.Column> columns, Path file) {
        List<SensitiveScan.Column> listed = columns.stream()
                .filter(c -> !c.findings().isEmpty() || !c.checked()).toList();
        Map<MetaNode, CompletableFuture<List<String>>> readers = new LinkedHashMap<>();
        listed.stream().filter(c -> !c.findings().isEmpty())
                .forEach(c -> readers.computeIfAbsent(c.table(), scan::readers));
        CompletableFuture<List<List<String>>> labels;
        try {
            var query = session.plugin().admin().labelsQuery();
            labels = query.isEmpty() ? CompletableFuture.completedFuture(List.of())
                    : session.metadata().query(query.get(), 10_000).thenApply(r -> r.rows());
        } catch (deer.client.db.DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
        String header = String.join(";", I18n.t("sensitive.col.table"), I18n.t("sensitive.col.column"),
                I18n.t("sensitive.col.type"), I18n.t("sensitive.col.percent"), I18n.t("sensitive.col.confidence"),
                I18n.t("sensitive.col.readers"), I18n.t("sensitive.col.label"));
        String unknown = I18n.t("sensitive.readersUnknown");
        String note = I18n.t("sensitive.readersNote");
        CompletableFuture<Void> all = CompletableFuture.allOf(readers.values().toArray(CompletableFuture[]::new));
        // I testi si chiedono qui, sul thread dell'interfaccia; il file si scrive fuori.
        List<List<String>> texts = listed.stream().flatMap(c -> lines(c).stream()).map(l -> List.of(
                l.column().table().qualifiedName(), l.column().column(),
                l.finding() == null ? state(l.column()) : rule(l.finding()),
                l.finding() == null ? "" : String.valueOf(l.finding().percent()),
                l.finding() == null ? "" : confidence(l.finding()))).toList();
        List<Line> lines = listed.stream().flatMap(c -> lines(c).stream()).toList();
        return all.thenCombine(labels, (v, saved) -> saved).thenAcceptAsync(saved -> {
            StringBuilder out = new StringBuilder(header).append('\n');
            for (int i = 0; i < lines.size(); i++) {
                SensitiveScan.Column c = lines.get(i).column();
                List<String> cells = new ArrayList<>(texts.get(i));
                List<String> who = c.findings().isEmpty() ? null : readers.get(c.table()).join();
                cells.add(who == null ? "" : who.isEmpty() ? unknown : String.join(", ", who));
                // Le righe di labelsQuery: schema, tabella, colonna, etichetta, tipo di informazione.
                cells.add(saved.stream().filter(r -> r.get(0).equals(c.table().schema())
                        && r.get(1).equals(c.table().name()) && r.get(2).equals(c.column()))
                        .map(r -> r.get(3) + " / " + r.get(4)).collect(Collectors.joining(", ")));
                out.append(cells.stream().map(SensitiveScanDialog::csv).collect(Collectors.joining(";")))
                        .append('\n');
            }
            out.append(csv(note)).append('\n');
            try {
                Files.writeString(file, out, StandardCharsets.UTF_8);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background());
    }

    private static String csv(String cell) {
        String s = cell == null ? "" : cell;
        // Un nome che inizia come una formula non deve diventarlo nel foglio di calcolo.
        if (!s.isEmpty() && "=+-@".indexOf(s.charAt(0)) >= 0) {
            s = "'" + s;
        }
        return "\"" + s.replace("\"", "\"\"") + "\"";
    }
}
