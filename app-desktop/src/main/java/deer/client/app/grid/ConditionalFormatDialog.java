package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.ColorPicker;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.ListCell;
import javafx.scene.control.ListView;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.scene.paint.Color;
import javafx.util.StringConverter;

/**
 * La finestra delle formattazioni condizionali: barre, scale di due o tre
 * colori e icone sulle colonne numeriche. Come le regole di colore valgono
 * per la vista.
 */
public final class ConditionalFormatDialog {
    private ConditionalFormatDialog() {}

    /** Il nome mostrato di un tipo. */
    static String kindLabel(ConditionalFormat.Kind k) {
        return switch (k) {
            case DATA_BAR -> I18n.t("grid.format.dataBar");
            case TWO_COLOR_SCALE -> I18n.t("grid.format.scale2");
            case THREE_COLOR_SCALE -> I18n.t("grid.format.scale3");
            case ICONS -> I18n.t("grid.format.icons");
        };
    }

    /** La descrizione di una formattazione nella lista. */
    static String describe(ConditionalFormat f) {
        String colors = switch (f.kind()) {
            case DATA_BAR -> f.low();
            case TWO_COLOR_SCALE -> f.low() + " → " + f.high();
            case THREE_COLOR_SCALE, ICONS -> f.low() + " → " + f.middle() + " → " + f.high();
        };
        return f.column() + " · " + kindLabel(f.kind()) + " · " + colors;
    }

    private static String hex(Color c) {
        return String.format(Locale.ROOT, "#%02x%02x%02x", (int) Math.round(c.getRed() * 255),
                (int) Math.round(c.getGreen() * 255), (int) Math.round(c.getBlue() * 255));
    }

    /**
     * Modifica le formattazioni.
     *
     * @param numericColumns le colonne numeriche del risultato
     * @param current le formattazioni attive
     * @return le nuove formattazioni, se l'utente conferma
     */
    public static Optional<List<ConditionalFormat>> edit(List<String> numericColumns,
            List<ConditionalFormat> current) {
        Dialog<List<ConditionalFormat>> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.format.title"));
        d.setHeaderText(I18n.t("grid.format.title"));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        ListView<ConditionalFormat> list = A11y.name(new ListView<>(FXCollections.observableArrayList(current)),
                I18n.t("grid.format.access"));
        list.setPrefHeight(160);
        list.setCellFactory(l -> new ListCell<>() {
            @Override
            protected void updateItem(ConditionalFormat f, boolean empty) {
                super.updateItem(f, empty);
                setText(empty || f == null ? null : describe(f));
            }
        });
        ComboBox<String> column = A11y.name(new ComboBox<>(FXCollections.observableArrayList(numericColumns)),
                I18n.t("grid.format.column"));
        if (!numericColumns.isEmpty()) {
            column.setValue(numericColumns.getFirst());
        }
        ComboBox<ConditionalFormat.Kind> kind = A11y.name(new ComboBox<>(FXCollections.observableArrayList(
                ConditionalFormat.Kind.values())), I18n.t("grid.format.kind"));
        kind.setConverter(new StringConverter<>() {
            @Override
            public String toString(ConditionalFormat.Kind k) {
                return k == null ? "" : kindLabel(k);
            }

            @Override
            public ConditionalFormat.Kind fromString(String s) {
                return null;
            }
        });
        ColorPicker low = A11y.name(JavaFxTexts.colorPicker(new ColorPicker()), I18n.t("grid.format.low"));
        ColorPicker middle = A11y.name(JavaFxTexts.colorPicker(new ColorPicker()), I18n.t("grid.format.middle"));
        ColorPicker high = A11y.name(JavaFxTexts.colorPicker(new ColorPicker()), I18n.t("grid.format.high"));
        kind.valueProperty().addListener((o, a, k) -> {
            ConditionalFormat def = ConditionalFormat.of("x", k);
            low.setValue(Color.web(def.low()));
            middle.setValue(Color.web(def.middle()));
            high.setValue(Color.web(def.high()));
            middle.setDisable(k == ConditionalFormat.Kind.DATA_BAR || k == ConditionalFormat.Kind.TWO_COLOR_SCALE);
            high.setDisable(k == ConditionalFormat.Kind.DATA_BAR);
        });
        kind.setValue(ConditionalFormat.Kind.DATA_BAR);
        Button add = new Button(I18n.t("grid.format.add"));
        add.setOnAction(e -> {
            if (column.getValue() != null && kind.getValue() != null) {
                list.getItems().add(new ConditionalFormat(column.getValue(), kind.getValue(), hex(low.getValue()),
                        hex(middle.getValue()), hex(high.getValue())));
            }
        });
        add.disableProperty().bind(column.valueProperty().isNull());
        Button remove = new Button(I18n.t("grid.format.remove"));
        remove.setOnAction(e -> {
            int i = list.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                list.getItems().remove(i);
            }
        });
        Button clear = new Button(I18n.t("grid.format.clear"));
        clear.setOnAction(e -> list.getItems().clear());
        // Su due righe: con i colori sulla stessa riga «Aggiungi» si riduceva a tre puntini.
        HBox what = new HBox(6, column, kind);
        HBox.setHgrow(column, Priority.ALWAYS);
        column.setMaxWidth(Double.MAX_VALUE);
        HBox colors = new HBox(6, low, middle, high, add);
        for (Region r : List.of(kind, low, middle, high, add)) {
            r.setMinWidth(Region.USE_PREF_SIZE);
        }
        VBox form = new VBox(6, what, colors);
        what.setAlignment(Pos.CENTER_LEFT);
        colors.setAlignment(Pos.CENTER_LEFT);
        Label help = new Label(numericColumns.isEmpty() ? I18n.t("grid.format.noNumbers") : I18n.t("grid.format.help"));
        help.setWrapText(true);
        help.getStyleClass().add("muted");
        VBox content = new VBox(8, help, list, new HBox(6, remove, clear), form);
        content.setPrefWidth(720);
        d.getDialogPane().setContent(content);
        d.getDialogPane().getButtonTypes().setAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResultConverter(b -> b == ButtonType.OK ? new ArrayList<>(list.getItems()) : null);
        return d.showAndWait();
    }
}
