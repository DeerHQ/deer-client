package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.db.ColumnDef;
import deer.client.db.ColumnInfo;
import java.sql.JDBCType;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.IntConsumer;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;

/**
 * Il pannello «Colonne»: i metadati delle colonne del risultato. Nome, tipo
 * del database, tipo JDBC e, quando chi ospita la griglia conosce la
 * tabella, se la colonna accetta {@code NULL} e il suo predefinito. Un
 * doppio clic su una riga porta alla colonna nella griglia.
 */
public final class ColumnMetadataPanel extends BorderPane {
    private final TableView<List<String>> table = A11y.name(new TableView<>(), I18n.t("access.columnMetadata"));
    private IntConsumer onReveal = i -> {};

    /** Un pannello vuoto. */
    public ColumnMetadataPanel() {
        getStyleClass().add("grid-side-panel");
        Label title = new Label(I18n.t("grid.meta.title"));
        title.getStyleClass().add("grid-panel-title");
        setTop(title);
        String[] headers = {"#", I18n.t("grid.meta.name"), I18n.t("grid.meta.type"), I18n.t("grid.meta.jdbcType"),
            I18n.t("grid.meta.nullable"), I18n.t("grid.meta.default")};
        for (int i = 0; i < headers.length; i++) {
            int c = i;
            TableColumn<List<String>, String> col = new TableColumn<>(headers[i]);
            col.setCellValueFactory(cd -> new ReadOnlyStringWrapper(cd.getValue().get(c)));
            col.setPrefWidth(c == 0 ? 32 : c == 1 ? 110 : c == 4 ? 64 : 84);
            table.getColumns().add(col);
        }
        table.setPlaceholder(new Label(I18n.t("grid.meta.empty")));
        table.setRowFactory(t -> {
            var row = new javafx.scene.control.TableRow<List<String>>();
            row.setOnMouseClicked(e -> {
                if (e.getClickCount() == 2 && !row.isEmpty()) {
                    onReveal.accept(row.getIndex());
                }
            });
            return row;
        });
        // Invio fa come il doppio clic: porta alla colonna nella griglia.
        A11y.onEnter(table, () -> {
            int i = table.getSelectionModel().getSelectedIndex();
            if (i >= 0) {
                onReveal.accept(i);
            }
        });
        setCenter(table);
    }

    /** Chi riceve la posizione della colonna scelta con un doppio clic. */
    public void setOnReveal(IntConsumer onReveal) {
        this.onReveal = onReveal == null ? i -> {} : onReveal;
    }

    /**
     * Mostra le colonne.
     *
     * @param columns le colonne del risultato
     * @param definitions le definizioni del catalogo per nome di colonna; vuota se non si conoscono
     */
    public void setColumns(List<ColumnInfo> columns, Map<String, ColumnDef> definitions) {
        List<List<String>> rows = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            ColumnInfo c = columns.get(i);
            ColumnDef def = definitions.get(c.label());
            String nullable = def == null ? "—" : def.nullable() ? I18n.t("grid.meta.yes") : I18n.t("grid.meta.no");
            String dflt = def == null || def.defaultValue() == null ? "" : def.defaultValue();
            rows.add(List.of(String.valueOf(i + 1), c.label(), c.typeName(), jdbcName(c.jdbcType()), nullable, dflt));
        }
        table.setItems(FXCollections.observableArrayList(rows));
    }

    /** Il nome del tipo {@link java.sql.Types}, o il numero se non è uno standard. */
    public static String jdbcName(int type) {
        try {
            return JDBCType.valueOf(type).getName();
        } catch (IllegalArgumentException e) {
            return String.valueOf(type);
        }
    }

    /** Il testo del pannello, una colonna per riga, per le prove. */
    public String text() {
        StringBuilder sb = new StringBuilder();
        for (List<String> r : table.getItems()) {
            sb.append(String.join(" | ", r)).append('\n');
        }
        return sb.toString();
    }
}
