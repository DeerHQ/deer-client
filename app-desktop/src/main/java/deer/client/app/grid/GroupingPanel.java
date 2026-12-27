package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.WholeButtons;
import deer.client.db.ColumnInfo;
import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.Label;
import javafx.scene.control.MenuButton;
import javafx.scene.control.TableCell;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;

/**
 * Il pannello «Raggruppa»: si scelgono una o più colonne e per ogni
 * combinazione di valori delle righe caricate si vedono il conteggio e la
 * somma delle colonne numeriche ({@link Grouping}). Il calcolo è in memoria:
 * vale per le righe caricate, con il filtro della griglia.
 */
public final class GroupingPanel extends BorderPane {
    private final MenuButton chooser = new MenuButton(I18n.t("grid.group.by"));
    private final Label summary = new Label();
    private final javafx.scene.control.CheckBox percent = new javafx.scene.control.CheckBox(
            I18n.t("grid.group.percent"));
    private final TableView<Grouping.Group> table = A11y.name(new TableView<>(), I18n.t("access.groupingTable"));
    /** Le posizioni delle colonne scelte, nell'ordine della scelta: due colonne possono avere lo stesso nome. */
    private final Set<Integer> chosen = new LinkedHashSet<>();
    private List<ColumnInfo> columns = List.of();
    private final List<List<Object>> rows = new ArrayList<>();
    /** I gruppi delle righe viste finora, per le colonne scelte; {@code null} se non ce ne sono di scelte. */
    private Grouping.Accumulator grouped;
    /** I totali che leggono le colonne della percentuale: cambiano a ogni pagina, le colonne restano. */
    private BigDecimal percentRows = BigDecimal.ZERO;
    private final List<BigDecimal> percentTotals = new ArrayList<>();
    /** Quante colonne si sommano nei gruppi mostrati. */
    private int sums;

    /** Un pannello vuoto. */
    public GroupingPanel() {
        getStyleClass().add("grid-side-panel");
        Label title = new Label(I18n.t("grid.group.title"));
        title.getStyleClass().add("grid-panel-title");
        summary.getStyleClass().add("muted");
        percent.setOnAction(e -> refresh());
        FlowPane top = WholeButtons.row(title, chooser, percent, summary);
        top.getStyleClass().add("grid-panel-header");
        setTop(top);
        table.setPlaceholder(new Label(I18n.t("grid.group.empty")));
        setCenter(table);
    }

    /** Le colonne e le righe da raggruppare. Le colonne scelte restano scelte se ci sono ancora. */
    public void setData(List<ColumnInfo> columns, List<List<Object>> rows) {
        boolean sameColumns = columns.stream().map(ColumnInfo::label).toList()
                .equals(this.columns.stream().map(ColumnInfo::label).toList());
        Set<Integer> kept = sameColumns ? Set.of() : ColumnNames.follow(chosen, this.columns, columns);
        this.columns = List.copyOf(columns);
        this.rows.clear();
        this.rows.addAll(rows);
        if (!sameColumns) {
            chosen.clear();
            chosen.addAll(kept);
            rebuildChooser();
        }
        refresh();
    }

    /**
     * Righe in più in fondo a quelle già date: una pagina appena caricata. I
     * gruppi si aggiornano con le sole righe nuove e le colonne della tabella
     * restano quelle; rifare tutto a ogni pagina costava in proporzione alle
     * righe già caricate, e ricreare le colonne un fotogramma lungo.
     */
    public void appendRows(List<List<Object>> more) {
        rows.addAll(more);
        if (grouped == null) {
            return;
        }
        grouped.add(more);
        show(grouped.groups());
        if (percent.isSelected()) {
            // I totali sono cambiati per tutti i gruppi, anche per quelli senza righe nuove.
            table.refresh();
        }
    }

    /** Quante righe ha ricevuto il pannello. */
    public int rowCount() {
        return rows.size();
    }

    /** Vero se le colonne date sono quelle che il pannello ha già. */
    public boolean hasColumns(List<ColumnInfo> other) {
        return columns.equals(other);
    }

    /** Sceglie le colonne di raggruppamento per nome; con due colonne omonime vale la prima. */
    public void setGroupColumns(List<String> names) {
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        setGroupIndexes(names.stream().map(labels::indexOf).toList());
    }

    /** Sceglie le colonne di raggruppamento per posizione, da 0, come dal menu. */
    public void setGroupIndexes(List<Integer> indexes) {
        chosen.clear();
        for (int i : indexes) {
            if (i >= 0 && i < columns.size()) {
                chosen.add(i);
            }
        }
        rebuildChooser();
        refresh();
    }

    /** I gruppi mostrati. */
    public List<Grouping.Group> groups() {
        return List.copyOf(table.getItems());
    }

    private void rebuildChooser() {
        chooser.getItems().clear();
        List<String> names = ColumnNames.shown(columns);
        for (int i = 0; i < columns.size(); i++) {
            int index = i;
            CheckMenuItem item = new CheckMenuItem(names.get(index));
            item.setSelected(chosen.contains(index));
            item.setOnAction(e -> {
                if (item.isSelected()) {
                    chosen.add(index);
                } else {
                    chosen.remove(index);
                }
                refresh();
            });
            chooser.getItems().add(item);
        }
    }

    private void refresh() {
        List<Integer> by = List.copyOf(chosen);
        List<String> names = ColumnNames.shown(columns);
        List<Integer> sum = new ArrayList<>();
        for (int i = 0; i < columns.size(); i++) {
            if (GridValues.isNumericType(columns.get(i).jdbcType()) && !by.contains(i)) {
                sum.add(i);
            }
        }
        table.getColumns().clear();
        grouped = null;
        if (by.isEmpty()) {
            table.setItems(FXCollections.observableArrayList());
            summary.setText(I18n.t("grid.group.choose"));
            return;
        }
        for (int k = 0; k < by.size(); k++) {
            int key = k;
            TableColumn<Grouping.Group, Object> col = new TableColumn<>(names.get(by.get(k)));
            col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue().key().get(key)));
            col.setCellFactory(c -> new ValueCell());
            col.setComparator(GridValues.ORDER);
            table.getColumns().add(col);
        }
        TableColumn<Grouping.Group, Object> count = new TableColumn<>(I18n.t("grid.group.count"));
        count.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue().count()));
        count.setCellFactory(c -> new ValueCell());
        count.setComparator(GridValues.ORDER);
        table.getColumns().add(count);
        grouped = new Grouping.Accumulator(by, sum);
        grouped.add(rows);
        if (percent.isSelected()) {
            table.getColumns().add(percentColumn(I18n.t("grid.group.percentRows"),
                    g -> Grouping.percent(BigDecimal.valueOf(g.count()), percentRows)));
        }
        for (int s = 0; s < sum.size(); s++) {
            int idx = s;
            TableColumn<Grouping.Group, Object> col = new TableColumn<>(I18n.t("grid.group.sum",
                    names.get(sum.get(s))));
            col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue().sums().get(idx)));
            col.setCellFactory(c -> new ValueCell());
            col.setComparator(GridValues.ORDER);
            table.getColumns().add(col);
            if (percent.isSelected()) {
                table.getColumns().add(percentColumn(I18n.t("grid.group.percentSum", names.get(sum.get(s))),
                        g -> Grouping.percent(g.sums().get(idx), percentTotals.get(idx))));
            }
        }
        sums = sum.size();
        show(grouped.groups());
    }

    /** Mette i gruppi nella tabella, con i totali per le percentuali e il riepilogo. */
    private void show(List<Grouping.Group> groups) {
        percentRows = BigDecimal.valueOf(rows.size());
        percentTotals.clear();
        for (int s = 0; s < sums; s++) {
            percentTotals.add(Grouping.total(groups, s));
        }
        // Una lista nuova, come sempre: la tabella dimentica l'ordinamento scelto sulle sue colonne.
        table.setItems(FXCollections.observableArrayList(groups));
        summary.setText(I18n.t("grid.group.summary", groups.size(), rows.size()));
    }

    /** Vero se le colonne della percentuale del totale sono mostrate. */
    public boolean isPercentShown() {
        return percent.isSelected();
    }

    /** Mostra o nasconde le colonne della percentuale del totale. */
    public void setPercentShown(boolean shown) {
        percent.setSelected(shown);
        refresh();
    }

    private TableColumn<Grouping.Group, Object> percentColumn(String title,
            java.util.function.Function<Grouping.Group, BigDecimal> value) {
        TableColumn<Grouping.Group, Object> col = new TableColumn<>(title);
        col.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(value.apply(cd.getValue())));
        col.setCellFactory(c -> new ValueCell());
        col.setComparator(GridValues.ORDER);
        col.getStyleClass().add("percent-column");
        return col;
    }

    private static final class ValueCell extends TableCell<Grouping.Group, Object> {
        {
            // La riga è fatta di icone ed etichette: il lettore di schermo ne legge i testi.
            deer.client.app.ui.A11y.readGraphic(this);
        }

        @Override
        protected void updateItem(Object value, boolean empty) {
            super.updateItem(value, empty);
            getStyleClass().removeAll("cell-null", "cell-number");
            if (empty) {
                setText(null);
            } else if (value == null) {
                setText("[NULL]");
                getStyleClass().add("cell-null");
            } else {
                setText(value instanceof BigDecimal b ? b.toPlainString() : GridValues.text(value));
                if (value instanceof Number) {
                    getStyleClass().add("cell-number");
                }
            }
        }
    }
}
