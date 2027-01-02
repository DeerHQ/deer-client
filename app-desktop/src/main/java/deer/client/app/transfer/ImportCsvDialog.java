package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.ExplanationTexts;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileTurns;
import deer.client.app.shell.BackgroundTasks;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.core.ConnectionProfile;
import deer.client.core.Explanation;
import deer.client.db.ArrayBinding;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.EngineProblem;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.InsertedRows;
import deer.client.transfer.ConversionError;
import deer.client.transfer.ConvertedRows;
import deer.client.transfer.CsvEncoding;
import deer.client.transfer.CsvImportPlan;
import deer.client.transfer.CsvReader;
import deer.client.transfer.JsonRecordReader;
import deer.client.transfer.RecordReader;
import deer.client.transfer.XlsxReader;
import deer.client.transfer.XmlRecordReader;
import deer.client.transfer.JdbcRecordReader;
import deer.client.db.DataFileEngine;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.Optional;
import javafx.scene.control.ChoiceDialog;
import deer.client.transfer.ImportOptions;
import deer.client.transfer.FixedWidthReader;
import deer.client.transfer.ImportSettings;
import deer.client.transfer.ImportMode;
import deer.client.transfer.ImportComparison;
import deer.client.transfer.ImportType;
import java.io.File;
import java.io.IOException;
import java.nio.charset.Charset;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.MenuButton;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;

/**
 * Importa un file CSV, Excel (XLSX, primo foglio), JSON (array di oggetti),
 * XML (un elemento ripetuto per riga, attributi e figli come colonne) o
 * Parquet (letto dal motore locale) in una tabella esistente: anteprima delle prime righe,
 * colonne del file abbinate a quelle della tabella per nome (modificabili),
 * conversione secondo il tipo di ogni colonna, inserimento a blocchi in una
 * transazione. Le righe che non si convertono si scartano e si contano, con
 * il numero di riga del file.
 */
public final class ImportCsvDialog {
    private static final int PREVIEW_ROWS = 20;
    private static final String NONE = "—";

    private ImportCsvDialog() {}

    /**
     * Una voce dei menu delle colonne: vale la posizione, non il nome, perché
     * un file può avere due colonne con lo stesso nome.
     *
     * @param index la colonna del file, o -1 per «nessuna colonna»
     */
    record FileColumn(int index, String label) {
        @Override
        public String toString() {
            return label;
        }
    }

    /** Le voci dei menu: «nessuna colonna», poi le colonne del file; i nomi che non bastano hanno la posizione. */
    static List<FileColumn> fileColumns(List<String> header) {
        List<FileColumn> out = new ArrayList<>();
        out.add(new FileColumn(-1, NONE));
        for (int i = 0; i < header.size(); i++) {
            String name = header.get(i) == null ? "" : header.get(i);
            boolean clear = !name.isBlank() && !name.strip().equals(NONE) && !repeated(header, name);
            out.add(new FileColumn(i, clear ? name : I18n.t("import.columnAt", name, i + 1).strip()));
        }
        return out;
    }

    /** Vero se più colonne si leggono uguali: gli spazi ai bordi non si vedono. */
    private static boolean repeated(List<String> header, String name) {
        return header.stream().filter(h -> h != null && h.strip().equals(name.strip())).count() > 1;
    }

    /** I nomi che nel file compaiono più di una volta. */
    static List<String> repeatedNames(List<String> header) {
        return header.stream().filter(h -> h != null && !h.isBlank() && repeated(header, h)).map(String::strip)
                .distinct().toList();
    }

    /**
     * Come si legge il file, per riaprirlo uguale.
     *
     * @param delimiter il separatore, o {@link #NOT_CSV}
     * @param sheet il foglio di Excel, {@code null} per il primo
     * @param breaks le posizioni delle colonne di un testo a larghezza fissa, {@code null} se non lo è
     */
    record Source(Path file, char delimiter, String xmlRow, Charset charset, String sheet, List<Integer> breaks) {
        static Source of(Path file) {
            return new Source(file, NOT_CSV, null, null, null, null);
        }

        Source with(char delimiter) {
            return new Source(file, delimiter, xmlRow, charset, sheet, breaks);
        }

        /** Il lettore del file, dall'intestazione. */
        RecordReader open(AppContext app) throws IOException {
            if (breaks != null) {
                return FixedWidthReader.open(file, charset == null ? StandardCharsets.UTF_8 : charset, breaks);
            }
            if (kindOf(file).equals("xlsx")) {
                return XlsxReader.open(file, sheet);
            }
            return ImportCsvDialog.open(app, file, delimiter == NOT_CSV ? null : delimiter, xmlRow, charset);
        }
    }

    public static void show(AppContext app, ConnectionProfile profile, MetaNode table) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("import.title", table.qualifiedName()));
        chooser.getExtensionFilters().addAll(new FileChooser.ExtensionFilter(I18n.t("import.allFormats"), "*.csv", "*.tsv",
                "*.txt", "*.xlsx", "*.json", "*.xml", "*.parquet"), new FileChooser.ExtensionFilter("CSV", "*.csv", "*.tsv",
                "*.txt"), new FileChooser.ExtensionFilter("Excel", "*.xlsx"), new FileChooser.ExtensionFilter("JSON",
                "*.json"), new FileChooser.ExtensionFilter("XML", "*.xml"),
                new FileChooser.ExtensionFilter("Apache Parquet", "*.parquet"),
                new FileChooser.ExtensionFilter("*", "*.*"));
        File chosen = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, Fx.owner());
        if (chosen == null) {
            return;
        }
        importFile(app, profile, table, chosen.toPath());
    }

    /**
     * Importa un file già scelto: lo legge in background, poi mostra
     * l'anteprima e le colonne da abbinare.
     */
    public static void importFile(AppContext app, ConnectionProfile profile, MetaNode table, Path file) {
        Source source = Source.of(file);
        switch (kindOf(file)) {
            case "parquet" -> LocalEngine.whenReady(app, engine -> preview(app, profile, table, source));
            case "xml" -> read(app, table, file, () -> { }, () -> XmlRecordReader.candidates(file), candidates ->
                    chooseXmlRow(candidates, table).ifPresent(row -> preview(app, profile, table,
                            new Source(file, NOT_CSV, row, null, null, null))));
            case "xlsx" -> read(app, table, file, () -> { }, () -> XlsxReader.sheetNames(file), sheets -> {
                if (sheets.size() < 2) {
                    preview(app, profile, table, source);
                    return;
                }
                String several = I18n.t("import.sheets.all");
                List<String> choices = new ArrayList<>(sheets);
                choices.add(several);
                ChoiceDialog<String> choice = new ChoiceDialog<>(sheets.getFirst(), choices);
                choice.initOwner(Fx.owner());
                choice.setTitle(I18n.t("import.title", table.qualifiedName()));
                choice.setHeaderText(I18n.t("import.sheet"));
                choice.showAndWait().ifPresent(sheet -> {
                    if (sheet.equals(several)) {
                        SheetsImport.show(app, profile, table, file, sheets);
                    } else {
                        preview(app, profile, table, new Source(file, NOT_CSV, null, null, sheet, null));
                    }
                });
            });
            default -> preview(app, profile, table, source);
        }
    }

    /**
     * Un passo sul file in background, tra le attività; l'esito arriva sul thread JavaFX, un errore si mostra.
     *
     * @param cancel {@code null} se l'utente non lo può annullare: ciò che il passo apre va chiuso
     */
    private static <T> void read(AppContext app, MetaNode table, Path file, Runnable cancel, FileTurns.Step<T> step,
            Consumer<T> then) {
        String title = I18n.t("import.title", table.qualifiedName());
        Fx.on(app.fileWork().run(title, file, cancel, step), then, e -> Fx.error(title, e));
    }

    /**
     * L'inizio del file.
     *
     * @param header i nomi delle colonne, {@code null} se il file è vuoto
     * @param rows le prime righe
     * @param delimiter il separatore, o {@link #NOT_CSV}
     * @param options le scelte con cui si apre la finestra
     * @param encodings se non è vuoto il CSV non è in UTF-8: prima di leggerlo si sceglie tra queste
     */
    private record Preview(List<String> header, List<List<String>> rows, char delimiter, ImportOptions options,
            List<CsvEncoding> encodings) {}

    private static Preview readPreview(AppContext app, Source source) throws IOException {
        Path file = source.file();
        if (source.charset() == null && source.breaks() == null && kindOf(file).equals("csv")) {
            // Tutto il file, non solo l'inizio: il primo carattere non ASCII può essere oltre l'anteprima.
            List<CsvEncoding> encodings = CsvEncoding.choices(file);
            if (!encodings.isEmpty()) {
                return new Preview(List.of(), List.of(), NOT_CSV, null, encodings);
            }
        }
        try (RecordReader reader = source.open(app)) {
            List<String> header = reader.next();
            char delimiter = reader instanceof CsvReader csv ? csv.delimiter() : NOT_CSV;
            List<List<String>> rows = new ArrayList<>();
            List<String> row;
            while (rows.size() < PREVIEW_ROWS && (row = reader.next()) != null) {
                rows.add(row);
            }
            return new Preview(header, rows, delimiter, ImportOptions.proposedFor(reader), List.of());
        }
    }

    private static void preview(AppContext app, ConnectionProfile profile, MetaNode table, Source source) {
        Path file = source.file();
        read(app, table, file, () -> { }, () -> readPreview(app, source), start -> {
            if (!start.encodings().isEmpty()) {
                chooseEncoding(start.encodings(), table, file).ifPresent(chosen -> preview(app, profile, table,
                        new Source(file, NOT_CSV, source.xmlRow(), chosen, source.sheet(), null)));
                return;
            }
            if (start.header() == null || start.header().isEmpty()) {
                Fx.error(I18n.t("import.title", table.qualifiedName()), I18n.t("import.empty"));
                return;
            }
            Fx.on(app.sessions().connect(profile).thenCompose(s -> {
                try {
                    return s.metadata().tableInfo(table);
                } catch (deer.client.db.DatabaseException e) {
                    return CompletableFuture.failedFuture(e);
                }
            }), info -> dialog(app, profile, table, info, source.with(start.delimiter()), start.header(),
                    start.rows(), start.options()), e -> Fx.error(I18n.t("import.title", table.qualifiedName()), e));
        });
    }

    private static void dialog(AppContext app, ConnectionProfile profile, MetaNode table, TableInfo info,
            Source source, List<String> header, List<List<String>> preview, ImportOptions start) {
        Path file = source.file();
        char delimiter = source.delimiter();
        Charset charset = source.charset();
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        List<String> targets = info.columns().stream().map(ColumnDef::name).toList();
        CsvImportPlan proposed = CsvImportPlan.propose(header, targets);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("import.title", table.qualifiedName()));
        String heading = delimiter == NOT_CSV
                ? I18n.t("import.formatHeader", file.getFileName(), formatName(file))
                : I18n.t("import.header", file.getFileName(), delimiterName(delimiter));
        dialog.setHeaderText(heading + (charset == null ? "" : " · " + charset.displayName()));
        dialog.setResizable(true);
        ButtonType importButton = new ButtonType(I18n.t("import.run"), ButtonBar.ButtonData.OK_DONE);
        ButtonType trialButton = new ButtonType(I18n.t("import.trial"), ButtonBar.ButtonData.OTHER);
        dialog.getDialogPane().getButtonTypes().addAll(trialButton, importButton, ButtonType.CANCEL);
        boolean updatable = plugin.enforcesRowKeys();
        ComboBox<ImportMode> mode = A11y.name(new ComboBox<>(), I18n.t("import.mode"));
        for (ImportMode m : ImportMode.values()) {
            if (updatable || !m.updates()) {
                mode.getItems().add(m);
            }
        }
        mode.setConverter(new javafx.util.StringConverter<>() {
            @Override
            public String toString(ImportMode m) {
                String key = "import.mode." + (m == null ? ImportMode.INSERT : m).name();
                return I18n.t(key);
            }

            @Override
            public ImportMode fromString(String text) {
                return null;
            }
        });
        mode.setValue(ImportMode.INSERT);
        List<CheckMenuItem> keys = new ArrayList<>();
        MenuButton keyMenu = new MenuButton();
        A11y.name(keyMenu, I18n.t("import.key"));
        Runnable keyText = () -> {
            String chosen = String.join(", ", checked(keys));
            keyMenu.setText(chosen.isEmpty() ? NONE : chosen);
        };
        for (String target : targets) {
            CheckMenuItem item = new CheckMenuItem(target);
            item.setMnemonicParsing(false);
            item.setSelected(info.primaryKey().contains(target));
            item.selectedProperty().addListener((o, a, v) -> keyText.run());
            keys.add(item);
            keyMenu.getItems().add(item);
        }
        keyMenu.setMnemonicParsing(false);
        keyText.run();

        TableView<List<String>> previewTable = A11y.name(
                JavaFxTexts.placeholder(new TableView<>(FXCollections.observableArrayList(preview))),
                I18n.t("access.csvPreview"));
        List<FileColumn> choices = fileColumns(header);
        for (int i = 0; i < header.size(); i++) {
            int index = i;
            TableColumn<List<String>, String> col = new TableColumn<>(choices.get(i + 1).label());
            col.setCellValueFactory(cd -> new ReadOnlyStringWrapper(index < cd.getValue().size()
                    ? cd.getValue().get(index) : ""));
            col.setSortable(false);
            previewTable.getColumns().add(col);
        }
        previewTable.setPrefHeight(180);

        GridPane mapping = new GridPane();
        mapping.setHgap(10);
        mapping.setVgap(4);
        mapping.setPadding(new Insets(6));
        List<ComboBox<FileColumn>> combos = new ArrayList<>();
        mapping.addRow(0, bold(I18n.t("import.tableColumn")), bold(I18n.t("import.fileColumn")));
        for (int t = 0; t < targets.size(); t++) {
            ColumnDef c = info.columns().get(t);
            ComboBox<FileColumn> combo = new ComboBox<>(FXCollections.observableArrayList(choices));
            combo.setValue(choices.get(proposed.sourceOf(t) + 1));
            combos.add(combo);
            Label name = new Label(c.name() + "  · " + c.typeName() + (c.nullable() ? "" : " NOT NULL"));
            mapping.addRow(t + 1, name, combo);
        }
        ScrollPane mappingScroll = new ScrollPane(mapping);
        mappingScroll.setFitToWidth(true);
        mappingScroll.setPrefHeight(220);

        CheckBox emptyAsNull = new CheckBox(I18n.t("import.emptyAsNull"));
        emptyAsNull.setSelected(start.emptyAsNull());
        CheckBox trim = new CheckBox(I18n.t("import.trim"));
        trim.setSelected(start.trimText());
        Label note = new Label(I18n.t("import.note")
                + (delimiter == NOT_CSV ? "" : "\n" + I18n.t("import.csvNulls")));
        note.setWrapText(true);
        note.getStyleClass().add("muted");
        Button save = new Button(I18n.t("import.settings.save"));
        save.setOnAction(e -> ImportFiles.saveSettings(app, dialog.getTitle(), new ImportSettings(mode.getValue(),
                checked(keys), new ImportOptions(emptyAsNull.isSelected(), trim.isSelected()),
                sources(targets, header, combos))));
        Button load = new Button(I18n.t("import.settings.load"));
        load.setOnAction(e -> ImportFiles.loadSettings(app, dialog.getTitle(), settings -> {
            CsvImportPlan saved = settings.apply(proposed);
            for (int t = 0; t < targets.size(); t++) {
                combos.get(t).setValue(choices.get(saved.sourceOf(t) + 1));
            }
            if (mode.getItems().contains(settings.mode())) {
                mode.setValue(settings.mode());
            }
            keys.forEach(k -> k.setSelected(settings.key().contains(k.getText())));
            emptyAsNull.setSelected(settings.options().emptyAsNull());
            trim.setSelected(settings.options().trimText());
        }));
        HBox modeRow = new HBox(8, new Label(I18n.t("import.mode")), mode, new Label(I18n.t("import.key")),
                keyMenu, save, load);
        modeRow.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        VBox content = new VBox(8, new Label(I18n.t("import.preview", preview.size())), previewTable,
                new Label(I18n.t("import.mapping")), mappingScroll, modeRow, new HBox(16, emptyAsNull, trim), note);
        boolean[] fixed = new boolean[1];
        if (kindOf(file).equals("csv")) {
            Button width = new Button(I18n.t("import.fixed"));
            width.setOnAction(e -> {
                fixed[0] = true;
                dialog.setResult(ButtonType.CANCEL);
                dialog.close();
            });
            content.getChildren().add(1, width);
        }
        content.setPrefWidth(720);
        List<String> repeated = repeatedNames(header);
        if (!repeated.isEmpty()) {
            Label ambiguous = new Label(I18n.t("import.repeated", String.join(", ", repeated)));
            ambiguous.setWrapText(true);
            content.getChildren().addFirst(ambiguous);
        }
        dialog.getDialogPane().setContent(content);
        boolean readOnly = profile.readOnly() || deer.client.core.ReadOnlyMode.isOn();
        dialog.getDialogPane().lookupButton(importButton).setDisable(readOnly);
        javafx.event.EventHandler<javafx.event.ActionEvent> check = e -> {
            // Una colonna del file va in una sola colonna della tabella: l'altra resterebbe vuota senza dirlo.
            java.util.Set<Integer> used = new java.util.HashSet<>();
            combos.stream().map(ComboBox::getValue).filter(c -> c != null && c.index() >= 0 && !used.add(c.index()))
                    .findFirst().ifPresent(c -> {
                        e.consume();
                        Fx.error(dialog.getTitle(), I18n.t("import.usedTwice", c.label()));
                    });
        };
        dialog.getDialogPane().lookupButton(importButton).addEventFilter(javafx.event.ActionEvent.ACTION, check);
        dialog.getDialogPane().lookupButton(trialButton).addEventFilter(javafx.event.ActionEvent.ACTION, check);
        ButtonType answer = dialog.showAndWait().orElse(ButtonType.CANCEL);
        if (fixed[0]) {
            FixedWidthDialog.show(app, table, source).ifPresent(chosen -> preview(app, profile, table, chosen));
            return;
        }
        if (answer != importButton && answer != trialButton) {
            return;
        }
        CsvImportPlan plan = proposed;
        for (int t = 0; t < targets.size(); t++) {
            FileColumn chosen = combos.get(t).getValue();
            plan = plan.withSource(t, chosen == null ? -1 : chosen.index());
        }
        if (plan.mappedTargets().isEmpty()) {
            Fx.error(I18n.t("import.title", table.qualifiedName()), I18n.t("import.noMapping"));
            return;
        }
        List<ImportType> types = info.columns().stream().map(c -> typeOf(c, plugin)).toList();
        ImportOptions options = new ImportOptions(emptyAsNull.isSelected(), trim.isSelected());
        ImportMode chosenMode = mode.getValue();
        List<String> chosenKey = checked(keys);
        // Per inserire la chiave non serve: se il file non la riempie, la prova non confronta.
        List<String> key = chosenMode == ImportMode.INSERT && !plan.mappedTargets().containsAll(chosenKey)
                ? List.of() : chosenKey;
        if (chosenMode != ImportMode.INSERT && key.isEmpty() || !plan.mappedTargets().containsAll(key)) {
            Fx.error(I18n.t("import.title", table.qualifiedName()), I18n.t("import.noKey"));
            return;
        }
        if (answer == importButton && chosenMode == ImportMode.INSERT) {
            run(app, profile, table, source, plan, types, options, false);
        } else {
            ImportTrial.run(app, profile, table, info, source, plan, types, options, chosenMode, key);
        }
    }

    private static List<String> checked(List<CheckMenuItem> items) {
        return items.stream().filter(CheckMenuItem::isSelected).map(CheckMenuItem::getText).toList();
    }

    /** Per ogni colonna della tabella abbinata, il nome della colonna del file. */
    private static java.util.Map<String, String> sources(List<String> targets, List<String> header,
            List<ComboBox<FileColumn>> combos) {
        java.util.Map<String, String> out = new java.util.LinkedHashMap<>();
        for (int t = 0; t < targets.size(); t++) {
            FileColumn c = combos.get(t).getValue();
            if (c != null && c.index() >= 0 && header.get(c.index()) != null) {
                out.put(targets.get(t), header.get(c.index()));
            }
        }
        return out;
    }

    private static void run(AppContext app, ConnectionProfile profile, MetaNode table, Source source,
            CsvImportPlan plan, List<ImportType> types, ImportOptions options, boolean confirmed) {
        read(app, table, source.file(), null, () -> openRows(app, source), reader -> insert(app, profile, table,
                source, plan, types, options, confirmed, reader));
    }

    /** Il lettore del file dopo l'intestazione. */
    static RecordReader openRows(AppContext app, Source source) throws IOException {
        RecordReader reader = source.open(app);
        try {
            reader.next();
            return reader;
        } catch (IOException | RuntimeException e) {
            closeQuietly(reader);
            throw e;
        }
    }

    private static void insert(AppContext app, ConnectionProfile profile, MetaNode table, Source source,
            CsvImportPlan plan, List<ImportType> types, ImportOptions options, boolean confirmed,
            RecordReader reader) {
        ConvertedRows rows = plan.convert(reader, types, options);
        List<ImportComparison.Rejected> rejected = new ArrayList<>();
        rows.onRejected(r -> {
            if (rejected.size() < ImportComparison.MAX_ROWS) {
                rejected.add(r);
            }
        });
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
        String title = I18n.t("import.title", table.qualifiedName());
        AtomicBoolean cancelled = new AtomicBoolean();
        BackgroundTasks.Task task = app.tasks().startWithCancellationRequest(title, () -> cancelled.set(true));
        CompletableFuture<InsertedRows> inserted = app.sessions().connect(profile)
                .thenCompose((DatabaseSession s) -> s.insertRows(table, rows.columns(), rows, 500, exec, null,
                        cancelled::get))
                .whenCompleteAsync((n, e) -> closeQuietly(reader), app.background());
        Fx.on(inserted, n -> {
            task.done("");
            // Prima dell'esito: la griglia aperta sulla tabella mostra già le righe nuove.
            deer.client.app.grid.TableChanges.changed(profile.id(), table);
            StringBuilder sb = new StringBuilder(I18n.t("import.done", n.inserted(), table.qualifiedName()));
            if (n.ignored() > 0) {
                sb.append("\n\n").append(I18n.t("import.ignored", n.ignored()));
            }
            if (!n.certain()) {
                sb.append("\n\n").append(I18n.t("import.uncertain"));
            }
            if (rows.rejectedRows() > 0) {
                sb.append("\n\n").append(I18n.t("import.rejected", rows.rejectedRows()));
                for (ConversionError err : rows.errors().stream().limit(10).toList()) {
                    sb.append("\n· ").append(I18n.t("import.errorLine", err.line(), err.column(), err.value(),
                            ExplanationTexts.text(err.reason())));
                }
            }
            if (rows.rejectedRows() > 0) {
                ImportFiles.offerRejected(app, title, sb.toString(), plan.header(), rejected);
            } else {
                Fx.info(title, sb.toString());
            }
        }, e -> {
            var reason = Explanation.find(e).map(Explanation::code).orElse(null);
            if (cancelled.get() && (reason == EngineProblem.IMPORT_CANCELLED
                    || reason == EngineProblem.CANCELLED_ROWS_KEPT)) {
                task.cancelled(Fx.message(e));
                if (reason == EngineProblem.CANCELLED_ROWS_KEPT) {
                    deer.client.app.grid.TableChanges.changed(profile.id(), table);
                    Fx.error(title, e);
                }
                return;
            }
            if (e instanceof ConfirmationRequiredException c && !confirmed) {
                if (cancelled.get()) {
                    task.cancelled("");
                    return;
                }
                // Non è un errore: con il sì dell'utente l'import ricomincia.
                task.done("");
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    run(app, profile, table, source, plan, types, options, true);
                }
                return;
            }
            task.failed(e);
            if (e instanceof deer.client.db.DatabaseException && reason != EngineProblem.ROWS_KEPT) {
                // Tutto annullato: si può ripetere una riga alla volta, mettendo da parte quelle rifiutate.
                if (Fx.confirm(title, Fx.message(e) + "\n\n" + I18n.t("import.skipFailed"))) {
                    read(app, table, source.file(), null, () -> openRows(app, source), again ->
                            insertOneByOne(app, profile, table, source, plan, types, options, confirmed, again));
                }
                return;
            }
            Fx.error(title, e);
        });
    }

    private static void insertOneByOne(AppContext app, ConnectionProfile profile, MetaNode table, Source source,
            CsvImportPlan plan, List<ImportType> types, ImportOptions options, boolean confirmed,
            RecordReader reader) {
        ConvertedRows rows = plan.convert(reader, types, options);
        List<ImportComparison.Rejected> rejected = new ArrayList<>();
        java.util.function.Consumer<ImportComparison.Rejected> keep = r -> {
            if (rejected.size() < ImportComparison.MAX_ROWS) {
                rejected.add(r);
            }
        };
        rows.onRejected(keep);
        ExecutionOptions exec = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(), confirmed);
        String title = I18n.t("import.title", table.qualifiedName());
        AtomicBoolean cancelled = new AtomicBoolean();
        BackgroundTasks.Task task = app.tasks().startWithCancellationRequest(title, () -> cancelled.set(true));
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.insertRowsSkippingFailures(table, rows.columns(),
                rows, exec, cancelled::get, detail -> keep.accept(new ImportComparison.Rejected(rows.line(),
                        rows.fields(), Explanation.of(EngineProblem.IMPORT_ROW, rows.line(), detail)))))
                .whenCompleteAsync((n, e) -> closeQuietly(reader), app.background()), n -> {
            task.done("");
            deer.client.app.grid.TableChanges.changed(profile.id(), table);
            String message = I18n.t("import.done", n.inserted(), table.qualifiedName());
            if (rejected.isEmpty()) {
                Fx.info(title, message);
            } else {
                ImportFiles.offerRejected(app, title, message + "\n\n" + I18n.t("import.rejected", rejected.size()),
                        plan.header(), rejected);
            }
        }, e -> {
            task.failed(e);
            Fx.error(title, e);
        });
    }

    /** Il tipo in cui convertire il testo del file, secondo la colonna di destinazione. */
    public static ImportType typeOf(ColumnDef c, DatabasePlugin plugin) {
        return switch (c.jdbcType()) {
            case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT -> ImportType.INTEGER;
            case Types.DECIMAL, Types.NUMERIC, Types.REAL, Types.FLOAT, Types.DOUBLE -> ImportType.DECIMAL;
            case Types.BOOLEAN, Types.BIT -> ImportType.BOOLEAN;
            case Types.DATE -> plugin.storesTemporalAsText() ? ImportType.TEXT : ImportType.DATE;
            case Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> plugin.storesTemporalAsText() ? ImportType.TEXT
                    : ImportType.TIMESTAMP;
            // «_elemento» è il nome che PostgreSQL dà ai suoi array; altrove le graffe servono se le leggiamo noi.
            case Types.ARRAY -> postgresArray(c.typeName()) || plugin.arrayBinding(c) != ArrayBinding.TEXT
                    ? ImportType.ARRAY : ImportType.TEXT;
            default -> ImportType.TEXT;
        };
    }

    /** Fuori dallo schema corrente il nome ha davanti lo schema, tra virgolette: {@code "altro"."_umore"}. */
    private static boolean postgresArray(String type) {
        if (type == null) {
            return false;
        }
        int dot = type.lastIndexOf("\".\"");
        String name = dot < 0 ? type : type.substring(dot + 2);
        return name.startsWith("_") || name.startsWith("\"_");
    }

    private static Label bold(String text) {
        Label l = new Label(text);
        l.setStyle("-fx-font-weight: bold;");
        return l;
    }

    private static String delimiterName(char d) {
        return switch (d) {
            case '\t' -> "TAB";
            case ' ' -> I18n.t("import.space");
            default -> String.valueOf(d);
        };
    }

    /** Il separatore che indica un file che non è CSV. */
    private static final char NOT_CSV = '\0';

    /** Il tipo di file secondo l'estensione: «xlsx», «json», «xml», «parquet» o «csv». */
    static String kindOf(Path file) {
        String name = file.getFileName().toString().toLowerCase(java.util.Locale.ROOT);
        return name.endsWith(".xlsx") ? "xlsx" : name.endsWith(".json") ? "json" : name.endsWith(".xml") ? "xml"
                : name.endsWith(".parquet") ? "parquet" : "csv";
    }

    private static String formatName(Path file) {
        return switch (kindOf(file)) {
            case "xlsx" -> "Excel (XLSX)";
            case "xml" -> "XML";
            case "parquet" -> "Apache Parquet";
            default -> "JSON";
        };
    }

    /**
     * Quale elemento XML fa da riga: il più ripetuto, o quello che sceglie
     * l'utente se ce n'è più d'uno.
     */
    private static Optional<String> chooseXmlRow(List<XmlRecordReader.Candidate> candidates, MetaNode table) {
        if (candidates.isEmpty()) {
            Fx.error(I18n.t("import.title", table.qualifiedName()), I18n.t("import.empty"));
            return Optional.empty();
        }
        if (candidates.size() == 1) {
            return Optional.of(candidates.getFirst().name());
        }
        List<String> labels = candidates.stream().map(c -> I18n.t("import.xmlCandidate", c.name(), c.count()))
                .toList();
        ChoiceDialog<String> choice = new ChoiceDialog<>(labels.getFirst(), labels);
        choice.initOwner(Fx.owner());
        choice.setTitle(I18n.t("import.title", table.qualifiedName()));
        choice.setHeaderText(I18n.t("import.xmlRow"));
        return choice.showAndWait().map(l -> candidates.get(labels.indexOf(l)).name());
    }

    /** Con quale codifica leggere un CSV che non è in UTF-8: accanto a ognuna c'è un pezzo del file letto così. */
    private static Optional<Charset> chooseEncoding(List<CsvEncoding> encodings, MetaNode table, Path file) {
        List<String> labels = encodings.stream().map(e -> e.charset().displayName() + " · " + e.sample()).toList();
        ChoiceDialog<String> choice = new ChoiceDialog<>(labels.getFirst(), labels);
        choice.initOwner(Fx.owner());
        choice.setTitle(I18n.t("import.title", table.qualifiedName()));
        choice.setHeaderText(I18n.t("import.encoding", file.getFileName()));
        return choice.showAndWait().map(l -> encodings.get(labels.indexOf(l)).charset());
    }

    /**
     * Apre il lettore adatto all'estensione del file.
     *
     * @param charset la codifica di un CSV senza BOM; {@code null} per UTF-8
     */
    static RecordReader open(AppContext app, Path file, Character delimiter, String xmlRow, Charset charset)
            throws IOException {
        return switch (kindOf(file)) {
            case "xlsx" -> XlsxReader.open(file);
            case "json" -> JsonRecordReader.open(file);
            case "xml" -> xmlRow == null ? XmlRecordReader.open(file) : XmlRecordReader.open(file, xmlRow);
            case "parquet" -> EngineFileReader.open(app, file, DataFileEngine.Format.PARQUET);
            default -> CsvReader.open(file, charset == null ? StandardCharsets.UTF_8 : charset, delimiter);
        };
    }

    /**
     * Un file letto dal motore locale (Parquet), con un database d'appoggio
     * temporaneo che si toglie alla chiusura.
     */
    static final class EngineFileReader implements RecordReader {
        private final Connection connection;
        private final JdbcRecordReader reader;
        private final Path staging;

        private EngineFileReader(Connection connection, JdbcRecordReader reader, Path staging) {
            this.connection = connection;
            this.reader = reader;
            this.staging = staging;
        }

        static EngineFileReader open(AppContext app, Path file, DataFileEngine.Format format) throws IOException {
            LocalEngine.Engine engine = LocalEngine.find(app).orElseThrow(() -> new IOException(
                    LocalEngine.unavailable(app).orElse("")));
            Path staging = LocalEngine.temporaryDatabase(app);
            Connection c = null;
            try {
                c = LocalEngine.open(app, engine, LocalEngine.profile(engine, "import", "import", staging));
                return new EngineFileReader(c, new JdbcRecordReader(c.createStatement(), "SELECT * FROM "
                        + engine.files().scan(file.toAbsolutePath(), format)), staging);
            } catch (SQLException | deer.client.db.DatabaseException e) {
                if (c != null) {
                    try {
                        c.close();
                    } catch (SQLException ignored) {
                        // L'errore vero è quello della lettura.
                    }
                }
                LocalEngine.deleteQuietly(staging);
                throw new IOException(Fx.message(e), e);
            }
        }

        @Override
        public List<String> next() throws IOException {
            return reader.next();
        }

        @Override
        public long lineNumber() {
            return reader.lineNumber();
        }

        @Override
        public void close() throws IOException {
            try {
                reader.close();
                connection.close();
            } catch (SQLException e) {
                throw new IOException(Fx.message(e), e);
            } finally {
                LocalEngine.deleteQuietly(staging);
            }
        }
    }

    static void closeQuietly(RecordReader reader) {
        try {
            reader.close();
        } catch (IOException ignored) {
            // Il file era solo in lettura.
        }
    }
}
