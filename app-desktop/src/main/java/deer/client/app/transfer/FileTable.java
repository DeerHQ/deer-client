package deer.client.app.transfer;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import deer.client.transfer.CopiedTable;
import deer.client.transfer.ImportComparison;
import deer.client.transfer.RecordReader;
import deer.client.transfer.XlsxReader;
import deer.client.transfer.XmlRecordReader;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.scene.control.ChoiceDialog;
import javafx.stage.FileChooser;

/** «Nuova tabella da un file»: legge tutto il file, così i tipi proposti valgono per ogni riga. */
final class FileTable {

    private FileTable() {}

    static void show(AppContext app, ConnectionProfile profile, String catalog, String schema, Runnable created) {
        FileChooser chooser = new FileChooser();
        chooser.setTitle(I18n.t("paste.title"));
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter(I18n.t("import.allFormats"), "*.csv",
                "*.tsv", "*.txt", "*.xlsx", "*.json", "*.xml"));
        File chosen = FileDialogs.open(FileDialogs.Kind.IMPORT, chooser, Fx.owner());
        if (chosen == null) {
            return;
        }
        Path file = chosen.toPath();
        if (!ImportCsvDialog.kindOf(file).equals("xlsx")) {
            read(app, profile, catalog, schema, file, null, created);
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return XlsxReader.sheetNames(file);
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), sheets -> {
            if (sheets.size() < 2) {
                read(app, profile, catalog, schema, file, null, created);
                return;
            }
            ChoiceDialog<String> choice = new ChoiceDialog<>(sheets.getFirst(), sheets);
            choice.initOwner(Fx.owner());
            choice.setTitle(I18n.t("paste.title"));
            choice.setHeaderText(I18n.t("import.sheet"));
            choice.showAndWait().ifPresent(sheet -> read(app, profile, catalog, schema, file, sheet, created));
        }, e -> Fx.error(I18n.t("paste.title"), e));
    }

    private static void read(AppContext app, ConnectionProfile profile, String catalog, String schema, Path file,
            String sheet, Runnable created) {
        String name = file.getFileName().toString();
        int dot = name.lastIndexOf('.');
        String proposed = sheet != null ? sheet : dot > 0 ? name.substring(0, dot) : name;
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                String row = null;
                if (ImportCsvDialog.kindOf(file).equals("xml")) {
                    var candidates = XmlRecordReader.candidates(file);
                    row = candidates.isEmpty() ? null : candidates.getFirst().name();
                }
                try (RecordReader reader = new ImportCsvDialog.Source(file, '\0', row, null, sheet, null).open(app)) {
                    List<String> header = reader.next();
                    List<List<String>> rows = new ArrayList<>();
                    List<String> next;
                    while (header != null && (next = reader.next()) != null) {
                        if (rows.size() >= ImportComparison.MAX_ROWS) {
                            throw new IllegalStateException(I18n.t("import.tooMany", ImportComparison.MAX_ROWS));
                        }
                        rows.add(next);
                    }
                    if (rows.isEmpty()) {
                        throw new IllegalStateException(I18n.t("import.empty"));
                    }
                    return new CopiedTable(header.stream().map(h -> h == null ? "" : h).toList(), rows, List.of(),
                            false);
                }
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), table -> PasteTableDialog.show(app, profile, catalog, schema, table, proposed, true, created),
                e -> Fx.error(I18n.t("paste.title"), e));
    }
}
