package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.widgets.GeoCanvas;
import deer.client.app.widgets.GeometryParser;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.IntConsumer;
import javafx.collections.FXCollections;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TextArea;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.FlowPane;
import javafx.util.StringConverter;

/**
 * Il pannello «Mappa»: le geometrie di una colonna (WKT, EWKT, WKB, EWKB,
 * GeoJSON, il formato di MySQL) disegnate su una tela con griglia di
 * coordinate, rotella e trascinamento ({@link GeoCanvas}). Nessuna mappa di
 * sfondo: niente arriva dalla rete. Un clic su una forma mostra la sua riga
 * e, se viene dalla griglia, la seleziona.
 *
 * <p>Le colonne geometriche si riconoscono dai valori o dal tipo, se il
 * plugin lo dichiara spaziale ({@link DatabasePlugin#isSpatialType}). Per
 * un tipo spaziale che il driver restituisce in un formato proprio,
 * «Rileggi come WKT» chiede al server il risultato con
 * {@link DatabasePlugin#spatialWktQuery}, dopo averne mostrato l'SQL.
 */
public final class GeoPanel extends BorderPane {
    /** Le righe guardate per riconoscere una colonna geometrica. */
    static final int SAMPLE = 50;

    private final ComboBox<Integer> column = A11y.name(new ComboBox<>(), I18n.t("grid.geo.column"));
    private final Button fit = new Button(I18n.t("grid.geo.fit"));
    private final Button reread = new Button(I18n.t("grid.geo.server"));
    private final Button back = new Button(I18n.t("grid.geo.back"));
    private final Label status = new Label();
    private final GeoCanvas canvas = A11y.name(new GeoCanvas(), I18n.t("grid.geo.access"));
    private final TextArea details = A11y.name(new TextArea(), I18n.t("grid.geo.details"));
    private List<ColumnInfo> columns = List.of();
    private List<List<Object>> rows = List.of();
    private List<List<Object>> serverRows;
    private ServerSource source;
    private IntConsumer onRowPicked = i -> {};

    /** Un pannello vuoto. */
    public GeoPanel() {
        getStyleClass().addAll("grid-side-panel", "geo-panel");
        Label title = new Label(I18n.t("grid.geo.title"));
        title.getStyleClass().add("grid-panel-title");
        column.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer i) {
                return i == null || i < 0 || i >= columns.size() ? "" : columns.get(i).label();
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        });
        column.setOnAction(e -> draw());
        Icons.with(fit, Icon.FIT);
        fit.setOnAction(e -> canvas.fit());
        reread.setOnAction(e -> rereadAsWkt());
        back.setOnAction(e -> {
            serverRows = null;
            draw();
        });
        status.getStyleClass().add("muted");
        status.setWrapText(true);
        details.setEditable(false);
        details.setWrapText(true);
        details.setPrefRowCount(4);
        canvas.setOnPick(this::picked);
        FlowPane tools = new FlowPane(6, 4, title, column, fit, reread, back);
        tools.setAlignment(Pos.CENTER_LEFT);
        tools.getStyleClass().add("grid-panel-header");
        SplitPane split = new SplitPane(canvas, details);
        split.setOrientation(javafx.geometry.Orientation.VERTICAL);
        split.setDividerPositions(0.8);
        setTop(tools);
        setCenter(split);
        setBottom(status);
        updateButtons();
    }

    /** Le righe della griglia. Torna alle righe della griglia se si stavano guardando quelle riletti dal server. */
    public void setData(List<ColumnInfo> columns, List<List<Object>> rows) {
        boolean same = columns.stream().map(ColumnInfo::label).toList()
                .equals(this.columns.stream().map(ColumnInfo::label).toList());
        this.columns = List.copyOf(columns);
        this.rows = rows;
        this.serverRows = null;
        if (!same || column.getValue() == null) {
            List<Integer> candidates = candidates(columns, rows, plugin());
            column.setItems(FXCollections.observableArrayList(candidates));
            column.setValue(candidates.isEmpty() ? null : candidates.getFirst());
        }
        draw();
    }

    /** Da dove rileggere il risultato. */
    public void setServerSource(ServerSource source) {
        this.source = source;
        if (!columns.isEmpty()) {
            List<Integer> candidates = candidates(columns, rows, plugin());
            Integer keep = column.getValue();
            column.setItems(FXCollections.observableArrayList(candidates));
            column.setValue(keep != null && candidates.contains(keep) ? keep
                    : candidates.isEmpty() ? null : candidates.getFirst());
        }
        updateButtons();
    }

    /** Chi riceve la riga della griglia scelta con un clic sulla mappa. */
    public void setOnRowPicked(IntConsumer onRowPicked) {
        this.onRowPicked = onRowPicked == null ? i -> {} : onRowPicked;
    }

    /** La tela. */
    public GeoCanvas canvas() {
        return canvas;
    }

    /** Il testo sotto la mappa. */
    public String status() {
        return status.getText();
    }

    /** Il testo della riga scelta. */
    public String details() {
        return details.getText();
    }

    /** Sceglie la colonna da disegnare per nome; vero se è tra quelle geometriche. */
    public boolean selectColumn(String name) {
        for (Integer i : column.getItems()) {
            if (columns.get(i).label().equals(name)) {
                column.setValue(i);
                draw();
                return true;
            }
        }
        return false;
    }

    private DatabasePlugin plugin() {
        return source == null ? null : source.plugin();
    }

    /**
     * Le colonne da proporre: quelle di tipo spaziale per il plugin e quelle
     * in cui almeno metà dei primi valori non nulli è una geometria.
     */
    static List<Integer> candidates(List<ColumnInfo> columns, List<List<Object>> rows, DatabasePlugin plugin) {
        Set<Integer> out = new LinkedHashSet<>();
        for (int c = 0; c < columns.size(); c++) {
            if (plugin != null && plugin.isSpatialType(columns.get(c).typeName())) {
                out.add(c);
                continue;
            }
            int seen = 0;
            int ok = 0;
            for (List<Object> row : rows) {
                Object v = c < row.size() ? row.get(c) : null;
                if (v == null) {
                    continue;
                }
                seen++;
                if (GeometryParser.tryParse(v).isPresent()) {
                    ok++;
                }
                if (seen >= SAMPLE) {
                    break;
                }
            }
            if (seen > 0 && ok * 2 >= seen) {
                out.add(c);
            }
        }
        return new ArrayList<>(out);
    }

    private List<List<Object>> shown() {
        return serverRows != null ? serverRows : rows;
    }

    private void draw() {
        Integer c = column.getValue();
        List<GeoCanvas.Shape> shapes = new ArrayList<>();
        int failed = 0;
        int empty = 0;
        if (c != null) {
            List<List<Object>> data = shown();
            for (int r = 0; r < data.size(); r++) {
                Object v = c < data.get(r).size() ? data.get(r).get(c) : null;
                if (v == null) {
                    empty++;
                    continue;
                }
                Optional<GeometryParser.Parsed> g = GeometryParser.tryParse(v);
                if (g.isPresent()) {
                    shapes.add(new GeoCanvas.Shape(r, g.get().geometry()));
                } else {
                    failed++;
                }
            }
        }
        canvas.setShapes(shapes);
        details.clear();
        if (c == null) {
            status.setText(I18n.t("grid.geo.none"));
        } else {
            status.setText((serverRows != null ? I18n.t("grid.geo.fromServer") + " · " : "")
                    + I18n.t("grid.geo.summary", shapes.size(), failed, empty));
        }
        updateButtons();
    }

    private void picked(int row) {
        List<List<Object>> data = shown();
        if (row < 0 || row >= data.size()) {
            return;
        }
        StringBuilder sb = new StringBuilder(I18n.t("grid.geo.row", row + 1)).append('\n');
        List<Object> values = data.get(row);
        for (int i = 0; i < columns.size() && i < values.size(); i++) {
            String v = AnalysisValues.label(values.get(i));
            sb.append(columns.get(i).label()).append(" = ").append(v).append('\n');
        }
        details.setText(sb.toString().strip());
        if (serverRows == null) {
            onRowPicked.accept(row);
        }
    }

    private void updateButtons() {
        DatabasePlugin p = plugin();
        boolean spatial = false;
        if (p != null) {
            for (ColumnInfo c : columns) {
                spatial |= p.isSpatialType(c.typeName());
            }
        }
        reread.setDisable(!spatial);
        reread.setVisible(p != null);
        reread.setManaged(p != null);
        back.setVisible(serverRows != null);
        back.setManaged(serverRows != null);
        fit.setDisable(canvas.shapes().isEmpty());
    }

    /** L'SQL di «Rileggi come WKT», {@code null} se non si può. */
    public String serverSql() {
        DatabasePlugin p = plugin();
        if (p == null) {
            return null;
        }
        Set<String> spatial = new LinkedHashSet<>();
        for (ColumnInfo c : columns) {
            if (p.isSpatialType(c.typeName())) {
                spatial.add(c.label());
            }
        }
        if (spatial.isEmpty()) {
            return null;
        }
        return p.analysisLimit(p.spatialWktQuery(source.query(), columns.stream().map(ColumnInfo::label).toList(),
                spatial), ServerSource.MAX_ROWS);
    }

    private void rereadAsWkt() {
        String sql = serverSql();
        if (sql == null || !ServerSqlDialog.confirm(I18n.t("grid.geo.server"), sql)) {
            return;
        }
        status.setText(I18n.t("grid.server.running"));
        reread.setDisable(true);
        Fx.on(source.run(sql), result -> {
            serverRows = result.rows();
            draw();
        }, e -> {
            status.setText("✗ " + Fx.message(e));
            updateButtons();
        });
    }
}
