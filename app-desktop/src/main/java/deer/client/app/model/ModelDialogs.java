package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.TypeSize;
import deer.client.app.ui.A11y;
import deer.client.db.LogicalType;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.TreeMap;
import java.util.function.Function;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Window;
import javafx.util.StringConverter;

/**
 * Le finestre del progettista del modello: l'entità con attributi, chiavi e
 * indici; la relazione tra due entità; l'elenco delle relazioni. Non salvano
 * niente: restituiscono il modello come lo vuole l'utente, controllato con
 * {@link ModelCheck}; chi le apre lo registra nell'annulla.
 */
final class ModelDialogs {
    /** Le regole in cancellazione proposte. */
    static final List<String> RULES = List.of("NO ACTION", "RESTRICT", "CASCADE", "SET NULL");

    private ModelDialogs() {}

    // ------------------------------------------------------------------ entità

    /**
     * La finestra di un'entità nuova ({@code entity} {@code null}) o esistente.
     *
     * @return il modello con l'entità, se l'utente conferma
     */
    static Optional<DataModel> entity(Window owner, DataModel model, Entity entity) {
        boolean isNew = entity == null;
        Entity base = isNew ? Entity.of("", List.of(Attribute.of("id", LogicalType.of(LogicalType.Kind.INTEGER),
                true)), List.of("id")) : entity;
        Dialog<ButtonType> dialog = dialog(owner, isNew ? I18n.t("model.entity.new")
                : I18n.t("model.entity.edit", base.name()));
        TextField name = A11y.name(new TextField(base.name()), I18n.t("model.entity.name"));
        name.setPromptText(I18n.t("model.entity.name"));
        TextField comment = A11y.name(new TextField(base.comment()), I18n.t("model.entity.comment"));
        comment.setPromptText(I18n.t("model.entity.comment"));
        HBox.setHgrow(comment, javafx.scene.layout.Priority.ALWAYS);

        List<AttributeRow> rows = new ArrayList<>();
        GridPane attributes = grid();
        Runnable[] relayout = new Runnable[1];
        relayout[0] = () -> {
            attributes.getChildren().clear();
            attributes.addRow(0, header("model.attr.name"), header("model.attr.type"), header("model.attr.length"),
                    header("model.attr.required"), header("model.attr.pk"), header("model.attr.default"),
                    header("model.attr.comment"), new Label());
            for (int i = 0; i < rows.size(); i++) {
                AttributeRow r = rows.get(i);
                Button remove = small("−", I18n.t("model.attr.remove"), () -> {
                    rows.remove(r);
                    relayout[0].run();
                });
                attributes.addRow(i + 1, r.name, r.type, r.length, r.required, r.pk, r.def, r.comment, remove);
            }
        };
        for (Attribute a : base.attributes()) {
            rows.add(new AttributeRow(a, base.inPrimaryKey(a.name())));
        }
        relayout[0].run();
        Button addAttribute = new Button(I18n.t("model.attr.add"));
        addAttribute.setOnAction(e -> {
            rows.add(new AttributeRow(Attribute.of("", LogicalType.text(100), false), false));
            relayout[0].run();
            rows.getLast().name.requestFocus();
        });

        List<KeyRow> keys = new ArrayList<>();
        GridPane keyGrid = grid();
        Runnable[] relayoutKeys = new Runnable[1];
        relayoutKeys[0] = () -> {
            keyGrid.getChildren().clear();
            keyGrid.addRow(0, header("model.key.name"), header("model.key.kind"), header("model.key.columns"),
                    new Label());
            for (int i = 0; i < keys.size(); i++) {
                KeyRow k = keys.get(i);
                Button remove = small("−", I18n.t("model.key.remove"), () -> {
                    keys.remove(k);
                    relayoutKeys[0].run();
                });
                keyGrid.addRow(i + 1, k.name, k.kind, k.columns, remove);
            }
        };
        base.uniques().forEach(u -> keys.add(new KeyRow(u.name(), KeyKind.UNIQUE, u.columns())));
        base.indexes().forEach(i -> keys.add(new KeyRow(i.name(), i.unique() ? KeyKind.UNIQUE_INDEX
                : KeyKind.INDEX, i.columns())));
        relayoutKeys[0].run();
        Button addKey = new Button(I18n.t("model.key.add"));
        addKey.setOnAction(e -> {
            keys.add(new KeyRow("", KeyKind.INDEX, List.of()));
            relayoutKeys[0].run();
        });

        ScrollPane scroll = new ScrollPane(attributes);
        scroll.setFitToWidth(true);
        scroll.setPrefSize(860, 280);
        ScrollPane keyScroll = new ScrollPane(keyGrid);
        keyScroll.setFitToWidth(true);
        keyScroll.setPrefSize(860, 110);
        HBox top = new HBox(8, label(I18n.t("model.entity.name"), name), name,
                label(I18n.t("model.entity.comment"), comment), comment);
        top.setAlignment(Pos.CENTER_LEFT);
        Label keysTitle = new Label(I18n.t("model.key.title"));
        keysTitle.getStyleClass().add("feature-subtitle");
        Label hint = new Label(I18n.t("model.attr.typesHint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        VBox box = new VBox(8, top, scroll, new HBox(8, addAttribute, hint), keysTitle, keyScroll, addKey);
        box.setPadding(new Insets(8));
        dialog.getDialogPane().setContent(box);
        javafx.application.Platform.runLater(name::requestFocus);
        while (true) {
            Optional<ButtonType> b = dialog.showAndWait();
            if (b.isEmpty() || b.get() != ButtonType.OK) {
                return Optional.empty();
            }
            try {
                List<Attribute> attrs = new ArrayList<>();
                List<String> pk = new ArrayList<>();
                Map<String, String> retainedKeyColumns = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
                for (AttributeRow r : rows) {
                    Attribute a = r.toAttribute();
                    attrs.add(a);
                    if (r.pk.isSelected()) {
                        if (base.inPrimaryKey(r.original)) {
                            retainedKeyColumns.put(r.original, a.name());
                        } else {
                            pk.add(a.name());
                        }
                    }
                }
                pk.addAll(0, base.primaryKey().stream().map(retainedKeyColumns::get)
                        .filter(Objects::nonNull).toList());
                List<DataModel.Unique> uniques = new ArrayList<>();
                List<DataModel.Index> indexes = new ArrayList<>();
                for (KeyRow k : keys) {
                    List<String> cols = k.columnList();
                    switch (k.kind.getValue()) {
                        case UNIQUE -> uniques.add(new DataModel.Unique(k.name.getText(), cols));
                        case UNIQUE_INDEX -> indexes.add(new DataModel.Index(k.name.getText(), true, cols));
                        default -> indexes.add(new DataModel.Index(k.name.getText(), false, cols));
                    }
                }
                Entity edited = new Entity(name.getText(), comment.getText(), base.x(), base.y(), attrs, pk,
                        uniques, indexes);
                if (isNew && model.entity(edited.name()).isPresent()) {
                    throw new IllegalArgumentException(I18n.t("model.entity.exists", edited.name()));
                }
                DataModel next = isNew ? model.withEntity(edited) : renameAttributes(model.replaceEntity(
                        base.name(), edited), base, edited, rows);
                List<String> problems = ModelDesignerWindow.problems(next);
                if (!problems.isEmpty()) {
                    throw new IllegalArgumentException(String.join("\n", problems));
                }
                return Optional.of(next);
            } catch (IllegalArgumentException e) {
                Fx.error(dialog.getTitle(), e);
            }
        }
    }

    /** Le relazioni seguono gli attributi rinominati nella finestra. */
    private static DataModel renameAttributes(DataModel model, Entity before, Entity after, List<AttributeRow> rows) {
        java.util.Map<String, String> renamed = new java.util.HashMap<>();
        for (AttributeRow r : rows) {
            if (r.original != null && !r.original.equals(r.name.getText().strip())) {
                renamed.put(r.original.toLowerCase(Locale.ROOT), r.name.getText().strip());
            }
        }
        if (renamed.isEmpty()) {
            return model;
        }
        Function<List<String>, List<String>> map = cols -> cols.stream()
                .map(c -> renamed.getOrDefault(c.toLowerCase(Locale.ROOT), c)).toList();
        DataModel out = model;
        for (Relationship r : model.relationships()) {
            boolean child = r.from().equalsIgnoreCase(after.name());
            boolean parent = r.to().equalsIgnoreCase(after.name());
            if (child || parent) {
                out = out.withRelationship(new Relationship(r.name(), r.from(),
                        child ? map.apply(r.fromAttributes()) : r.fromAttributes(), r.to(),
                        parent ? map.apply(r.toAttributes()) : r.toAttributes(), r.cardinality(), r.onDelete(),
                        r.onUpdate(), r.junction()));
            }
        }
        return out;
    }

    /** Il genere di una riga di chiavi e indici. */
    enum KeyKind {
        UNIQUE, INDEX, UNIQUE_INDEX;

        String label() {
            return switch (this) {
                case UNIQUE -> I18n.t("model.key.unique");
                case INDEX -> I18n.t("model.key.index");
                case UNIQUE_INDEX -> I18n.t("model.key.uniqueIndex");
            };
        }
    }

    /** Una riga di vincoli e indici. */
    private static final class KeyRow {
        final TextField name = A11y.name(new TextField(), I18n.t("model.key.name"));
        final ComboBox<KeyKind> kind = A11y.name(new ComboBox<>(), I18n.t("model.key.kind"));
        final TextField columns = A11y.name(new TextField(), I18n.t("model.key.columns"));

        KeyRow(String n, KeyKind k, List<String> cols) {
            name.setText(n);
            name.setPrefColumnCount(16);
            kind.getItems().setAll(KeyKind.values());
            kind.setValue(k);
            kind.setConverter(converter(KeyKind::label));
            columns.setText(String.join(", ", cols));
            columns.setPromptText(I18n.t("model.key.columnsPrompt"));
            columns.setPrefColumnCount(28);
        }

        List<String> columnList() {
            return java.util.Arrays.stream(columns.getText().split(",")).map(String::strip)
                    .filter(s -> !s.isEmpty()).toList();
        }
    }

    /** Una riga della finestra dell'entità. */
    private static final class AttributeRow {
        final String original;
        final boolean nullablePrimaryKey;
        final DataModel.Generation generation;
        final TextField name = A11y.name(new TextField(), I18n.t("model.attr.name"));
        final ComboBox<LogicalType.Kind> type = A11y.name(new ComboBox<>(), I18n.t("model.attr.type"));
        final TextField length = A11y.name(new TextField(), I18n.t("model.attr.length"));
        final CheckBox required = A11y.name(new CheckBox(), I18n.t("model.attr.required"));
        final CheckBox pk = A11y.name(new CheckBox(), I18n.t("model.attr.pk"));
        final TextField def = A11y.name(new TextField(), I18n.t("model.attr.default"));
        final TextField comment = A11y.name(new TextField(), I18n.t("model.attr.comment"));

        AttributeRow(Attribute a, boolean inPk) {
            original = a.name().isEmpty() ? null : a.name();
            nullablePrimaryKey = inPk && a.nullablePrimaryKey();
            generation = a.generation();
            name.setText(a.name());
            name.setPrefColumnCount(12);
            type.getItems().setAll(LogicalType.Kind.values());
            type.setConverter(converter(LogicalType.Kind::id));
            LogicalType t;
            try {
                t = a.logicalType();
            } catch (IllegalArgumentException e) {
                t = LogicalType.text(0);
            }
            type.setValue(t.kind());
            length.setText(t.kind() == LogicalType.Kind.DECIMAL && t.length() > 0 ? t.length() + "," + t.scale()
                    : t.length() > 0 ? String.valueOf(t.length()) : "");
            length.setPrefColumnCount(5);
            TypeSize.follow(type.valueProperty(), AttributeRow::size, length.textProperty(), null);
            length.setTooltip(new Tooltip(I18n.t("model.attr.lengthTip")));
            required.setSelected(a.required() || inPk && !nullablePrimaryKey);
            pk.setSelected(inPk);
            pk.selectedProperty().addListener((o, x, y) -> {
                if (y) {
                    required.setSelected(true);
                }
            });
            def.setText(generation == null ? a.defaultValue() : generation.clause());
            def.setEditable(generation == null);
            def.setPrefColumnCount(8);
            comment.setText(a.comment());
            comment.setPrefColumnCount(14);
        }

        private static TypeSize.Use size(LogicalType.Kind k) {
            return k == LogicalType.Kind.DECIMAL ? TypeSize.Use.DECIMAL
                    : k != null && k.hasLength() ? TypeSize.Use.TEXT : TypeSize.Use.NONE;
        }

        Attribute toAttribute() {
            LogicalType.Kind k = type.getValue() == null ? LogicalType.Kind.TEXT : type.getValue();
            String l = length.getText().strip();
            String written = l.isEmpty() ? k.id() : k.id() + "(" + l.replace(" ", "") + ")";
            LogicalType t = LogicalType.parse(written);
            boolean key = pk.isSelected();
            boolean mandatory = required.isSelected() || key && !nullablePrimaryKey;
            return new Attribute(name.getText(), t.toString(), mandatory, generation == null ? def.getText() : "",
                    comment.getText(), key && !mandatory, generation);
        }
    }

    // ------------------------------------------------------------------ relazioni

    /**
     * La finestra di una relazione nuova ({@code relationship} {@code null})
     * o esistente. Gli attributi del figlio che non ci sono si creano, con il
     * tipo dell'attributo puntato.
     *
     * @param child l'entità proposta come figlia, o {@code null}
     */
    static Optional<DataModel> relationship(Window owner, DataModel model, Relationship relationship, String child) {
        List<String> names = model.entities().stream().map(Entity::name).toList();
        if (names.isEmpty()) {
            Fx.info(I18n.t("model.rel.title"), I18n.t("model.rel.noEntities"));
            return Optional.empty();
        }
        Dialog<ButtonType> dialog = dialog(owner, I18n.t("model.rel.title"));
        ComboBox<String> from = A11y.name(new ComboBox<>(), I18n.t("model.rel.child"));
        ComboBox<String> to = A11y.name(new ComboBox<>(), I18n.t("model.rel.parent"));
        from.getItems().setAll(names);
        to.getItems().setAll(names);
        ComboBox<Cardinality> cardinality = A11y.name(new ComboBox<>(), I18n.t("model.rel.cardinality"));
        cardinality.getItems().setAll(Cardinality.values());
        cardinality.setConverter(converter(c -> switch (c) {
            case ONE_TO_MANY -> I18n.t("model.rel.oneToMany");
            case ONE_TO_ONE -> I18n.t("model.rel.oneToOne");
            case MANY_TO_MANY -> I18n.t("model.rel.manyToMany");
        }));
        TextField name = A11y.name(new TextField(), I18n.t("model.rel.name"));
        TextField junction = A11y.name(new TextField(), I18n.t("model.rel.junction"));
        ComboBox<String> onDelete = A11y.name(new ComboBox<>(), I18n.t("model.rel.onDelete"));
        onDelete.getItems().setAll(RULES);
        if (relationship != null) {
            from.setValue(model.entity(relationship.from()).map(Entity::name).orElse(relationship.from()));
            to.setValue(model.entity(relationship.to()).map(Entity::name).orElse(relationship.to()));
            cardinality.setValue(relationship.cardinality());
            name.setText(relationship.name());
            junction.setText(relationship.junction());
            onDelete.setValue(relationship.onDelete());
            name.setDisable(true);
        } else {
            String c = child != null && names.contains(child) ? child : names.getFirst();
            from.setValue(c);
            to.setValue(names.stream().filter(n -> !n.equals(c)).findFirst().orElse(c));
            cardinality.setValue(Cardinality.ONE_TO_MANY);
            onDelete.setValue("NO ACTION");
        }
        GridPane mapping = grid();
        List<ComboBox<String>> childColumns = new ArrayList<>();
        Label junctionLabel = label(I18n.t("model.rel.junction"), junction);
        Runnable rebuild = () -> {
            mapping.getChildren().clear();
            childColumns.clear();
            boolean nm = cardinality.getValue() == Cardinality.MANY_TO_MANY;
            junction.setVisible(nm);
            junction.setManaged(nm);
            junctionLabel.setVisible(nm);
            junctionLabel.setManaged(nm);
            if (relationship == null && from.getValue() != null && to.getValue() != null) {
                name.setText(nm ? from.getValue() + "_" + to.getValue() : "fk_" + from.getValue() + "_" + to.getValue());
            }
            Entity p = model.entity(to.getValue() == null ? "" : to.getValue()).orElse(null);
            Entity c = model.entity(from.getValue() == null ? "" : from.getValue()).orElse(null);
            if (nm || p == null || c == null) {
                if (nm) {
                    Label l = new Label(I18n.t("model.rel.junctionHint"));
                    l.setWrapText(true);
                    l.getStyleClass().add("muted");
                    mapping.add(l, 0, 0, 2, 1);
                }
                return;
            }
            List<String> key = relationship != null && !relationship.toAttributes().isEmpty()
                    && relationship.to().equalsIgnoreCase(p.name()) ? relationship.toAttributes()
                    : p.primaryKey().isEmpty() ? List.of(p.attributes().getFirst().name()) : p.primaryKey();
            mapping.addRow(0, header("model.rel.parentAttr"), header("model.rel.childAttr"));
            for (int i = 0; i < key.size(); i++) {
                ComboBox<String> box = A11y.name(new ComboBox<>(), I18n.t("model.rel.childAttr"));
                box.setEditable(true);
                c.attributes().forEach(a -> box.getItems().add(a.name()));
                String proposed = relationship != null && i < relationship.fromAttributes().size()
                        && relationship.from().equalsIgnoreCase(c.name()) ? relationship.fromAttributes().get(i)
                        : p.name().toLowerCase(Locale.ROOT) + "_" + key.get(i);
                box.setValue(c.attribute(proposed).map(Attribute::name).orElse(proposed));
                box.setPrefWidth(220);
                box.setUserData(key.get(i));
                childColumns.add(box);
                mapping.addRow(i + 1, new Label(p.name() + "." + key.get(i)), box);
            }
        };
        from.valueProperty().addListener((o, a, b) -> rebuild.run());
        to.valueProperty().addListener((o, a, b) -> rebuild.run());
        cardinality.valueProperty().addListener((o, a, b) -> rebuild.run());
        rebuild.run();
        GridPane form = grid();
        form.addRow(0, label(I18n.t("model.rel.child"), from), from, label(I18n.t("model.rel.parent"), to), to);
        form.addRow(1, label(I18n.t("model.rel.cardinality"), cardinality), cardinality,
                label(I18n.t("model.rel.name"), name), name);
        form.addRow(2, label(I18n.t("model.rel.onDelete"), onDelete), onDelete, junctionLabel, junction);
        Label hint = new Label(I18n.t("model.rel.newAttrHint"));
        hint.getStyleClass().add("muted");
        hint.setWrapText(true);
        VBox box = new VBox(10, form, mapping, hint);
        box.setPadding(new Insets(8));
        box.setPrefWidth(620);
        dialog.getDialogPane().setContent(box);
        while (true) {
            Optional<ButtonType> b = dialog.showAndWait();
            if (b.isEmpty() || b.get() != ButtonType.OK) {
                return Optional.empty();
            }
            try {
                List<String> parentAttrs = new ArrayList<>();
                List<String> childAttrs = new ArrayList<>();
                for (ComboBox<String> c : childColumns) {
                    String v = c.getEditor().getText() == null || c.getEditor().getText().isBlank() ? c.getValue()
                            : c.getEditor().getText();
                    childAttrs.add(v == null ? "" : v.strip());
                    parentAttrs.add((String) c.getUserData());
                }
                Relationship r = new Relationship(name.getText(), from.getValue(), childAttrs, to.getValue(),
                        parentAttrs, cardinality.getValue(), onDelete.getValue(),
                        relationship == null ? null : relationship.onUpdate(), junction.getText());
                DataModel next = withRelationship(relationship == null ? model
                        : model.withoutRelationship(relationship.name()), r);
                if (relationship == null && model.relationship(r.name()).isPresent()) {
                    throw new IllegalArgumentException(I18n.t("model.rel.exists", r.name()));
                }
                List<String> problems = ModelDesignerWindow.problems(next);
                if (!problems.isEmpty()) {
                    throw new IllegalArgumentException(String.join("\n", problems));
                }
                return Optional.of(next);
            } catch (IllegalArgumentException e) {
                Fx.error(dialog.getTitle(), e);
            }
        }
    }

    /**
     * Il modello con la relazione; gli attributi della chiave esterna che il
     * figlio non ha si aggiungono, con il tipo dell'attributo puntato e
     * facoltativi.
     */
    static DataModel withRelationship(DataModel model, Relationship r) {
        DataModel out = model;
        if (r.cardinality() != Cardinality.MANY_TO_MANY) {
            Entity child = model.entity(r.from()).orElse(null);
            Entity parent = model.entity(r.to()).orElse(null);
            if (child != null && parent != null) {
                List<Attribute> attrs = new ArrayList<>(child.attributes());
                for (int i = 0; i < r.fromAttributes().size() && i < r.toAttributes().size(); i++) {
                    String col = r.fromAttributes().get(i);
                    if (child.attribute(col).isEmpty() && !col.isBlank()) {
                        Attribute target = parent.attribute(r.toAttributes().get(i)).orElse(null);
                        attrs.add(new Attribute(col, target == null ? "integer" : target.type(), false, "", ""));
                    }
                }
                out = out.withEntity(child.withAttributes(attrs));
            }
        }
        return out.withRelationship(r);
    }

    /** L'elenco delle relazioni, con modifica ed eliminazione. */
    static Optional<DataModel> relationships(Window owner, DataModel model) {
        Dialog<ButtonType> dialog = dialog(owner, I18n.t("model.rels.title"));
        DataModel[] current = {model};
        ListView<Relationship> list = A11y.name(new ListView<>(), I18n.t("model.rels.title"));
        list.setPlaceholder(new Label(I18n.t("model.rels.none")));
        list.setCellFactory(v -> new javafx.scene.control.ListCell<>() {
            @Override
            protected void updateItem(Relationship r, boolean empty) {
                super.updateItem(r, empty);
                setText(empty || r == null ? null : r.name() + "  ·  " + r.from() + " → " + r.to() + "  ("
                        + r.cardinality().symbol() + ")");
            }
        });
        list.getItems().setAll(model.relationships());
        list.setPrefSize(520, 260);
        Button edit = new Button(I18n.t("model.rels.edit"));
        Button delete = new Button(I18n.t("model.rels.delete"));
        edit.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        delete.disableProperty().bind(list.getSelectionModel().selectedItemProperty().isNull());
        edit.setOnAction(e -> relationship(owner, current[0], list.getSelectionModel().getSelectedItem(), null)
                .ifPresent(m -> {
                    current[0] = m;
                    list.getItems().setAll(m.relationships());
                }));
        delete.setOnAction(e -> {
            Relationship r = list.getSelectionModel().getSelectedItem();
            current[0] = current[0].withoutRelationship(r.name());
            list.getItems().setAll(current[0].relationships());
        });
        VBox box = new VBox(8, list, new HBox(8, edit, delete));
        box.setPadding(new Insets(8));
        dialog.getDialogPane().setContent(box);
        Optional<ButtonType> b = dialog.showAndWait();
        return b.isPresent() && b.get() == ButtonType.OK && current[0] != model ? Optional.of(current[0])
                : Optional.empty();
    }

    // ------------------------------------------------------------------ aiuti

    /** Un dialogo con OK e Annulla, figlio della finestra del progettista e con i suoi fogli di stile. */
    static Dialog<ButtonType> dialog(Window owner, String title) {
        Dialog<ButtonType> dialog = new Dialog<>();
        if (owner != null) {
            dialog.initOwner(owner);
            if (owner.getScene() != null) {
                dialog.getDialogPane().getStylesheets().addAll(owner.getScene().getStylesheets());
            }
        }
        dialog.setTitle(title);
        dialog.setResizable(true);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        return dialog;
    }

    private static GridPane grid() {
        GridPane grid = new GridPane();
        grid.setHgap(6);
        grid.setVgap(4);
        return grid;
    }

    private static Label header(String key) {
        Label l = new Label(I18n.t(key));
        l.getStyleClass().add("feature-subtitle");
        return l;
    }

    static Label label(String text, javafx.scene.Node field) {
        Label l = new Label(text);
        A11y.labelled(l, field);
        return l;
    }

    private static Button small(String text, String tip, Runnable action) {
        Button b = new Button(text);
        b.setTooltip(new Tooltip(tip));
        A11y.name(b, tip);
        b.setOnAction(e -> action.run());
        return b;
    }

    static <T> StringConverter<T> converter(Function<T, String> text) {
        return new StringConverter<>() {
            @Override
            public String toString(T value) {
                return value == null ? "" : text.apply(value);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }
}
