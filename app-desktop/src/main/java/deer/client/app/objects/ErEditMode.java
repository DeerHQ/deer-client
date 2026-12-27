package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.features.DdlDialect;
import deer.client.app.features.DdlScript;
import deer.client.app.features.ErChangeSet;
import deer.client.app.features.ErEditDialogs;
import deer.client.app.features.PluginDdlDialect;
import deer.client.app.features.TableDesigner;
import deer.client.app.features.TableRef;
import deer.client.app.features.TableSpec;
import deer.client.app.widgets.ErDiagramPane;
import deer.client.app.widgets.ErDiagramView;
import deer.client.app.widgets.ErTable;
import deer.client.core.ConnectionProfile;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Point2D;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.Separator;
import javafx.scene.control.ToggleButton;
import javafx.scene.control.Tooltip;

/**
 * La modalità di modifica del diagramma ER (forward engineering): con
 * «Modifica» acceso si aggiungono tabelle, si cambiano le colonne della
 * tabella scelta e si disegna una relazione scegliendo la tabella figlia e
 * poi la padre. Le modifiche si accumulano in un {@link ErChangeSet}, il
 * diagramma le mostra subito (le tabelle cambiate hanno un asterisco), e
 * «DDL…» apre lo script scritto con il dialetto del database: si legge, si
 * apre nell'editor o si esegue dopo la conferma, come le altre azioni che
 * cambiano il database. Dopo l'esecuzione il diagramma si rilegge.
 */
public final class ErEditMode {
    private final AppContext app;
    private final ConnectionProfile profile;
    private final String catalog;
    private final String schema;
    private final ErDiagramPane pane;
    private final Runnable reload;
    private final ErChangeSet changes;
    private final ToggleButton edit = new ToggleButton(I18n.t("er.edit.mode"));
    private final Button newTable = new Button(I18n.t("er.edit.newTable"));
    private final Button columns = new Button(I18n.t("er.edit.columns"));
    private final ToggleButton relation = new ToggleButton(I18n.t("er.edit.relation"));
    private final Button ddl = new Button(I18n.t("er.edit.ddl"));
    private final Button discard = new Button(I18n.t("er.edit.discard"));
    private final Label hint = new Label();
    private String relationChild;
    private final ChangeListener<ErTable> picker = (o, a, b) -> picked(b);

    ErEditMode(AppContext app, ConnectionProfile profile, String catalog, String schema, ErDiagramPane pane,
            List<TableInfo> infos, Runnable reload) {
        this.app = app;
        this.profile = profile;
        this.catalog = catalog;
        this.schema = schema;
        this.pane = pane;
        this.reload = reload;
        this.changes = new ErChangeSet(infos);
        edit.setTooltip(new Tooltip(I18n.t("er.edit.modeTip")));
        newTable.setTooltip(new Tooltip(I18n.t("er.edit.newTableTip")));
        columns.setTooltip(new Tooltip(I18n.t("er.edit.columnsTip")));
        relation.setTooltip(new Tooltip(I18n.t("er.edit.relationTip")));
        ddl.setTooltip(new Tooltip(I18n.t("er.edit.ddlTip")));
        hint.getStyleClass().add("er-pending-hint");
        newTable.setOnAction(e -> newTable());
        columns.setOnAction(e -> editColumns());
        relation.selectedProperty().addListener((o, a, b) -> {
            relationChild = null;
            hint.setText(b ? I18n.t("er.edit.pickChild") : "");
        });
        ddl.setOnAction(e -> showDdl());
        discard.setOnAction(e -> {
            if (changes.isDirty() && Fx.confirm(I18n.t("er.edit.discard"), I18n.t("er.edit.discardConfirm"))) {
                changes.discard();
                refresh(null);
            }
        });
        edit.selectedProperty().addListener((o, a, b) -> update());
        pane.getView().selectedTableProperty().addListener(picker);
        pane.addToolbarItems(new Separator(), edit, newTable, columns, relation, ddl, discard, hint);
        update();
    }

    /** Le modifiche accumulate. */
    public ErChangeSet changes() {
        return changes;
    }

    /** Accende o spegne la modalità di modifica. */
    public void setEditing(boolean on) {
        edit.setSelected(on);
    }

    /** Lo script DDL delle modifiche accumulate, nel dialetto del database. */
    public String script() {
        return DdlScript.join(changes.statements(dialect()));
    }

    private DdlDialect dialect() {
        return PluginDdlDialect.forProfile(app, profile);
    }

    private void update() {
        boolean on = edit.isSelected();
        for (var n : List.of(newTable, columns, relation, ddl, discard)) {
            n.setVisible(on);
            n.setManaged(on);
        }
        if (!on) {
            relation.setSelected(false);
        }
        boolean dirty = changes.isDirty();
        ddl.setDisable(!dirty);
        discard.setDisable(!dirty);
        hint.setText(on && dirty ? I18n.t("er.edit.pending") : relation.isSelected() ? hint.getText() : "");
    }

    private void newTable() {
        TableSpec empty = new TableSpec(new TableRef(catalog, schema, ""), List.of(), List.of(), List.of(), "");
        ErEditDialogs.table(empty, true, TableDesigner.COMMON_TYPES).ifPresent(r -> {
            try {
                String key = changes.addTable(new TableSpec(new TableRef(catalog, schema, r.name()), r.columns(),
                        List.of(), List.of(), ""));
                refresh(key);
            } catch (IllegalArgumentException ex) {
                Fx.error(I18n.t("er.edit.newTable"), ex);
            }
        });
    }

    private void editColumns() {
        ErTable t = pane.getView().getSelectedTable();
        if (t == null) {
            Fx.info(I18n.t("er.edit.columns"), I18n.t("er.edit.selectTable"));
            return;
        }
        if (changes.isView(t.id())) {
            Fx.info(I18n.t("er.edit.columns"), I18n.t("er.edit.viewReadOnly"));
            return;
        }
        TableSpec spec = changes.table(t.id()).orElseThrow();
        ErEditDialogs.table(spec, false, TableDesigner.COMMON_TYPES).ifPresent(r -> {
            try {
                changes.setColumns(t.id(), r.columns());
                refresh(t.id());
            } catch (IllegalArgumentException ex) {
                Fx.error(I18n.t("er.edit.columns"), ex);
            }
        });
    }

    /** Una tabella scelta nel diagramma: in modalità relazione, prima la figlia e poi la padre. */
    private void picked(ErTable table) {
        if (!relation.isSelected() || table == null) {
            return;
        }
        if (relationChild == null) {
            relationChild = table.id();
            hint.setText(I18n.t("er.edit.pickParent", table.name()));
            return;
        }
        String child = relationChild;
        relationChild = null;
        relation.setSelected(false);
        addRelation(child, table.id());
    }

    /** Disegna una relazione tra due tabelle del diagramma: chiede le colonne e la aggiunge alle modifiche. */
    public void addRelation(String childKey, String parentKey) {
        TableSpec child = changes.table(childKey).orElse(null);
        TableSpec parent = changes.table(parentKey).orElse(null);
        if (child == null || parent == null || parent.columns().isEmpty()) {
            return;
        }
        ErEditDialogs.relation(child, parent).ifPresent(r -> {
            try {
                changes.addRelation(childKey, r.childColumns(), parentKey, r.parentColumns(), r.name(), r.onDelete());
                refresh(childKey);
            } catch (IllegalArgumentException ex) {
                Fx.error(I18n.t("er.edit.relationTitle"), ex);
            }
        });
    }

    /** Mostra il diagramma con le modifiche, tenendo le posizioni; una tabella nuova va a destra delle altre. */
    private void refresh(String focus) {
        ErDiagramView view = pane.getView();
        Map<String, Point2D> positions = new HashMap<>(view.getPositions());
        var notes = new ArrayList<>(view.getNotes());
        var notation = view.getNotation();
        view.selectedTableProperty().removeListener(picker);
        pane.setModel(changes.toModel());
        view.setNotation(notation);
        double right = positions.values().stream().mapToDouble(Point2D::getX).max().orElse(0);
        double top = positions.values().stream().mapToDouble(Point2D::getY).min().orElse(0);
        for (String key : changes.createdTables()) {
            if (!positions.containsKey(key)) {
                right += 320;
                positions.put(key, new Point2D(right, top));
            }
        }
        view.applyLayout(positions, notes);
        if (focus != null) {
            view.select(focus);
        }
        view.selectedTableProperty().addListener(picker);
        update();
    }

    private void showDdl() {
        String sql = script();
        if (sql.isBlank()) {
            return;
        }
        SqlActionDialog.show(app, profile, SqlActionDialog.Request.of(I18n.t("er.edit.ddlTitle"),
                I18n.t("er.edit.ddlHeader", profile.name()), sql), null, reload);
    }
}
