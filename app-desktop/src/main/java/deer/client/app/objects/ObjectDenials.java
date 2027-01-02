package deer.client.app.objects;

import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.admin.Permission;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Function;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.Node;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/** I divieti e i permessi sulle colonne di un oggetto, che l'elenco dei permessi concessi non mostra. */
final class ObjectDenials {
    private ObjectDenials() {}

    /** Vuoto dove il motore non li elenca o non si possono leggere. */
    static CompletableFuture<List<Permission>> read(AppContext app, ConnectionProfile profile, DatabasePlugin plugin,
            MetaNode node) {
        if (plugin.admin().permissionLevels().isEmpty()) {
            return CompletableFuture.completedFuture(List.of());
        }
        String owner = node.schema() == null || node.schema().isEmpty() ? node.catalog() : node.schema();
        return app.sessions().connect(profile)
                .thenCompose(s -> s.readAside(c -> plugin.admin().permissions(c).permissions().stream()
                        .filter(p -> p.denied() || !p.on().column().isEmpty())
                        .filter(p -> p.on().name().equalsIgnoreCase(node.name())
                                && p.on().schema().equalsIgnoreCase(owner == null ? "" : owner))
                        .toList()))
                .exceptionally(e -> List.of());
    }

    static Node below(Node grants, List<Permission> more) {
        if (more.isEmpty()) {
            return grants;
        }
        TableView<Permission> table = A11y.name(new TableView<>(FXCollections.observableArrayList(more)),
                I18n.t("objects.denials"));
        column(table, "objects.grantee", Permission::grantee);
        column(table, "objects.privilege", Permission::privilege);
        column(table, "admin.perm.column", p -> p.on().column());
        column(table, "admin.perm.state", p -> p.denied() ? I18n.t("admin.perm.deny") : I18n.t("admin.perm.valid"));
        VBox box = new VBox(6, grants, new Label(I18n.t("objects.denials")), table);
        VBox.setVgrow(table, Priority.ALWAYS);
        return box;
    }

    private static void column(TableView<Permission> table, String key, Function<Permission, String> value) {
        TableColumn<Permission, String> column = new TableColumn<>(I18n.t(key));
        column.setCellValueFactory(c -> new ReadOnlyStringWrapper(value.apply(c.getValue())));
        column.setPrefWidth(180);
        table.getColumns().add(column);
    }
}
