package deer.client.app.features;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.shell.FileDialogs;
import deer.client.transfer.migration.MigrationFiles;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Optional;
import javafx.geometry.Insets;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.stage.DirectoryChooser;
import javafx.stage.FileChooser;
import javafx.util.StringConverter;

/**
 * Le esportazioni del confronto di schemi: il rapporto HTML e i file di
 * migrazione (changelog Liquibase in XML o YAML, script Flyway). Scrivono
 * solo file nella cartella scelta: non eseguono nulla.
 */
public final class SchemaCompareExports {
    private SchemaCompareExports() {}

    /** Il pulsante «Rapporto HTML…» del confronto. */
    static Button reportButton(SchemaCompareView view, FileWork files) {
        Button b = FeatureSupport.button(I18n.t("compare.report"), I18n.t("compare.reportTip"),
                () -> saveReport(view, files));
        deer.client.app.ui.Icons.with(b, deer.client.app.ui.Icon.EXPORT);
        return b;
    }

    /** Il pulsante «File di migrazione…» del confronto. */
    static Button migrationButton(SchemaCompareView view, FileWork files) {
        return FeatureSupport.button(I18n.t("compare.migration"), I18n.t("compare.migrationTip"),
                () -> saveMigration(view, files));
    }

    /** Ciò che entra nel rapporto, letto dalla vista sul thread JavaFX. */
    private record Report(String source, String target, SchemaComparison.Result result, String script, List<String> objects) {
        static Optional<Report> of(SchemaCompareView view) {
            List<String> sides = view.sideNames();
            return view.result().filter(r -> sides.size() == 2)
                    .map(r -> new Report(sides.get(0), sides.get(1), r, view.script(), view.objectReport()));
        }

        String html() {
            return CompareReports.schemaHtml(source, target, result, script, objects);
        }
    }

    /** Il rapporto HTML dell'ultimo confronto, vuoto se non c'è. */
    public static Optional<String> report(SchemaCompareView view) {
        return Report.of(view).map(Report::html);
    }

    private static void saveReport(SchemaCompareView view, FileWork files) {
        Optional<Report> report = Report.of(view);
        if (report.isEmpty()) {
            Fx.info(I18n.t("compare.report"), I18n.t("compare.runFirst"));
            return;
        }
        FileChooser chooser = new FileChooser();
        chooser.setInitialFileName("confronto-schemi.html");
        chooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("HTML", "*.html"));
        File f = FileDialogs.save(FileDialogs.Kind.EXPORT, chooser, Fx.owner());
        if (f == null) {
            return;
        }
        Path file = f.toPath();
        files.show(I18n.t("compare.report"), file,
                () -> Files.writeString(file, report.get().html(), StandardCharsets.UTF_8),
                done -> Fx.info(I18n.t("compare.report"), I18n.t("compare.saved", f.getName())));
    }

    private static void saveMigration(SchemaCompareView view, FileWork files) {
        List<String> statements = view.migrationStatements();
        if (view.result().isEmpty()) {
            Fx.info(I18n.t("compare.migration"), I18n.t("compare.runFirst"));
            return;
        }
        if (statements.isEmpty()) {
            Fx.info(I18n.t("compare.migration"), I18n.t("features.compare.noDifferences"));
            return;
        }
        Dialog<ButtonType> d = new Dialog<>();
        FeatureSupport.style(d);
        d.setTitle(I18n.t("compare.migration"));
        d.setHeaderText(I18n.t("compare.migrationHeader", statements.size()));
        ComboBox<MigrationFiles.Format> format = new ComboBox<>();
        format.getItems().setAll(MigrationFiles.Format.values());
        format.setValue(MigrationFiles.Format.FLYWAY);
        format.setConverter(new StringConverter<>() {
            @Override
            public String toString(MigrationFiles.Format f) {
                if (f == null) {
                    return "";
                }
                return switch (f) {
                    case FLYWAY -> I18n.t("compare.format.flyway");
                    case LIQUIBASE_XML -> I18n.t("compare.format.liquibaseXml");
                    case LIQUIBASE_YAML -> I18n.t("compare.format.liquibaseYaml");
                };
            }

            @Override
            public MigrationFiles.Format fromString(String s) {
                return null;
            }
        });
        TextField description = new TextField(I18n.t("compare.migrationDefault"));
        TextField author = new TextField("deer");
        GridPane grid = new GridPane();
        grid.setHgap(8);
        grid.setVgap(6);
        grid.setPadding(new Insets(8));
        grid.addRow(0, new Label(I18n.t("compare.format")), format);
        grid.addRow(1, new Label(I18n.t("compare.description")), description);
        grid.addRow(2, new Label(I18n.t("compare.author")), author);
        Label hint = new Label(I18n.t("compare.migrationHint"));
        hint.setWrapText(true);
        hint.getStyleClass().add("muted");
        grid.add(hint, 0, 3, 2, 1);
        d.getDialogPane().setContent(grid);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (d.showAndWait().filter(b -> b == ButtonType.OK).isEmpty()) {
            return;
        }
        File dir = FileDialogs.directory(FileDialogs.Kind.EXPORT, new DirectoryChooser(), Fx.owner());
        if (dir == null) {
            return;
        }
        String stamp = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyyMMddHHmmss"));
        MigrationFiles.Format chosen = format.getValue();
        String about = description.getText();
        String by = author.getText();
        files.show(I18n.t("compare.migration"), dir.toPath(), () -> MigrationFiles.write(dir.toPath(), chosen,
                new MigrationFiles.Migration(statements, about, by, stamp), stamp),
                written -> Fx.info(I18n.t("compare.migration"),
                        I18n.t("compare.saved", written.getFileName().toString())));
    }
}
