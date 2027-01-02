package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.editor.ResultsView;
import deer.client.core.ConnectionProfile;
import deer.client.db.BulkLoadFiles;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.transfer.ExportFormat;
import deer.client.transfer.ExportOptions;
import deer.client.transfer.LoaderDataWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/** I dati di una tabella con il file di controllo del caricatore e il DDL di tabella esterna. */
final class LoaderExport {

    private LoaderExport() {}

    static void export(AppContext app, ConnectionProfile profile, MetaNode table) {
        if (deer.client.app.tools.AdminGuard.refuseExport()) {
            return;
        }
        String title = I18n.t("loader.export");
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
        List<ColumnDef> columns = info.columns().stream().filter(c -> !c.generated()).toList();
        Boolean includeSensitive = deer.client.app.privacy.MaskingDialog.askExport(profile);
        if (includeSensitive == null) {
            return;
        }
        Path data = ResultsView.chooseExportFile(ExportFormat.CSV, table.name());
        if (data == null) {
            return;
        }
        String name = data.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name;
        BulkLoadFiles files = plugin.bulkLoadFiles(table, columns, name).orElseThrow();
        ExportOptions options = ExportTask.tableOptions(ExportOptions.defaults(), plugin, table, ExportFormat.CSV);
        String select = "SELECT " + String.join(", ",
                columns.stream().map(c -> plugin.quoteIdentifier(c.name())).toList())
                + " FROM " + plugin.qualified(table);
        Fx.on(CompletableFuture.runAsync(() -> {
            try {
                // I due file di testo non sostituiscono niente: la finestra ha confermato solo il CSV.
                create(data.resolveSibling(base + ".ctl"), files.control());
                create(data.resolveSibling(base + ".sql"), files.externalTable());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), v -> ExportTask.stream(app, profile, app.sessions().connect(profile), select, data,
                part -> new LoaderDataWriter(part, options, files.field()), includeSensitive, () -> { }), e -> {
                    boolean exists = e instanceof UncheckedIOException u
                            && u.getCause() instanceof FileAlreadyExistsException;
                    Fx.error(title, exists ? I18n.t("loader.exists", base) : Fx.message(e));
                });
    }

    private static void create(Path file, String text) throws IOException {
        Files.writeString(file, text, StandardCharsets.UTF_8, StandardOpenOption.CREATE_NEW);
    }
}
