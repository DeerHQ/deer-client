package deer.client.app.insight;

import deer.client.analysis.graph.TableKey;
import deer.client.analysis.impact.ImpactTarget;
import deer.client.app.AppContext;
import deer.client.app.I18n;
import deer.client.app.automation.TraceWindow;
import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import javafx.scene.control.Menu;
import javafx.scene.control.MenuItem;

/** Il sottomenu «Analisi» del navigator, per connessioni, schemi, tabelle e colonne. */
public final class InsightMenu {
    private InsightMenu() {}

    /**
     * Il menu di una connessione.
     *
     * @param withSchema vero se il database non ha schemi: mappa e percorsi si aprono già da qui
     */
    public static Menu forConnection(AppContext app, InsightHost host, ConnectionProfile p, boolean withSchema) {
        Menu m = new Menu(I18n.t("insight.menu"));
        if (withSchema) {
            m.getItems().addAll(item(I18n.t("insight.map"), () -> DatabaseMapWindow.show(app, host, p, null, null)),
                    item(I18n.t("insight.join"), () -> JoinPathDialog.show(app, host, p, null, null, null)));
        }
        m.getItems().addAll(item(I18n.t("insight.dashboards"), () -> DashboardWindow.show(app, p)),
                item(I18n.t("insight.growth"), () -> GrowthWindow.show(app, p)),
                item(I18n.t("insight.trace"), () -> TraceWindow.show(app, p)));
        return m;
    }

    /** Il menu di un nodo, o {@code null} se per quel nodo non c'è niente. */
    public static Menu forNode(AppContext app, InsightHost host, ConnectionProfile p, MetaNode n,
            boolean usesSchemas) {
        Menu m = new Menu(I18n.t("insight.menu"));
        boolean schemaLike = n.kind() == MetaKind.SCHEMA || n.kind() == MetaKind.CATALOG && !usesSchemas;
        if (schemaLike) {
            String schema = n.kind() == MetaKind.CATALOG ? null : n.schema();
            m.getItems().addAll(item(I18n.t("insight.map"), () -> DatabaseMapWindow.show(app, host, p, n.catalog(), schema)),
                    item(I18n.t("insight.join"), () -> JoinPathDialog.show(app, host, p, n.catalog(), schema, null)));
        } else if (n.kind() == MetaKind.TABLE) {
            m.getItems().addAll(item(I18n.t("insight.impact"), () -> ImpactDialog.show(app, p,
                    new ImpactTarget(n.catalog(), n.schema(), n.name(), null))),
                    item(I18n.t("insight.joinFrom"), () -> JoinPathDialog.show(app, host, p, n.catalog(), n.schema(),
                            TableKey.of(n))),
                    item(I18n.t("insight.map"), () -> DatabaseMapWindow.show(app, host, p, n.catalog(), n.schema())),
                    item(I18n.t("insight.lineage"), () -> LineageWindow.show(app, host, p, n.catalog(), n.schema(),
                            n.name(), null)));
        } else if (n.kind() == MetaKind.VIEW || n.kind() == MetaKind.MATERIALIZED_VIEW) {
            m.getItems().addAll(item(I18n.t("insight.impact"), () -> ImpactDialog.show(app, p,
                    new ImpactTarget(n.catalog(), n.schema(), n.name(), null))),
                    item(I18n.t("insight.lineage"), () -> LineageWindow.show(app, host, p, n.catalog(), n.schema(),
                            n.name(), null)));
        } else if (n.kind() == MetaKind.COLUMN && n.table() != null && !n.table().isEmpty()) {
            m.getItems().addAll(item(I18n.t("insight.impactColumn"), () -> ImpactDialog.show(app, p,
                    new ImpactTarget(n.catalog(), n.schema(), n.table(), n.name()))),
                    item(I18n.t("insight.lineageColumn"), () -> LineageWindow.show(app, host, p, n.catalog(),
                            n.schema(), n.table(), n.name())));
        }
        if (switch (n.kind()) {
            case TABLE, VIEW, MATERIALIZED_VIEW, PROCEDURE, FUNCTION, TRIGGER, PACKAGE -> true;
            default -> false;
        }) {
            m.getItems().add(item(I18n.t("insight.calls"), () -> CallMapWindow.show(app, host, p, n)));
        }
        return m.getItems().isEmpty() ? null : m;
    }

    private static MenuItem item(String text, Runnable action) {
        MenuItem i = new MenuItem(text);
        i.setOnAction(e -> action.run());
        return i;
    }
}
