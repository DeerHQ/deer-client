package deer.client.app.anonymize;

import deer.client.analysis.anonymize.AnonymizedCopy;
import deer.client.analysis.anonymize.AnonymizedFile;
import deer.client.analysis.anonymize.Anonymizer;
import deer.client.analysis.anonymize.KeySource;
import deer.client.analysis.anonymize.MaskPlan;
import deer.client.analysis.anonymize.MaskStrategy;
import deer.client.analysis.anonymize.Subset;
import deer.client.analysis.anonymize.SubsetExtractor;
import deer.client.analysis.anonymize.SubsetPlan;
import deer.client.analysis.anonymize.SubsetSpec;
import deer.client.analysis.anonymize.TableId;
import deer.client.app.AppContext;
import deer.client.app.DriverReady;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.privacy.Masking;
import deer.client.app.shell.FileDialogs;
import deer.client.app.tools.AdminGuard;
import deer.client.app.transfer.ChangedValues;
import deer.client.app.transfer.LocalEngine;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.core.Environment;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.engine.ConfirmationRequiredException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.stream.Collectors;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.Spinner;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.TitledPane;
import javafx.scene.control.ToggleGroup;
import javafx.scene.control.cell.ComboBoxTableCell;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * «Copia anonimizzata…»: da una tabella e un filtro, un sottoinsieme
 * coerente (chiavi esterne vere e virtuali, tabelle puntate sempre, figlie se
 * si vuole) copiato in un'altra connessione o in un file locale, con le colonne sensibili sostituite da valori
 * finti nello stesso formato (ADR 0023).
 *
 * <p>Tre tempi: l'anteprima legge l'origine (solo {@code SELECT}) e mostra
 * tabelle, righe e colonne mascherate; la copia guarda la destinazione e
 * mostra il SQL che eseguirà; si scrive solo dopo la conferma. Una colonna
 * sensibile arriva in chiaro solo se l'utente lo sceglie per quella colonna.
 */
public final class AnonymizeDialog {
    /** Le etichette delle strategie: {@code anonymize.strategy.EMAIL} e le altre. */
    private static final String STRATEGY_PREFIX = "anonymize.strategy.";
    /** La data nel nome proposto per il file. */
    private static final DateTimeFormatter STAMP = DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss");
    private final AppContext app;
    private final ConnectionProfile source;
    private final TableId start;
    Stage stage;

    final TextField filter = new TextField();
    final Spinner<Integer> startLimit = new Spinner<>(0, 10_000_000, 1000, 100);
    final CheckBox children = new CheckBox(I18n.t("anonymize.children"));
    final Spinner<Integer> depth = new Spinner<>(1, 5, 1);
    final Spinner<Integer> childLimit = new Spinner<>(0, 10_000_000, 1000, 100);
    final Spinner<Integer> maxRows = new Spinner<>(1, 10_000_000, SubsetSpec.DEFAULT_MAX_ROWS, 1000);
    final Button previewButton = new Button(I18n.t("anonymize.preview"));
    final Button copyButton = new Button(I18n.t("anonymize.copy"));
    final Button stopButton = new Button(I18n.t("anonymize.stop"));
    final Label status = new Label();
    final TableView<TableRow> tables = new TableView<>();
    final TableView<ColumnRow> columns = new TableView<>();
    final RadioButton toConnection = new RadioButton(I18n.t("anonymize.target.connection"));
    final RadioButton toFile = new RadioButton(I18n.t("anonymize.target.file"));
    private final SimpleBooleanProperty browsing = new SimpleBooleanProperty();
    final ComboBox<ConnectionProfile> targets = new ComboBox<>();
    final TextField schema = new TextField();
    final ComboBox<DatabasePlugin> formats = new ComboBox<>();
    final TextField path = new TextField();
    final TextArea report = new TextArea();

    private Subset subset;
    private MaskPlan masks;
    private volatile SubsetExtractor extractor;
    private volatile AnonymizedCopy copy;

    /** Una riga della tabella delle tabelle. */
    record TableRow(TableId id, int rows, String role, String masked) {}

    /** Una riga della tabella delle colonne, con la scelta dell'utente. */
    static final class ColumnRow {
        final MaskPlan.ColumnId id;
        final boolean sensitive;
        final int jdbcType;
        MaskStrategy choice;
        String effective = "";

        ColumnRow(MaskPlan.ColumnId id, boolean sensitive, int jdbcType, MaskStrategy choice) {
            this.id = id;
            this.sensitive = sensitive;
            this.jdbcType = jdbcType;
            this.choice = choice;
        }
    }

    private AnonymizeDialog(AppContext app, ConnectionProfile source, MetaNode table) {
        this.app = app;
        this.source = source;
        this.start = TableId.of(table);
    }

    /**
     * Apre la finestra su una tabella.
     *
     * @return la finestra, per chi la guida da codice
     */
    public static AnonymizeDialog show(AppContext app, ConnectionProfile source, MetaNode table) {
        AnonymizeDialog d = new AnonymizeDialog(app, source, table);
        BorderPane root = d.build();
        d.stage = new Stage();
        root.getStyleClass().add("tool-window");
        Scene scene = new Scene(root, 1180, 820);
        if (Fx.mainWindow() != null && Fx.mainWindow().getScene() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            d.stage.initOwner(Fx.mainWindow());
        }
        d.stage.setScene(scene);
        d.stage.setTitle(I18n.t("anonymize.title", d.start.qualifiedName()));
        d.stage.setOnHidden(e -> d.stop());
        d.stage.show();
        return d;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    // ------------------------------------------------------------- costruzione

    private BorderPane build() {
        Label intro = new Label(I18n.t("anonymize.header", source.name(), start.qualifiedName()));
        intro.setWrapText(true);
        intro.setMinHeight(Region.USE_PREF_SIZE);
        filter.setPromptText(I18n.t("anonymize.filterPrompt"));
        A11y.name(filter, I18n.t("anonymize.filter"));
        for (Spinner<Integer> s : List.of(startLimit, depth, childLimit, maxRows)) {
            s.setEditable(true);
            s.setPrefWidth(120);
        }
        A11y.name(startLimit, I18n.t("anonymize.startLimit"));
        A11y.name(depth, I18n.t("anonymize.depth"));
        A11y.name(childLimit, I18n.t("anonymize.childLimit"));
        A11y.name(maxRows, I18n.t("anonymize.maxRows"));
        depth.disableProperty().bind(children.selectedProperty().not());
        childLimit.disableProperty().bind(children.selectedProperty().not());
        GridPane spec = new GridPane();
        spec.setHgap(10);
        spec.setVgap(6);
        spec.addRow(0, new Label(I18n.t("anonymize.filter")), filter, new Label(I18n.t("anonymize.startLimit")),
                startLimit);
        spec.addRow(1, children, new HBox(8, new Label(I18n.t("anonymize.depth")), depth),
                new Label(I18n.t("anonymize.childLimit")), childLimit);
        spec.addRow(2, new Label(I18n.t("anonymize.maxRows")), maxRows);
        GridPane.setHgrow(filter, Priority.ALWAYS);
        previewButton.setOnAction(e -> preview());
        previewButton.setDefaultButton(true);
        HBox previewBar = new HBox(8, previewButton, status);
        previewBar.setAlignment(Pos.CENTER_LEFT);
        status.setWrapText(true);
        status.getStyleClass().add("tool-status");

        buildTables();
        buildColumns();
        SplitPane split = new SplitPane(titled(I18n.t("anonymize.tables"), tables),
                titled(I18n.t("anonymize.columns"), columns));
        split.setDividerPositions(0.45);
        split.setPrefHeight(320);

        Node targetBox = buildTarget();
        copyButton.setDisable(true);
        copyButton.setMinWidth(Region.USE_PREF_SIZE);
        previewButton.setMinWidth(Region.USE_PREF_SIZE);
        copyButton.getStyleClass().add("accent");
        copyButton.setOnAction(e -> askAndCopy());
        stopButton.setDisable(true);
        stopButton.setOnAction(e -> stop());
        HBox actions = new HBox(8, copyButton, stopButton);
        actions.setAlignment(Pos.CENTER_LEFT);
        report.setEditable(false);
        report.setWrapText(true);
        report.setPrefRowCount(8);
        A11y.name(report, I18n.t("anonymize.report"));
        VBox box = new VBox(8, intro, spec, previewBar, split, targetBox, actions, new Label(I18n.t(
                "anonymize.report")), report);
        VBox.setVgrow(split, Priority.ALWAYS);
        VBox.setVgrow(report, Priority.SOMETIMES);
        BorderPane root = new BorderPane(box);
        root.setPadding(new Insets(10));
        return root;
    }

    private static TitledPane titled(String title, javafx.scene.Node content) {
        TitledPane p = new TitledPane(title, content);
        p.setCollapsible(false);
        p.setMaxHeight(Double.MAX_VALUE);
        return p;
    }

    private void buildTables() {
        TableColumn<TableRow, String> name = new TableColumn<>(I18n.t("anonymize.col.table"));
        name.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().id().qualifiedName()));
        name.setPrefWidth(150);
        TableColumn<TableRow, Number> rows = new TableColumn<>(I18n.t("anonymize.col.rows"));
        rows.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue().rows()));
        rows.setPrefWidth(70);
        TableColumn<TableRow, String> role = new TableColumn<>(I18n.t("anonymize.col.role"));
        role.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().role()));
        role.setPrefWidth(110);
        TableColumn<TableRow, String> masked = new TableColumn<>(I18n.t("anonymize.col.masked"));
        masked.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().masked()));
        masked.setPrefWidth(220);
        tables.getColumns().setAll(List.of(name, rows, role, masked));
        deer.client.app.ui.TableHeaders.keepWhole(tables);
        tables.setPlaceholder(new Label(I18n.t("anonymize.noPreview")));
        A11y.name(tables, I18n.t("anonymize.tables"));
    }

    private void buildColumns() {
        TableColumn<ColumnRow, String> name = new TableColumn<>(I18n.t("anonymize.col.column"));
        name.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().id.toString()));
        name.setPrefWidth(190);
        TableColumn<ColumnRow, String> sens = new TableColumn<>(I18n.t("anonymize.col.sensitive"));
        sens.setCellValueFactory(c -> new ReadOnlyStringWrapper(I18n.t(c.getValue().sensitive ? "props.yes"
                : "props.no")));
        sens.setPrefWidth(70);
        TableColumn<ColumnRow, MaskStrategy> choice = new TableColumn<>(I18n.t("anonymize.col.strategy"));
        choice.setCellValueFactory(c -> new ReadOnlyObjectWrapper<>(c.getValue().choice));
        choice.setCellFactory(c -> new ComboBoxTableCell<>(new StringConverter<>() {
            @Override
            public String toString(MaskStrategy s) {
                return s == null ? "" : strategyLabel(s, true);
            }

            @Override
            public MaskStrategy fromString(String s) {
                return null;
            }
        }, MaskStrategy.values()) {
            @Override
            public void updateItem(MaskStrategy item, boolean empty) {
                super.updateItem(item, empty);
                // «In chiaro» si dice così solo per una colonna sensibile; per le altre è «com'è».
                ColumnRow row = getTableRow() == null ? null : getTableRow().getItem();
                if (!empty && item != null && row != null && !isEditing()) {
                    setText(strategyLabel(item, row.sensitive));
                }
            }
        });
        choice.setOnEditCommit(e -> {
            if (e.getNewValue() != null) {
                choose(e.getRowValue(), e.getNewValue());
            }
        });
        choice.setPrefWidth(200);
        TableColumn<ColumnRow, String> effective = new TableColumn<>(I18n.t("anonymize.col.effective"));
        effective.setCellValueFactory(c -> new ReadOnlyStringWrapper(c.getValue().effective));
        effective.setPrefWidth(220);
        columns.getColumns().setAll(List.of(name, sens, choice, effective));
        deer.client.app.ui.TableHeaders.keepWhole(columns);
        columns.setEditable(true);
        columns.setPlaceholder(new Label(I18n.t("anonymize.noPreview")));
        A11y.name(columns, I18n.t("anonymize.columns"));
    }

    private Node buildTarget() {
        ToggleGroup group = new ToggleGroup();
        toConnection.setToggleGroup(group);
        toFile.setToggleGroup(group);
        List<ConnectionProfile> writable = app.connections().all().stream().filter(this::writable).toList();
        targets.setItems(FXCollections.observableArrayList(writable));
        targets.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConnectionProfile p) {
                return p == null ? "" : p.name() + " · " + p.environment();
            }

            @Override
            public ConnectionProfile fromString(String s) {
                return null;
            }
        });
        A11y.name(targets, I18n.t("anonymize.target.connection"));
        A11y.name(schema, I18n.t("anonymize.target.schema"));
        schema.setPromptText(I18n.t("tools.copy.schemaHint"));
        List<DatabasePlugin> files = app.plugins().all().stream().filter(DatabasePlugin::fileBased)
                .filter(p -> p.unavailableHere().isEmpty()).toList();
        formats.setItems(FXCollections.observableArrayList(files));
        formats.setConverter(new StringConverter<>() {
            @Override
            public String toString(DatabasePlugin p) {
                return p == null ? "" : p.displayName();
            }

            @Override
            public DatabasePlugin fromString(String s) {
                return null;
            }
        });
        // Il formato dell'origine, se è un database su file; altrimenti il primo con il driver pronto.
        files.stream().filter(p -> p.id().equals(source.driverId())).findFirst()
                .ifPresentOrElse(formats::setValue, () -> firstReady(files));
        A11y.name(formats, I18n.t("anonymize.target.format"));
        A11y.name(path, I18n.t("anonymize.target.path"));
        path.setText(defaultFile().toString());
        Button browse = new Button(I18n.t("anonymize.target.browse"));
        browse.setOnAction(e -> browse());
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(6);
        grid.addRow(0, toConnection, targets, new Label(I18n.t("anonymize.target.schema")), schema);
        grid.addRow(1, toFile, formats, new Label(I18n.t("anonymize.target.path")), path, browse);
        GridPane.setHgrow(path, Priority.ALWAYS);
        targets.disableProperty().bind(toConnection.selectedProperty().not());
        schema.disableProperty().bind(toConnection.selectedProperty().not());
        formats.disableProperty().bind(toFile.selectedProperty().not());
        path.disableProperty().bind(toFile.selectedProperty().not());
        browse.disableProperty().bind(toFile.selectedProperty().not().or(browsing));
        if (writable.isEmpty()) {
            toConnection.setDisable(true);
            toFile.setSelected(true);
        } else {
            targets.setValue(writable.getFirst());
            toConnection.setSelected(true);
        }
        if (files.isEmpty()) {
            toFile.setDisable(true);
        }
        if (AdminGuard.exportForbidden()) {
            AdminGuard.block(toFile, true);
        }
        VBox box = new VBox(6, grid);
        if (writable.isEmpty()) {
            Label none = new Label(I18n.t("anonymize.noTargets"));
            none.getStyleClass().add("muted");
            box.getChildren().add(none);
        }
        return titled(I18n.t("anonymize.target"), box);
    }

    /** Una connessione in cui si può scrivere: non l'origine, non in sola lettura (profilo o policy). */
    private boolean writable(ConnectionProfile p) {
        return !p.id().equals(source.id()) && !p.readOnly() && !app.policy().readOnly(p.environment());
    }

    /** Sceglie il primo formato con il driver pronto: si cerca sul disco, fuori dal thread JavaFX. */
    private void firstReady(List<DatabasePlugin> files) {
        if (files.isEmpty()) {
            return;
        }
        formats.setValue(files.getFirst());
        AppContext context = app;
        Fx.onWhileAlive(context.inBackground(() -> files.stream()
                .filter(p -> context.drivers().isReady(p.driverSource())).findFirst()), this, (dialog, ready) -> {
                    // Se intanto l'utente ne ha scelto uno, resta il suo.
                    if (dialog.formats.getValue() == files.getFirst()) {
                        ready.ifPresent(dialog.formats::setValue);
                    }
                }, (dialog, e) -> { });
    }

    private Path defaultFile() {
        String base = start.name().replaceAll("[^A-Za-z0-9_-]", "_");
        return app.platform().directories().data().resolve("copie-anonime").resolve(base + "-"
                + STAMP.format(LocalDateTime.now()) + ".db");
    }

    private void browse() {
        String requested = path.getText();
        Path current = requested.isBlank() ? defaultFile() : Path.of(requested);
        browsing.set(true);
        FileDialogs.withInitialFolder(current.getParent(), this, (dialog, folder) -> {
            try {
                if (!dialog.stage.isShowing() || !dialog.toFile.isSelected()
                        || !requested.equals(dialog.path.getText())) {
                    return;
                }
                FileChooser chooser = new FileChooser();
                chooser.setTitle(I18n.t("anonymize.target.path"));
                chooser.setInitialDirectory(folder);
                chooser.setInitialFileName(current.getFileName().toString());
                var file = FileDialogs.save(FileDialogs.Kind.OTHER, chooser, dialog.stage);
                if (file != null) {
                    dialog.path.setText(file.getAbsolutePath());
                }
            } finally {
                dialog.browsing.set(false);
            }
        });
    }

    // ------------------------------------------------------------- anteprima

    private SubsetSpec spec() {
        return new SubsetSpec(start, filter.getText(), startLimit.getValue(), children.isSelected(),
                depth.getValue(), childLimit.getValue(), maxRows.getValue());
    }

    /** Legge il sottoinsieme dall'origine e mostra tabelle, righe e colonne mascherate. */
    void preview() {
        SubsetSpec spec = spec();
        previewButton.setDisable(true);
        copyButton.setDisable(true);
        stopButton.setDisable(false);
        status.setText(I18n.t("anonymize.reading"));
        // Le chiavi virtuali si leggono fuori dal thread JavaFX, senza tenere una finestra chiusa.
        Fx.onWhileAlive(deer.client.app.objects.VirtualKeyFiles.loading(app.writes(),
                app.platform().directories().data()), this,
                (dialog, keys) -> dialog.read(spec, keys.keys(dialog.source.id())), AnonymizeDialog::previewFailed);
    }

    private void previewFailed(Throwable e) {
        previewButton.setDisable(false);
        stopButton.setDisable(true);
        status.setText("✗ " + Fx.message(e));
    }

    private void read(SubsetSpec spec, List<deer.client.analysis.keys.VirtualKey> keys) {
        CompletableFuture<Subset> read = app.sessions().connect(source).thenCompose(s -> CompletableFuture
                .supplyAsync(() -> {
                    try {
                        SubsetPlan plan = SubsetPlan.build(KeySource.of(s, keys), spec);
                        SubsetExtractor x = new SubsetExtractor(s.plugin(), plan);
                        x.checkFilter();
                        extractor = x;
                        return x;
                    } catch (DatabaseException e) {
                        throw new CompletionException(e);
                    }
                }, app.background()).thenCompose(x -> x.extract(s)));
        Fx.on(read, this::showSubset, this::previewFailed);
    }

    private void showSubset(Subset s) {
        subset = s;
        extractor = null;
        List<ColumnRow> rows = new ArrayList<>();
        for (var e : s.plan().tables().entrySet()) {
            for (var c : e.getValue().columns()) {
                boolean sens = sensitive(e.getKey(), c.name());
                rows.add(new ColumnRow(new MaskPlan.ColumnId(e.getKey(), c.name()), sens, c.jdbcType(),
                        sens ? MaskStrategy.guess(c.name(), c.jdbcType()) : MaskStrategy.CLEAR));
            }
        }
        // Prima le colonne sensibili: sono quelle da guardare.
        rows.sort((a, b) -> Boolean.compare(b.sensitive, a.sensitive));
        columns.getItems().setAll(rows);
        remask();
        previewButton.setDisable(false);
        stopButton.setDisable(true);
        copyButton.setDisable(false);
        showTotals();
    }

    /** Le tabelle, le righe e le colonne mascherate con le scelte di adesso. */
    private void showTotals() {
        status.setText(I18n.t("anonymize.previewDone", subset.rows().size(), subset.total(), masks.masked().size()));
    }

    /** La scelta per una colonna: cambia l'anteprima e i suoi totali, non lo stato di una copia in corso. */
    void choose(ColumnRow row, MaskStrategy choice) {
        row.choice = choice;
        remask();
        if (subset != null && !copyButton.isDisabled()) {
            showTotals();
        }
    }

    /**
     * Vero se la colonna è sensibile: per le regole di mascheramento della
     * connessione ({@link Masking}), per i nomi che fanno pensare a un dato
     * personale ({@link Masking#SENSITIVE_PATTERNS}), o perché è un nome di
     * persona.
     */
    boolean sensitive(TableId table, String column) {
        String t = table.qualifiedName();
        if (Masking.isSensitive(source, t, column)) {
            return true;
        }
        for (String p : Masking.SENSITIVE_PATTERNS) {
            if (Masking.matches(p, t, column)) {
                return true;
            }
        }
        MaskStrategy s = MaskStrategy.guess(column, java.sql.Types.VARCHAR);
        return s == MaskStrategy.FIRST_NAME || s == MaskStrategy.LAST_NAME || s == MaskStrategy.FULL_NAME;
    }

    /** Ricalcola le decisioni dopo una scelta e aggiorna le tabelle. */
    private void remask() {
        if (subset == null) {
            return;
        }
        Map<MaskPlan.ColumnId, MaskStrategy> choices = new LinkedHashMap<>();
        for (ColumnRow r : columns.getItems()) {
            choices.put(r.id, r.choice);
        }
        masks = MaskPlan.build(subset.plan(), (t, c) -> sensitive(t, c), choices);
        for (ColumnRow r : columns.getItems()) {
            MaskPlan.Decision d = masks.decision(r.id.table(), r.id.column());
            String label = strategyLabel(d.strategy(), r.sensitive);
            r.effective = d.linked() ? I18n.t("anonymize.linked", label) : label;
        }
        columns.refresh();
        List<TableRow> out = new ArrayList<>();
        SubsetPlan plan = subset.plan();
        for (var e : subset.rows().entrySet()) {
            TableId t = e.getKey();
            int d = plan.depth(t);
            String role = t.equals(start) ? I18n.t("anonymize.role.start") : d < 0 ? I18n.t("anonymize.role.parent")
                    : I18n.t("anonymize.role.child", d);
            String masked = masks.masked().stream().filter(x -> x.column().table().equals(t))
                    .map(x -> x.column().column()).collect(Collectors.joining(", "));
            out.add(new TableRow(t, e.getValue().size(), role, masked));
        }
        tables.getItems().setAll(out);
    }

    static String strategyLabel(MaskStrategy s, boolean sensitive) {
        return s == MaskStrategy.CLEAR && sensitive ? I18n.t("anonymize.strategy.CLEAR.sensitive")
                : I18n.t(STRATEGY_PREFIX + s.name());
    }

    // ------------------------------------------------------------- copia

    /** La destinazione aperta e guardata. */
    private record Prepared(ConnectionProfile profile, DatabaseSession session, List<AnonymizedCopy.Step> steps) {}

    /**
     * Dove si scrive.
     *
     * @param local il file locale, o {@code null} se si scrive in una connessione
     */
    private record Target(ConnectionProfile profile, AnonymizedFile local) {
        /** Il nome da mostrare. */
        String where() {
            return local == null ? profile.name() : local.file().toString();
        }
    }

    /**
     * Che cosa si farà nella destinazione, da confermare.
     *
     * @param session la destinazione aperta, o {@code null} per un file: si apre dopo la conferma
     */
    private record Asked(DatabaseSession session, AnonymizedFile.Plan plan) {}

    /** Controlla la destinazione, apre la sessione, mostra che cosa si farà e, se confermato, scrive. */
    void askAndCopy() {
        if (subset == null) {
            return;
        }
        copyButton.setDisable(true);
        previewButton.setDisable(true);
        Fx.on(target(), target -> target.ifPresentOrElse(this::askAndCopy, () -> {
            copyButton.setDisable(false);
            previewButton.setDisable(false);
        }), e -> {
            copyButton.setDisable(false);
            previewButton.setDisable(false);
            status.setText("✗ " + Fx.message(e));
        });
    }

    private void askAndCopy(Target t) {
        status.setText(I18n.t("anonymize.checking"));
        String catalog = null;
        String schemaName = t.local() != null || schema.getText().isBlank() ? null : schema.getText().strip();
        AnonymizedCopy job = new AnonymizedCopy(subset, masks);
        Fx.on(look(t, job, catalog, schemaName), asked -> {
            if (!confirm(t, asked.plan(), job)) {
                copyButton.setDisable(false);
                previewButton.setDisable(false);
                status.setText(I18n.t("anonymize.notConfirmed"));
                return;
            }
            if (t.local() != null) {
                Fx.on(CompletableFuture.supplyAsync(() -> {
                    try {
                        return openLocal(t.local(), job);
                    } catch (DatabaseException | java.io.IOException e) {
                        throw new CompletionException(e);
                    }
                }, app.background()), p -> write(t, p.session(), job, p.steps(), false), this::failed);
            } else {
                write(t, asked.session(), job, asked.plan().steps(), false);
            }
        }, e -> {
            copyButton.setDisable(false);
            previewButton.setDisable(false);
            status.setText("✗ " + Fx.message(e));
        });
    }

    /** La destinazione scelta; vuoto se non va bene, e il motivo l'utente l'ha già visto. */
    private CompletableFuture<Optional<Target>> target() {
        String title = I18n.t("anonymize.title", start.qualifiedName());
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(source)) {
            return CompletableFuture.completedFuture(Optional.empty());
        }
        if (toFile.isSelected()) {
            if (AdminGuard.refuseExport()) {
                return CompletableFuture.completedFuture(Optional.empty());
            }
            DatabasePlugin plugin = formats.getValue();
            if (plugin == null || path.getText().isBlank()) {
                Fx.error(title, I18n.t("anonymize.noFile"));
                return CompletableFuture.completedFuture(Optional.empty());
            }
            Path file = plugin.databaseFile(Path.of(path.getText().strip()).toAbsolutePath());
            String id = "anonima-" + UUID.randomUUID();
            String name = file.getFileName().toString();
            Optional<LocalEngine.Engine> engine = LocalEngine.find(app).filter(e -> e.plugin().id().equals(
                    plugin.id()));
            ConnectionProfile p = engine.isPresent() ? LocalEngine.profile(engine.get(), id, name, file)
                    : new ConnectionProfile(id, name, plugin.id(), "", 0, file.toString(), "", "", Map.of(),
                            Environment.DEV, "", false, true, false);
            return DriverReady.ensure(app, plugin, plugin.driverSource()).thenApply(ready -> ready
                    ? Optional.of(new Target(p, new AnonymizedFile(p, file))) : Optional.empty());
        }
        ConnectionProfile p = targets.getValue();
        if (p == null) {
            Fx.error(title, I18n.t("anonymize.noTargets"));
            return CompletableFuture.completedFuture(Optional.empty());
        }
        if (p.id().equals(source.id())) {
            Fx.error(title, I18n.t("anonymize.sameAsSource"));
            return CompletableFuture.completedFuture(Optional.empty());
        }
        if (!writable(p)) {
            Fx.error(title, I18n.t("anonymize.readOnlyTarget", p.name()));
            return CompletableFuture.completedFuture(Optional.empty());
        }
        return CompletableFuture.completedFuture(Optional.of(new Target(p, null)));
    }

    /** Guarda la destinazione, fuori dal thread JavaFX; un file che non c'è non si crea. */
    private CompletableFuture<Asked> look(Target t, AnonymizedCopy job, String catalog, String schemaName) {
        if (t.local() != null) {
            return CompletableFuture.supplyAsync(() -> {
                try {
                    return new Asked(null, t.local().plan(app.connectionFactory(), job));
                } catch (DatabaseException | java.io.IOException e) {
                    throw new CompletionException(e);
                }
            }, app.background());
        }
        return app.sessions().connect(t.profile()).thenApplyAsync(s -> {
            try {
                return new Asked(s, new AnonymizedFile.Plan(s.plugin(), job.prepare(s, catalog, schemaName), false));
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        }, app.background());
    }

    /** Apre il file confermato, lo crea se manca, e guarda di nuovo che cosa c'è da scrivere. */
    private Prepared openLocal(AnonymizedFile local, AnonymizedCopy job) throws DatabaseException,
            java.io.IOException {
        DatabaseSession s = local.open(app.connectionFactory());
        try {
            return new Prepared(local.profile(), s, job.prepare(s, null, null));
        } catch (DatabaseException | RuntimeException e) {
            s.close();
            throw e;
        }
    }

    private void closeIfTransient(Target t, DatabaseSession s) {
        if (t.local() != null && s != null) {
            app.background().execute(s::close);
        }
    }

    /** La conferma, con il SQL che verrà eseguito; il pulsante predefinito è «Annulla». */
    private boolean confirm(Target t, AnonymizedFile.Plan plan, AnonymizedCopy job) {
        DatabasePlugin plugin = plan.plugin();
        List<AnonymizedCopy.Step> steps = plan.steps();
        long rows = steps.stream().mapToLong(AnonymizedCopy.Step::rows).sum();
        AnonymizedCopy.ColumnDecisions decisions = job.columnDecisions(steps);
        StringBuilder body = new StringBuilder();
        body.append(I18n.t("anonymize.confirm.masked", list(decisions.masked()))).append('\n');
        if (!decisions.clear().isEmpty()) {
            body.append(I18n.t("anonymize.confirm.clear", list(decisions.clear()))).append('\n');
        }
        if (plan.hadData()) {
            body.append(I18n.t("anonymize.fileExists")).append('\n');
        }
        body.append('\n').append(I18n.t("anonymize.confirm.sql")).append('\n');
        for (AnonymizedCopy.Step s : steps) {
            if (!s.create().isEmpty()) {
                body.append(s.create()).append(";\n");
            }
            body.append(I18n.t("anonymize.confirm.insert", plugin.qualified(s.target()), String.join(", ",
                    s.targetColumns().stream().map(plugin::quoteIdentifier).toList()), s.rows())).append('\n');
            if (!s.skipped().isEmpty()) {
                body.append(I18n.t("anonymize.confirm.skipped", String.join(", ", s.skipped()))).append('\n');
            }
        }
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(stage);
        dialog.setTitle(I18n.t("anonymize.confirm.title"));
        dialog.setHeaderText(I18n.t("anonymize.confirm.header", rows, steps.size(), t.where(),
                t.local() != null ? Environment.DEV : t.profile().environment()));
        ButtonType ok = new ButtonType(I18n.t("anonymize.confirm.ok"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        ((Button) dialog.getDialogPane().lookupButton(ok)).setDefaultButton(false);
        ((Button) dialog.getDialogPane().lookupButton(ButtonType.CANCEL)).setDefaultButton(true);
        TextArea text = A11y.name(new TextArea(body.toString()), I18n.t("anonymize.confirm.sql"));
        text.setEditable(false);
        text.setWrapText(false);
        text.setPrefRowCount(18);
        text.setPrefColumnCount(90);
        text.getStyleClass().add("sql-editor");
        dialog.getDialogPane().setContent(text);
        dialog.setResizable(true);
        return dialog.showAndWait().orElse(ButtonType.CANCEL) == ok;
    }

    /** Le colonne, una per riga, con che cosa diventano. */
    private static String list(List<MaskPlan.Decision> ds) {
        return ds.isEmpty() ? I18n.t("anonymize.confirm.none") : ds.stream().map(d -> "\n  - " + d.column() + ": "
                + (d.linked() ? I18n.t("anonymize.linked", strategyLabel(d.strategy(), d.sensitive()))
                        : strategyLabel(d.strategy(), d.sensitive()))).collect(Collectors.joining());
    }

    private void write(Target t, DatabaseSession dst, AnonymizedCopy job, List<AnonymizedCopy.Step> steps,
            boolean confirmed) {
        copy = job;
        stopButton.setDisable(false);
        ExecutionOptions options = new ExecutionOptions(app.settings().fetchSize(), app.settings().pageSize(),
                confirmed);
        String title = I18n.t("anonymize.title", start.qualifiedName());
        var task = app.tasks().start(title, job::cancel);
        javafx.animation.Timeline timer = new javafx.animation.Timeline(new javafx.animation.KeyFrame(
                javafx.util.Duration.millis(300), e -> {
                    String text = I18n.t("anonymize.writing", job.written());
                    status.setText(text);
                    task.progress(subset.total() == 0 ? -1 : (double) job.written() / subset.total(), text);
                }));
        timer.setCycleCount(javafx.animation.Animation.INDEFINITE);
        timer.play();
        CompletableFuture<AnonymizedCopy.Report> run = CompletableFuture.supplyAsync(() -> {
            // Il segreto di questa esecuzione: vive solo qui e si azzera alla fine.
            try (Anonymizer anonymizer = Anonymizer.withRandomSecret()) {
                return job.write(dst, steps, anonymizer, options, ChangedValues.ask(app));
            } catch (DatabaseException e) {
                throw new CompletionException(e);
            }
        }, app.background());
        Fx.on(run, r -> {
            timer.stop();
            closeIfTransient(t, dst);
            copy = null;
            String where = t.where();
            task.done(I18n.t("anonymize.done", r.total(), where));
            report.setText(reportText(r, where));
            status.setText(I18n.t("anonymize.done", r.total(), where));
            stopButton.setDisable(true);
            previewButton.setDisable(false);
            copyButton.setDisable(false);
        }, e -> {
            timer.stop();
            copy = null;
            if (e instanceof ConfirmationRequiredException c && !confirmed) {
                task.done("");
                if (Fx.confirm(I18n.t("editor.confirm.title"), Fx.message(c))) {
                    write(t, dst, job, steps, true);
                    return;
                }
            } else {
                task.failed(e);
            }
            closeIfTransient(t, dst);
            failed(e);
        });
    }

    private void failed(Throwable e) {
        stopButton.setDisable(true);
        previewButton.setDisable(false);
        copyButton.setDisable(false);
        status.setText("✗ " + Fx.message(e));
    }

    /** Il resoconto da leggere e copiare. */
    String reportText(AnonymizedCopy.Report r, String where) {
        StringBuilder b = new StringBuilder();
        b.append(I18n.t("anonymize.report.header", source.name(), where, LocalDateTime.now().withNano(0)))
                .append('\n');
        for (AnonymizedCopy.TableReport t : r.tables()) {
            b.append("• ").append(I18n.t("anonymize.report.table", t.step().source().qualifiedName(),
                    t.step().target().qualifiedName(), t.written(), t.step().create().isEmpty() ? ""
                            : I18n.t("anonymize.report.created"))).append('\n');
            if (!t.step().skipped().isEmpty()) {
                b.append("  ").append(I18n.t("anonymize.confirm.skipped", String.join(", ", t.step().skipped())))
                        .append('\n');
            }
        }
        b.append(I18n.t("anonymize.report.masked", list(r.masked()))).append('\n');
        if (!r.clear().isEmpty()) {
            b.append(I18n.t("anonymize.report.clear", list(r.clear()))).append('\n');
        }
        if (r.openTransaction()) {
            b.append(I18n.t("anonymize.report.openTx")).append('\n');
        }
        b.append(I18n.t("anonymize.report.secret"));
        return b.toString();
    }

    /** Ferma la lettura o la scrittura in corso. */
    void stop() {
        SubsetExtractor x = extractor;
        if (x != null) {
            x.cancel();
        }
        AnonymizedCopy c = copy;
        if (c != null) {
            c.cancel();
        }
    }
}
