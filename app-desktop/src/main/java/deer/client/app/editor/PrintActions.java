package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.notebook.PrintPdf;
import deer.client.app.shell.FileDialogs;
import deer.client.core.ConnectionProfile;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import javafx.stage.FileChooser;

/** «Salva in PDF per la stampa»: lo script (o la selezione) e le righe lette della griglia scelta. */
public final class PrintActions {
    private static final int LARGE = 5000;

    private PrintActions() {}

    public static void script(AppContext app, SqlEditorTab tab) {
        String selected = tab.code().getSelectedText();
        boolean selection = !selected.isEmpty();
        String text = selection ? selected : tab.code().getText();
        int first = selection
                ? (int) tab.code().getText(0, tab.code().getSelection().getStart()).chars().filter(c -> c == '\n')
                        .count() + 1
                : 1;
        String header = header(tab);
        String pageWord = I18n.t("print.page");
        save(app, tab, () -> PrintPdf.script(text, first, header, pageWord));
    }

    public static void results(AppContext app, SqlEditorTab tab) {
        ResultsView grid = tab.selectedResultGrid().orElse(null);
        if (grid == null) {
            Fx.info(I18n.t("print.title"), I18n.t("print.noResults"));
            return;
        }
        // Le righe della griglia sono già mascherate.
        LoadedRows loaded = grid.snapshotRows();
        if (loaded.size() > LARGE && !Fx.confirm(I18n.t("print.title"), I18n.t("print.large", loaded.size()))) {
            return;
        }
        String header = header(tab) + " · " + I18n.t("print.loadedRows", loaded.size());
        String pageWord = I18n.t("print.page");
        save(app, tab, () -> {
            List<String> names = loaded.columns().stream().map(c -> c.label()).toList();
            List<List<String>> rows = new ArrayList<>();
            for (int i = 0; i < loaded.size(); i++) {
                rows.add(loaded.row(i).stream().map(v -> v == null ? "NULL" : v.toString()).toList());
            }
            return PrintPdf.table(names, rows, header, pageWord);
        });
    }

    private static String header(SqlEditorTab tab) {
        String connection = tab.profile().map(p -> p.name() + (p.database().isEmpty() ? "" : " / " + p.database()))
                .orElse("");
        return connection + " · " + LocalDateTime.now().format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT));
    }

    private static void save(AppContext app, SqlEditorTab tab, Supplier<byte[]> pdf) {
        FileChooser chooser = new FileChooser();
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF", "*.pdf"));
        File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, tab.code().getScene().getWindow());
        if (file == null) {
            return;
        }
        Fx.on(CompletableFuture.supplyAsync(() -> {
            try {
                return Files.write(file.toPath(), pdf.get());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }, app.background()), done -> { }, e -> Fx.error(I18n.t("print.title"), e));
    }
}
