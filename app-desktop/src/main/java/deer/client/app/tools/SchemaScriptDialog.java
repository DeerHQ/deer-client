package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.privacy.Masking;
import deer.client.app.privacy.MaskingDialog;
import deer.client.app.shell.FileDialogs;
import deer.client.app.transfer.ComputedLookup;
import deer.client.app.transfer.ExportTask;
import deer.client.app.transfer.StreamedExport;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.VersionTarget;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.SchemaScript;
import deer.client.engine.ScriptClauses;
import deer.client.engine.SchemaSnapshot;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.Exporters;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.UnaryOperator;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.FlowPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * «Genera lo script» di uno schema o di tutto il database: struttura, dati o entrambi. Prima si vede l'anteprima
 * con il riepilogo di ciò che manca, poi si salva in un file, in un file per oggetto o si apre nell'editor.
 * Legge soltanto: lo script non si esegue da qui.
 */
public final class SchemaScriptDialog {

    /** Che cosa scrivere. */
    public enum Content {
        STRUCTURE, DATA, BOTH
    }

    private enum Creation {
        CREATE, DROP_CREATE, IF_MISSING
    }

    private enum Naming {
        KEEP, REMOVE, REPLACE
    }

    /** Lo script pronto: gli oggetti nell'ordine di creazione, con il loro testo, e il riepilogo. */
    private record Built(DatabaseSession session, String header, String drops, List<Part> parts,
            List<SchemaScript.Item> tables, SchemaScript.Rewrite rewrite, String summary, SchemaSnapshot snapshot) {}

    private record Part(String name, String text) {}

    private final AppContext app;
    private final ConnectionProfile profile;
    private final BiConsumer<ConnectionProfile, String> openInEditor;
    private final ComboBox<SchemaRef> schema = new ComboBox<>();
    private final CheckBox allSchemas = new CheckBox(I18n.t("script.allSchemas"));
    private final ComboBox<Content> content = combo("script.content.", Content.values());
    private final ComboBox<Creation> creation = combo("script.creation.", Creation.values());
    private final ComboBox<Naming> schemaNaming = combo("script.naming.", Naming.values());
    private final ComboBox<Naming> spaceNaming = combo("script.naming.", Naming.values());
    private final TextField newSchema = new TextField();
    private final TextField newSpace = new TextField();
    private final Map<MetaKind, CheckBox> kinds = new EnumMap<>(MetaKind.class);
    private final CheckBox grants = new CheckBox(I18n.t("script.grants"));
    private final CheckBox properties = new CheckBox(I18n.t("features.compare.properties"));
    private final CheckBox filePerObject = new CheckBox(I18n.t("script.filePerObject"));
    private final CheckBox spaceOptions = new CheckBox(I18n.t("script.spaceOptions"));
    private final ComboBox<VersionTarget> version = new ComboBox<>();
    private final Button preview = new Button(I18n.t("script.preview"));
    private final Button save = new Button(I18n.t("script.save"));
    private final Button editor = new Button(I18n.t("script.openEditor"));
    private final TextArea summary = new TextArea();
    private final TextArea text = new TextArea();
    private final Label status = new Label();
    private final Button snapshot = new Button(I18n.t("script.snapshot.save"));
    private String catalogOnly;
    private Built built;
    private Stage stage;

    private SchemaScriptDialog(AppContext app, ConnectionProfile profile,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        this.app = app;
        this.profile = profile;
        this.openInEditor = openInEditor;
    }

    /**
     * Apre la finestra.
     *
     * @param catalog il database da cui partire, o {@code null}
     * @param schemaName lo schema da proporre; {@code null} con un database per tutti i suoi schemi
     */
    public static SchemaScriptDialog show(AppContext app, ConnectionProfile profile, String catalog, String schemaName,
            BiConsumer<ConnectionProfile, String> openInEditor) {
        SchemaScriptDialog already = OpenWindows.find(SchemaScriptDialog.class, profile, catalog, schemaName)
                .orElse(null);
        if (already != null) {
            return already;
        }
        SchemaScriptDialog d = new SchemaScriptDialog(app, profile, openInEditor);
        d.catalogOnly = catalog;
        d.allSchemas.setSelected(catalog != null && schemaName == null);
        d.stage = ToolWindow.open(I18n.t("script.title", profile.name()), d.build(), 760, 680);
        OpenWindows.opened(d.stage, d, profile, catalog, schemaName);
        d.loadSchemas(schemaName);
        return d;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
    }

    private static <E extends Enum<E>> ComboBox<E> combo(String prefix, E[] values) {
        ComboBox<E> box = new ComboBox<>(FXCollections.observableArrayList(values));
        box.setConverter(new StringConverter<>() {
            @Override
            public String toString(E value) {
                if (value == null) {
                    return "";
                }
                String key = prefix + value.name().toLowerCase(Locale.ROOT);
                return I18n.t(key);
            }

            @Override
            public E fromString(String s) {
                return null;
            }
        });
        box.setValue(values[0]);
        return box;
    }

    private VBox build() {
        schema.setConverter(new StringConverter<>() {
            @Override
            public String toString(SchemaRef r) {
                return r == null ? "" : r.label();
            }

            @Override
            public SchemaRef fromString(String s) {
                return null;
            }
        });
        A11y.name(schema, I18n.t("doc.schema"));
        schema.disableProperty().bind(allSchemas.selectedProperty());
        content.setValue(Content.STRUCTURE);
        FlowPane types = new FlowPane(12, 4);
        for (MetaKind kind : SchemaScript.KINDS) {
            String key = "script.kind." + kind.name().toLowerCase(Locale.ROOT);
            CheckBox box = new CheckBox(I18n.t(key));
            box.setSelected(true);
            kinds.put(kind, box);
            types.getChildren().add(box);
        }
        grants.setSelected(true);
        types.getChildren().add(grants);
        if (app.plugins().byId(profile.driverId()).map(deer.client.db.DatabasePlugin::hasSchemaProperties)
                .orElse(false)) {
            properties.setSelected(true);
            types.getChildren().add(properties);
        }
        newSchema.disableProperty().bind(schemaNaming.valueProperty().isNotEqualTo(Naming.REPLACE));
        newSpace.disableProperty().bind(spaceNaming.valueProperty().isNotEqualTo(Naming.REPLACE));
        schemaNaming.disableProperty().bind(allSchemas.selectedProperty());
        A11y.name(newSchema, I18n.t("script.newSchema"));
        A11y.name(newSpace, I18n.t("script.newSpace"));

        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.addRow(0, label("doc.schema", schema), schema, allSchemas);
        g.addRow(1, label("script.content", content), content);
        g.add(new Label(I18n.t("script.objects")), 0, 2);
        g.add(types, 1, 2, 2, 1);
        g.addRow(3, label("script.creation", creation), creation);
        g.addRow(4, label("script.schemaName", schemaNaming), schemaNaming, newSchema);
        g.addRow(5, label("script.space", spaceNaming), spaceNaming, newSpace);
        g.add(filePerObject, 1, 6, 2, 1);
        var plugin = app.plugins().byId(profile.driverId()).orElse(null);
        spaceOptions.setSelected(true);
        if (plugin != null && !plugin.spaceClauses().isEmpty()) {
            g.add(spaceOptions, 1, 7, 2, 1);
        }
        if (plugin != null && !plugin.targetVersions().isEmpty()) {
            version.getItems().add(null);
            version.getItems().addAll(plugin.targetVersions());
            version.setConverter(new StringConverter<>() {
                @Override
                public String toString(VersionTarget v) {
                    return v == null ? I18n.t("script.version.any") : v.label();
                }

                @Override
                public VersionTarget fromString(String s) {
                    return null;
                }
            });
            version.setValue(null);
            g.addRow(8, label("script.version", version), version);
        }
        version.valueProperty().addListener(o -> forget());
        spaceOptions.selectedProperty().addListener(o -> forget());

        for (var property : List.of(schema.valueProperty(), content.valueProperty(), creation.valueProperty(),
                schemaNaming.valueProperty(), spaceNaming.valueProperty(), newSchema.textProperty(),
                newSpace.textProperty(), allSchemas.selectedProperty(), grants.selectedProperty(), properties.selectedProperty())) {
            property.addListener(o -> forget());
        }
        kinds.values().forEach(b -> b.selectedProperty().addListener(o -> forget()));

        preview.setDefaultButton(true);
        preview.setOnAction(e -> preview());
        save.setOnAction(e -> chooseAndSave());
        editor.setOnAction(e -> openInEditor.accept(profile, whole(built)));
        forget();
        summary.setEditable(false);
        summary.setPrefRowCount(6);
        summary.setWrapText(true);
        A11y.name(summary, I18n.t("script.summary"));
        text.setEditable(false);
        text.setStyle("-fx-font-family: monospace;");
        A11y.name(text, I18n.t("script.previewText"));
        VBox.setVgrow(text, Priority.ALWAYS);
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        snapshot.setOnAction(e -> saveSnapshot());
        Button compare = new Button(I18n.t("script.snapshot.compare"));
        compare.setOnAction(e -> compareSnapshots());
        Button trial = new Button(I18n.t("script.trial"));
        trial.disableProperty().bind(allSchemas.selectedProperty());
        trial.setOnAction(e -> SchemaTrial.run(app, profile, schema.getValue(), List.copyOf(schema.getItems()),
                kinds.entrySet().stream().filter(k -> k.getValue().isSelected()).map(Map.Entry::getKey)
                        .collect(java.util.stream.Collectors.toCollection(LinkedHashSet::new)),
                stage, status::setText, this::showDifference));
        HBox actions = new HBox(8, preview, save, editor, snapshot, compare, trial);
        if (plugin != null && plugin.databaseCopy().isPresent()) {
            Button copy = new Button(I18n.t("dbcopy.open"));
            copy.setOnAction(e -> openCopy());
            actions.getChildren().add(copy);
        }
        VBox box = new VBox(10, g, actions, status, label("script.summary", summary),
                summary, label("script.previewText", text), text);
        box.setPadding(new Insets(12));
        return box;
    }

    private static Label label(String key, javafx.scene.Node target) {
        Label label = new Label(I18n.t(key));
        label.setLabelFor(target);
        return label;
    }

    /** Dopo una scelta diversa l'anteprima non vale più. */
    private void forget() {
        built = null;
        save.setDisable(true);
        editor.setDisable(true);
        snapshot.setDisable(true);
        summary.clear();
        text.clear();
    }

    private CompletableFuture<DatabaseSession> session() {
        return app.sessions().connect(profile);
    }

    private void loadSchemas(String preferred) {
        record Loaded(List<SchemaRef> refs, Containers.Current current) {}
        Fx.on(session().thenCompose(s -> {
            try {
                var md = s.metadata();
                return SchemaCompareView.schemas(app.sessions().metadataCache(profile.id()), md)
                        .thenCombine(Containers.Current.of(md), Loaded::new);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), loaded -> {
            List<SchemaRef> refs = loaded.refs().stream()
                    .filter(r -> catalogOnly == null || r.catalog() == null || catalogOnly.equals(r.catalog()))
                    .toList();
            schema.getItems().setAll(refs);
            schema.setValue(refs.stream().filter(r -> preferred != null && preferred.equalsIgnoreCase(r.schema()))
                    .findFirst()
                    .or(() -> refs.stream().filter(r -> loaded.current().holds(r.catalog(), r.schema())).findFirst())
                    .orElse(refs.isEmpty() ? null : refs.getFirst()));
        }, e -> status.setText(Fx.message(e)));
    }

    /** La copia su un altro server degli schemi scelti, che devono stare in un solo database. */
    private void openCopy() {
        List<SchemaRef> refs = allSchemas.isSelected() ? List.copyOf(schema.getItems())
                : schema.getValue() == null ? List.of() : List.of(schema.getValue());
        if (refs.isEmpty() || refs.stream().map(SchemaRef::catalog).distinct().count() > 1) {
            status.setText(I18n.t("doc.chooseSchema"));
            return;
        }
        DatabaseCopyDialog.show(app, profile, refs.getFirst().catalog(),
                refs.stream().map(r -> new SchemaScript.Place(r.catalog(), r.schema())).toList());
    }

    /** Lo schema scelto, quando l'elenco è letto. */
    public SchemaRef schema() {
        return schema.getValue();
    }

    /** Lo script dell'anteprima, vuoto finché non è pronta. */
    public String script() {
        return whole(built);
    }

    /** Lo stato mostrato. */
    public String status() {
        return status.getText();
    }

    /** Legge il database e mostra anteprima e riepilogo. */
    public void preview() {
        forget();
        List<SchemaRef> refs = allSchemas.isSelected() ? List.copyOf(schema.getItems())
                : schema.getValue() == null ? List.of() : List.of(schema.getValue());
        if (refs.isEmpty()) {
            status.setText(I18n.t("doc.chooseSchema"));
            return;
        }
        Content what = content.getValue();
        Set<MetaKind> wanted = new LinkedHashSet<>();
        if (what == Content.DATA) {
            wanted.add(MetaKind.TABLE);
        } else {
            kinds.forEach((kind, box) -> {
                if (box.isSelected()) {
                    wanted.add(kind);
                }
            });
        }
        boolean withGrants = grants.isSelected() && what != Content.DATA;
        boolean withProperties = properties.isSelected();
        boolean drop = creation.getValue() == Creation.DROP_CREATE && what != Content.DATA;
        String from = allSchemas.isSelected() ? null : refs.getFirst().schema();
        boolean ifMissing = creation.getValue() == Creation.IF_MISSING && what != Content.DATA;
        SchemaScript.Rewrite rewrite = new SchemaScript.Rewrite(from,
                from == null ? null : target(schemaNaming.getValue(), newSchema.getText()),
                spaceOptions.isSelected() ? target(spaceNaming.getValue(), newSpace.getText()) : "");
        boolean withSpaces = spaceOptions.isSelected();
        VersionTarget older = version.getValue();
        List<SchemaScript.Place> places = refs.stream().map(r -> new SchemaScript.Place(r.catalog(), r.schema()))
                .toList();
        String title = String.join(", ", refs.stream().map(SchemaRef::label).toList());
        preview.setDisable(true);
        status.setText(I18n.t("doc.reading"));
        List<SchemaRef> schemas = List.copyOf(schema.getItems());
        CompletableFuture<Built> work = session().thenCompose(s -> {
            try {
                // Con un altro nome di schema che esiste già, gli oggetti omonimi di là fermano i propri.
                List<SchemaScript.Place> destination = rewrite.newSchema() == null || rewrite.newSchema().isEmpty()
                        || drop || ifMissing ? List.of() : schemas.stream()
                                .filter(r -> rewrite.newSchema().equals(r.schema()))
                                .map(r -> new SchemaScript.Place(r.catalog(), r.schema())).toList();
                return s.metadata().read(connection -> {
                    SchemaScript.Read read = SchemaScript.read(s.plugin(), connection, places, wanted, withGrants,
                            withProperties);
                    Set<String> present = new java.util.HashSet<>();
                    if (!destination.isEmpty()) {
                        SchemaScript.read(s.plugin(), connection, destination, wanted, false).items()
                                .forEach(i -> present.add(i.node().kind() + " " + i.node().name()));
                    }
                    return Map.entry(read, present);
                }).thenApply(found -> compose(s, title, found.getKey(), what, drop, ifMissing, rewrite,
                        found.getValue(), withSpaces, older));
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
        Fx.on(work, b -> {
            preview.setDisable(false);
            built = b;
            save.setDisable(false);
            snapshot.setDisable(what == Content.DATA);
            editor.setDisable(what != Content.STRUCTURE);
            summary.setText(b.summary());
            text.setText(whole(b));
            status.setText(I18n.t("script.ready", b.parts().size()));
        }, e -> {
            preview.setDisable(false);
            status.setText("✗ " + Fx.message(e));
        });
    }

    private static String target(Naming naming, String name) {
        return switch (naming) {
            case KEEP -> null;
            case REMOVE -> "";
            case REPLACE -> name.isBlank() ? null : name.strip();
        };
    }

    private static Built compose(DatabaseSession session, String title, SchemaScript.Read read, Content what,
            boolean drop, boolean ifMissing, SchemaScript.Rewrite rewrite, Set<String> present, boolean withSpaces,
            VersionTarget older) {
        DatabasePlugin plugin = session.plugin();
        SchemaScript.Ordered ordered = SchemaScript.order(read.items());
        StringBuilder header = new StringBuilder(SqlComment.text(I18n.t("script.header", title))).append('\n');
        List<String> problems = new ArrayList<>();
        for (List<String> cycle : ordered.cycles()) {
            problems.add(I18n.t("script.cycle", String.join(", ", cycle)));
        }
        List<Part> parts = new ArrayList<>();
        StringBuilder drops = new StringBuilder();
        for (SchemaScript.Item item : ordered.items()) {
            String name = item.node().qualifiedName();
            if (!item.readable()) {
                problems.add(I18n.t("script.unreadable", name));
            } else if (item.ddl().lines().anyMatch(l -> l.startsWith("-- "))) {
                problems.add(I18n.t("script.partial", name));
            }
            if (what == Content.DATA) {
                continue;
            }
            if (present.contains(item.node().kind() + " " + item.node().name())) {
                problems.add(I18n.t("script.conflict", name));
                continue;
            }
            if (older != null) {
                for (var feature : ScriptClauses.unavailable(item.ddl(), plugin.versionFeatures(), older)) {
                    problems.add(I18n.t("script.unavailable", name, feature.name(), feature.since().label()));
                }
            }
            String ddl = withSpaces ? item.ddl() : ScriptClauses.without(item.ddl(), plugin.spaceClauses());
            StringBuilder b = new StringBuilder(SchemaScript.closed(plugin, SchemaScript.rewrite(ddl, rewrite)));
            if (!item.grants().isEmpty()) {
                b.append(SchemaScript.closed(plugin, SchemaScript.rewrite(String.join("\n", item.grants()),
                        rewrite)));
            }
            if (ifMissing) {
                var guarded = plugin.createIfMissing(inScript(item.node(), rewrite), b.toString());
                if (guarded.isEmpty()) {
                    // Meglio un commento che un oggetto che la seconda volta darebbe errore.
                    problems.add(I18n.t("script.noIfMissing", name));
                    continue;
                }
                b = new StringBuilder(SchemaScript.closed(plugin, guarded.get()));
            }
            String file = item.node().kind().name().toLowerCase(Locale.ROOT) + "_" + name;
            parts.add(new Part(file, b.toString()));
            if (drop) {
                drops.insert(0, SchemaScript.closed(plugin,
                        SchemaScript.rewrite(plugin.dropSql(item.node(), false), rewrite)));
            }
        }
        read.unreadGrants().forEach(n -> problems.add(I18n.t("script.unreadGrants", n)));
        problems.add(I18n.t("script.notIncluded"));
        // Anche nello script: chi riceve il file deve sapere che cosa manca.
        problems.forEach(p -> header.append(SqlComment.text(p)).append('\n'));
        List<SchemaScript.Item> tables = what == Content.STRUCTURE ? List.of()
                : ordered.items().stream().filter(i -> i.node().kind() == MetaKind.TABLE && i.info() != null)
                        .toList();
        if (ifMissing && what == Content.BOTH) {
            String warning = I18n.t("script.ifMissingData");
            problems.add(warning);
            header.append(SqlComment.text(warning)).append('\n');
        }
        String counts = I18n.t("script.counts", ordered.items().size(), problems.size() - 1);
        return new Built(session, header.toString(), drops.toString(), parts, tables, rewrite,
                counts + "\n" + String.join("\n", problems),
                SchemaSnapshot.of(java.time.LocalDateTime.now().withNano(0).toString(), ordered.items()));
    }

    /** L'oggetto come lo nomina lo script, dopo la sostituzione dello schema. */
    private static deer.client.db.MetaNode inScript(deer.client.db.MetaNode n, SchemaScript.Rewrite r) {
        String schema = r.newSchema() != null && r.schema() != null && r.schema().equalsIgnoreCase(n.schema())
                ? r.newSchema() : n.schema();
        return new deer.client.db.MetaNode(n.kind(), n.name(), n.catalog(), schema, n.table(), n.folderOf(),
                n.detail(), n.leaf());
    }

    private static FileChooser snapshotChooser(String title) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(title);
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("snapshot", "*.snapshot"));
        return chooser;
    }

    private void saveSnapshot() {
        Built b = built;
        if (b == null) {
            return;
        }
        FileChooser chooser = snapshotChooser(I18n.t("script.snapshot.save"));
        chooser.setInitialFileName("schema.snapshot");
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                b.snapshot().write(file.toPath());
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), done -> status.setText(I18n.t("script.snapshot.saved", file.getName())),
                e -> status.setText(Fx.message(e)));
    }

    /** Due file scelti dall'utente, il vecchio e il nuovo: non serve alcuna connessione. */
    private void compareSnapshots() {
        File older = FileDialogs.open(FileDialogs.Kind.EXPORT,
                snapshotChooser(I18n.t("script.snapshot.older")), stage);
        File newer = older == null ? null : FileDialogs.open(FileDialogs.Kind.EXPORT,
                snapshotChooser(I18n.t("script.snapshot.newer")), stage);
        if (newer == null) {
            return;
        }
        record Both(SchemaSnapshot a, SchemaSnapshot b) {}
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return new Both(SchemaSnapshot.read(older.toPath()), SchemaSnapshot.read(newer.toPath()));
            } catch (java.io.IOException e) {
                throw new java.io.UncheckedIOException(e);
            }
        }), both -> showDifference(both.a(), both.b()), e -> status.setText(Fx.message(e)));
    }

    private void showDifference(SchemaSnapshot a, SchemaSnapshot b) {
        forget();
        SchemaSnapshot.Difference d = a.compare(b);
        status.setText(I18n.t("script.snapshot.dates", a.date(), b.date()));
        StringBuilder head = new StringBuilder(d.none() ? I18n.t("script.snapshot.same") : "");
        d.added().forEach(k -> head.append("+ ").append(k).append('\n'));
        d.removed().forEach(k -> head.append("- ").append(k).append('\n'));
        d.changed().forEach(k -> head.append("* ").append(k).append('\n'));
        summary.setText(head.toString());
        StringBuilder body = new StringBuilder();
        d.changed().forEach(k -> body.append("=== ").append(k).append("\n--- ").append(a.date()).append('\n')
                .append(a.objects().get(k)).append("\n+++ ").append(b.date()).append('\n')
                .append(b.objects().get(k)).append("\n\n"));
        text.setText(body.toString());
    }

    /** Lo script della struttura in un testo solo. */
    private static String whole(Built b) {
        if (b == null) {
            return "";
        }
        StringBuilder out = new StringBuilder(b.header()).append('\n').append(b.drops());
        b.parts().forEach(p -> out.append(p.text()).append('\n'));
        return out.toString();
    }

    private void chooseAndSave() {
        Built b = built;
        if (b == null) {
            return;
        }
        boolean data = !b.tables().isEmpty();
        Boolean sensitive = Boolean.FALSE;
        if (data) {
            if (AdminGuard.refuseExport()) {
                return;
            }
            sensitive = MaskingDialog.askExport(profile);
            if (sensitive == null) {
                return;
            }
        }
        boolean folder = filePerObject.isSelected();
        Path target;
        if (folder) {
            File dir = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), stage);
            if (dir == null) {
                return;
            }
            target = dir.toPath();
        } else {
            FileChooser chooser = new FileChooser();
            chooser.setInitialFileName("schema.sql");
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQL", "*.sql"));
            File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
            if (file == null) {
                return;
            }
            target = file.toPath();
        }
        if (folder && Files.exists(target.resolve("00_main.sql"))
                && !Fx.confirm(I18n.t("script.save"), I18n.t("script.overwrite", target))) {
            return;
        }
        save.setDisable(true);
        status.setText(I18n.t("script.writing"));
        boolean includeSensitive = sensitive;
        CompletableFuture<Integer> written = new CompletableFuture<>();
        Thread.startVirtualThread(() -> {
            try {
                written.complete(write(b, target, folder, includeSensitive));
            } catch (IOException | RuntimeException e) {
                written.completeExceptionally(e);
            }
        });
        Fx.on(written, n -> {
            save.setDisable(built != b);
            status.setText(I18n.t("doc.written", n, target.toString()));
        }, e -> {
            save.setDisable(built != b);
            status.setText("✗ " + Fx.message(e));
        });
    }

    /**
     * Scrive lo script, con i dati nell'ordine delle chiavi esterne. In una cartella, un file per oggetto e lo
     * script principale {@code 00_main.sql} che li contiene tutti nell'ordine. Non sul thread dell'interfaccia.
     *
     * @return i file scritti
     */
    private int write(Built b, Path target, boolean folder, boolean includeSensitive) throws IOException {
        Path main = folder ? target.resolve("00_main.sql") : target;
        Path part = Files.createTempFile(main.toAbsolutePath().getParent(), ".script", ".part");
        Path data = null;
        int files = 1;
        try {
            try (OutputStream out = Files.newOutputStream(part)) {
                out.write((b.header() + "\n" + b.drops()).getBytes(StandardCharsets.UTF_8));
                int number = 0;
                for (Part p : b.parts()) {
                    byte[] bytes = (p.text() + "\n").getBytes(StandardCharsets.UTF_8);
                    out.write(bytes);
                    if (folder) {
                        Files.write(target.resolve(fileName(++number, p.name())), bytes);
                        files++;
                    }
                }
                for (SchemaScript.Item table : b.tables()) {
                    data = Files.createTempFile(main.toAbsolutePath().getParent(), ".dati", ".sql");
                    export(b, table.node(), data, includeSensitive);
                    Files.copy(data, out);
                    if (folder) {
                        Files.move(data, target.resolve(fileName(++number, "data_" + table.node().qualifiedName())),
                                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        files++;
                    } else {
                        Files.delete(data);
                    }
                }
            }
            Files.move(part, main, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
        } catch (UncheckedIOException e) {
            throw e.getCause();
        } finally {
            Files.deleteIfExists(part);
            if (data != null) {
                Files.deleteIfExists(data);
            }
        }
        return files;
    }

    private static String fileName(int number, String name) {
        return String.format(Locale.ROOT, "%04d_%s.sql", number, name.replaceAll("[^\\p{L}\\p{N}._-]+", "-"));
    }

    private void export(Built b, MetaNode table, Path file, boolean includeSensitive) {
        DatabaseSession session = b.session();
        DatabasePlugin plugin = session.plugin();
        ExportOptions options = ExportTask.tableOptions(ExportOptions.defaults(), plugin,
                renamed(table, b.rewrite()), ExportFormat.SQL_INSERT);
        StreamedExport export = new StreamedExport(file, p -> Exporters.open(ExportFormat.SQL_INSERT, p,
                ComputedLookup.exclude(options, ExportFormat.SQL_INSERT, session, table, null)), columns -> {
            if (includeSensitive) {
                return UnaryOperator.identity();
            }
            boolean[] mask = Masking.mask(session.profile(), table.qualifiedName(), columns);
            return values -> Masking.masked(mask, values);
        }, new AtomicLong(), false);
        export.run(CompletableFuture.completedFuture(session), plugin.dataQuery(table, "", "", 0),
                ExecutionOptions.DEFAULT).join();
    }

    /** La tabella come la nominano gli {@code INSERT}, con lo schema scelto. */
    private static MetaNode renamed(MetaNode t, SchemaScript.Rewrite r) {
        if (r.newSchema() == null || !Objects.equals(t.schema(), r.schema())) {
            return t;
        }
        return new MetaNode(t.kind(), t.name(), r.newSchema().isEmpty() ? null : t.catalog(),
                r.newSchema().isEmpty() ? null : r.newSchema(), null, null, t.detail(), t.leaf());
    }
}
