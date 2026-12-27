package deer.client.app.insight;

import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.analysis.dashboard.Tile;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.automation.AutomationTexts;
import deer.client.app.ui.A11y;
import deer.client.core.ConnectionProfile;
import deer.client.sql.SqlFlavor;
import java.util.Optional;
import java.util.UUID;
import javafx.geometry.Insets;
import javafx.scene.control.ButtonBar;
import javafx.scene.control.ButtonType;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Dialog;
import javafx.scene.control.Label;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.control.TextField;
import javafx.scene.layout.GridPane;
import javafx.scene.layout.Priority;
import javafx.util.StringConverter;

/**
 * Crea o modifica una tessera: titolo, sorgente, connessione, query (solo
 * lettura: si controlla prima di salvare), modo di mostrarla e intervallo.
 */
final class TileDialog {
    private TileDialog() {}

    /**
     * Mostra il dialogo e aspetta.
     *
     * @param tile la tessera da modificare, o {@code null} per una nuova
     * @param defaultConnection la connessione proposta per una nuova, o {@code null}
     */
    static Optional<Tile> edit(AppContext app, Tile tile, String defaultConnection, int freeRow) {
        Dialog<Tile> dialog = new Dialog<>();
        dialog.setTitle(I18n.t(tile == null ? "dash.tile.new" : "dash.tile.edit"));
        if (Fx.owner() != null) {
            dialog.initOwner(Fx.owner());
        }
        ButtonType ok = new ButtonType(I18n.t("an.save"), ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(ok, ButtonType.CANCEL);
        AnalysisStyles.apply(dialog.getDialogPane());

        TextField title = A11y.name(new TextField(tile == null ? "" : tile.title()), I18n.t("dash.tile.title"));
        ComboBox<Tile.Source> source = A11y.name(new ComboBox<>(), I18n.t("dash.tile.source"));
        source.getItems().setAll(Tile.Source.values());
        source.setValue(tile == null ? Tile.Source.SQL : tile.source());
        source.setConverter(converter(s -> I18n.t(s == Tile.Source.SQL ? "dash.source.sql" : "dash.source.growth")));
        ComboBox<ConnectionProfile> connection = A11y.name(new ComboBox<>(), I18n.t("dash.tile.connection"));
        connection.getItems().setAll(app.sqlConnections());
        connection.setConverter(converter(ConnectionProfile::name));
        String connId = tile == null ? defaultConnection : tile.connectionId();
        app.connections().all().stream().filter(p -> p.id().equals(connId)).findFirst()
                .ifPresent(connection::setValue);
        TextArea sql = A11y.name(new TextArea(tile == null ? "" : tile.sql()), I18n.t("dash.tile.sql"));
        sql.setPrefRowCount(6);
        sql.getStyleClass().add("code-area");
        sql.disableProperty().bind(source.valueProperty().isEqualTo(Tile.Source.GROWTH));
        ComboBox<Tile.Viz> viz = A11y.name(new ComboBox<>(), I18n.t("dash.tile.viz"));
        viz.getItems().setAll(Tile.Viz.values());
        viz.setValue(tile == null ? Tile.Viz.NUMBER : tile.viz());
        viz.setConverter(converter(TileDialog::vizName));
        Spinner<Integer> refresh = A11y.name(new Spinner<>(0, 86_400, tile == null ? 0 : tile.refreshSeconds()),
                I18n.t("dash.tile.refresh"));
        refresh.setEditable(true);
        Spinner<Integer> value = A11y.name(new Spinner<>(1, 100, tile == null ? 1 : tile.valueColumn() + 1),
                I18n.t("dash.tile.value"));
        Spinner<Integer> label = A11y.name(new Spinner<>(1, 100, tile == null ? 1 : tile.labelColumn() + 1),
                I18n.t("dash.tile.label"));
        value.setEditable(true);
        label.setEditable(true);
        CheckBox rate = new CheckBox(I18n.t("dash.tile.rate"));
        rate.setSelected(tile != null && tile.rate());
        TextField min = A11y.name(new TextField(tile == null ? "0" : plain(tile.min())), I18n.t("dash.tile.min"));
        TextField max = A11y.name(new TextField(tile == null ? "100" : plain(tile.max())), I18n.t("dash.tile.max"));
        ComboBox<String> unit = A11y.name(new ComboBox<>(), I18n.t("dash.tile.unit"));
        unit.getItems().setAll("", "%", "bytes", "ms", "s");
        unit.setEditable(true);
        unit.setValue(tile == null ? "" : tile.unit());
        Label problem = new Label();
        problem.getStyleClass().add("tile-error");
        problem.setWrapText(true);

        GridPane g = new GridPane();
        g.setHgap(8);
        g.setVgap(8);
        g.setPadding(new Insets(10));
        int r = 0;
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.title"), title), title);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.source"), source), source);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.connection"), connection), connection);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.sql"), sql), sql);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.viz"), viz), viz);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.refresh"), refresh), refresh);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.value"), value), value);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.label"), label), label);
        g.addRow(r++, new Label(), rate);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.min"), min), min);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.max"), max), max);
        g.addRow(r++, deer.client.app.automation.AnalysisStyles.label(I18n.t("dash.tile.unit"), unit), unit);
        g.add(problem, 0, r, 2, 1);
        GridPane.setHgrow(sql, Priority.ALWAYS);
        Label hint = new Label(I18n.t("dash.tile.hint"));
        hint.setWrapText(true);
        g.add(hint, 0, r + 1, 2, 1);
        dialog.getDialogPane().setContent(g);
        dialog.getDialogPane().setPrefWidth(640);

        dialog.getDialogPane().lookupButton(ok).addEventFilter(javafx.event.ActionEvent.ACTION, e -> {
            String p = check(app, source.getValue(), connection.getValue(), sql.getText());
            if (p != null) {
                problem.setText(p);
                e.consume();
            }
        });
        dialog.setResultConverter(b -> {
            if (b != ok) {
                return null;
            }
            int column = tile == null ? 0 : tile.column();
            int row = tile == null ? freeRow : tile.row();
            int cs = tile == null ? 1 : tile.columnSpan();
            int rs = tile == null ? 1 : tile.rowSpan();
            return new Tile(tile == null ? UUID.randomUUID().toString() : tile.id(), title.getText().strip(),
                    source.getValue(), connection.getValue() == null ? "" : connection.getValue().id(),
                    sql.getText().strip(), viz.getValue(), refresh.getValue(), column, row, cs, rs,
                    value.getValue() - 1, label.getValue() - 1, rate.isSelected(), number(min.getText(), 0),
                    number(max.getText(), 100), unit.getValue());
        });
        return dialog.showAndWait();
    }

    /** Il problema della tessera, o {@code null} se si può salvare. */
    static String check(AppContext app, Tile.Source source, ConnectionProfile connection, String sql) {
        if (connection == null) {
            return I18n.t("dash.tile.needConnection");
        }
        if (source == Tile.Source.GROWTH) {
            return null;
        }
        SqlFlavor flavor = app.plugins().byId(connection.driverId()).map(p -> p.flavor()).orElse(SqlFlavor.STANDARD);
        return ReadOnlySql.problem(sql, flavor)
                .map(p -> I18n.t("dash.tile.notReadOnly", AutomationTexts.refusal(p))).orElse(null);
    }

    static String vizName(Tile.Viz v) {
        return switch (v) {
            case NUMBER -> I18n.t("dash.viz.number");
            case GAUGE -> I18n.t("dash.viz.gauge");
            case BAR -> I18n.t("dash.viz.bar");
            case LINE -> I18n.t("dash.viz.line");
            case PIE -> I18n.t("dash.viz.pie");
            case TABLE -> I18n.t("dash.viz.table");
        };
    }

    private static double number(String s, double fallback) {
        try {
            return Double.parseDouble(s.strip().replace(',', '.'));
        } catch (NumberFormatException e) {
            return fallback;
        }
    }

    private static String plain(double v) {
        return v == Math.rint(v) ? Long.toString((long) v) : Double.toString(v);
    }

    private static <T> StringConverter<T> converter(java.util.function.Function<T, String> fn) {
        return new StringConverter<>() {
            @Override
            public String toString(T t) {
                return t == null ? "" : fn.apply(t);
            }

            @Override
            public T fromString(String s) {
                return null;
            }
        };
    }
}
