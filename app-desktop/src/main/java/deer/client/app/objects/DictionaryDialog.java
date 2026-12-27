package deer.client.app.objects;

import deer.client.analysis.keys.VirtualKeyStore;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.ColumnDef;
import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.collections.FXCollections;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.RadioButton;
import javafx.scene.control.ToggleGroup;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;

/**
 * Il dizionario di una chiave esterna: se mostrare la colonna descrittiva
 * della riga puntata, quale (scelta o indovinata) e se accanto
 * all'identificatore o al suo posto.
 */
final class DictionaryDialog {
    private DictionaryDialog() {}

    static Optional<VirtualKeyStore.Dictionary> show(ForeignKeyDef fk, TableInfo target, String guess,
            VirtualKeyStore.Dictionary current) {
        Dialog<VirtualKeyStore.Dictionary> d = new Dialog<>();
        d.initOwner(Fx.owner());
        d.setTitle(I18n.t("grid.dict.title"));
        d.setHeaderText(I18n.t("grid.dict.header", String.join(", ", fk.columns()), target.table().name()));
        d.getDialogPane().getStyleClass().add("grid-dialog");
        CheckBox enabled = new CheckBox(I18n.t("grid.dict.enabled"));
        enabled.setSelected(current.enabled());
        String auto = guess.isEmpty() ? I18n.t("grid.dict.autoNone") : I18n.t("grid.dict.auto", guess);
        List<String> choices = new ArrayList<>();
        choices.add(auto);
        for (ColumnDef c : target.columns()) {
            if (fk.refColumns().stream().noneMatch(k -> k.equalsIgnoreCase(c.name()))) {
                choices.add(c.name());
            }
        }
        ComboBox<String> column = A11y.name(new ComboBox<>(FXCollections.observableArrayList(choices)),
                I18n.t("grid.dict.column"));
        column.setValue(current.column().isEmpty() || !choices.contains(current.column()) ? auto : current.column());
        ToggleGroup mode = new ToggleGroup();
        RadioButton beside = new RadioButton(I18n.t("grid.dict.beside"));
        beside.setToggleGroup(mode);
        RadioButton replace = new RadioButton(I18n.t("grid.dict.replace"));
        replace.setToggleGroup(mode);
        (current.replace() ? replace : beside).setSelected(true);
        Label note = new Label(I18n.t("grid.dict.note"));
        note.getStyleClass().add("muted");
        note.setWrapText(true);
        VBox box = new VBox(10, enabled, new HBox(8, new Label(I18n.t("grid.dict.column")), column),
                new HBox(12, beside, replace), note);
        box.setPrefWidth(440);
        d.getDialogPane().setContent(box);
        d.getDialogPane().getButtonTypes().addAll(ButtonType.OK, ButtonType.CANCEL);
        d.setResultConverter(b -> b != ButtonType.OK ? null : new VirtualKeyStore.Dictionary(enabled.isSelected(),
                column.getValue() == null || column.getValue().equals(auto) ? "" : column.getValue(),
                replace.isSelected()));
        return d.showAndWait();
    }
}
