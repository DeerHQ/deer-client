package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.WriteBehind;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.db.DatabasePlugin;
import deer.client.db.IndexDef;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import deer.client.db.SequenceOptions;
import java.math.BigInteger;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import javafx.beans.Observable;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Le azioni del navigator che cambiano il database: crea schema, vista,
 * indice e sequenza; rinomina, elimina e svuota. Ognuna apre una
 * {@link SqlActionDialog} con l'anteprima dell'SQL nel dialetto del plugin.
 * Qui c'è anche la finestra dei filtri di una connessione.
 */
public final class ObjectActions {
    private ObjectActions() {}

    /** Il plugin del profilo. */
    static DatabasePlugin plugin(AppContext app, ConnectionProfile profile) {
        return app.plugins().byId(profile.driverId()).orElseThrow(() -> new IllegalStateException(
                I18n.t("objects.noPlugin", profile.driverId())));
    }

    /** Lo schema in cui creare: lo schema se c'è, altrimenti il catalogo (il database fa da schema). */
    static String container(String catalog, String schema) {
        return schema != null && !schema.isEmpty() ? schema : catalog;
    }

    // ------------------------------------------------------------- crea

    /** Un nome che si può scrivere senza virgolette. */
    private static final java.util.regex.Pattern PLAIN_NAME =
            java.util.regex.Pattern.compile("[A-Za-z_][A-Za-z0-9_$#]*");

    /** Crea una routine, un trigger, un package o un tipo dal modello del motore. */
    public static void createSource(AppContext app, ConnectionProfile profile, MetaKind kind, String schema,
            String table, Consumer<String> openInEditor, Runnable done) {
        String template = plugin(app, profile).sourceTemplate(kind, schema, "new_object", table).orElseThrow();
        String key = "code.new." + kind.name().toLowerCase(java.util.Locale.ROOT);
        DatabasePlugin plugin = plugin(app, profile);
        String qualified = plugin.inSchema(schema, "new_object");
        var own = new UserTemplates(app.platform().directories().data(), plugin.id(), kind.name());
        Fx.on(java.util.concurrent.CompletableFuture.supplyAsync(() -> own.read(qualified, "new_object")),
                mine -> sourceDialog(app, profile, I18n.t(key), mine.orElse(template), "new_object", null,
                        new Template(own, schema, template), openInEditor, done),
                e -> Fx.error(I18n.t(key), e));
    }

    /** Crea un oggetto nuovo a partire dal codice di uno che c'è, che resta com'è. */
    public static void copySource(AppContext app, ConnectionProfile profile, MetaNode node,
            Consumer<String> openInEditor, Runnable done) {
        Fx.on(app.sessions().connect(profile).thenCompose(s -> s.sourceDefinition(node)),
                read -> sourceDialog(app, profile, I18n.t("code.new.from"), read.text(), node.name() + "_copy",
                        node.name(), null, openInEditor, done),
                e -> Fx.error(I18n.t("code.new.from"), e));
    }

    private static void sourceDialog(AppContext app, ConnectionProfile profile, String title, String source,
            String initial, String original, Template model, Consumer<String> openInEditor, Runnable done) {
        var flavor = plugin(app, profile).flavor();
        TextField name = new TextField(initial);
        TextArea code = new TextArea(deer.client.sql.CodeStructure.renamed(source, initial, flavor));
        code.getStyleClass().add("mono");
        code.setPrefRowCount(14);
        code.setPrefColumnCount(70);
        name.textProperty().addListener((o, a, b) -> {
            if (PLAIN_NAME.matcher(b).matches()) {
                code.setText(deer.client.sql.CodeStructure.renamed(code.getText(), b, flavor));
            }
        });
        GridPane form = form();
        row(form, 0, I18n.t("objects.name"), name);
        row(form, 1, I18n.t("objects.source"), code);
        if (model != null) {
            row(form, 2, "", templateButtons(app, profile, model, name, code));
        }
        // Con il nome dell'originale, o senza un nome valido, non si esegue nulla.
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(title,
                I18n.t("code.new.header", profile.name()), form,
                () -> !PLAIN_NAME.matcher(name.getText()).matches() || name.getText().equalsIgnoreCase(original)
                        ? "" : code.getText(),
                List.of(name.textProperty(), code.textProperty())), openInEditor, done);
    }

    /** Il modello dell'utente per la finestra di creazione. */
    private record Template(UserTemplates own, String schema, String builtIn) {}

    private static javafx.scene.Node templateButtons(AppContext app, ConnectionProfile profile, Template model,
            TextField name, TextArea code) {
        var plugin = plugin(app, profile);
        var saved = new javafx.scene.control.Label();
        var save = new javafx.scene.control.Button(I18n.t("code.template.save"));
        save.setOnAction(e -> {
            String text = code.getText();
            String object = name.getText();
            if (!PLAIN_NAME.matcher(object).matches()) {
                return;
            }
            Fx.on(java.util.concurrent.CompletableFuture.runAsync(
                    () -> model.own().save(text, plugin.inSchema(model.schema(), object), object)),
                    v -> saved.setText(I18n.t("code.template.saved")),
                    x -> Fx.error(I18n.t("code.template.save"), x));
        });
        var reset = new javafx.scene.control.Button(I18n.t("code.template.reset"));
        reset.setOnAction(e -> {
            saved.setText("");
            code.setText(deer.client.sql.CodeStructure.renamed(model.builtIn(), name.getText(), plugin.flavor()));
            Fx.on(java.util.concurrent.CompletableFuture.runAsync(model.own()::reset), v -> {},
                    x -> Fx.error(I18n.t("code.template.reset"), x));
        });
        return new javafx.scene.layout.HBox(8, save, reset, saved);
    }

    /** Crea uno schema (un database, per i motori in cui il database fa da schema). */
    public static void createSchema(AppContext app, ConnectionProfile profile, Consumer<String> openInEditor,
            Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField name = new TextField();
        name.setPromptText(I18n.t("objects.name"));
        GridPane form = form();
        row(form, 0, I18n.t("objects.name"), name);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.createSchema"),
                I18n.t("objects.createSchemaHeader", profile.name()), form,
                () -> name.getText().isBlank() ? "" : plugin.createSchemaSql(name.getText().strip()),
                List.of(name.textProperty())), openInEditor, done);
    }

    /** Crea una vista nello schema, dalla query scritta. */
    public static void createView(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField name = new TextField();
        TextArea query = new TextArea("SELECT ");
        query.getStyleClass().add("mono");
        query.setPrefRowCount(6);
        GridPane form = form();
        row(form, 0, I18n.t("objects.name"), name);
        row(form, 1, I18n.t("objects.query"), query);
        String in = container(catalog, schema);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.createView"),
                I18n.t("objects.createIn", in == null ? profile.name() : in), form,
                () -> name.getText().isBlank() ? "" : plugin.createViewSql(in, name.getText().strip(),
                        query.getText()), List.of(name.textProperty(), query.textProperty())), openInEditor, done);
    }

    /** Crea una sequenza nello schema. */
    public static void createSequence(AppContext app, ConnectionProfile profile, String catalog, String schema,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField name = new TextField();
        TextField start = new TextField("1");
        TextField step = new TextField("1");
        GridPane form = form();
        row(form, 0, I18n.t("objects.name"), name);
        row(form, 1, I18n.t("objects.sequenceStart"), start);
        row(form, 2, I18n.t("objects.sequenceStep"), step);
        SequenceFields more = new SequenceFields(form, 3);
        String in = container(catalog, schema);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.createSequence"),
                I18n.t("objects.createIn", in == null ? profile.name() : in), form, () -> {
                    if (name.getText().isBlank()) {
                        return "";
                    }
                    return plugin.createSequenceSql(in, name.getText().strip(), number(start.getText(), 1),
                            number(step.getText(), 1), more.options());
                }, more.and(name.textProperty(), start.textProperty(), step.textProperty())), openInEditor, done);
    }

    /** I campi di una sequenza che si possono lasciare vuoti. */
    private static final class SequenceFields {
        private final TextField minimum = new TextField();
        private final TextField maximum = new TextField();
        private final TextField cache = new TextField();
        private final ComboBox<String> cycle = new ComboBox<>();

        SequenceFields(GridPane form, int first) {
            cycle.getItems().addAll(I18n.t("objects.sequenceUnchanged"), I18n.t("objects.sequenceCycleYes"),
                    I18n.t("objects.sequenceCycleNo"));
            cycle.getSelectionModel().select(0);
            row(form, first, I18n.t("objects.sequenceMin"), minimum);
            row(form, first + 1, I18n.t("objects.sequenceMax"), maximum);
            row(form, first + 2, I18n.t("objects.sequenceCache"), cache);
            row(form, first + 3, I18n.t("objects.sequenceCycle"), cycle);
        }

        SequenceOptions options() {
            int chosen = cycle.getSelectionModel().getSelectedIndex();
            return new SequenceOptions(integer(minimum.getText()), integer(maximum.getText()),
                    integer(cache.getText()), chosen <= 0 ? null : chosen == 1);
        }

        List<Observable> and(Observable... others) {
            List<Observable> all = new ArrayList<>(List.of(others));
            all.addAll(List.of(minimum.textProperty(), maximum.textProperty(), cache.textProperty(),
                    cycle.valueProperty()));
            return all;
        }
    }

    /** Il numero intero scritto, o {@code null} se il campo è vuoto o non è un numero. */
    private static BigInteger integer(String text) {
        String s = text.strip();
        return s.matches("-?[0-9]{1,38}") ? new BigInteger(s) : null;
    }

    /** Cambia incremento, minimo, massimo, cache e ciclo di una sequenza. */
    public static void alterSequence(AppContext app, ConnectionProfile profile, MetaNode sequence,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField step = new TextField();
        GridPane form = form();
        row(form, 0, I18n.t("objects.sequenceStep"), step);
        SequenceFields more = new SequenceFields(form, 1);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.alterSequence"),
                sequence.qualifiedName(), form, () -> {
                    BigInteger by = integer(step.getText());
                    return plugin.alterSequenceSql(sequence, by == null ? null : by.longValue(), more.options());
                }, more.and(step.textProperty())), openInEditor, done);
    }

    /** Porta la sequenza oltre il valore più alto di una colonna, scelta dall'utente. */
    public static void realignSequence(AppContext app, ConnectionProfile profile, MetaNode sequence,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField table = new TextField();
        TextField column = new TextField();
        GridPane form = form();
        row(form, 0, I18n.t("objects.sequenceTable"), table);
        row(form, 1, I18n.t("objects.sequenceColumn"), column);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("objects.realignSequence"));
        dialog.setHeaderText(I18n.t("objects.realignHeader", sequence.qualifiedName()));
        dialog.getDialogPane().setContent(form);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        Fx.focusOnShow(dialog, table);
        if (dialog.showAndWait().filter(b -> b == ButtonType.OK).isEmpty() || table.getText().isBlank()
                || column.getText().isBlank()) {
            return;
        }
        MetaNode from = new MetaNode(MetaKind.TABLE, table.getText().strip(), sequence.catalog(), sequence.schema(),
                null, null, "", false);
        String max = "SELECT MAX(" + plugin.quoteIdentifier(column.getText().strip()) + ") FROM "
                + plugin.qualified(from);
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().read(c -> {
                    try (var st = c.createStatement(); var rs = st.executeQuery(max)) {
                        java.math.BigDecimal value = rs.next() ? rs.getBigDecimal(1) : null;
                        return value == null ? BigInteger.ONE : value.toBigInteger().add(BigInteger.ONE);
                    }
                });
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), next -> SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(
                I18n.t("objects.realignSequence"), sequence.qualifiedName(),
                plugin.restartSequenceSql(sequence, next)), openInEditor, done),
                e -> Fx.error(I18n.t("objects.realignSequence"), e));
    }

    /** Vero se dell'oggetto si può creare un sinonimo. */
    public static boolean synonymTarget(DatabasePlugin plugin, MetaNode node) {
        return plugin != null && plugin.supportsSynonyms() && switch (node.kind()) {
            case TABLE, VIEW, MATERIALIZED_VIEW, SEQUENCE, PROCEDURE, FUNCTION, PACKAGE -> true;
            default -> false;
        };
    }

    /** Un sinonimo per ogni oggetto scelto: con uno solo si scrive il nome, con più di uno un prefisso. */
    public static void createSynonyms(AppContext app, ConnectionProfile profile, List<MetaNode> targets,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        boolean one = targets.size() == 1;
        TextField schema = new TextField(targets.getFirst().schema() == null ? "" : targets.getFirst().schema());
        TextField name = new TextField(one ? targets.getFirst().name() : "");
        CheckBox everyone = new CheckBox(I18n.t("objects.synonymPublic"));
        GridPane form = form();
        row(form, 0, I18n.t("objects.synonymSchema"), schema);
        row(form, 1, I18n.t(one ? "objects.name" : "objects.synonymPrefix"), name);
        if (plugin.supportsPublicSynonyms()) {
            row(form, 2, "", everyone);
        }
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.createSynonym"),
                one ? targets.getFirst().qualifiedName() : I18n.t("objects.count", targets.size()), form, () -> {
                    if (one && name.getText().isBlank()) {
                        return "";
                    }
                    return String.join("\n", targets.stream().map(t -> plugin.createSynonymSql(
                            schema.getText().strip(), one ? name.getText().strip() : name.getText().strip() + t.name(),
                            t, everyone.isSelected())).toList());
                }, List.of(schema.textProperty(), name.textProperty(), everyone.selectedProperty())), openInEditor,
                done);
    }

    /** Crea un indice sulla tabella: legge le colonne e le propone da scegliere. */
    public static void createIndex(AppContext app, ConnectionProfile profile, MetaNode table,
            Consumer<String> openInEditor, Runnable done) {
        Fx.on(tableInfo(app, profile, table), info -> createIndex(app, profile, info, openInEditor, done),
                e -> Fx.error(I18n.t("objects.createIndex"), e));
    }

    private static void createIndex(AppContext app, ConnectionProfile profile, TableInfo info,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField name = new TextField();
        CheckBox unique = new CheckBox(I18n.t("objects.unique"));
        List<CheckBox> columns = new ArrayList<>();
        List<String> chosen = new ArrayList<>();
        VBox columnBox = new VBox(4);
        String[] proposed = {""};
        for (var c : info.columns()) {
            CheckBox box = new CheckBox(c.name());
            box.setMnemonicParsing(false);
            box.selectedProperty().addListener((o, a, b) -> {
                if (b) {
                    chosen.add(c.name());
                } else {
                    chosen.remove(c.name());
                }
                // Il nome proposto segue le colonne finché l'utente non lo cambia a mano.
                if (name.getText().isBlank() || name.getText().equals(proposed[0])) {
                    proposed[0] = chosen.isEmpty() ? "" : info.table().name() + "_" + String.join("_", chosen);
                    name.setText(proposed[0]);
                }
            });
            columns.add(box);
            columnBox.getChildren().add(box);
        }
        ScrollPane scroll = new ScrollPane(columnBox);
        scroll.setPrefViewportHeight(Math.min(160, 24.0 * Math.max(1, columns.size())));
        scroll.setFitToWidth(true);
        GridPane form = form();
        row(form, 0, I18n.t("objects.name"), name);
        row(form, 1, "", unique);
        row(form, 2, I18n.t("object.columns"), scroll);
        List<Observable> deps = new ArrayList<>(List.of(name.textProperty(), unique.selectedProperty()));
        columns.forEach(c -> deps.add(c.selectedProperty()));
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.createIndex"),
                I18n.t("objects.createIndexHeader", info.table().qualifiedName()), form, () -> {
                    if (name.getText().isBlank() || chosen.isEmpty()) {
                        return "";
                    }
                    return plugin.createIndexSql(info.table(), new IndexDef(name.getText().strip(),
                            unique.isSelected(), chosen));
                }, deps), openInEditor, done);
    }

    // ---------------------------------------------- rinomina, elimina, svuota

    /** Rinomina l'oggetto; per una routine la conferma dice prima chi la usa. */
    public static void rename(AppContext app, ConnectionProfile profile, MetaNode node, Consumer<String> openInEditor,
            Runnable done) {
        if (Callers.routine(node)) {
            Fx.on(Callers.describe(app, profile, plugin(app, profile), node),
                    callers -> showRename(app, profile, node, "\n" + callers, openInEditor, done),
                    e -> Fx.error(I18n.t("objects.rename"), e));
        } else {
            showRename(app, profile, node, "", openInEditor, done);
        }
    }

    private static void showRename(AppContext app, ConnectionProfile profile, MetaNode node, String callers,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        TextField name = new TextField(node.name());
        GridPane form = form();
        row(form, 0, I18n.t("objects.newName"), name);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.rename"),
                I18n.t("objects.renameHeader", node.qualifiedName()) + callers, form,
                () -> name.getText().isBlank() || name.getText().strip().equals(node.name()) ? ""
                        : plugin.renameSql(node, name.getText().strip()), List.of(name.textProperty())),
                openInEditor, () -> {
                    RenamedObjects.renamed(app, profile, node, name.getText().strip());
                    if (done != null) {
                        done.run();
                    }
                });
    }

    /** Elimina gli oggetti, con {@code CASCADE} facoltativo se il dialetto lo ha. */
    public static void drop(AppContext app, ConnectionProfile profile, List<MetaNode> nodes,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        CheckBox cascade = new CheckBox(I18n.t("objects.cascade"));
        Label warning = new Label(I18n.t("objects.dropWarning"));
        warning.getStyleClass().add("object-warning");
        warning.setWrapText(true);
        VBox form = new VBox(8, warning);
        if (plugin.supportsDropCascade() && nodes.stream().anyMatch(n -> n.kind() != MetaKind.COLUMN)) {
            form.getChildren().add(cascade);
        }
        CheckBox purge = new CheckBox(I18n.t("objects.purge"));
        if (plugin.supportsPurge() && nodes.stream().anyMatch(n -> n.kind() == MetaKind.TABLE)) {
            Label bin = new Label(I18n.t("objects.purgeWarning"));
            bin.getStyleClass().add("object-warning");
            bin.setWrapText(true);
            bin.visibleProperty().bind(purge.selectedProperty());
            bin.managedProperty().bind(purge.selectedProperty());
            form.getChildren().addAll(purge, bin);
        }
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.drop"),
                I18n.t("objects.dropHeader", nodes.size() == 1 ? shownName(nodes.getFirst())
                        : I18n.t("objects.count", nodes.size())), form,
                () -> String.join("\n", nodes.stream().map(n -> purge.isSelected() && n.kind() == MetaKind.TABLE
                        ? plugin.purgeDropSql(n, cascade.isSelected())
                        : dropSql(plugin, n, cascade.isSelected())).toList()),
                List.of(cascade.selectedProperty(), purge.selectedProperty())), openInEditor, done);
    }

    /** Il nome da mostrare: una colonna ha davanti la sua tabella. */
    private static String shownName(MetaNode node) {
        return node.kind() == MetaKind.COLUMN && node.table() != null ? tableOf(node).qualifiedName() + "."
                + node.name() : node.qualifiedName();
    }

    private static MetaNode tableOf(MetaNode column) {
        return new MetaNode(MetaKind.TABLE, column.table(), column.catalog(), column.schema(), null, null, "", false);
    }

    /** L'istruzione che elimina l'oggetto: una colonna si toglie dalla sua tabella. */
    static String dropSql(DatabasePlugin plugin, MetaNode node, boolean cascade) {
        return node.kind() == MetaKind.COLUMN && node.table() != null
                ? plugin.dropColumnSql(tableOf(node), node.name()) : plugin.dropSql(node, cascade);
    }

    /** Svuota le tabelle. */
    public static void truncate(AppContext app, ConnectionProfile profile, List<MetaNode> tables,
            Consumer<String> openInEditor, Runnable done) {
        DatabasePlugin plugin = plugin(app, profile);
        Label warning = new Label(I18n.t("objects.truncateWarning"));
        warning.getStyleClass().add("object-warning");
        warning.setWrapText(true);
        SqlActionDialog.show(app, profile, new SqlActionDialog.Request(I18n.t("objects.truncate"),
                I18n.t("objects.truncateHeader", tables.size() == 1 ? tables.getFirst().qualifiedName()
                        : I18n.t("objects.count", tables.size())), new VBox(warning),
                () -> plugin.truncateTablesSql(tables), List.of()),
                openInEditor, done);
    }

    // ------------------------------------------------------------ filtri

    /**
     * Modifica il filtro di schemi e tabelle della connessione e lo salva.
     *
     * @param done chiamato dopo il salvataggio, per ricaricare l'albero
     */
    public static void editFilter(NavigatorStore store, WriteBehind writes, ConnectionProfile profile,
            Runnable done) {
        editFilter(store, writes, profile, false, done);
    }

    /**
     * Come sopra; con {@code listsDatabases} anche quali database mostrare, o solo quello del profilo.
     */
    public static void editFilter(NavigatorStore store, WriteBehind writes, ConnectionProfile profile,
            boolean listsDatabases, Runnable done) {
        ConnectionFilter current = store.filter(profile.id());
        TextField inSchemas = new TextField(current.includeSchemas());
        TextField outSchemas = new TextField(current.excludeSchemas());
        TextField inTables = new TextField(current.includeTables());
        TextField outTables = new TextField(current.excludeTables());
        for (TextField f : List.of(inSchemas, outSchemas, inTables, outTables)) {
            f.setPromptText(I18n.t("objects.filterPrompt"));
            f.setPrefColumnCount(28);
        }
        GridPane form = form();
        row(form, 0, I18n.t("objects.filterIncludeSchemas"), inSchemas);
        row(form, 1, I18n.t("objects.filterExcludeSchemas"), outSchemas);
        row(form, 2, I18n.t("objects.filterIncludeTables"), inTables);
        row(form, 3, I18n.t("objects.filterExcludeTables"), outTables);
        TextField databases = new TextField(current.databases());
        databases.setPromptText(I18n.t("objects.filterPrompt"));
        CheckBox profileOnly = new CheckBox(I18n.t("objects.filterProfileDatabaseOnly"));
        profileOnly.setSelected(current.profileDatabaseOnly());
        databases.disableProperty().bind(profileOnly.selectedProperty());
        if (listsDatabases) {
            row(form, 4, I18n.t("objects.filterDatabases"), databases);
            form.add(profileOnly, 1, 5);
        }
        Label help = new Label(I18n.t("objects.filterHelp"));
        help.getStyleClass().add("muted");
        help.setWrapText(true);
        // Senza, la finestra si allarga quanto il testo su una riga sola e OK esce dallo schermo.
        help.setPrefWidth(480);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("objects.filterTitle"));
        dialog.setHeaderText(I18n.t("objects.filterHeader", profile.name()));
        dialog.getDialogPane().setContent(new VBox(10, form, help));
        ButtonType clear = new ButtonType(I18n.t("objects.filterClear"), javafx.scene.control.ButtonBar.ButtonData.LEFT);
        dialog.getDialogPane().getButtonTypes().addAll(clear, ButtonType.OK, ButtonType.CANCEL);
        dialog.showAndWait().ifPresent(b -> {
            ConnectionFilter filter;
            if (b == clear) {
                filter = ConnectionFilter.NONE;
            } else if (b == ButtonType.OK) {
                filter = new ConnectionFilter(inSchemas.getText(), outSchemas.getText(), inTables.getText(),
                        outTables.getText(), databases.getText(), profileOnly.isSelected());
            } else {
                return;
            }
            // Il filtro vale subito; il file si scrive fuori dal thread JavaFX.
            Fx.on(store.setFilterLater(writes, profile.id(), filter), x -> { },
                    e -> Fx.error(I18n.t("objects.filterTitle"), e));
            done.run();
        });
    }

    // ------------------------------------------------------------ aiuti

    /** Le informazioni di una tabella dalla connessione dei metadati. */
    static CompletableFuture<TableInfo> tableInfo(AppContext app, ConnectionProfile profile, MetaNode table) {
        return app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().tableInfo(table);
            } catch (DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        });
    }

    private static long number(String text, long fallback) {
        try {
            return Long.parseLong(text.strip());
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static GridPane form() {
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.getStyleClass().add("object-form");
        return grid;
    }

    private static void row(GridPane grid, int row, String label, javafx.scene.Node field) {
        Label l = new Label(label);
        l.getStyleClass().add("object-form-label");
        grid.add(l, 0, row);
        grid.add(field, 1, row);
        GridPane.setHgrow(field, Priority.ALWAYS);
    }

    /** Vero se il tipo di oggetto si può rinominare dal navigator. */
    public static boolean renamable(MetaKind kind) {
        return switch (kind) {
            case TABLE, VIEW, MATERIALIZED_VIEW, INDEX, SEQUENCE, SCHEMA, COLUMN, PROCEDURE, FUNCTION -> true;
            default -> false;
        };
    }

    /** Vero se il tipo di oggetto si può eliminare dal navigator. */
    public static boolean droppable(MetaKind kind) {
        return !DatabasePlugin.objectKeyword(kind).isEmpty() && kind != MetaKind.CATALOG
                && kind != MetaKind.SYSTEM_TABLE;
    }

    /** Vero anche per la colonna di una tabella; quelle di una vista non si eliminano da sole. */
    public static boolean droppable(MetaNode node, MetaNode owner) {
        return droppable(node.kind()) || node.kind() == MetaKind.COLUMN && node.table() != null
                && owner.kind() == MetaKind.TABLE;
    }
}
