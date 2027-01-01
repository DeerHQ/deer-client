package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.ResultsView;
import deer.client.core.ConnectionProfile;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.MergeWriter;
import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** I dati di una tabella come istruzioni di inserimento o aggiornamento per chiave primaria. */
final class MergeExport {

    private MergeExport() {}

    static void export(AppContext app, ConnectionProfile profile, MetaNode table) {
        if (deer.client.app.tools.AdminGuard.refuseExport()) {
            return;
        }
        String title = I18n.t("merge.export");
        Fx.on(app.sessions().connect(profile).thenCompose(s -> {
            try {
                return s.metadata().tableInfo(table);
            } catch (deer.client.db.DatabaseException e) {
                return CompletableFuture.failedFuture(e);
            }
        }), info -> write(app, profile, table, info, title), e -> Fx.error(title, e));
    }

    private static void write(AppContext app, ConnectionProfile profile, MetaNode table, TableInfo info,
            String title) {
        DatabasePlugin plugin = app.plugins().byId(profile.driverId()).orElseThrow();
        List<String> columns = info.columns().stream().filter(c -> !c.generated()).map(ColumnDef::name).toList();
        List<String> key = info.primaryKey();
        if (key.isEmpty() || !columns.containsAll(key)) {
            Fx.error(title, I18n.t("merge.noKey"));
            return;
        }
        // Dove il dialetto non ha MERGE né una forma equivalente il testo è un commento.
        if (plugin.mergeSql(table, columns, key, columns.stream().map(c -> "NULL").toList()).startsWith("--")) {
            Fx.error(title, I18n.t("merge.unsupported"));
            return;
        }
        Boolean includeSensitive = deer.client.app.privacy.MaskingDialog.askExport(profile);
        if (includeSensitive == null) {
            return;
        }
        Path file = ResultsView.chooseExportFile(ExportFormat.SQL_INSERT, table.name() + "-merge");
        if (file == null) {
            return;
        }
        ExportOptions options = ExportTask.tableOptions(ExportOptions.defaults(), plugin, table,
                ExportFormat.SQL_INSERT);
        String select = "SELECT " + String.join(", ", columns.stream().map(plugin::quoteIdentifier).toList())
                + " FROM " + plugin.qualified(table);
        ExportTask.stream(app, profile, app.sessions().connect(profile), select, file,
                part -> new MergeWriter(part, options, values -> plugin.mergeSql(table, columns, key, values)),
                includeSensitive, () -> { });
    }
}
