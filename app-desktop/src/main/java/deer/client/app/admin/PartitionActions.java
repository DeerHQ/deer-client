package deer.client.app.admin;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.admin.AdminDialect;
import deer.client.db.admin.AdminStatement;
import deer.client.db.admin.PartitionSupport;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;

/**
 * Le azioni sulle partizioni: crea, aggancia una tabella, stacca e togli,
 * ognuna con l'anteprima del DDL. Quali ci sono lo dice
 * {@link PartitionSupport}.
 */
public final class PartitionActions {
    private PartitionActions() {}

    /** Come il dialetto tratta le partizioni, se le tratta. */
    public static Optional<PartitionSupport> support(AppContext app, ConnectionProfile profile) {
        return RoleEditor.plugin(app, profile).flatMap(p -> p.admin().partitions());
    }

    private static AdminDialect admin(AppContext app, ConnectionProfile profile) {
        return RoleEditor.plugin(app, profile).orElseThrow().admin();
    }

    /** La tabella partizionata di una partizione o di una cartella di partizioni. */
    public static MetaNode parent(MetaNode node) {
        return node.partitionParent();
    }

    /** Crea una partizione della tabella. */
    public static AdminRunDialog create(AppContext app, ConnectionProfile profile, MetaNode table,
            Consumer<String> openInEditor, Runnable done) {
        AdminDialect admin = admin(app, profile);
        TextField name = new TextField(table.name() + "_");
        TextField bounds = new TextField();
        bounds.setPromptText(admin.partitions().map(PartitionSupport::boundsHint).orElse(""));
        GridPane form = form(name, I18n.t("admin.partition.name"), bounds, I18n.t("admin.partition.bounds"));
        return AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("admin.partition.createTitle", table.qualifiedName()), I18n.t("admin.partition.boundsHelp",
                        bounds.getPromptText()), form, () -> name.getText().isBlank() || bounds.getText().isBlank()
                                ? List.of()
                                : List.of(AdminStatement.of(admin.createPartitionSql(table, name.getText().strip(),
                                        bounds.getText()))),
                List.of(name.textProperty(), bounds.textProperty())), openInEditor, done);
    }

    /** Aggancia una tabella esistente come partizione. */
    public static AdminRunDialog attach(AppContext app, ConnectionProfile profile, MetaNode table,
            Consumer<String> openInEditor, Runnable done) {
        AdminDialect admin = admin(app, profile);
        TextField name = new TextField();
        TextField bounds = new TextField();
        bounds.setPromptText(admin.partitions().map(PartitionSupport::boundsHint).orElse(""));
        GridPane form = form(name, I18n.t("admin.partition.table"), bounds, I18n.t("admin.partition.bounds"));
        return AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("admin.partition.attachTitle", table.qualifiedName()), I18n.t("admin.partition.boundsHelp",
                        bounds.getPromptText()), form, () -> name.getText().isBlank() || bounds.getText().isBlank()
                                ? List.of()
                                : List.of(AdminStatement.of(admin.attachPartitionSql(table, new MetaNode(MetaKind.TABLE,
                                        name.getText().strip(), table.catalog(), table.schema(), null, null, "",
                                        false), bounds.getText()))),
                List.of(name.textProperty(), bounds.textProperty())), openInEditor, done);
    }

    /** Stacca una partizione, che resta come tabella. */
    public static AdminRunDialog detach(AppContext app, ConnectionProfile profile, MetaNode partition,
            Consumer<String> openInEditor, Runnable done) {
        AdminDialect admin = admin(app, profile);
        return AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("admin.partition.detachTitle", partition.qualifiedName()), I18n.t("admin.partition.detachHeader"), null,
                () -> List.of(AdminStatement.of(admin.detachPartitionSql(parent(partition), partition))), List.of()),
                openInEditor, done);
    }

    /** Toglie una partizione con i suoi dati. */
    public static AdminRunDialog drop(AppContext app, ConnectionProfile profile, MetaNode partition,
            Consumer<String> openInEditor, Runnable done) {
        AdminDialect admin = admin(app, profile);
        return AdminRunDialog.show(app, profile, new AdminRunDialog.Request(
                I18n.t("admin.partition.dropTitle", partition.qualifiedName()), I18n.t("admin.partition.dropHeader"), null,
                () -> List.of(AdminStatement.of(admin.dropPartitionSql(parent(partition), partition))), List.of()),
                openInEditor, done);
    }

    private static GridPane form(TextField a, String la, TextField b, String lb) {
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.addRow(0, new Label(la), a);
        grid.addRow(1, new Label(lb), b);
        GridPane.setHgrow(a, Priority.ALWAYS);
        GridPane.setHgrow(b, Priority.ALWAYS);
        return grid;
    }
}
