package deer.client.app.editor;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.sqleditor.TimingStats;
import deer.client.app.ui.A11y;
import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.DryRun;
import deer.client.engine.ExecutionOptions;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CompletableFuture;
import javafx.geometry.Insets;
import javafx.scene.Scene;
import javafx.scene.chart.BarChart;
import javafx.scene.chart.CategoryAxis;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.ProgressBar;
import javafx.scene.control.Spinner;
import javafx.scene.control.TextArea;
import javafx.scene.layout.HBox;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;

/**
 * «Esegui N volte»: esegue l'istruzione N volte di fila sulla sessione
 * dell'editor e mostra minimo, mediana, 95° percentile e massimo, con un
 * piccolo istogramma dei tempi. Il tempo è quello misurato dal motore per
 * l'istruzione, senza l'attesa in coda. In modalità prova ogni giro è una
 * prova senza salvare, annullata alla fine.
 */
public final class RepeatDialog {
    /** Barre dell'istogramma. */
    static final int BINS = 10;

    private final Stage stage = new Stage();
    private final Spinner<Integer> times = new Spinner<>(1, 10_000, 10);
    private final Button start = new Button(I18n.t("exec.repeat.start"));
    private final Button stop = new Button(I18n.t("exec.repeat.stop"));
    private final ProgressBar progress = new ProgressBar(0);
    private final Label state = new Label();
    private final Label stats = new Label();
    private final BarChart<String, Number> chart;
    private final DatabaseSession session;
    private final String sql;
    private final ExecutionOptions options;
    private final boolean dryRun;
    private volatile boolean stopped;
    private TimingStats last;

    private RepeatDialog(DatabaseSession session, String sql, ExecutionOptions options, boolean dryRun) {
        this.session = session;
        this.sql = sql;
        this.options = options;
        this.dryRun = dryRun;
        CategoryAxis x = new CategoryAxis();
        x.setLabel(I18n.t("exec.repeat.axisTime"));
        NumberAxis y = new NumberAxis();
        y.setLabel(I18n.t("exec.repeat.axisCount"));
        y.setMinorTickVisible(false);
        chart = new BarChart<>(x, y);
        chart.setLegendVisible(false);
        chart.setAnimated(false);
        chart.setPrefHeight(220);
        A11y.name(chart, I18n.t("exec.repeat.histogram"));
        times.setEditable(true);
        A11y.name(times, I18n.t("exec.repeat.times"));
        TextArea text = A11y.name(new TextArea(sql), I18n.t("exec.dialog.sql"));
        text.setEditable(false);
        text.setWrapText(true);
        text.setPrefRowCount(3);
        stats.getStyleClass().add("repeat-stats");
        progress.setMaxWidth(Double.MAX_VALUE);
        stop.setDisable(true);
        start.setDefaultButton(true);
        start.setOnAction(e -> run());
        stop.setOnAction(e -> {
            stopped = true;
            session.cancel();
        });
        Label mode = new Label(dryRun ? I18n.t("exec.repeat.dryRun") : I18n.t("exec.repeat.readOnly"));
        mode.setWrapText(true);
        HBox controls = new HBox(8, new Label(I18n.t("exec.repeat.times")), times, start, stop);
        VBox box = new VBox(10, text, mode, controls, progress, state, stats, chart);
        box.setPadding(new Insets(14));
        box.getStyleClass().add("repeat-dialog");
        ExecutionStyles.apply(box);
        Scene scene = new Scene(box, 640, 560);
        ExecutionStyles.style(scene);
        stage.setScene(scene);
        stage.setTitle(I18n.t("exec.repeat.title"));
        if (Fx.mainWindow() != null) {
            stage.initOwner(Fx.mainWindow());
        }
        stage.setOnHidden(e -> stopped = true);
    }

    /**
     * Apre la finestra. Chi chiama ha già controllato che l'istruzione si possa ripetere.
     *
     * @param session la sessione dell'editor
     * @param sql l'istruzione, con variabili e parametri sostituiti
     * @param options le opzioni dell'editor
     * @param dryRun vero se ogni giro va annullato
     * @return la finestra, già aperta
     */
    static RepeatDialog show(DatabaseSession session, String sql, ExecutionOptions options, boolean dryRun) {
        RepeatDialog d = new RepeatDialog(session, sql, options, dryRun);
        d.stage.show();
        return d;
    }

    /** Fa partire le esecuzioni, con il numero scelto. */
    public void run() {
        int n = times.getValue() == null ? 10 : times.getValue();
        stopped = false;
        start.setDisable(true);
        stop.setDisable(false);
        progress.setProgress(0);
        List<Double> samples = new ArrayList<>();
        step(n, samples);
    }

    private void step(int n, List<Double> samples) {
        if (stopped || samples.size() >= n) {
            finish(samples);
            return;
        }
        CompletableFuture<Double> one = dryRun
                ? DryRun.run(session, List.of(sql)).thenApply(o -> o.elapsed().toNanos() / 1_000_000.0)
                : session.execute(sql, options).thenApply(RepeatDialog::millis);
        Fx.on(one, ms -> {
            samples.add(ms);
            progress.setProgress(samples.size() / (double) n);
            state.setText(I18n.t("exec.repeat.progress", samples.size(), n));
            step(n, samples);
        }, e -> {
            state.setText(I18n.t("exec.repeat.failed", samples.size() + 1, Fx.message(e)));
            finish(samples);
        });
    }

    private static double millis(ExecutionResult r) {
        return r.elapsed().toNanos() / 1_000_000.0;
    }

    private void finish(List<Double> samples) {
        start.setDisable(false);
        stop.setDisable(true);
        if (samples.isEmpty()) {
            return;
        }
        TimingStats s = TimingStats.of(samples, BINS);
        last = s;
        stats.setText(I18n.t("exec.repeat.stats", samples.size(), fmt(s.min()), fmt(s.median()), fmt(s.p95()),
                fmt(s.max()), fmt(s.mean())));
        XYChart.Series<String, Number> series = new XYChart.Series<>();
        for (TimingStats.Bin b : s.bins()) {
            series.getData().add(new XYChart.Data<>(fmt(b.from()) + "–" + fmt(b.to()), b.count()));
        }
        chart.getData().setAll(List.of(series));
        if (!stopped) {
            state.setText(I18n.t("exec.repeat.done", samples.size()));
        }
    }

    private static String fmt(double ms) {
        return ms >= 100 ? String.format(Locale.ROOT, "%.0f", ms) : String.format(Locale.ROOT, "%.2f", ms);
    }

    /** @return le misure dell'ultima serie, o {@code null} se non è ancora finita */
    public TimingStats lastStats() {
        return last;
    }

    /** @return la finestra */
    public Stage stage() {
        return stage;
    }

    /** Imposta quante volte eseguire, per le prove. */
    public void setTimes(int n) {
        times.getValueFactory().setValue(n);
    }
}
