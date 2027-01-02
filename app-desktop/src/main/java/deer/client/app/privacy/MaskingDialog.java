package deer.client.app.privacy;

import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.shell.MetadataIndex;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import java.util.ArrayList;
import java.util.List;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListView;
import javafx.scene.control.SelectionMode;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;

/**
 * Le colonne sensibili di una connessione: l'elenco dei modelli
 * ({@code tabella.colonna}, {@code *email*}…) e, accanto, i suggerimenti
 * presi dai nomi delle colonne del database che sembrano dati personali o
 * segreti. L'utente sceglie quali aggiungere; nulla si segna da solo.
 */
public final class MaskingDialog {
    private MaskingDialog() {}

    /** Apre la finestra per la connessione; con OK salva le regole. */
    public static void show(AppContext app, ConnectionProfile profile) {
        ObservableList<String> patterns = FXCollections.observableArrayList(Masking.patterns(profile.id()));
        ListView<String> list = A11y.name(new ListView<>(patterns), I18n.t("masking.patterns"));
        list.setPrefSize(320, 300);
        list.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        TextField pattern = new TextField();
        pattern.setPromptText(I18n.t("masking.patternHint"));
        Button add = new Button(I18n.t("masking.add"));
        Runnable addTyped = () -> {
            String p = pattern.getText() == null ? "" : pattern.getText().strip();
            if (!p.isEmpty() && !patterns.contains(p.toLowerCase(java.util.Locale.ROOT))) {
                patterns.add(p.toLowerCase(java.util.Locale.ROOT));
            }
            pattern.clear();
        };
        add.setOnAction(e -> addTyped.run());
        pattern.setOnAction(e -> addTyped.run());
        Button remove = new Button(I18n.t("masking.remove"));
        remove.setOnAction(e -> patterns.removeAll(List.copyOf(list.getSelectionModel().getSelectedItems())));
        HBox.setHgrow(pattern, Priority.ALWAYS);

        ObservableList<String> suggestions = FXCollections.observableArrayList();
        ListView<String> suggested = A11y.name(new ListView<>(suggestions), I18n.t("masking.suggestions"));
        suggested.setPrefSize(320, 300);
        suggested.getSelectionModel().setSelectionMode(SelectionMode.MULTIPLE);
        Label status = new Label();
        status.setWrapText(true);
        status.getStyleClass().add("prefs-hint");
        Runnable refresh = () -> {
            List<String> names = new ArrayList<>(MetadataIndex.of(app).columnNames(profile.id()));
            suggestions.setAll(Masking.suggest(names, List.copyOf(patterns)));
            status.setText(names.isEmpty() ? I18n.t("masking.noColumns")
                    : I18n.t("masking.columnsRead", names.size(), suggestions.size()));
        };
        patterns.addListener((javafx.collections.ListChangeListener<String>) c -> refresh.run());
        Button read = new Button(I18n.t("masking.readColumns"));
        read.setOnAction(e -> {
            read.setDisable(true);
            status.setText(I18n.t("masking.reading"));
            Fx.on(MetadataIndex.of(app).load(profile), hits -> {
                read.setDisable(false);
                refresh.run();
            }, ex -> {
                read.setDisable(false);
                status.setText("✗ " + Fx.message(ex));
            });
        });
        Button accept = new Button(I18n.t("masking.acceptSuggestions"));
        accept.setOnAction(e -> {
            List<String> chosen = List.copyOf(suggested.getSelectionModel().getSelectedItems());
            for (String s : chosen.isEmpty() ? List.copyOf(suggestions) : chosen) {
                if (!patterns.contains(s)) {
                    patterns.add(s);
                }
            }
        });
        Button common = new Button(I18n.t("masking.addCommon"));
        common.setOnAction(e -> {
            for (String p : List.of("*email*", "*iban*", "*codice_fiscale*")) {
                if (!patterns.contains(p)) {
                    patterns.add(p);
                }
            }
        });
        refresh.run();

        GridPane grid = new GridPane();
        grid.setHgap(14);
        grid.setVgap(8);
        grid.add(new Label(I18n.t("masking.patterns")), 0, 0);
        grid.add(new Label(I18n.t("masking.suggestions")), 1, 0);
        grid.add(list, 0, 1);
        grid.add(suggested, 1, 1);
        grid.add(new HBox(6, pattern, add), 0, 2);
        grid.add(new HBox(6, read, accept), 1, 2);
        grid.add(new HBox(6, remove, common), 0, 3);
        grid.add(status, 1, 3);
        Label hint = new Label(I18n.t("masking.hint"));
        hint.setWrapText(true);
        hint.setMaxWidth(660);
        hint.getStyleClass().add("prefs-hint");
        VBox content = new VBox(10, hint, grid);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("masking.title"));
        dialog.setHeaderText(I18n.t("masking.header", Presentation.scrub(profile.name())));
        dialog.setResizable(true);
        dialog.getDialogPane().setContent(content);
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        dialog.getDialogPane().getStyleClass().add("masking-dialog");
        if (dialog.showAndWait().filter(b -> b == ButtonType.OK).isPresent()) {
            Masking.keep(profile.id(), List.copyOf(patterns));
            Masking.saveLater(app.writes());
        }
    }

    /**
     * Chiede se un export deve includere i dati sensibili; lo chiede solo se
     * la connessione ne ha. Predefinito: no.
     *
     * @return {@code null} se l'utente annulla l'export, altrimenti vero per includerli
     */
    public static Boolean askExport(ConnectionProfile profile) {
        if (!deer.client.app.admin.ProtectedRead.confirmLeaving(profile)) {
            return null;
        }
        if (!Masking.active(profile)) {
            return Boolean.FALSE;
        }
        javafx.scene.control.CheckBox include = new javafx.scene.control.CheckBox(I18n.t("masking.includeSensitive"));
        include.setSelected(false);
        Label text = new Label(I18n.t("masking.exportText"));
        text.setWrapText(true);
        text.setMaxWidth(460);
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.initOwner(Fx.owner());
        dialog.setTitle(I18n.t("masking.exportTitle"));
        dialog.getDialogPane().setContent(new VBox(10, text, include));
        dialog.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        if (dialog.showAndWait().filter(b -> b == ButtonType.OK).isEmpty()) {
            return null;
        }
        return include.isSelected();
    }
}
