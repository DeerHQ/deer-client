package deer.client.app.editor;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.WritingPreferences;
import deer.client.sqltools.check.SqlLinter;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import javafx.geometry.Insets;
import javafx.scene.Node;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.ScrollPane;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/**
 * La pagina «Scrittura» delle preferenze: analisi mentre si scrive, linter e
 * le sue regole una per una, tasti che accettano un completamento, modalità
 * Vim, riga sopra le istruzioni e disposizione delle schede degli editor.
 */
public final class WritingPreferencesPage {
    private final AppContext app;
    private final Path config;
    private final CheckBox analysis = new CheckBox(I18n.t("writing.prefs.analysis"));
    private final CheckBox lint = new CheckBox(I18n.t("writing.prefs.lint"));
    private final Map<SqlLinter.Rule, CheckBox> rules = new EnumMap<>(SqlLinter.Rule.class);
    private final ComboBox<String> accept = new ComboBox<>();
    private final CheckBox vim = new CheckBox(I18n.t("writing.prefs.vim"));
    private final CheckBox lens = new CheckBox(I18n.t("writing.prefs.codeLens"));
    private final ComboBox<String> tabs = new ComboBox<>();
    private final CheckBox autoIndent = new CheckBox(I18n.t("writing.prefs.autoIndent"));
    private final CheckBox blockMatch = new CheckBox(I18n.t("writing.prefs.blockMatch"));
    private final javafx.scene.control.TextArea replacements = new javafx.scene.control.TextArea();
    private final ScrollPane root;

    public WritingPreferencesPage(AppContext app) {
        this.app = app;
        this.config = app.platform().directories().config();
        WritingPreferences p = WritingPreferences.load(config);
        analysis.setSelected(Boolean.TRUE.equals(p.analysis()));
        lint.setSelected(Boolean.TRUE.equals(p.lint()));
        vim.setSelected(Boolean.TRUE.equals(p.vim()));
        lens.setSelected(Boolean.TRUE.equals(p.codeLens()));
        autoIndent.setSelected(p.autoIndent());
        blockMatch.setSelected(p.blockMatch());
        replacements.setText(String.join("\n", p.replacements()));
        replacements.setPrefRowCount(4);
        accept.getItems().setAll("both", "tab", "enter");
        accept.setValue(p.acceptKeys());
        accept.setConverter(converter(v -> switch (v) {
            case "tab" -> I18n.t("writing.prefs.accept.tab");
            case "enter" -> I18n.t("writing.prefs.accept.enter");
            default -> I18n.t("writing.prefs.accept.both");
        }));
        tabs.getItems().setAll("single", "wrap", "vertical");
        tabs.setValue(p.tabLayout());
        tabs.setConverter(converter(v -> switch (v) {
            case "wrap" -> I18n.t("writing.prefs.tabs.wrap");
            case "vertical" -> I18n.t("writing.prefs.tabs.vertical");
            default -> I18n.t("writing.prefs.tabs.single");
        }));
        VBox ruleBox = new VBox(4);
        ruleBox.setPadding(new Insets(0, 0, 0, 20));
        for (SqlLinter.Rule r : SqlLinter.Rule.values()) {
            CheckBox c = new CheckBox(EditorWriting.ruleName(r) + "  (" + r.id() + ")");
            c.setSelected(p.disabledRules().stream().noneMatch(d -> d.equalsIgnoreCase(r.id())));
            c.disableProperty().bind(lint.selectedProperty().not());
            rules.put(r, c);
            ruleBox.getChildren().add(c);
        }
        GridPane grid = new GridPane();
        grid.setHgap(10);
        grid.setVgap(8);
        grid.getStyleClass().addAll("form-grid", "prefs-page");
        int row = 0;
        grid.add(analysis, 0, row++, 2, 1);
        grid.add(hint(I18n.t("writing.prefs.analysisHint")), 0, row++, 2, 1);
        grid.add(lint, 0, row++, 2, 1);
        grid.add(ruleBox, 0, row++, 2, 1);
        grid.add(hint(I18n.t("writing.prefs.lintHint")), 0, row++, 2, 1);
        Label acceptLabel = new Label(I18n.t("writing.prefs.accept"));
        acceptLabel.setLabelFor(accept);
        grid.addRow(row++, acceptLabel, accept);
        grid.add(vim, 0, row++, 2, 1);
        grid.add(hint(I18n.t("writing.prefs.vimHint")), 0, row++, 2, 1);
        grid.add(lens, 0, row++, 2, 1);
        Label tabsLabel = new Label(I18n.t("writing.prefs.tabs"));
        tabsLabel.setLabelFor(tabs);
        grid.addRow(row++, tabsLabel, tabs);
        grid.add(hint(I18n.t("writing.prefs.zoomHint")), 0, row++, 2, 1);
        grid.add(autoIndent, 0, row++, 2, 1);
        grid.add(blockMatch, 0, row++, 2, 1);
        Label replacementsLabel = new Label(I18n.t("writing.prefs.replacements"));
        replacementsLabel.setLabelFor(replacements);
        replacementsLabel.setWrapText(true);
        grid.add(replacementsLabel, 0, row++, 2, 1);
        grid.add(replacements, 0, row, 2, 1);
        root = new ScrollPane(grid);
        root.setFitToWidth(true);
    }

    private static StringConverter<String> converter(java.util.function.Function<String, String> label) {
        return new StringConverter<>() {
            @Override
            public String toString(String v) {
                return v == null ? "" : label.apply(v);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        };
    }

    private static Label hint(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setMaxWidth(560);
        l.getStyleClass().add("prefs-hint");
        return l;
    }

    /** @return il contenuto della pagina */
    public Node node() {
        return root;
    }

    /** @return le preferenze scelte nella pagina */
    WritingPreferences value() {
        List<String> disabled = new ArrayList<>();
        rules.forEach((r, c) -> {
            if (!c.isSelected()) {
                disabled.add(r.id());
            }
        });
        return new WritingPreferences(analysis.isSelected(), lint.isSelected(), disabled, accept.getValue(),
                vim.isSelected(), lens.isSelected(), tabs.getValue(), autoIndent.isSelected(), blockMatch.isSelected(),
                replacements.getText().lines().map(String::strip).filter(l -> !l.isEmpty()).toList());
    }

    /** Salva le scelte in sottofondo; un errore di scrittura si mostra e non ferma le altre preferenze. */
    public void save() {
        Fx.on(WritingPreferences.save(app.writes(), config, value()), done -> { },
                e -> Fx.error(I18n.t("writing.prefs.title"), e));
    }
}
