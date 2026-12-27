package deer.client.app.editor;

import deer.client.app.I18n;
import deer.client.app.grid.ChartKind;
import deer.client.app.grid.ChartModel;
import deer.client.app.grid.ChartPanel;
import deer.client.app.ui.Theme;
import deer.client.db.Aggregation;
import deer.client.db.ColumnInfo;
import java.sql.Types;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import javafx.animation.AnimationTimer;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.PieChart;
import javafx.scene.chart.XYChart;
import javafx.scene.text.Text;
import javafx.stage.Stage;

/**
 * Il pannello «Grafico» con tutte le categorie che può disegnare, in una
 * finestra sua. Aggiunte una alla volta, ogni categoria e ogni spicchio
 * costava come tutti quelli di prima, e la finestra restava ferma per secondi: qui ogni grafico, compreso il
 * disegno, deve stare sotto {@value #LIMIT_MS} ms, un limite largo apposta, e avere tutti i suoi dati.
 */
final class GraficoGrandeSmoke {
    private static final int CATEGORIES = ChartModel.MAX_CATEGORIES;
    private static final int SLICES = 100;
    private static final int LIMIT_MS = 3_000;
    /** Fotogrammi dopo il grafico in cui si aspetta il suo disegno. */
    private static final int FRAMES = 4;

    private final List<String> failures;
    private final Runnable then;
    private final ChartPanel panel = new ChartPanel();
    private final Stage window = new Stage();
    private final StringBuilder times = new StringBuilder();

    GraficoGrandeSmoke(List<String> failures, Runnable then) {
        this.failures = failures;
        this.then = then;
    }

    void run() {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < CATEGORIES; i++) {
            // Valori tutti diversi: gli spicchi più grandi sono gli ultimi.
            rows.add(List.of(String.format(Locale.ROOT, "categoria %04d", i), i + 1, CATEGORIES - i));
        }
        List<ColumnInfo> columns = List.of(new ColumnInfo("nome", "VARCHAR", Types.VARCHAR),
                new ColumnInfo("uno", "INTEGER", Types.INTEGER), new ColumnInfo("due", "INTEGER", Types.INTEGER));
        Scene scene = new Scene(panel, 700, 700);
        Theme.apply(scene, "light");
        window.setScene(scene);
        window.show();
        panel.setData(columns, rows.subList(0, 3), true);
        draw("tre barre", ChartKind.BAR, () -> {
            panel.setData(columns, rows, true);
            draw("barre", ChartKind.BAR, () -> {
                axis("barre");
                draw("linee", ChartKind.LINE, () -> {
                    axis("linee");
                    draw("aree", ChartKind.AREA, () -> {
                        axis("aree");
                        draw("torta", ChartKind.PIE, () -> {
                            pie();
                            lonePoint(columns);
                        });
                    });
                });
            });
        });
    }

    private void axis(String what) {
        XYChart<?, ?> chart = (XYChart<?, ?>) panel.chart();
        check(chart.getData().size() == 2 && chart.getData().stream().allMatch(s -> s.getData().size() == CATEGORIES),
                what + ": mancano dei valori");
        CategoryAxis x = (CategoryAxis) chart.getXAxis();
        check(x.getCategories().size() == CATEGORIES && x.getCategories().getLast().equals("categoria 0999"),
                what + ": l'asse ha " + x.getCategories().size() + " categorie");
        check(x.getChildrenUnmodifiable().stream().anyMatch(n -> n instanceof Text && n.getRotate() != 0),
                what + ": le etichette dell'asse non si girano quando non ci stanno");
    }

    private void pie() {
        List<PieChart.Data> slices = ((PieChart) panel.chart()).getData();
        check(slices.size() == SLICES, "torta: spicchi " + slices.size());
        check(slices.getFirst().getName().equals("categoria 0901"),
                "torta: non restano gli spicchi più grandi, il primo è " + slices.getFirst().getName());
        check(slices.getLast().getName().equals(I18n.t("grid.chart.others", CATEGORIES - SLICES + 1)),
                "torta: l'ultimo spicchio è " + slices.getLast().getName());
        check(slices.stream().mapToDouble(PieChart.Data::getPieValue).sum() == CATEGORIES * (CATEGORIES + 1) / 2.0,
                "torta: la somma degli spicchi non è quella dei valori");
    }

    /** «due» ha un valore solo, in mezzo a molte categorie: non ha un tratto, e il suo punto si deve vedere. */
    private void lonePoint(List<ColumnInfo> columns) {
        List<List<Object>> rows = new ArrayList<>();
        for (int i = 0; i < CATEGORIES; i++) {
            rows.add(Arrays.asList(String.format(Locale.ROOT, "categoria %04d", i), i + 1, i == 500 ? 700 : null));
        }
        panel.setData(columns, rows, true);
        draw("linee con un punto solo", ChartKind.LINE, () -> {
            alone("linee");
            draw("aree con un punto solo", ChartKind.AREA, () -> {
                alone("aree");
                System.out.println("SMOKE griglia: grafico con " + CATEGORIES + " categorie:" + times);
                window.close();
                then.run();
            });
        });
    }

    private void alone(String what) {
        List<? extends XYChart.Series<?, ?>> series = ((XYChart<?, ?>) panel.chart()).getData();
        check(series.getFirst().getData().stream().allMatch(d -> d.getNode() == null),
                what + ": un segno su ogni punto di una serie grande");
        List<? extends XYChart.Data<?, ?>> points = series.getLast().getData();
        Node symbol = points.getFirst().getNode();
        check(points.size() == 1 && symbol != null && symbol.getScene() != null
                && symbol.getBoundsInParent().getWidth() > 2 && symbol.getBoundsInParent().getMinX() > 0,
                what + ": una serie con un valore solo non si vede (" + points.size() + " punti, segno=" + symbol + ")");
    }

    /** Disegna un grafico e aspetta che sia sullo schermo: conta il lavoro subito e il fotogramma più lungo. */
    private void draw(String what, ChartKind kind, Runnable next) {
        long start = System.nanoTime();
        panel.configure(kind, "nome", List.of("uno", "due"), Aggregation.SUM);
        long built = System.nanoTime();
        new AnimationTimer() {
            private long last = built;
            private long longest;
            private int frames;

            @Override
            public void handle(long now) {
                long t = System.nanoTime();
                longest = Math.max(longest, t - last);
                last = t;
                if (++frames > FRAMES) {
                    stop();
                    long ms = (built - start + longest) / 1_000_000;
                    times.append(' ').append(what).append(' ').append(ms).append(" ms;");
                    check(ms < LIMIT_MS, what + ": la finestra resta ferma " + ms + " ms");
                    next.run();
                }
            }
        }.start();
    }

    private void check(boolean ok, String what) {
        if (!ok) {
            failures.add("grafico grande: " + what);
        }
    }
}
