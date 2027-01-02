package deer.client.app.report;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.FileDialogs;
import deer.client.app.ui.A11y;
import java.io.File;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.stage.FileChooser;
import javafx.stage.Stage;

/** Il disegno di un report o di un modulo: query, gruppi, totali, grafico, colori, campi e azioni. */
final class ReportDesigner {
    private ReportDesigner() {}

    static void show(ReportDefinition d) {
        TextField title = named(new TextField(d.title()), "form.design.title");
        TextArea query = named(new TextArea(d.query()), "form.design.query");
        query.setPrefRowCount(6);
        TextField groups = named(new TextField(String.join(", ", d.groups())), "report.groups");
        TextField totals = named(new TextField(String.join(", ", d.totals())), "report.totals");
        TextArea header = named(new TextArea(d.header()), "form.design.header");
        TextArea footer = named(new TextArea(d.footer()), "form.design.footer");
        header.setPrefRowCount(2);
        footer.setPrefRowCount(2);
        CheckBox breaks = new CheckBox(I18n.t("form.design.pageBreak"));
        breaks.setSelected(d.pageBreakByGroup());
        ComboBox<String> chartType = named(new ComboBox<>(), "form.design.chart");
        chartType.getItems().setAll("", "bar", "line", "pie");
        chartType.setValue(d.chart() == null ? "" : d.chart().type());
        TextField chartLabel = named(new TextField(d.chart() == null ? "" : d.chart().label()),
                "form.design.chartLabel");
        TextField chartValue = named(new TextField(d.chart() == null ? "" : d.chart().value()),
                "form.design.chartValue");
        ListEditor<ReportDefinition.Highlight> highlights = new ListEditor<>(I18n.t("form.design.highlights"),
                d.highlights(), texts("form.design.column", "form.design.operator", "form.design.value",
                        "form.design.color"),
                h -> List.of(h.column(), h.op(), h.value(), h.color()),
                v -> new ReportDefinition.Highlight(v.get(0).strip(), v.get(1).strip(), v.get(2), v.get(3).strip()),
                h -> h.column() + " " + h.op() + " " + h.value() + " → " + h.color());
        ListEditor<ReportDefinition.Section> sections = new ListEditor<>(I18n.t("form.design.sections"),
                d.sections(), List.of(I18n.t("form.design.title"), "SQL", I18n.t("report.groups"),
                        I18n.t("report.totals"), I18n.t("form.design.newPage"), I18n.t("form.design.chart"),
                        I18n.t("form.design.chartLabel"), I18n.t("form.design.chartValue")),
                s -> List.of(s.title(), s.query(), String.join(", ", s.groups()), String.join(", ", s.totals()),
                        s.newPage() ? "1" : "", s.chart() == null ? "" : s.chart().type(),
                        s.chart() == null ? "" : s.chart().label(), s.chart() == null ? "" : s.chart().value()),
                v -> new ReportDefinition.Section(v.get(0), v.get(1), list(v.get(2)), list(v.get(3)),
                        v.get(5).isBlank() ? null
                                : new ReportDefinition.Chart(v.get(5).strip(), v.get(6).strip(), v.get(7).strip()),
                        List.of(), !v.get(4).isBlank()),
                ReportDefinition.Section::title);
        ListEditor<ReportDefinition.Field> fields = new ListEditor<>(I18n.t("form.design.fields"), d.fields(),
                List.of(I18n.t("form.design.parameter"), I18n.t("form.design.label"), I18n.t("form.design.type"),
                        I18n.t("form.design.required"), I18n.t("form.design.min"), I18n.t("form.design.max"),
                        I18n.t("form.design.pattern"), I18n.t("form.design.listQuery") + " (SQL)"),
                f -> List.of(text(f.name()), text(f.label()), text(f.type()), f.required() ? "1" : "", text(f.min()),
                        text(f.max()), text(f.pattern()), text(f.list())),
                v -> new ReportDefinition.Field(v.get(0).strip(), v.get(1), v.get(2).strip(), !v.get(3).isBlank(),
                        v.get(4).strip(), v.get(5).strip(), v.get(6), v.get(7).strip()),
                f -> f.name() + "  " + text(f.type()));
        ListEditor<ReportDefinition.Action> actions = new ListEditor<>(I18n.t("form.design.actions"), d.actions(),
                List.of(I18n.t("form.design.label"), I18n.t("form.design.kind"), "SQL",
                        I18n.t("form.design.target")),
                a -> List.of(a.label(), a.kind(), a.sql(), a.target()),
                v -> new ReportDefinition.Action(v.get(0), v.get(1), v.get(2), v.get(3)),
                a -> a.label() + "  " + a.kind());

        GridPane form = new GridPane(8, 6);
        Object[][] rows = {{"form.design.title", title}, {"form.design.query", query}, {"report.groups", groups},
            {"report.totals", totals}, {"form.design.header", header}, {"form.design.footer", footer},
            {"form.design.chart", chartType}, {"form.design.chartLabel", chartLabel},
            {"form.design.chartValue", chartValue}};
        for (int i = 0; i < rows.length; i++) {
            String key = (String) rows[i][0];
            form.addRow(i, new Label(I18n.t(key)), (javafx.scene.Node) rows[i][1]);
        }
        form.add(breaks, 1, rows.length);
        Label hint = new Label(I18n.t("form.design.hint"));
        hint.setWrapText(true);
        Button save = new Button(I18n.t("form.design.save"));
        VBox root = new VBox(10, form, highlights.node(), sections.node(), fields.node(), actions.node(), hint, save);
        root.setPadding(new Insets(12));
        ScrollPane scroll = new ScrollPane(root);
        scroll.setFitToWidth(true);
        Stage stage = new Stage();
        Scene scene = new Scene(scroll, 720, 700);
        if (Fx.mainWindow() != null) {
            scene.getStylesheets().addAll(Fx.mainWindow().getScene().getStylesheets());
            stage.initOwner(Fx.mainWindow());
        }
        save.setOnAction(e -> {
            FileChooser chooser = new FileChooser();
            chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("JSON", "*.json"));
            chooser.setInitialFileName((title.getText().isBlank() ? "report" : title.getText()
                    .replaceAll("[\\\\/:*?\"<>|]", "_")) + ".report.json");
            File file = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, stage);
            if (file == null) {
                return;
            }
            ReportDefinition.Chart chart = chartType.getValue().isEmpty() ? null : new ReportDefinition.Chart(
                    chartType.getValue(), chartLabel.getText().strip(), chartValue.getText().strip());
            ReportDefinition made = new ReportDefinition(title.getText(), query.getText(), list(groups.getText()),
                    list(totals.getText()), header.getText(), footer.getText(), breaks.isSelected(), chart,
                    highlights.items(), sections.items(), fields.items(), actions.items());
            Fx.on(CompletableFuture.runAsync(() -> {
                try {
                    made.write(file.toPath());
                } catch (IOException x) {
                    throw new UncheckedIOException(x);
                }
            }), done -> stage.close(), x -> Fx.error(I18n.t("report.title"), x));
        });
        stage.setScene(scene);
        stage.setTitle(I18n.t("form.design.window"));
        stage.show();
    }

    private static <T extends javafx.scene.Node> T named(T node, String key) {
        return A11y.name(node, I18n.t(key));
    }

    private static List<String> texts(String a, String b, String c, String d) {
        return List.of(I18n.t(a), I18n.t(b), I18n.t(c), I18n.t(d));
    }

    private static String text(String s) {
        return s == null ? "" : s;
    }

    static List<String> list(String written) {
        return Arrays.stream(written.split(",")).map(String::strip).filter(s -> !s.isEmpty()).toList();
    }
}
