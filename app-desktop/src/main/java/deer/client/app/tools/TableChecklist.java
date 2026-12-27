package deer.client.app.tools;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.MetaNode;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.control.Button;
import javafx.scene.control.ListView;
import javafx.scene.control.cell.CheckBoxListCell;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.VBox;
import javafx.util.StringConverter;

/** Un elenco di tabelle con una casella per ognuna, e «tutte»/«nessuna». */
final class TableChecklist extends VBox {
    private final ListView<MetaNode> list = A11y.name(new ListView<>(), I18n.t("access.tablesList"));
    private final Map<MetaNode, BooleanProperty> checked = new LinkedHashMap<>();

    TableChecklist() {
        super(6);
        var cells = CheckBoxListCell.forListView(this::property, new StringConverter<MetaNode>() {
            @Override
            public String toString(MetaNode n) {
                return n == null ? "" : n.name();
            }

            @Override
            public MetaNode fromString(String s) {
                return null;
            }
        });
        // La casella di ogni riga porta il nome della tabella, e Spazio la inverte sulla riga scelta.
        list.setCellFactory(l -> {
            var cell = cells.call(l);
            return A11y.checkCell(cell, cell::getText);
        });
        list.addEventHandler(javafx.scene.input.KeyEvent.KEY_PRESSED, e -> {
            MetaNode n = list.getSelectionModel().getSelectedItem();
            if (e.getCode() == javafx.scene.input.KeyCode.SPACE && n != null) {
                property(n).set(!property(n).get());
                e.consume();
            }
        });
        Button all = new Button(I18n.t("tools.tables.all"));
        all.setOnAction(e -> checked.values().forEach(p -> p.set(true)));
        Button none = new Button(I18n.t("tools.tables.none"));
        none.setOnAction(e -> checked.values().forEach(p -> p.set(false)));
        getChildren().addAll(list, new HBox(6, all, none));
        VBox.setVgrow(list, Priority.ALWAYS);
    }

    private BooleanProperty property(MetaNode n) {
        return checked.computeIfAbsent(n, k -> new SimpleBooleanProperty(false));
    }

    void setTables(List<MetaNode> tables, List<String> preselected) {
        checked.clear();
        for (MetaNode t : tables) {
            property(t).set(preselected.contains(t.name()));
        }
        list.getItems().setAll(tables);
    }

    List<MetaNode> selected() {
        return list.getItems().stream().filter(n -> property(n).get()).toList();
    }

    MetaNode focused() {
        return list.getSelectionModel().getSelectedItem();
    }
}
