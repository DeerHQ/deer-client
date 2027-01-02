package deer.client.app.tools;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaDocumentation;
import deer.client.app.features.SchemaDocumentation.SourceObject;
import deer.client.app.objects.ErDiagramTab;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.OpenWindows;
import deer.client.app.widgets.ErExport;
import deer.client.app.widgets.ErNotation;
import deer.client.core.ConnectionProfile;
import deer.client.engine.SchemaScript;
import deer.client.db.DatabaseException;
import deer.client.db.JdbcMetadata;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.MetadataService;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * La documentazione di uno schema: si sceglie lo schema e il formato (HTML
 * in un file, HTML in una cartella, Markdown), e si scrive con
 * {@link SchemaDocumentation}: tabelle con colonne, chiavi, indici e
 * riferimenti nei due versi, viste con colonne e SQL, routine e il diagramma
 * ER in SVG. Legge soltanto.
 */
public final class SchemaDocDialog {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final ComboBox<SchemaRef> schema = new ComboBox<>();
    private final CheckBox permissions = new CheckBox(I18n.t("doc.permissions"));
    private final CheckBox allSchemas = new CheckBox(I18n.t("doc.allSchemas"));
    private final ComboBox<SchemaDocumentation.Format> format = new ComboBox<>(FXCollections.observableArrayList(
            SchemaDocumentation.Format.values()));
    private final CheckBox er = new CheckBox(I18n.t("doc.includeEr"));
    private final CheckBox sources = new CheckBox(I18n.t("doc.includeSources"));
    private final CheckBox properties = new CheckBox(I18n.t("features.compare.properties"));
    private final Label status = new Label();
    private Stage stage;

    private SchemaDocDialog(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
    }

    /**
     * Apre la finestra.
     *
     * @param schemaName lo schema da proporre, o {@code null}
     * @return la finestra, per chi la guida da codice
     */
    public static SchemaDocDialog show(AppContext app, ConnectionProfile profile, String schemaName) {
        SchemaDocDialog already = OpenWindows.find(SchemaDocDialog.class, profile, schemaName).orElse(null);
        if (already != null) {
            return already;
        }
        SchemaDocDialog d = new SchemaDocDialog(app, profile);
        d.stage = ToolWindow.open(I18n.t("doc.title", profile.name()), d.build(), 560, 260);
        OpenWindows.opened(d.stage, d, profile, schemaName);
        d.loadSchemas(schemaName);
        return d;
    }

    /** La finestra. */
    public Stage stage() {
        return stage;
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
        format.setConverter(new StringConverter<>() {
            @Override
            public String toString(SchemaDocumentation.Format f) {
                if (f == null) {
                    return "";
                }
                return switch (f) {
                    case HTML_FILE -> I18n.t("doc.format.htmlFile");
                    case HTML_FOLDER -> I18n.t("doc.format.htmlFolder");
                    case MARKDOWN -> I18n.t("doc.format.markdown");
                };
            }

            @Override
            public SchemaDocumentation.Format fromString(String s) {
                return null;
            }
        });
        format.setValue(SchemaDocumentation.Format.HTML_FILE);
        er.setSelected(true);
        sources.setSelected(true);
        Button write = new Button(I18n.t("doc.write"));
        write.setDefaultButton(true);
        write.setOnAction(e -> chooseAndWrite());
        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.addRow(0, new Label(I18n.t("doc.schema")), schema);
        g.addRow(1, new Label(I18n.t("compare.format")), format);
        properties.setSelected(true);
        properties.setVisible(app.plugins().byId(profile.driverId())
                .map(deer.client.db.DatabasePlugin::hasSchemaProperties).orElse(false));
        properties.managedProperty().bind(properties.visibleProperty());
        g.add(new HBox(16, er, sources, permissions, allSchemas, properties), 1, 2);
        schema.disableProperty().bind(allSchemas.selectedProperty());
        status.getStyleClass().add("tool-status");
        status.setWrapText(true);
        VBox box = new VBox(12, g, write, status);
        box.setPadding(new Insets(12));
        return box;
    }

    private CompletableFuture<MetadataService> metadata() {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return CompletableFuture.completedFuture(s.metadata());
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private void loadSchemas(String preferred) {
        record Loaded(List<SchemaRef> refs, Containers.Current current) {}
        Fx.on(metadata().thenCompose(md -> SchemaCompareView.schemas(app.sessions().metadataCache(profile.id()), md)
                .thenCombine(Containers.Current.of(md), Loaded::new)), loaded -> {
            List<SchemaRef> refs = loaded.refs();
            schema.getItems().setAll(refs);
            // Lo schema chiesto, poi quello corrente della connessione, poi il primo.
            schema.setValue(refs.stream().filter(r -> preferred != null && preferred.equalsIgnoreCase(r.schema()))
                    .findFirst()
                    .or(() -> refs.stream().filter(r -> loaded.current().holds(r.catalog(), r.schema())).findFirst())
                    .orElse(refs.isEmpty() ? null : refs.getFirst()));
        }, e -> status.setText(Fx.message(e)));
    }

    /** Sceglie il formato. */
    public void setFormat(SchemaDocumentation.Format f) {
        format.setValue(f);
    }

    private void chooseAndWrite() {
        SchemaDocumentation.Format f = format.getValue();
        Path target;
        if (f == SchemaDocumentation.Format.HTML_FOLDER) {
            File dir = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), stage);
            if (dir == null) {
                return;
            }
            target = dir.toPath();
        } else {
            FileChooser chooser = new FileChooser();
            boolean md = f == SchemaDocumentation.Format.MARKDOWN;
            String base = "documentazione-" + (schema.getValue() == null ? "schema"
                    : schema.getValue().label().replaceAll("[^A-Za-z0-9_-]+", "-"));
            chooser.setInitialFileName(base + (md ? ".md" : ".html"));
            chooser.getExtensionFilters().add(md ? new FileChooser.ExtensionFilter("Markdown", "*.md")
                    : new FileChooser.ExtensionFilter("HTML", "*.html"));
            File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
            if (file == null) {
                return;
            }
            target = file.toPath();
        }
        write(target);
    }

    /**
     * Legge lo schema e scrive la documentazione nel formato scelto.
     *
     * @return i file scritti
     */
    public CompletableFuture<List<Path>> write(Path target) {
        List<SchemaRef> refs = allSchemas.isSelected() ? List.copyOf(schema.getItems())
                : schema.getValue() == null ? List.of() : List.of(schema.getValue());
        if (refs.isEmpty()) {
            return CompletableFuture.failedFuture(new IllegalStateException(I18n.t("doc.chooseSchema")));
        }
        SchemaDocumentation.Format f = format.getValue();
        boolean withEr = er.isSelected();
        boolean withSources = sources.isSelected();
        boolean withGrants = permissions.isSelected();
        boolean many = allSchemas.isSelected();
        status.setText(I18n.t("doc.reading"));
        boolean withProperties = properties.isSelected() && properties.isVisible();
        // Uno schema dopo l'altro, ognuno nel suo file o nella sua cartella.
        CompletableFuture<List<Path>> out = CompletableFuture.completedFuture(new ArrayList<>());
        for (SchemaRef ref : refs) {
            Path to = many ? forSchema(target, f, ref) : target;
            out = out.thenCompose(done -> metadata().thenCompose(md -> read(md, ref, withEr, withSources)
                    .thenCompose(read -> !withProperties ? CompletableFuture.completedFuture(read)
                            : md.read((conn, plugin) -> plugin.schemaProperties(conn, ref.catalog(), ref.schema(),
                                    ref.schema())).thenApply(found -> annotated(read, found))))
                    .thenCompose(m -> withGrants ? grants(ref).thenApply(g -> new SchemaDocumentation.Model(m.title(),
                            m.subtitle(), m.tables(), m.views(), m.routines(), m.erSvg(), m.notes(), g))
                            : CompletableFuture.completedFuture(m))
                    .thenApplyAsync(m -> {
                        try {
                            if (f == SchemaDocumentation.Format.HTML_FOLDER) {
                                java.nio.file.Files.createDirectories(to);
                            }
                            done.addAll(SchemaDocumentation.write(m, f, to));
                            return done;
                        } catch (IOException e) {
                            throw new java.io.UncheckedIOException(e);
                        }
                    }));
        }
        CompletableFuture<List<Path>> shown = new CompletableFuture<>();
        Fx.on(out, files -> {
            status.setText(I18n.t("doc.written", files.size(), target.toString()));
            shown.complete(files);
        }, e -> {
            status.setText("✗ " + Fx.message(e));
            shown.completeExceptionally(e);
        });
        return shown;
    }

    /** {@code documentazione.html} diventa {@code documentazione-schema.html}; una cartella ne ha una per schema. */
    private static Path forSchema(Path target, SchemaDocumentation.Format f, SchemaRef ref) {
        String label = ref.label().replaceAll("[^A-Za-z0-9_-]+", "-");
        if (f == SchemaDocumentation.Format.HTML_FOLDER) {
            return target.resolve(label);
        }
        String file = String.valueOf(target.getFileName());
        int dot = file.lastIndexOf('.');
        return target.resolveSibling(dot < 0 ? file + "-" + label
                : file.substring(0, dot) + "-" + label + file.substring(dot));
    }

    /** I permessi degli oggetti dello schema, come li scrive lo script. */
    private CompletableFuture<List<String>> grants(SchemaRef ref) {
        return app.sessions().connect(profile).thenCompose(s -> s.readAside(c -> SchemaScript
                .read(s.plugin(), c, List.of(new SchemaScript.Place(ref.catalog(), ref.schema())),
                        Set.copyOf(SchemaScript.KINDS), true)
                .items().stream().flatMap(item -> item.grants().stream()).toList()));
    }

    /** Il modello della documentazione con tabelle, viste, routine e diagramma. */
    private CompletableFuture<SchemaDocumentation.Model> read(MetadataService md, SchemaRef ref, boolean withEr,
            boolean withSources) {
        CompletableFuture<List<TableInfo>> relations = md.schemaModelWithViews(ref.catalog(), ref.schema(),
                names -> { });
        CompletableFuture<List<MetaNode>> routines = md.search("*", Set.of(MetaKind.PROCEDURE, MetaKind.FUNCTION,
                MetaKind.PACKAGE, MetaKind.TRIGGER, MetaKind.SEQUENCE, MetaKind.SYNONYM), 0)
                .thenApply(nodes -> nodes.stream().filter(n -> Objects.equals(n.schema(), ref.schema())
                        && (ref.catalog() == null || Objects.equals(n.catalog(), ref.catalog()))).toList());
        return relations.thenCombine(routines, Pair::new).thenCompose(p -> {
            List<CompletableFuture<SourceObject>> reads = new ArrayList<>();
            for (TableInfo t : p.relations()) {
                MetaNode node = t.table();
                if (node.kind() == MetaKind.VIEW || node.kind() == MetaKind.MATERIALIZED_VIEW) {
                    reads.add(source(md, node, withSources)
                            .thenApply(s -> new SourceObject(node.kind(), node.name(), s, t)));
                }
            }
            for (MetaNode n : p.routines()) {
                reads.add(source(md, n, withSources).thenApply(s -> new SourceObject(n.kind(), n.name(), s)));
            }
            var tables = SchemaCompareView.withIndexes(md, JdbcMetadata.tablesOnly(p.relations()));
            var sources = CompletableFuture.allOf(reads.toArray(CompletableFuture<?>[]::new));
            return sources.thenCombine(tables, (done, allTables) -> {
                List<SourceObject> all = reads.stream().map(CompletableFuture::join).toList();
                String svg = withEr && !allTables.isEmpty()
                        ? ErExport.svg(ErDiagramTab.toModel(allTables, new HashMap<>()), ErNotation.CROWS_FOOT)
                        : "";
                return new SchemaDocumentation.Model(ref.label(), profile.name(), allTables,
                        all.stream().filter(o -> o.viewInfo() != null).toList(),
                        all.stream().filter(o -> o.viewInfo() == null).toList(), svg, notes(ref));
            });
        });
    }

    /** Le proprietà descrittive compaiono fra le note degli oggetti e delle colonne. */
    private static SchemaDocumentation.Model annotated(SchemaDocumentation.Model model,
            List<deer.client.db.SchemaProperty> found) {
        SchemaDocumentation.Notes notes = model.notes();
        SchemaDocumentation.Notes both = (table, column) -> {
            StringBuilder out = new StringBuilder(notes.of(table, column));
            for (var p : found) {
                boolean here = table == null ? p.object().isEmpty()
                        : p.object().equals(table) && (column == null ? !p.member().startsWith("COLUMN ")
                                : p.member().equals("COLUMN " + column));
                if (here) {
                    String member = column == null && !p.member().isEmpty() ? p.member() + " · " : "";
                    out.append(out.isEmpty() ? "" : "\n\n").append(member).append(p.name()).append(": ")
                            .append(p.value());
                }
            }
            return out.toString();
        };
        return new SchemaDocumentation.Model(model.title(), model.subtitle(), model.tables(), model.views(),
                model.routines(), model.erSvg(), both);
    }

    private static CompletableFuture<String> source(MetadataService md, MetaNode node, boolean withSources) {
        if (!withSources) {
            return CompletableFuture.completedFuture("");
        }
        // Sequenze e sinonimi non hanno un sorgente: vale il DDL.
        boolean definition = node.kind() == MetaKind.SEQUENCE || node.kind() == MetaKind.SYNONYM;
        return (definition ? md.ddl(node) : md.source(node)).exceptionally(e -> "");
    }

    private record Pair(List<TableInfo> relations, List<MetaNode> routines) {}

    /**
     * Le note dello schema scritte nel progetto. Senza schemi, la nota dello
     * schema è quella del database.
     */
    private SchemaDocumentation.Notes notes(SchemaRef ref) {
        String schema = ref.schema() != null && !ref.schema().isBlank() ? ref.schema()
                : ref.catalog() == null ? "" : ref.catalog();
        String id = profile.id();
        return (table, column) -> table == null
                ? deer.client.app.notes.ObjectNotes.text(id, deer.client.app.notes.NoteKey.schema(schema))
                : deer.client.app.notes.ObjectNotes.text(id, column == null
                        ? deer.client.app.notes.NoteKey.table(schema, table)
                        : deer.client.app.notes.NoteKey.column(schema, table, column));
    }

    /** Lo stato mostrato in basso. */
    public String status() {
        return status.getText();
    }

    /** Lo schema scelto, quando l'elenco è letto. */
    public SchemaRef schema() {
        return schema.getValue();
    }
}
