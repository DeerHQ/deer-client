package deer.client.app;

import deer.client.app.shell.FileDialogs;
import deer.client.app.shell.PreferencesSearch;
import deer.client.app.shell.PreferencesSections;
import deer.client.app.shell.ShellPrefs;
import deer.client.app.shell.ShellSettings;
import deer.client.app.shell.ThemePreview;
import deer.client.app.tools.AutoUpdateChoice;
import deer.client.app.tools.UpdateDialog;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.sql.SqlFlavor;
import deer.client.sqltools.CodeFormatter;
import deer.client.updater.UpdateService;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.collections.FXCollections;
import javafx.event.ActionEvent;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.text.Font;
import javafx.stage.DirectoryChooser;
import javafx.util.StringConverter;

/**
 * Le preferenze, a sezioni elencate a sinistra: generale (lingua, tema), editor (font,
 * salvataggio automatico, completamento), formattazione SQL, risultati,
 * script, avanzate (cartelle, credenziali, aggiornamenti, connessioni) e assistente AI.
 */
final class PreferencesDialog {
    private static final String SAMPLE = "select c.nome, count(*) as ordini, sum(o.importo) as totale "
            + "from clienti c join ordini o on o.cliente_id = c.id where o.importo > 10 group by c.nome";

    private PreferencesDialog() {}

    /**
     * L'esito della finestra.
     *
     * @param saved l'utente ha confermato con OK
     * @param languageChanged la lingua è cambiata: vale dal prossimo avvio
     */
    record Result(boolean saved, boolean languageChanged) {}

    /** Mostra le preferenze; con OK le salva con {@link AppContext#updateSettings}. */
    static Result show(AppContext app) {
        return show(app, null, null);
    }

    /**
     * Mostra le preferenze, con i pulsanti per la barra degli strumenti e le
     * scorciatoie.
     *
     * @param customizeToolbar apre la scelta dei comandi della barra, o {@code null}
     * @param editShortcuts apre le scorciatoie, o {@code null}
     */
    static Result show(AppContext app, Runnable customizeToolbar, Runnable editShortcuts) {
        Settings s = app.settings();

        // ------------------------------------------------------------ generale
        ComboBox<String> language = new ComboBox<>(FXCollections.observableArrayList(I18n.LANGUAGES));
        language.getItems().addFirst("");
        language.setConverter(converter(v -> v.isEmpty() ? I18n.t("prefs.languageSystem") : I18n.languageName(v)));
        language.getSelectionModel().select(s.language());
        ComboBox<String> theme = new ComboBox<>(FXCollections.observableArrayList("system", "light", "dark"));
        theme.setConverter(converter(v -> switch (v) {
            case "dark" -> I18n.t("menu.themeDark");
            case "system" -> I18n.t("menu.themeSystem");
            default -> I18n.t("menu.themeLight");
        }));
        theme.getSelectionModel().select(s.theme());
        ThemePreview themePreview = new ThemePreview();
        themePreview.show(s.theme());
        theme.valueProperty().addListener((o, a, b) -> themePreview.show(b == null ? "light" : b));
        ShellPrefs shell = ShellSettings.current().get();
        CheckBox restoreResults = new CheckBox(I18n.t("prefs.restoreResults"));
        restoreResults.setSelected(shell.restoresResults());
        CheckBox showHome = new CheckBox(I18n.t("prefs.showHome"));
        showHome.setSelected(shell.showsHome());
        Button toolbarButton = new Button(I18n.t("menu.customizeToolbar"));
        toolbarButton.setOnAction(e -> customizeToolbar.run());
        toolbarButton.setDisable(customizeToolbar == null);
        Button shortcutsButton = new Button(I18n.t("prefs.editShortcuts"));
        shortcutsButton.setOnAction(e -> editShortcuts.run());
        shortcutsButton.setDisable(editShortcuts == null);
        GridPane general = grid();
        general.addRow(0, new Label(I18n.t("prefs.language")), language);
        general.add(hint(I18n.t("prefs.restart")), 1, 1);
        general.addRow(2, new Label(I18n.t("prefs.theme")), theme);
        general.add(hint(I18n.t("prefs.themeSystemHint")), 1, 3);
        Label previewTitle = new Label(I18n.t("prefs.themePreview"));
        GridPane.setValignment(previewTitle, javafx.geometry.VPos.TOP);
        general.addRow(4, previewTitle, themePreview);
        general.add(restoreResults, 1, 5);
        general.add(hint(I18n.t("prefs.restoreResultsHint")), 1, 6);
        general.add(showHome, 1, 7);
        general.add(hint(I18n.t("prefs.showHomeHint")), 1, 8);
        general.addRow(9, new Label(I18n.t("prefs.interface")), new HBox(8, toolbarButton, shortcutsButton));

        ComboBox<Integer> uiScale = new ComboBox<>(FXCollections.observableArrayList(100, 125, 150, 175, 200));
        uiScale.getSelectionModel().select(Integer.valueOf(shell.scale()));
        CheckBox contrast = new CheckBox(I18n.t("prefs.highContrast"));
        contrast.setAllowIndeterminate(true);
        contrast.setIndeterminate(shell.contrast() == null);
        contrast.setSelected(Boolean.TRUE.equals(shell.contrast()));
        CheckBox calm = new CheckBox(I18n.t("prefs.reducedMotion"));
        calm.setAllowIndeterminate(true);
        calm.setIndeterminate(shell.reducedMotion() == null);
        calm.setSelected(Boolean.TRUE.equals(shell.reducedMotion()));
        Label scaleLabel = new Label(I18n.t("prefs.uiScale"));
        scaleLabel.setLabelFor(uiScale);
        general.addRow(10, scaleLabel, uiScale);
        general.add(contrast, 1, 11);
        general.add(calm, 1, 12);
        general.add(hint(I18n.t("prefs.reducedMotionHint")), 1, 13);

        // -------------------------------------------------------------- editor
        Settings.Editor ed = s.editor();
        List<String> families = new ArrayList<>();
        families.add("");
        families.addAll(Font.getFamilies());
        ComboBox<String> editorFont = fontBox(families, ed.fontFamily());
        Spinner<Integer> editorSize = new Spinner<>(0, Settings.Editor.MAX_FONT_SIZE, (int) Math.round(ed.fontSize()));
        ComboBox<String> gridFont = fontBox(families, ed.gridFontFamily());
        Spinner<Integer> gridSize = new Spinner<>(0, Settings.Editor.MAX_FONT_SIZE, (int) Math.round(ed.gridFontSize()));
        String fontHint = I18n.t("prefs.fontHint", Settings.Editor.MIN_FONT_SIZE, Settings.Editor.MAX_FONT_SIZE);
        Spinner<Integer> autoSave = new Spinner<>(0, 3600, ed.autoSaveSeconds(), 10);
        CheckBox completion = new CheckBox(I18n.t("prefs.autoCompletion"));
        completion.setSelected(ed.autoCompletion());
        for (Spinner<Integer> sp : List.of(editorSize, gridSize, autoSave)) {
            sp.setEditable(true);
        }
        GridPane editor = grid();
        editor.addRow(0, new Label(I18n.t("prefs.editorFont")), editorFont);
        editor.addRow(1, new Label(I18n.t("prefs.editorFontSize")), editorSize);
        editor.addRow(2, new Label(I18n.t("prefs.gridFont")), gridFont);
        editor.addRow(3, new Label(I18n.t("prefs.gridFontSize")), gridSize);
        editor.add(hint(fontHint), 1, 4);
        editor.addRow(5, new Label(I18n.t("prefs.autoSave")), autoSave);
        editor.add(hint(I18n.t("prefs.autoSaveHint")), 1, 6);
        editor.add(completion, 1, 7);

        // ------------------------------------------------------ formattazione
        Settings.Format fm = s.format().normalized();
        ComboBox<String> keywordCase = caseBox(fm.keywordCase());
        ComboBox<String> identifierCase = caseBox(fm.identifierCase());
        Spinner<Integer> indent = new Spinner<>(1, 8, fm.indent(), 1);
        indent.setEditable(true);
        CheckBox useTabs = new CheckBox(I18n.t("prefs.formatTabs"));
        useTabs.setSelected(fm.useTabs());
        Spinner<Integer> lineWidth = new Spinner<>(0, 1000, fm.maxLineLength(), 10);
        lineWidth.setEditable(true);
        CheckBox conditions = new CheckBox(I18n.t("prefs.formatConditions"));
        conditions.setSelected(fm.conditionsOnNewLine());
        CheckBox joins = new CheckBox(I18n.t("prefs.formatJoins"));
        joins.setSelected(fm.indentJoins());
        ToggleGroup commas = new ToggleGroup();
        RadioButton trailing = new RadioButton(I18n.t("prefs.commaTrailing"));
        RadioButton leading = new RadioButton(I18n.t("prefs.commaLeading"));
        trailing.setToggleGroup(commas);
        leading.setToggleGroup(commas);
        (fm.leadingCommas() ? leading : trailing).setSelected(true);
        CheckBox caseOnly = new CheckBox(I18n.t("prefs.formatCaseOnly"));
        caseOnly.setSelected(fm.caseOnly());
        CheckBox alignParameters = new CheckBox(I18n.t("prefs.formatAlignParameters"));
        alignParameters.setSelected(fm.alignParameters());
        CheckBox alignAssignments = new CheckBox(I18n.t("prefs.formatAlignAssignments"));
        alignAssignments.setSelected(fm.alignAssignments());
        TextArea ownCode = new TextArea();
        ownCode.setPrefRowCount(5);
        ownCode.setPromptText(I18n.t("prefs.formatOwnCodeHint"));
        A11y.name(ownCode, I18n.t("prefs.formatOwnCode"));
        TextArea preview = new TextArea();
        preview.setEditable(false);
        preview.getStyleClass().add("output");
        preview.setPrefRowCount(12);
        java.util.function.Supplier<Settings.Format> chosenFormat = () -> new Settings.Format(
                "upper".equals(keywordCase.getValue()), indent.getValue() == null ? 4 : indent.getValue(),
                leading.isSelected(), keywordCase.getValue(), identifierCase.getValue(), useTabs.isSelected(),
                lineWidth.getValue(), conditions.isSelected(), joins.isSelected(), caseOnly.isSelected(),
                alignParameters.isSelected(), alignAssignments.isSelected()).normalized();
        Runnable updatePreview = () -> preview.setText(new CodeFormatter(chosenFormat.get().options())
                .format(ownCode.getText().isBlank() ? SAMPLE : ownCode.getText(), SqlFlavor.ORACLE).text()
                .replace("\t", "→   "));
        for (javafx.beans.value.ObservableValue<?> v : List.of(keywordCase.valueProperty(),
                identifierCase.valueProperty(), indent.valueProperty(), useTabs.selectedProperty(),
                lineWidth.valueProperty(), conditions.selectedProperty(), joins.selectedProperty(),
                leading.selectedProperty(), caseOnly.selectedProperty(), alignParameters.selectedProperty(),
                alignAssignments.selectedProperty(), ownCode.textProperty())) {
            v.addListener((o, x, y) -> updatePreview.run());
        }
        updatePreview.run();
        FormatProfilesPane profiles = new FormatProfilesPane(app, () -> chosenFormat.get().options(), o -> {
            Settings.Format f = Settings.Format.of(o);
            keywordCase.setValue(f.keywordCase());
            identifierCase.setValue(f.identifierCase());
            indent.getValueFactory().setValue(f.indent());
            useTabs.setSelected(f.useTabs());
            lineWidth.getValueFactory().setValue(f.maxLineLength());
            conditions.setSelected(f.conditionsOnNewLine());
            joins.setSelected(f.indentJoins());
            (f.leadingCommas() ? leading : trailing).setSelected(true);
            caseOnly.setSelected(f.caseOnly());
            alignParameters.setSelected(f.alignParameters());
            alignAssignments.setSelected(f.alignAssignments());
        });
        GridPane format = grid();
        format.addRow(0, new Label(I18n.t("prefs.formatKeywordCase")), keywordCase);
        format.addRow(1, new Label(I18n.t("prefs.formatIdentifierCase")), identifierCase);
        format.addRow(2, new Label(I18n.t("prefs.formatIndent")), new HBox(10, indent, useTabs));
        format.addRow(3, new Label(I18n.t("prefs.formatLineWidth")), lineWidth);
        format.add(hint(I18n.t("prefs.formatLineWidthHint")), 1, 4);
        format.addRow(5, new Label(I18n.t("prefs.formatCommas")), new HBox(12, trailing, leading));
        format.add(conditions, 1, 6);
        format.add(joins, 1, 7);
        format.add(alignParameters, 1, 8);
        format.add(alignAssignments, 1, 9);
        format.add(caseOnly, 1, 10);
        format.addRow(11, new Label(I18n.t("prefs.formatProfile")), profiles.node());
        format.add(hint(I18n.t("prefs.formatProjectHint")), 1, 12);
        Label ownLabel = new Label(I18n.t("prefs.formatOwnCode"));
        GridPane.setValignment(ownLabel, javafx.geometry.VPos.TOP);
        format.addRow(13, ownLabel, ownCode);
        Label previewLabel = new Label(I18n.t("prefs.formatPreview"));
        GridPane.setValignment(previewLabel, javafx.geometry.VPos.TOP);
        format.addRow(14, previewLabel, preview);
        GridPane.setHgrow(preview, Priority.ALWAYS);
        ScrollPane formatScroll = new ScrollPane(format);
        formatScroll.setFitToWidth(true);

        // ------------------------------------------------------------ risultati
        Settings.Results rs = s.results();
        Spinner<Integer> page = new Spinner<>(10, 100_000, s.pageSize(), 100);
        Spinner<Integer> fetch = new Spinner<>(10, 100_000, s.fetchSize(), 100);
        TextField dateFormat = new TextField(rs.dateFormat());
        TextField timestampFormat = new TextField(rs.timestampFormat());
        Spinner<Integer> maxChars = new Spinner<>(10, 1_000_000, rs.maxCellChars(), 100);
        Spinner<Integer> memoryLimit = new Spinner<>(0, deer.client.app.grid.ResultMemory.MAX_LIMIT_MB,
                rs.memoryMb(), 64);
        for (Spinner<Integer> sp : List.of(page, fetch, maxChars, memoryLimit)) {
            sp.setEditable(true);
        }
        GridPane results = grid();
        results.addRow(0, new Label(I18n.t("prefs.pageSize")), page);
        results.addRow(1, new Label(I18n.t("prefs.fetchSize")), fetch);
        results.addRow(2, new Label(I18n.t("prefs.dateFormat")), dateFormat);
        results.addRow(3, new Label(I18n.t("prefs.timestampFormat")), timestampFormat);
        results.add(hint(I18n.t("prefs.dateFormatHint")), 1, 4);
        results.addRow(5, new Label(I18n.t("prefs.maxCellChars")), maxChars);
        results.addRow(6, new Label(I18n.t("prefs.resultMemory")), memoryLimit);
        results.add(hint(I18n.t("prefs.resultMemoryHint")), 1, 7);

        // ---------------------------------------------------------------- script
        TextField scripts = new TextField(s.scriptsFolder());
        scripts.setPromptText(app.platform().directories().data().resolve("scripts").toString());
        scripts.setPrefColumnCount(28);
        HBox.setHgrow(scripts, Priority.ALWAYS);
        Button browse = new Button(I18n.t("prefs.browse"));
        var browsing = new SimpleBooleanProperty();
        browse.disableProperty().bind(browsing);
        browse.setOnAction(e -> {
            String requested = scripts.getText();
            browsing.set(true);
            FileDialogs.withInitialFolder(app.scriptsFolder(), scripts, (field, folder) -> {
                try {
                    var owner = field.getScene() == null ? null : field.getScene().getWindow();
                    if (owner == null || !owner.isShowing() || !requested.equals(field.getText())) {
                        return;
                    }
                    DirectoryChooser chooser = new DirectoryChooser();
                    chooser.setInitialDirectory(folder);
                    File chosen = FileDialogs.directory(FileDialogs.Kind.OTHER, chooser, owner);
                    if (chosen != null) {
                        field.setText(chosen.getAbsolutePath());
                    }
                } finally {
                    browsing.set(false);
                }
            });
        });
        Button reset = new Button(I18n.t("prefs.defaultFolder"));
        reset.setOnAction(e -> scripts.clear());
        GridPane scriptPane = grid();
        scriptPane.addRow(0, new Label(I18n.t("prefs.scriptsFolder")), new HBox(6, scripts, browse, reset));
        scriptPane.add(hint(I18n.t("prefs.scriptsFolderHint")), 1, 1);

        // ------------------------------------------------------------- avanzate
        GridPane advanced = grid();
        Label directory = new Label(app.platform().directories().config()
                + (app.platform().directories().portable() ? "  (" + I18n.t("prefs.portable") + ")" : ""));
        directory.setWrapText(true);
        directory.setMaxWidth(440);
        directory.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        advanced.addRow(0, new Label(I18n.t("prefs.directories")), directory);
        advanced.addRow(1, new Label(I18n.t("prefs.credentials")), new Label(CredentialStoreNames.of(app.credentials().store())));
        UpdateService updates = UpdateDialog.service(app);
        AutoUpdateChoice autoUpdates = new AutoUpdateChoice(app.writes(), updates);
        advanced.addRow(2, new Label(I18n.t("prefs.updates")), autoUpdates.node());
        if (app.policy().forbidUpdateCheck()) {
            autoUpdates.node().setDisable(true);
            advanced.add(hint(I18n.t("updates.forbidden")), 1, 3);
        } else if (!updates.configured()) {
            advanced.add(hint(I18n.t("updates.notConfigured")), 1, 3);
        }
        Settings.Connections cn = s.connections();
        Spinner<Integer> connectTimeout = new Spinner<>(1, Settings.Connections.MAX_CONNECT_TIMEOUT_SECONDS,
                cn.connectTimeoutSeconds(), 5);
        connectTimeout.setEditable(true);
        CheckBox editorConnection = new CheckBox(I18n.t("prefs.editorConnection"));
        editorConnection.setSelected(cn.editorConnection());
        advanced.addRow(4, new Label(I18n.t("prefs.connectTimeout")), connectTimeout);
        advanced.add(editorConnection, 1, 5);
        advanced.add(hint(I18n.t("prefs.connectionsHint")), 1, 6);
        Spinner<Integer> historyDays = new Spinner<>(0, Settings.Connections.MAX_HISTORY_RETENTION_DAYS,
                cn.historyDays(), 30);
        historyDays.setEditable(true);
        Label historyDaysLabel = new Label(I18n.t("prefs.historyDays"));
        historyDaysLabel.setLabelFor(historyDays);
        advanced.addRow(7, historyDaysLabel, historyDays);
        advanced.add(hint(I18n.t("prefs.historyDaysHint")), 1, 8);
        Spinner<Integer> metadataMinutes = new Spinner<>(0, Settings.Connections.MAX_METADATA_CACHE_MINUTES,
                cn.metadataMinutes(), 5);
        metadataMinutes.setEditable(true);
        Label metadataMinutesLabel = new Label(I18n.t("prefs.metadataCacheMinutes"));
        metadataMinutesLabel.setLabelFor(metadataMinutes);
        advanced.addRow(9, metadataMinutesLabel, metadataMinutes);
        advanced.add(hint(I18n.t("prefs.metadataCacheMinutesHint")), 1, 10);
        Spinner<Integer> catalogMegabytes = new Spinner<>(0, Settings.Connections.MAX_CATALOG_INDEX_MEGABYTES,
                cn.catalogMegabytes(), 16);
        catalogMegabytes.setEditable(true);
        Label catalogMegabytesLabel = new Label(I18n.t("prefs.catalogIndexMegabytes"));
        catalogMegabytesLabel.setLabelFor(catalogMegabytes);
        advanced.addRow(11, catalogMegabytesLabel, catalogMegabytes);
        advanced.add(hint(I18n.t("prefs.catalogIndexMegabytesHint")), 1, 12);

        java.util.Map<deer.client.core.Environment, Spinner<Integer>> timeouts =
                new java.util.EnumMap<>(deer.client.core.Environment.class);
        HBox timeoutBox = new HBox(6);
        timeoutBox.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        for (deer.client.core.Environment env : deer.client.core.Environment.values()) {
            Spinner<Integer> seconds = new Spinner<>(0,
                    deer.client.core.ConnectionOptions.MAX_STATEMENT_TIMEOUT_SECONDS,
                    cn.statementTimeouts().getOrDefault(env, 0), 30);
            seconds.setEditable(true);
            seconds.setPrefWidth(90);
            Label envLabel = new Label(env.name());
            envLabel.setLabelFor(seconds);
            timeouts.put(env, seconds);
            timeoutBox.getChildren().addAll(envLabel, seconds);
        }
        advanced.addRow(11, new Label(I18n.t("prefs.statementTimeout")), timeoutBox);
        advanced.add(hint(I18n.t("prefs.statementTimeoutHint")), 1, 12);

        ScrollPane advancedScroll = new ScrollPane(advanced);
        advancedScroll.setFitToWidth(true);

        deer.client.app.ai.AiPreferencesPage ai = new deer.client.app.ai.AiPreferencesPage(app);
        deer.client.app.ai.AiPromptsPage aiPrompts = new deer.client.app.ai.AiPromptsPage(app);
        deer.client.app.ai.mcp.McpPreferencesPage mcp = new deer.client.app.ai.mcp.McpPreferencesPage(app);
        var execution = new deer.client.app.editor.ExecutionPreferencesPage(app);
        var writing = new deer.client.app.editor.WritingPreferencesPage(app);
        var snippets = new deer.client.app.editor.SnippetsPreferencesPage(app);

        PreferencesSections sections = new PreferencesSections(I18n.t("access.prefsTabs"), List.of(
                section("prefs.tabGeneral", Icon.SETTINGS, general),
                section("prefs.tabEditor", Icon.SQL_EDITOR, editor),
                section("prefs.tabFormat", Icon.FORMAT, formatScroll),
                section("prefs.tabResults", Icon.TABLE, results),
                section("prefs.tabScripts", Icon.FOLDER, scriptPane),
                section("exec.prefs.title", Icon.RUN, execution.node()),
                section("writing.prefs.title", Icon.EDIT, writing.node()),
                section("snippets.title", Icon.CODE, snippets.node()),
                section("prefs.tabAdvanced", Icon.CODE, advancedScroll),
                section("ai.prefs.title", Icon.INFO, ai.node()),
                section("ai.prompts.title", Icon.SQL_EDITOR, aiPrompts.node()),
                section("mcp.prefs.title", Icon.CODE, mcp.node()),
                section("prefs.tabSecurity", Icon.PRIMARY_KEY,
                        new deer.client.app.tools.SecurityPreferencesPage(app).node())));
        sections.setPrefSize(1020, 520);
        TextField search = new TextField();
        search.setPromptText(I18n.t("prefs.search"));
        search.getStyleClass().add("prefs-search");
        A11y.name(search, I18n.t("prefs.search"));
        PreferencesSearch finder = new PreferencesSearch(sections);
        Label found = new Label();
        found.getStyleClass().add("prefs-hint");
        Runnable refreshSearch = () -> {
            String q = search.getText();
            int n = finder.apply(q);
            found.setText(q == null || q.isBlank() ? "" : sections.listed().isEmpty() ? I18n.t("prefs.searchNone")
                    : I18n.t("prefs.searchFound", n));
        };
        search.textProperty().addListener((o, a, q) -> refreshSearch.run());
        ai.onProviderChanged(() -> {
            if (search.getText() != null && !search.getText().isBlank()) {
                refreshSearch.run();
            }
        });
        HBox searchBar = new HBox(10, search, found);
        searchBar.setAlignment(javafx.geometry.Pos.CENTER_LEFT);
        javafx.scene.layout.VBox content = new javafx.scene.layout.VBox(8, searchBar, sections);
        javafx.scene.layout.VBox.setVgrow(sections, Priority.ALWAYS);
        lastSearch = finder;
        lastSearchField = search;

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("prefs.title"));
        dialog.setHeaderText(I18n.t("prefs.title"));
        dialog.setGraphic(Icons.get(Icon.SETTINGS, 24));
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().lookupButton(ButtonType.OK).addEventFilter(ActionEvent.ACTION, e -> {
            if (!commitFontSize(editorSize) || !commitFontSize(gridSize)) {
                Fx.error(I18n.t("prefs.title"), fontHint);
                e.consume();
                return;
            }
            List<String> invalid = new ArrayList<>();
            for (TextField f : List.of(dateFormat, timestampFormat)) {
                if (!Settings.Results.valid(f.getText().strip())) {
                    invalid.add("«" + f.getText() + "»");
                }
            }
            if (!invalid.isEmpty()) {
                Fx.error(I18n.t("prefs.title"), I18n.t("prefs.badDateFormat", String.join(", ", invalid)));
                e.consume();
            }
        });
        Optional<ButtonType> pressed = dialog.showAndWait();
        // Chiusa la finestra non restano: terrebbero in memoria l'ultima.
        lastSearch = null;
        lastSearchField = null;
        if (pressed.filter(b -> b == ButtonType.OK).isEmpty()) {
            return new Result(false, false);
        }
        String lang = language.getValue() == null ? "" : language.getValue();
        boolean languageChanged = !lang.equals(s.language());
        java.util.Map<deer.client.core.Environment, Integer> limits =
                new java.util.EnumMap<>(deer.client.core.Environment.class);
        timeouts.forEach((env, seconds) -> limits.put(env, seconds.getValue()));
        Settings next = s.withPreferences(fetch.getValue(), page.getValue())
                .withLanguage(lang)
                .withTheme(theme.getValue() == null ? s.theme() : theme.getValue())
                .withEditor(new Settings.Editor(text(editorFont), editorSize.getValue(), text(gridFont),
                        gridSize.getValue(), autoSave.getValue(), completion.isSelected()))
                .withFormat(chosenFormat.get())
                .withResults(new Settings.Results(dateFormat.getText().strip(), timestampFormat.getText().strip(),
                        maxChars.getValue(), memoryLimit.getValue()))
                .withScriptsFolder(scripts.getText().strip())
                .withConnections(new Settings.Connections(connectTimeout.getValue(), editorConnection.isSelected(),
                        historyDays.getValue(), metadataMinutes.getValue(), limits, catalogMegabytes.getValue()));
        app.updateSettings(next);
        if (restoreResults.isSelected() != shell.restoresResults()) {
            ShellSettings.current().update(sp -> sp.withRestoreResults(restoreResults.isSelected()));
        }
        if (showHome.isSelected() != shell.showsHome()) {
            ShellSettings.current().update(sp -> sp.withShowHome(showHome.isSelected()));
        }
        int percent = uiScale.getValue() == null ? shell.scale() : uiScale.getValue();
        Boolean motion = calm.isIndeterminate() ? null : calm.isSelected();
        Boolean strong = contrast.isIndeterminate() ? null : contrast.isSelected();
        if (percent != shell.scale() || !java.util.Objects.equals(strong, shell.contrast())
                || !java.util.Objects.equals(motion, shell.reducedMotion())) {
            ShellSettings.current().update(sp -> sp.withAppearance(percent, strong, motion));
            deer.client.app.ui.Theme.setAppearance(percent, strong, motion);
        }
        autoUpdates.save();
        ai.save();
        aiPrompts.save();
        mcp.save();
        execution.save();
        writing.save();
        snippets.save();
        return new Result(true, languageChanged);
    }

    /** La ricerca della finestra aperta, null quando è chiusa: per le prove. */
    static PreferencesSearch lastSearch;
    static TextField lastSearchField;

    private static boolean commitFontSize(Spinner<Integer> size) {
        try {
            size.commitValue();
        } catch (NumberFormatException e) {
            return false;
        }
        Integer pixels = size.getValue();
        if (pixels == null) {
            size.getValueFactory().setValue(0);
            return true;
        }
        return pixels == 0 || pixels >= Settings.Editor.MIN_FONT_SIZE;
    }

    private static ComboBox<String> caseBox(String value) {
        ComboBox<String> box = new ComboBox<>(FXCollections.observableArrayList("upper", "lower", "keep"));
        box.setConverter(converter(v -> switch (v) {
            case "upper" -> I18n.t("prefs.caseUpper");
            case "lower" -> I18n.t("prefs.caseLower");
            default -> I18n.t("prefs.caseKeep");
        }));
        box.setValue(value);
        return box;
    }

    private static GridPane grid() {
        GridPane g = new GridPane();
        g.setHgap(10);
        g.setVgap(8);
        g.getStyleClass().addAll("form-grid", "prefs-page");
        // La colonna delle etichette non si stringe per far posto ai campi.
        javafx.scene.layout.ColumnConstraints labels = new javafx.scene.layout.ColumnConstraints();
        labels.setMinWidth(javafx.scene.layout.Region.USE_PREF_SIZE);
        g.getColumnConstraints().add(labels);
        return g;
    }

    private static Label hint(String text) {
        Label l = new Label(text);
        l.setWrapText(true);
        l.setMaxWidth(440);
        // Un suggerimento tradotto può andare su più righe: non si schiaccia in altezza.
        l.setMinHeight(javafx.scene.layout.Region.USE_PREF_SIZE);
        l.getStyleClass().add("prefs-hint");
        return l;
    }

    private static PreferencesSections.Section section(String title, Icon icon, Node content) {
        return new PreferencesSections.Section(I18n.t(title), icon, content);
    }

    private static ComboBox<String> fontBox(List<String> families, String value) {
        ComboBox<String> box = new ComboBox<>(FXCollections.observableArrayList(families));
        box.setEditable(true);
        box.setPromptText(I18n.t("prefs.fontDefault"));
        box.setConverter(converter(v -> v));
        box.setValue(value);
        box.setPrefWidth(260);
        box.setVisibleRowCount(14);
        return box;
    }

    /** Il valore di una combo modificabile: quello scritto, anche se non confermato con Invio. */
    private static String text(ComboBox<String> box) {
        String typed = box.getEditor() == null ? null : box.getEditor().getText();
        String v = typed != null ? typed : box.getValue();
        return v == null ? "" : v.strip();
    }

    private static StringConverter<String> converter(java.util.function.Function<String, String> show) {
        return new StringConverter<>() {
            @Override
            public String toString(String v) {
                return v == null ? "" : show.apply(v);
            }

            @Override
            public String fromString(String s) {
                return s;
            }
        };
    }
}
