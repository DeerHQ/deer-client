package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.print.DiagramPages;
import deer.client.app.print.PrintDialog;
import deer.client.app.print.PrintPages;
import deer.client.sql.SqlFlavor;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.FormatStyle;
import java.util.ArrayList;
import java.util.List;

/** «Stampa»: lo script (o la selezione), le righe lette della griglia scelta, il diagramma del piano. */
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
        SqlFlavor flavor = tab.flavor();
        PrintDialog.show(app.background(), List.of(), false, options -> PrintPages.script(text,
                SqlHighlighter.highlight(text, flavor), first, header, pageWord, options));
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
        List<String> names = loaded.columns().stream().map(c -> c.label()).toList();
        PrintDialog.show(app.background(), names, false, options -> {
            List<List<String>> rows = new ArrayList<>();
            for (int i = 0; i < loaded.size(); i++) {
                rows.add(loaded.row(i).stream().map(v -> v == null ? "NULL" : v.toString()).toList());
            }
            return PrintPages.table(names, rows, header, pageWord, options);
        });
    }

    public static void plan(AppContext app, SqlEditorTab tab) {
        PlanDiagramView.Printed plan = tab.planDiagram().printed();
        if (plan.boxes().isEmpty()) {
            Fx.info(I18n.t("print.title"), I18n.t("print.noPlan"));
            return;
        }
        String header = header(tab);
        String pageWord = I18n.t("print.page");
        PrintDialog.show(app.background(), List.of(), true, options -> DiagramPages.pages(
                DiagramPages.plan(plan.boxes(), plan.titles(), plan.titleTops()), header, pageWord, options));
    }

    private static String header(SqlEditorTab tab) {
        String connection = tab.profile().map(p -> p.name() + (p.database().isEmpty() ? "" : " / " + p.database()))
                .orElse("");
        return connection + " · " + LocalDateTime.now().format(DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT));
    }
}
