package deer.client.app;

import deer.client.app.editor.ResultsView;
import deer.client.app.editor.SqlEditorTab;
import deer.client.app.grid.AnalysisPanels;
import deer.client.app.grid.ChartKind;
import deer.client.app.grid.ColumnProfileDialog;
import deer.client.app.grid.ConditionalFormat;
import deer.client.app.grid.GroupingPanel;
import deer.client.app.grid.ServerSqlDialog;
import deer.client.app.widgets.GeoCanvas;
import deer.client.app.widgets.HtmlPreview;
import deer.client.app.widgets.JsonDocument;
import deer.client.app.widgets.JsonTreeView;
import deer.client.app.widgets.ValueMode;
import deer.client.app.widgets.ValueViewer;
import deer.client.core.ConnectionProfile;
import deer.client.db.Aggregation;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BooleanSupplier;
import javafx.animation.PauseTransition;
import javafx.application.Platform;
import javafx.event.Event;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.LineChart;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonType;
import javafx.scene.control.DialogPane;
import javafx.scene.control.Label;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.control.TextField;
import javafx.scene.control.ToggleButton;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * Il modo «vista» di {@link UiSmoke}: sul database SQLite di prova apre un
 * risultato e prova ogni pannello nuovo della griglia. Grafico (barre, serie
 * temporale, aggregazione sul server, PNG), pivot (e CSV), mappa delle
 * geometrie (clic su una forma), profilo di una colonna (locale e completo
 * sul server), formattazione condizionale, tipo e tabella d'origine
 * nell'intestazione, percentuale del totale nel raggruppamento, albero JSON
 * con modifica, anteprima HTML come testo, raggruppamento e profilo con due
 * colonne omonime. L'SQL che andrebbe al server si accetta da
 * solo e si controlla.
 */
final class VistaSmoke {
    private static final String SQL = "SELECT c.nome, c.citta, o.importo, o.creato,\n"
            + "  'POINT(' || o.id || ' ' || o.importo || ')' AS geom,\n"
            + "  '{\"id\":' || o.id || ',\"tag\":[\"a\",\"b\"]}' AS doc,\n"
            + "  '<p>Ordine <b>' || o.id || '</b><script>alert(1)</script><img src=\"http://example.invalid/x.png\" "
            + "alt=\"logo\"></p>' AS pagina,\n"
            // LINESTRING (0 0,1 1,2 0,3 1): 73 byte, più dei 64 dell'anteprima.
            + "  x'010200000004000000" + "0000000000000000" + "0000000000000000" + "000000000000F03F"
            + "000000000000F03F" + "0000000000000040" + "0000000000000000" + "0000000000000840"
            + "000000000000F03F" + "' AS wkb,\n"
            + "  -o.importo AS perdita\n"
            + "FROM ordini o JOIN clienti c ON c.id = o.cliente_id ORDER BY o.id";

    private final Stage stage;
    private final AppContext app;
    private final MainWindow window;
    private final ConnectionProfile profile;
    private final String base;
    private final List<String> failures = new ArrayList<>();
    private final List<String> serverSql = new ArrayList<>();
    private ResultsView view;
    private ColumnProfileDialog profileDialog;

    VistaSmoke(Stage stage, AppContext app, MainWindow window, ConnectionProfile profile, String png) {
        this.stage = stage;
        this.app = app;
        this.window = window;
        this.profile = profile;
        this.base = png.endsWith(".png") ? png.substring(0, png.length() - 4) : png;
    }

    void run() {
        ServerSqlDialog.setConfirmer((title, sql) -> {
            serverSql.add(sql);
            return true;
        });
        window.openEditor(profile, SQL, true);
        waitFor(() -> {
            ResultsView v = results();
            return v != null && v.rowCount() > 0;
        }, 20, this::chart, "risultato della query");
    }

    private ResultsView results() {
        List<SqlEditorTab> tabs = new ArrayList<>();
        for (Node n : stage.getScene().getRoot().lookupAll(".tab-pane")) {
            for (var t : ((javafx.scene.control.TabPane) n).getTabs()) {
                if (t instanceof SqlEditorTab e) {
                    tabs.add(e);
                }
            }
        }
        return tabs.isEmpty() ? null : UiSmoke.findNode(tabs.getLast().getContent(), ResultsView.class);
    }

    private int column(String label) {
        for (int i = 0; i < view.columns().size(); i++) {
            if (view.columns().get(i).label().equals(label)) {
                return i;
            }
        }
        return -1;
    }

    // --------------------------------------------------------------- grafico

    private void chart() {
        view = results();
        System.out.println("SMOKE vista: righe caricate=" + view.rowCount() + " sorgente sul server="
                + (view.serverSource() != null));
        if (view.serverSource() == null) {
            failures.add("la griglia non ha la sorgente sul server");
        }
        AnalysisPanels panels = view.analysisPanels();
        panels.setOpen(AnalysisPanels.Kind.CHART, true);
        var chart = panels.chart();
        chart.configure(ChartKind.BAR, "nome", List.of("importo"), Aggregation.SUM);
        check(chart.chart() instanceof BarChart<?, ?> b && ((BarChart<?, ?>) b).getData().getFirst().getData().size() == 3,
                "grafico a barre con 3 clienti");
        Path png = Path.of(base + "-vista-grafico.png");
        var saved = chart.exportPng(png);
        chart.configure(ChartKind.TIME_SERIES, "creato", List.of("importo"), Aggregation.AVG);
        check(chart.chart() instanceof LineChart<?, ?>, "serie temporale");
        System.out.println("SMOKE grafico: " + chart.status());
        snapshot("grafico");
        chart.configure(ChartKind.PIE, "nome", List.of("perdita"), Aggregation.SUM);
        check(chart.status().endsWith(I18n.t("grid.chart.negative", 3)), "la torta non dice che cosa manca: "
                + chart.status());
        chart.configure(ChartKind.PIE, "nome", List.of("importo"), Aggregation.SUM);
        chart.runServerAggregation();
        waitFor(() -> saved.isDone() && chart.status().equals(I18n.t("grid.chart.scopeServer", 3)), 10, () -> {
            check(!saved.isCompletedExceptionally() && png.toFile().length() > 1000, "PNG del grafico");
            String sql = serverSql.isEmpty() ? "" : serverSql.getLast();
            System.out.println("SMOKE grafico sul server: " + chart.status() + " · SQL: " + sql.replace('\n', ' '));
            check(sql.contains("GROUP BY \"nome\"") && sql.contains("SUM(\"importo\")"), "SQL dell'aggregazione");
            snapshot("grafico-server");
            pivot();
        }, "aggregazione sul server");
    }

    // ----------------------------------------------------------------- pivot

    private void pivot() {
        AnalysisPanels panels = view.analysisPanels();
        panels.setOpen(AnalysisPanels.Kind.CHART, false);
        panels.setOpen(AnalysisPanels.Kind.PIVOT, true);
        var pivot = panels.pivot();
        pivot.configure(List.of("nome"), List.of("citta"), "importo", Aggregation.SUM);
        check(pivot.pivot() != null && pivot.pivot().rowKeys().size() == 3 && pivot.pivot().columnKeys().size() == 3,
                "pivot 3 × 3");
        Path csv = Path.of(base + "-vista-pivot.csv");
        snapshot("pivot");
        var saved = pivot.writeCsv(csv);
        waitFor(saved::isDone, 10, () -> pivotSaved(csv), "CSV della pivot");
    }

    private void pivotSaved(Path csv) {
        try {
            List<String> lines = Files.readAllLines(csv);
            System.out.println("SMOKE pivot: " + lines.getFirst() + " | righe CSV=" + lines.size());
            check(lines.size() == 5 && lines.getFirst().startsWith("nome,"), "CSV della pivot");
        } catch (Exception e) {
            failures.add("CSV della pivot: " + e);
        }
        view.analysisPanels().setOpen(AnalysisPanels.Kind.PIVOT, false);
        map();
    }

    // ------------------------------------------------------------------ mappa

    private void map() {
        AnalysisPanels panels = view.analysisPanels();
        panels.setOpen(AnalysisPanels.Kind.MAP, true);
        var map = panels.map();
        GeoCanvas canvas = map.canvas();
        check(map.selectColumn("wkb") && canvas.shapes().size() == view.rowCount()
                && canvas.shapes().getFirst().geometry().coordinateCount() == 4, "WKB binario di 73 byte");
        System.out.println("SMOKE mappa da WKB binario: " + map.status());
        check(map.selectColumn("geom"), "colonna geom riconosciuta");
        check(canvas.shapes().size() == view.rowCount(), "una forma per riga (" + canvas.shapes().size() + ")");
        later(0.5, () -> {
            canvas.fit();
            var first = (deer.client.app.widgets.Geometry.Point) canvas.shapes().get(10).geometry();
            double[] local = canvas.toScreen(first.coord().x(), first.coord().y());
            Node surface = canvas.getChildrenUnmodifiable().getFirst();
            // Gli eventi costruiti a mano portano coordinate della scena: la tela le riporta alle sue.
            javafx.geometry.Point2D scene = surface.localToScene(local[0], local[1]);
            double[] at = {scene.getX(), scene.getY()};
            Event.fireEvent(surface, new MouseEvent(MouseEvent.MOUSE_PRESSED, at[0], at[1], 0, 0, MouseButton.PRIMARY,
                    1, false, false, false, false, true, false, false, false, false, false, null));
            Event.fireEvent(surface, new MouseEvent(MouseEvent.MOUSE_CLICKED, at[0], at[1], 0, 0, MouseButton.PRIMARY,
                    1, false, false, false, false, false, false, false, false, false, false, null));
            System.out.println("SMOKE mappa: " + map.status() + " | scelta: " + map.details().replace('\n', ' '));
            check(canvas.selectedRow() == 10 && map.details().contains("geom = POINT(11 "), "clic su una forma");
            @SuppressWarnings("unchecked")
            TableView<List<Object>> grid = (TableView<List<Object>>) view.lookup(".table-view");
            check(grid != null && grid.getSelectionModel().getSelectedIndex() == canvas.selectedRow(),
                    "la riga scelta sulla mappa è selezionata nella griglia");
            snapshot("mappa");
            drag(canvas, () -> {
                panels.setOpen(AnalysisPanels.Kind.MAP, false);
                profile();
            });
        });
    }

    private static void mouse(Node surface, javafx.event.EventType<MouseEvent> type, double x, double y) {
        javafx.geometry.Point2D scene = surface.localToScene(x, y);
        Event.fireEvent(surface, new MouseEvent(type, scene.getX(), scene.getY(), 0, 0, MouseButton.PRIMARY, 1, false,
                false, false, false, type != MouseEvent.MOUSE_CLICKED, false, false, false, false, false, null));
    }

    /** 5.000 punti e 20 movimenti nello stesso giro di JavaFX: un solo ridisegno, al fotogramma dopo. */
    private void drag(GeoCanvas canvas, Runnable then) {
        List<GeoCanvas.Shape> before = canvas.shapes();
        List<GeoCanvas.Shape> points = new ArrayList<>();
        for (int i = 0; i < 5000; i++) {
            points.add(new GeoCanvas.Shape(i, new deer.client.app.widgets.Geometry.Point(
                    new deer.client.app.widgets.Geometry.Coord(i % 100, i / 100))));
        }
        canvas.setShapes(points);
        later(0.4, () -> {
            Node surface = canvas.getChildrenUnmodifiable().getFirst();
            double[] from = canvas.toScreen(50, 25);
            long start = canvas.redraws();
            mouse(surface, MouseEvent.MOUSE_PRESSED, from[0], from[1]);
            for (int i = 1; i <= 20; i++) {
                mouse(surface, MouseEvent.MOUSE_DRAGGED, from[0] + 3 * i, from[1] - 2 * i);
            }
            long during = canvas.redraws() - start;
            double[] to = canvas.toScreen(50, 25);
            check(Math.abs(to[0] - from[0] - 60) < 1e-6 && Math.abs(to[1] - from[1] + 40) < 1e-6,
                    "lo spostamento non è la somma dei movimenti");
            later(0.4, () -> {
                long after = canvas.redraws() - start;
                System.out.println("SMOKE mappa trascinata: ridisegni durante i movimenti=" + during
                        + " in tutto=" + after);
                check(during == 0 && after == 1, "ridisegni del trascinamento: " + during + " e " + after);
                mouse(surface, MouseEvent.MOUSE_RELEASED, to[0], to[1]);
                mouse(surface, MouseEvent.MOUSE_PRESSED, to[0], to[1]);
                mouse(surface, MouseEvent.MOUSE_CLICKED, to[0], to[1]);
                check(canvas.selectedRow() == 2550, "clic sul punto spostato: riga " + canvas.selectedRow());
                long clicked = canvas.redraws();
                later(0.4, () -> {
                    check(canvas.redraws() == clicked, "la mappa si ridisegna a riposo");
                    canvas.setShapes(before);
                    then.run();
                });
            });
        });
    }

    // --------------------------------------------------------------- profilo

    private void profile() {
        profileDialog = view.openColumnProfile(column("importo"));
        check(profileDialog != null && profileDialog.profile().rows() == view.rowCount()
                && profileDialog.profile().histogram().size() == 10, "profilo locale");
        later(0.5, () -> {
            snapshotWindow(profileDialog.dialog().getDialogPane().getScene(), "profilo");
            profileDialog.runFullProfile();
            waitFor(() -> profileDialog.profile().rows() == 1000, 10, () -> {
                var p = profileDialog.profile();
                System.out.println("SMOKE profilo sul server: righe=" + p.rows() + " distinti=" + p.distinct()
                        + " min=" + p.min() + " max=" + p.max() + " media=" + p.average());
                check(p.distinct() == 1000 && p.nulls() == 0, "profilo completo");
                profileDialog.runServerHistogram();
                waitFor(() -> profileDialog.profile().histogram().stream().mapToLong(b -> b.count()).sum() == 1000, 10,
                        () -> {
                            System.out.println("SMOKE istogramma sul server: classi="
                                    + profileDialog.profile().histogram().size());
                            snapshotWindow(profileDialog.dialog().getDialogPane().getScene(), "profilo-server");
                            profileDialog.dialog().close();
                            formats();
                        }, "istogramma sul server");
            }, "profilo completo");
        });
    }

    // ------------------------------------------------ formattazione e intestazioni

    private void formats() {
        view.setConditionalFormats(List.of(ConditionalFormat.of("importo", ConditionalFormat.Kind.DATA_BAR),
                ConditionalFormat.of("importo", ConditionalFormat.Kind.ICONS)));
        view.setHeaderTypesVisible(true);
        later(0.5, () -> {
            long bars = view.lookupAll(".table-cell").stream().filter(n -> n.getStyle().contains("linear-gradient"))
                    .count();
            long icons = view.lookupAll(".cell-format-icon").size();
            System.out.println("SMOKE formattazione: celle con barra=" + bars + " icone=" + icons);
            check(bars > 0 && icons > 0, "barre e icone nella griglia");
            // Il tipo sta sotto il nome, in un'etichetta sua.
            boolean typeShown = view.lookupAll(".column-header-type").stream().anyMatch(n -> n instanceof Label t
                    && t.isVisible() && t.getText() != null && !t.getText().isBlank()
                    && t.getParent().getChildrenUnmodifiable().getFirst() instanceof Label name
                    && "importo".equals(name.getText()));
            check(typeShown, "tipo nell'intestazione");
            String source = view.columns().getFirst().sourceTable();
            System.out.println("SMOKE intestazione: tabella d'origine di nome=" + source);
            check(source.endsWith("clienti"), "tabella d'origine nel suggerimento");
            snapshot("formattazione");
            grouping();
        });
    }

    private void grouping() {
        // «Raggruppa» sta nel menu «Vista» e nel cassetto a destra della griglia.
        view.showPanel(deer.client.app.editor.ResultsView.Panel.GROUP, true);
        GroupingPanel panel = UiSmoke.findNode(view, GroupingPanel.class);
        if (panel == null) {
            failures.add("pannello Raggruppa non aperto");
            value();
            return;
        }
        panel.setGroupColumns(List.of("nome"));
        panel.setPercentShown(true);
        later(0.3, () -> {
            @SuppressWarnings("unchecked")
            TableView<Object> t = (TableView<Object>) panel.lookup(".table-view");
            List<String> titles = t.getColumns().stream().map(TableColumn::getText).toList();
            System.out.println("SMOKE raggruppa: colonne=" + titles);
            check(titles.contains(I18n.t("grid.group.percentRows")), "percentuale del totale");
            snapshot("raggruppa");
            view.showPanel(deer.client.app.editor.ResultsView.Panel.GROUP, false);
            value();
        });
    }

    // ------------------------------------------------------- valore: JSON e HTML

    @SuppressWarnings("unchecked")
    private void value() {
        TableView<List<Object>> grid = (TableView<List<Object>>) view.lookup(".table-view");
        view.lookupAll(".toggle-button").stream().map(t -> (ToggleButton) t)
                .filter(t -> I18n.t("results.valuePanel").equals(t.getText()) && !t.isSelected())
                .forEach(ToggleButton::fire);
        TableColumn<List<Object>, ?> doc = grid.getColumns().stream()
                .filter(c -> Integer.valueOf(column("doc")).equals(c.getUserData())).findFirst().orElseThrow();
        grid.getSelectionModel().clearAndSelect(0, doc);
        ValueViewer viewer = UiSmoke.findNode(view, ValueViewer.class);
        viewer.setMode(ValueMode.TREE);
        boolean selected = viewer.jsonTree().select(List.of("tag", 1));
        String path = viewer.jsonTree().selectedPath().map(JsonDocument::pathText).orElse("");
        System.out.println("SMOKE albero JSON: percorso=" + path);
        check(selected && path.equals("$.tag[1]"), "percorso nell'albero JSON");
        snapshot("albero-json");
        jsonEditing();
        TableColumn<List<Object>, ?> page = grid.getColumns().stream()
                .filter(c -> Integer.valueOf(column("pagina")).equals(c.getUserData())).findFirst().orElseThrow();
        grid.getSelectionModel().clearAndSelect(0, page);
        viewer.setMode(ValueMode.HTML);
        HtmlPreview html = viewer.htmlPreview();
        String shown = html == null ? "" : html.text();
        System.out.println("SMOKE HTML: testo=" + shown.replace('\n', ' ') + " pezzi="
                + (html == null ? 0 : html.runs().size()));
        check(html != null && html.runs().contains(new HtmlPreview.Run("1", true, false, false, 0)),
                "grassetto nell'anteprima HTML");
        check(shown.equals("Ordine 1[logo]") && !shown.contains("alert") && !shown.contains("example.invalid"),
                "HTML ripulito");
        later(1.0, () -> {
            snapshot("anteprima-html");
            // showAndWait non si apre dentro un'animazione.
            Platform.runLater(() -> {
                jsonDialog();
                sameNames();
            });
        });
    }

    // ------------------------------------------------ due colonne omonime

    /** Raggruppamento e profilo completo sulla prima e sulla seconda di due colonne {@code id}. */
    private void sameNames() {
        window.openEditor(profile, "SELECT o.id, c.id FROM ordini o JOIN clienti c ON c.id = o.cliente_id ORDER BY o.id",
                true);
        waitFor(() -> {
            ResultsView v = results();
            return v != null && v != view && v.rowCount() > 0;
        }, 20, () -> {
            view = results();
            int loaded = view.rowCount();
            view.groupBy(0);
            GroupingPanel panel = UiSmoke.findNode(view, GroupingPanel.class);
            int first = panel.groups().size();
            view.groupBy(1);
            int second = panel.groups().size();
            System.out.println("SMOKE colonne omonime: righe=" + loaded + " gruppi=" + first + " e " + second);
            check(first == loaded && second == 3, "raggruppamento sulla colonna omonima scelta");
            snapshot("omonime");
            sameNameProfile(0, 1000, () -> sameNameProfile(1, 3, this::end));
        }, "risultato con due colonne omonime");
    }

    private void sameNameProfile(int index, long distinct, Runnable then) {
        profileDialog = view.openColumnProfile(index);
        profileDialog.runFullProfile();
        waitFor(() -> profileDialog.profile().rows() == 1000, 10, () -> {
            var p = profileDialog.profile();
            System.out.println("SMOKE profilo della colonna omonima " + (index + 1) + ": distinti=" + p.distinct()
                    + " min=" + p.min() + " max=" + p.max() + " · SQL: " + serverSql.getLast().replace('\n', ' '));
            check(p.distinct() == distinct && p.top().size() == Math.min(distinct, 10),
                    "profilo completo della colonna omonima scelta");
            profileDialog.dialog().close();
            then.run();
        }, "profilo completo della colonna omonima");
    }

    /** L'albero JSON modificabile, su un pannello a parte: modifica, aggiunta, rimozione e scrittura. */
    private void jsonEditing() {
        ValueViewer editor = new ValueViewer(app.fileWork());
        List<String> written = new ArrayList<>();
        editor.setOnCommit(written::add);
        Stage s = new Stage();
        s.initOwner(stage);
        s.setScene(new Scene(editor, 500, 400));
        s.show();
        editor.show("doc", "text", "{\"id\":1,\"tag\":[\"a\",\"b\"]}");
        editor.setMode(ValueMode.TREE);
        editor.setEditable(true);
        var tree = editor.jsonTree();
        boolean ok = tree.setValue(List.of("id"), "42") && tree.addKey(List.of(), "nuova", "true")
                && tree.remove(List.of("tag", 0)) && tree.addItem(List.of("tag"), "c");
        boolean duplicate = !tree.addKey(List.of(), "id", "1");
        tree.commit();
        String json = written.isEmpty() ? "" : written.getLast();
        System.out.println("SMOKE albero JSON modificato: " + json + " | errore mostrato: " + tree.problem());
        check(ok && duplicate && json.equals("{\"id\":42,\"tag\":[\"b\",\"c\"],\"nuova\":true}"),
                "modifica dell'albero JSON");
        editor.show("doc", "text", "{\"a\":1,}");
        editor.setMode(ValueMode.TREE);
        System.out.println("SMOKE JSON non valido: " + editor.jsonTree().problem());
        check(!editor.jsonTree().problem().isEmpty(), "errore di validazione JSON mostrato");
        s.close();
    }

    /** «Modifica valore» confermata senza toccare niente non cambia né i tipi né i caratteri. */
    private void jsonDialog() {
        String json = "{\"cliente\":\"12345\",\"inviato\":\"false\",\"tipo\":\"null\",\"vuoto\":\"\","
                + "\"riga\":\"a\\nb\\rc\\td\",\"ordine\":\"[1,2]\",\"prezzo\":1.50}";
        JsonTreeView tree = new JsonTreeView();
        List<String> written = new ArrayList<>();
        tree.setOnCommit(written::add);
        tree.setEditable(true);
        tree.show(json);
        Stage s = new Stage();
        s.initOwner(stage);
        s.setScene(new Scene(tree, 500, 400));
        s.show();
        for (String key : List.of("cliente", "inviato", "tipo", "vuoto", "riga", "ordine", "prezzo")) {
            editInDialog(tree, key, null);
        }
        check(!tree.isDirty(), "confermare senza modifiche non cambia il documento");
        editInDialog(tree, "riga", "\"a\\nb\\rc\\tz\"");
        tree.commit();
        System.out.println("SMOKE finestra «Modifica valore»: " + written);
        check(written.equals(List.of(json.replace("\\td", "\\tz"))), "modifica dalla finestra: " + written);
        s.close();
    }

    /** Apre la finestra sul nodo, scrive {@code text} se non è {@code null} e preme OK. */
    private void editInDialog(JsonTreeView tree, String key, String text) {
        tree.select(List.of(key));
        Button edit = tree.lookupAll(".button").stream().map(n -> (Button) n)
                .filter(b -> I18n.t("widgets.json.edit").equals(b.getText())).findFirst().orElseThrow();
        Platform.runLater(() -> {
            DialogPane pane = Window.getWindows().stream().filter(Window::isShowing)
                    .map(w -> w.getScene().getRoot()).filter(DialogPane.class::isInstance)
                    .map(DialogPane.class::cast).findFirst().orElseThrow();
            TextField field = (TextField) pane.lookup(".text-field");
            if (text != null) {
                field.setText(text);
            }
            if (key.equals("riga")) {
                snapshotWindow(pane.getScene(), "modifica-valore");
            }
            ((Button) pane.lookupButton(ButtonType.OK)).fire();
        });
        edit.fire();
    }

    // ----------------------------------------------------------------- fine

    private void end() {
        ServerSqlDialog.setConfirmer(null);
        System.out.println("SMOKE vista: SQL mandato al server=" + serverSql.size());
        System.out.println("SMOKE vista: problemi=" + failures);
        UiSmoke.finishSmoke(app, window, failures.isEmpty());
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add(what);
        }
    }

    private void snapshot(String name) {
        UiSmoke.snapshot(stage, base + "-vista-" + name + ".png");
    }

    private void snapshotWindow(Scene scene, String name) {
        if (scene != null) {
            UiSmoke.snapshot(scene, base + "-vista-" + name + ".png");
        }
    }

    private static void later(double seconds, Runnable r) {
        PauseTransition p = new PauseTransition(Duration.seconds(seconds));
        p.setOnFinished(e -> r.run());
        p.play();
    }

    private void waitFor(BooleanSupplier condition, double seconds, Runnable then, String what) {
        poll(condition, (int) (seconds / 0.25), then, what);
    }

    private void poll(BooleanSupplier condition, int left, Runnable then, String what) {
        later(0.25, () -> {
            boolean ok;
            try {
                ok = condition.getAsBoolean();
            } catch (RuntimeException e) {
                ok = false;
            }
            if (ok) {
                then.run();
            } else if (left <= 0) {
                failures.add("tempo scaduto: " + what);
                end();
            } else {
                poll(condition, left - 1, then, what);
            }
        });
    }
}
