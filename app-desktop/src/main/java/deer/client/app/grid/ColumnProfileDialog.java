package deer.client.app.grid;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.ui.A11y;
import deer.client.app.ui.JavaFxTexts;
import deer.client.db.AnalysisSql;
import deer.client.db.ColumnInfo;
import deer.client.db.DatabasePlugin;
import java.math.BigDecimal;
import java.text.NumberFormat;
import java.time.ZoneId;
import java.util.List;
import java.util.stream.Stream;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.collections.FXCollections;
import javafx.geometry.Insets;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Modality;

/**
 * Il profilo di una colonna: righe, {@code NULL}, valori distinti, minimo,
 * massimo, media, i dieci valori più frequenti e un istogramma. Si apre
 * calcolato sulle righe caricate ({@link ColumnProfile#local}); con una
 * {@link ServerSource}, «Profilo completo» lo calcola sull'intero risultato
 * con le query del plugin, e «Istogramma sul server» aggiunge l'istogramma:
 * ogni query si mostra prima di eseguirla.
 */
public final class ColumnProfileDialog {
    private final ColumnInfo column;
    private final ServerSource source;
    /** La query da profilare sul server, dove ogni colonna ha un nome solo suo; {@code null} senza sorgente. */
    private final String query;
    /** Il nome della colonna in {@link #query}. */
    private final String name;
    private final Dialog<Void> dialog = new Dialog<>();
    private final Label scope = new Label();
    private final GridPane stats = new GridPane();
    private final TableView<ColumnProfile.ValueCount> top = A11y.name(JavaFxTexts.placeholder(new TableView<>()),
            I18n.t("grid.profile.top"));
    private final VBox histogramBox = new VBox(4);
    private final Button full = new Button(I18n.t("grid.profile.full"));
    private final Button serverHistogram = new Button(I18n.t("grid.profile.serverHistogram"));
    private ColumnProfile profile;

    private ColumnProfileDialog(List<ColumnInfo> columns, int index, ServerSource source) {
        this.column = columns.get(index);
        this.source = source;
        List<String> labels = columns.stream().map(ColumnInfo::label).toList();
        List<String> names = AnalysisSql.uniqueNames(labels);
        this.name = names.get(index);
        this.query = source == null ? null : names.equals(labels) ? source.query()
                : source.plugin().renamedColumnsQuery(source.query(), names);
    }

    /**
     * Apre il profilo della colonna, senza bloccare la finestra.
     *
     * @param columns le colonne del risultato
     * @param index la posizione della colonna, da 0: il nome non basta se due colonne hanno lo stesso
     * @param values i valori della colonna nelle righe caricate
     * @param allLoaded vero se le righe caricate sono tutto il risultato
     * @param source da dove rileggere l'intero risultato, o {@code null}
     * @return la finestra aperta
     */
    public static ColumnProfileDialog open(List<ColumnInfo> columns, int index, List<Object> values,
            boolean allLoaded, ServerSource source) {
        ColumnProfileDialog d = new ColumnProfileDialog(columns, index, source);
        d.build();
        d.showProfile(ColumnProfile.local(values), allLoaded ? I18n.t("grid.profile.scopeAll", values.size())
                : I18n.t("grid.profile.scopeLoaded", values.size()));
        d.dialog.show();
        return d;
    }

    /** Il profilo mostrato. */
    public ColumnProfile profile() {
        return profile;
    }

    /** Il testo che dice su quali righe è calcolato. */
    public String scope() {
        return scope.getText();
    }

    /** La finestra. */
    public Dialog<Void> dialog() {
        return dialog;
    }

    private void build() {
        dialog.initOwner(Fx.owner());
        dialog.initModality(Modality.NONE);
        dialog.setResizable(true);
        String title = I18n.t("grid.profile.title", column.label());
        dialog.setTitle(title);
        dialog.setHeaderText(title + (column.typeName() == null || column.typeName().isBlank() ? ""
                : " · " + column.typeName()));
        dialog.getDialogPane().getStyleClass().addAll("grid-dialog", "column-profile");
        dialog.getDialogPane().getButtonTypes().setAll(ButtonType.CLOSE);
        stats.setHgap(16);
        stats.setVgap(4);
        scope.getStyleClass().add("muted");
        scope.setWrapText(true);
        TableColumn<ColumnProfile.ValueCount, String> value = new TableColumn<>(I18n.t("grid.profile.value"));
        value.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(AnalysisValues.label(cd.getValue().value())));
        value.setPrefWidth(220);
        TableColumn<ColumnProfile.ValueCount, Long> count = new TableColumn<>(I18n.t("grid.profile.count"));
        count.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(cd.getValue().count()));
        count.setPrefWidth(90);
        TableColumn<ColumnProfile.ValueCount, String> share = new TableColumn<>("%");
        share.setCellValueFactory(cd -> new ReadOnlyObjectWrapper<>(percent(cd.getValue().count())));
        share.setPrefWidth(70);
        top.getColumns().add(value);
        top.getColumns().add(count);
        top.getColumns().add(share);
        top.setPrefHeight(270);
        top.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY_FLEX_LAST_COLUMN);
        full.setVisible(source != null);
        full.setManaged(source != null);
        full.setOnAction(e -> runFull());
        serverHistogram.setVisible(false);
        serverHistogram.setManaged(false);
        serverHistogram.setOnAction(e -> runHistogram());
        Label topTitle = new Label(I18n.t("grid.profile.top"));
        topTitle.getStyleClass().add("grid-panel-title");
        Label histTitle = new Label(I18n.t("grid.profile.histogram"));
        histTitle.getStyleClass().add("grid-panel-title");
        VBox left = new VBox(8, stats, topTitle, top);
        VBox right = new VBox(8, histTitle, histogramBox);
        right.setPrefWidth(420);
        HBox body = new HBox(16, left, right);
        VBox content = new VBox(10, scope, body, new HBox(8, full, serverHistogram));
        content.setPadding(new Insets(4));
        dialog.getDialogPane().setContent(content);
    }

    private String percent(long n) {
        if (profile == null || profile.rows() == 0) {
            return "";
        }
        NumberFormat f = NumberFormat.getPercentInstance(I18n.locale());
        f.setMaximumFractionDigits(1);
        return f.format(n / (double) profile.rows());
    }

    private void showProfile(ColumnProfile p, String scopeText) {
        this.profile = p;
        scope.setText(scopeText);
        stats.getChildren().clear();
        NumberFormat ints = NumberFormat.getIntegerInstance(I18n.locale());
        String[][] lines = {
            {I18n.t("grid.profile.rows"), ints.format(p.rows())},
            {I18n.t("grid.profile.nulls"), ints.format(p.nulls()) + (p.rows() > 0 ? " (" + percent(p.nulls()) + ")"
                    : "")},
            {I18n.t("grid.profile.distinct"), ints.format(p.distinct())},
            {I18n.t("grid.profile.min"), p.min() == null ? "—" : AnalysisValues.label(p.min())},
            {I18n.t("grid.profile.max"), p.max() == null ? "—" : AnalysisValues.label(p.max())},
            {I18n.t("grid.profile.avg"), p.average() == null ? "—" : average(p.average())},
        };
        for (int i = 0; i < lines.length; i++) {
            Label k = new Label(lines[i][0]);
            k.getStyleClass().add("muted");
            Label v = new Label(lines[i][1]);
            v.setId("profile-" + i);
            stats.addRow(i, k, v);
        }
        top.setItems(FXCollections.observableArrayList(p.top()));
        histogramBox.getChildren().setAll(histogram(p));
    }

    private static String average(BigDecimal avg) {
        NumberFormat f = NumberFormat.getNumberInstance(I18n.locale());
        f.setMaximumFractionDigits(4);
        return f.format(avg);
    }

    private javafx.scene.Node histogram(ColumnProfile p) {
        if (p.histogram().isEmpty()) {
            Label none = new Label(I18n.t("grid.profile.noHistogram"));
            none.setWrapText(true);
            none.getStyleClass().add("muted");
            return none;
        }
        CategoryAxis x = new CategoryAxis();
        NumberAxis y = new NumberAxis();
        BarChart<String, Number> chart = new BarChart<>(x, y);
        chart.setAnimated(false);
        chart.setLegendVisible(false);
        chart.setCategoryGap(1);
        chart.setBarGap(0);
        chart.setPrefSize(420, 300);
        XYChart.Series<String, Number> s = new XYChart.Series<>();
        ZoneId zone = p.temporal() ? AnalysisValues.zone(Stream.of(p.min())) : null;
        for (ColumnProfile.Bin b : p.histogram()) {
            s.getData().add(new XYChart.Data<>(binLabel(b, zone), b.count()));
        }
        chart.getData().add(s);
        A11y.name(chart, I18n.t("grid.profile.histogram"));
        return chart;
    }

    private static String binLabel(ColumnProfile.Bin b, ZoneId zone) {
        if (zone != null) {
            return AnalysisValues.formatMillis(b.from(), zone);
        }
        NumberFormat f = NumberFormat.getNumberInstance(I18n.locale());
        f.setMaximumFractionDigits(Math.abs(b.to() - b.from()) >= 10 ? 0 : 2);
        return f.format(b.from()) + "–" + f.format(b.to());
    }

    // ---------------------------------------------------------------- server

    private boolean numericType() {
        return GridValues.isNumericType(column.jdbcType());
    }

    /** L'SQL di «Profilo completo»: il profilo e i valori più frequenti. */
    public String fullSql() {
        DatabasePlugin p = source.plugin();
        return p.columnProfileQuery(query, name, numericType()) + ";\n\n"
                + p.topValuesQuery(query, name, ColumnProfile.TOP) + ";";
    }

    private void runFull() {
        DatabasePlugin p = source.plugin();
        if (!ServerSqlDialog.confirm(I18n.t("grid.profile.full"), fullSql())) {
            return;
        }
        full.setDisable(true);
        scope.setText(I18n.t("grid.server.running"));
        String statsSql = p.columnProfileQuery(query, name, numericType());
        String topSql = p.topValuesQuery(query, name, ColumnProfile.TOP);
        Fx.on(source.run(statsSql).thenCompose(stats -> source.run(topSql).thenApply(t -> List.of(stats, t))),
                both -> {
                    ColumnProfile server = ColumnProfile.fromServer(both.get(0).rows().getFirst(), both.get(1).rows(),
                            null);
                    showProfile(server, I18n.t("grid.profile.scopeServer"));
                    full.setDisable(false);
                    boolean numbers = server.numeric() && AnalysisValues.number(server.min()) != null
                            && AnalysisValues.number(server.max()) != null;
                    serverHistogram.setVisible(numbers);
                    serverHistogram.setManaged(numbers);
                }, e -> {
                    scope.setText("✗ " + Fx.message(e));
                    full.setDisable(false);
                });
    }

    /** L'SQL dell'istogramma sul server, con minimo e massimo del profilo completo; {@code null} se non si può. */
    public String histogramSql() {
        if (profile == null || source == null) {
            return null;
        }
        Double min = AnalysisValues.number(profile.min());
        Double max = AnalysisValues.number(profile.max());
        if (min == null || max == null) {
            return null;
        }
        double width = ColumnProfile.serverWidth(min, max);
        return source.plugin().histogramQuery(query, name, min, width > 0 ? width : 1);
    }

    private void runHistogram() {
        String sql = histogramSql();
        if (sql == null || !ServerSqlDialog.confirm(I18n.t("grid.profile.serverHistogram"), sql)) {
            return;
        }
        ColumnProfile base = profile;
        serverHistogram.setDisable(true);
        Fx.on(source.run(sql), r -> {
            ColumnProfile withBins = new ColumnProfile(base.rows(), base.nulls(), base.distinct(), base.min(),
                    base.max(), base.average(), base.top(), ColumnProfile.serverBins(r.rows(), base.min(),
                    base.max()), false);
            showProfile(withBins, I18n.t("grid.profile.scopeServer"));
            serverHistogram.setDisable(false);
        }, e -> {
            scope.setText("✗ " + Fx.message(e));
            serverHistogram.setDisable(false);
        });
    }

    /** Esegue «Profilo completo», come il pulsante. */
    public void runFullProfile() {
        runFull();
    }

    /** Esegue «Istogramma sul server», come il pulsante. */
    public void runServerHistogram() {
        runHistogram();
    }
}
