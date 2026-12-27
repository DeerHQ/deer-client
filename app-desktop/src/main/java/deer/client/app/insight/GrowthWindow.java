package deer.client.app.insight;

import deer.client.analysis.growth.GrowthStore;
import deer.client.analysis.growth.TableStat;
import deer.client.app.AppContext;
import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.automation.AnalysisStyles;
import deer.client.app.automation.Automation;
import deer.client.app.ui.A11y;
import deer.client.app.ui.OpenWindows;
import deer.client.core.ConnectionProfile;
import java.sql.SQLException;
import java.text.NumberFormat;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import javafx.beans.property.ReadOnlyObjectWrapper;
import javafx.beans.property.ReadOnlyStringWrapper;
import javafx.geometry.Insets;
import javafx.scene.chart.LineChart;
import javafx.scene.chart.NumberAxis;
import javafx.scene.chart.XYChart;
import javafx.scene.control.Button;
import javafx.scene.control.CheckBox;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Label;
import javafx.scene.control.SplitPane;
import javafx.scene.control.TableColumn;
import javafx.scene.control.TableView;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.stage.Stage;
import javafx.util.StringConverter;

/**
 * «Crescita»: le righe e la dimensione delle tabelle di una connessione nel
 * tempo, dalle fotografie giornaliere tenute nel file locale. La
 * registrazione è spenta finché l'utente non la accende per la connessione;
 * i dati non lasciano il computer.
 */
public final class GrowthWindow {
    /** I periodi proposti, in giorni. */
    static final List<Integer> PERIODS = List.of(7, 30, 90, 365);

    private final AppContext app;
    private final ConnectionProfile profile;
    private final Automation automation;
    private final CheckBox enabled = new CheckBox(I18n.t("growth.enabled"));
    private final ComboBox<Integer> period = A11y.name(new ComboBox<>(), I18n.t("growth.period"));
    private final TableView<GrowthStore.Growth> top = A11y.name(new TableView<>(), I18n.t("growth.top"));
    private final NumberAxis xAxis = new NumberAxis();
    private final NumberAxis yAxis = new NumberAxis();
    private final LineChart<Number, Number> chart = new LineChart<>(xAxis, yAxis);
    private final Label status = new Label();
    private Stage stage;
    /** Le letture chieste per ultime, della tabella e del grafico: una risposta precedente non si mostra. */
    private long asked;
    private long plotted;
    /** L'ultimo clic sull'interruttore: l'avviso di un clic precedente non si mostra. */
    private long switched;
    /** Vero quando l'interruttore è stato letto: prima il suo segno non dice niente. */
    private boolean switchKnown;
    /** L'errore della lettura dell'interruttore, o null. */
    private String switchFailure;
    /** Da quando si guarda, nell'ultima lettura mostrata: vale per la tabella e per il grafico. */
    private Instant since = Instant.EPOCH;
    /** Le fotografie dell'ultima lettura mostrata; -1 finché non ce n'è una. */
    private int snapshots = -1;

    private GrowthWindow(AppContext app, ConnectionProfile profile) {
        this.app = app;
        this.profile = profile;
        this.automation = Automation.of(app);
    }

    /** Apre la finestra della connessione. */
    public static void show(AppContext app, ConnectionProfile profile) {
        if (OpenWindows.front(GrowthWindow.class, profile)) {
            return;
        }
        GrowthWindow w = new GrowthWindow(app, profile);
        w.open();
        OpenWindows.opened(w.stage, w, profile);
    }

    /** La finestra aperta, per le prove. */
    Stage stage() {
        return stage;
    }

    /** Le righe della tabella delle crescite, per le prove. */
    int rows() {
        return top.getItems().size();
    }

    /** Il giorno del primo punto del grafico, contato da oggi, per le prove; {@code null} se non ci sono punti. */
    Number firstDay() {
        return chart.getData().isEmpty() || chart.getData().getFirst().getData().isEmpty() ? null
                : chart.getData().getFirst().getData().getFirst().getXValue();
    }

    /** Sceglie il periodo, per le prove. */
    void period(int days) {
        period.setValue(days);
    }

    private void open() {
        // Solo il clic dell'utente scrive: mettere il segno letto dal file no.
        enabled.setOnAction(e -> toggle(enabled.isSelected()));
        Button now = new Button(I18n.t("growth.recordNow"));
        now.setOnAction(e -> recordNow());
        Button forget = new Button(I18n.t("growth.forget"));
        forget.setOnAction(e -> forget());
        period.getItems().setAll(PERIODS);
        period.setValue(30);
        period.setConverter(new StringConverter<>() {
            @Override
            public String toString(Integer d) {
                return d == null ? "" : I18n.t("growth.days", d);
            }

            @Override
            public Integer fromString(String s) {
                return null;
            }
        });
        period.valueProperty().addListener((o, a, b) -> reload());
        NumberFormat nf = NumberFormat.getIntegerInstance(I18n.locale());
        top.getColumns().add(text(I18n.t("growth.col.table"), GrowthStore.Growth::label, 200));
        top.getColumns().add(number(I18n.t("growth.col.rows"), g -> g.rowsKnown() ? g.lastRows() : null, nf));
        top.getColumns().add(number(I18n.t("growth.col.delta"), g -> g.rowsKnown() ? g.rowDelta() : null, nf));
        top.getColumns().add(text(I18n.t("growth.col.percent"), g -> Double.isNaN(g.rowPercent()) ? "—"
                : String.format(I18n.locale(), "%+.1f%%", g.rowPercent()), 80));
        top.getColumns().add(text(I18n.t("growth.col.size"), g -> g.lastBytes() < 0 ? "?"
                : DatabaseMapWindow.bytes(g.lastBytes()), 90));
        Label empty = new Label(I18n.t("growth.empty"));
        empty.setWrapText(true);
        empty.setPadding(new Insets(12));
        top.setPlaceholder(empty);
        top.getSelectionModel().selectedItemProperty().addListener((o, a, g) -> chart(g));
        xAxis.setLabel(I18n.t("growth.axisDays"));
        xAxis.setForceZeroInRange(false);
        yAxis.setLabel(I18n.t("growth.col.rows"));
        yAxis.setForceZeroInRange(false);
        chart.setAnimated(false);
        chart.setCreateSymbols(true);
        chart.setLegendVisible(false);
        chart.setTitle(I18n.t("growth.pick"));
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        HBox head = new HBox(10, enabled, spacer, deer.client.app.automation.AnalysisStyles.label(I18n.t("growth.period"), period), period,
                now, forget);
        Label privacy = new Label(I18n.t("growth.privacy"));
        privacy.setWrapText(true);
        VBox north = new VBox(6, head, privacy);
        north.setPadding(new Insets(0, 0, 8, 0));
        SplitPane split = new SplitPane(top, chart);
        split.setDividerPositions(0.48);
        status.getStyleClass().addAll("tool-status", "status-message");
        BorderPane root = new BorderPane(split, north, null, status, null);
        root.setPadding(new Insets(12));
        stage = AnalysisStyles.window(I18n.t("growth.title", profile.name()), root, 1040, 620);
        readSwitch();
        // La tabella non aspetta l'interruttore: la sua coda può essere ferma su un file.
        reload();
    }

    /** Legge l'interruttore fuori dal thread JavaFX; quando arriva aggiorna il testo di stato. */
    private void readSwitch() {
        enabled.setDisable(true);
        Fx.onWhileAlive(GrowthSwitch.read(automation.growthFiles(), automation.growthSettings(), profile.id()), this,
                (w, on) -> {
                    w.enabled.setSelected(on);
                    w.enabled.setDisable(false);
                    w.switchKnown = true;
                    if (w.snapshots == 0) {
                        w.showStatus();
                    }
                }, (w, e) -> {
                    w.enabled.setDisable(false);
                    w.switchKnown = true;
                    w.switchFailure = Fx.message(e);
                    w.failed(e);
                });
    }

    private void toggle(boolean on) {
        long mine = ++switched;
        CompletableFuture<Void> done = GrowthSwitch.write(automation.growthFiles(), automation.growthSettings(),
                profile.id(), on);
        // L'errore si mostra anche a finestra chiusa; il titolo si prepara prima, per non catturarla.
        String title = I18n.t("growth.title", profile.name());
        Fx.on(done, v -> { }, e -> Fx.error(title, e));
        Fx.onWhileAlive(done, this, (w, v) -> {
            // La scrittura ha riletto il file: un errore di lettura di prima non vale più.
            w.switchFailure = null;
            if (mine == w.switched) {
                w.status.setText(I18n.t(on ? "growth.onHint" : "growth.offHint"));
            }
        }, (w, e) -> { });
    }

    private void reload() {
        int days = period.getValue() == null ? 30 : period.getValue();
        long mine = ++asked;
        Fx.onWhileAlive(read(automation, profile.id(), days, app.background()), this, (w, r) -> {
            if (mine == w.asked) {
                w.show(r);
            }
        }, (w, e) -> {
            if (mine == w.asked) {
                w.failed(e);
            }
        });
    }

    /** Quello che la finestra mostra in alto: le tabelle cresciute e quante fotografie ci sono. */
    private record Reading(Instant since, List<GrowthStore.Growth> all, int snapshots) {
        /** Le tabelle di cui si sa almeno una misura. */
        List<GrowthStore.Growth> top() {
            return all.stream().filter(g -> g.rowsKnown() || g.bytesKnown()).limit(50).toList();
        }
    }

    /**
     * Legge dal file della crescita, fuori dal thread JavaFX. È un metodo statico perché il lavoro
     * non deve tenere la finestra: la prima apertura del file e il turno dietro le altre letture
     * possono durare secondi, e intanto la finestra può essere già chiusa.
     */
    private static CompletableFuture<Reading> read(Automation automation, String profileId, int days,
            Executor background) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                GrowthStore store = automation.growth();
                Instant since = Instant.now().minus(Duration.ofDays(days));
                return new Reading(since, store.growth(profileId, since), store.snapshots(profileId));
            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, background);
    }

    private void show(Reading r) {
        GrowthStore.Growth before = top.getSelectionModel().getSelectedItem();
        List<GrowthStore.Growth> rows = r.top();
        since = r.since();
        // Le fotografie ci sono ma senza misure: un altro periodo non aiuterebbe.
        ((Label) top.getPlaceholder()).setText(I18n.t(r.all().isEmpty() ? "growth.empty" : "growth.unmeasured"));
        top.getItems().setAll(rows);
        snapshots = r.snapshots();
        showStatus();
        // Cambiando periodo resta scelta la stessa tabella.
        GrowthStore.Growth next = rows.stream().filter(g -> before != null && g.schema().equals(before.schema())
                && g.table().equals(before.table())).findFirst().orElse(rows.isEmpty() ? null : rows.getFirst());
        top.getSelectionModel().clearSelection();
        if (next == null) {
            chart(null);
        } else {
            top.getSelectionModel().select(next);
        }
    }

    /** Senza fotografie il testo dipende dall'interruttore: finché non è letto resta vuoto. */
    private void showStatus() {
        if (snapshots > 0) {
            status.setText(I18n.t("growth.status", snapshots));
        } else if (switchFailure != null) {
            status.setText(switchFailure);
        } else {
            status.setText(switchKnown ? I18n.t(enabled.isSelected() ? "growth.noneYet" : "growth.offHint") : "");
        }
    }

    private void failed(Throwable e) {
        status.setText(Fx.message(e));
    }

    private void chart(GrowthStore.Growth g) {
        chart.getData().clear();
        long mine = ++plotted;
        if (g == null) {
            chart.setTitle(I18n.t("growth.pick"));
            return;
        }
        chart.setTitle(g.label());
        Fx.onWhileAlive(series(automation, profile.id(), g, since, app.background()), this, (w, points) -> {
            if (mine == w.plotted) {
                w.plot(points);
            }
        }, (w, e) -> {
            if (mine == w.plotted) {
                w.failed(e);
            }
        });
    }

    /** La serie di una tabella; statico per lo stesso motivo di {@link #read}. */
    private static CompletableFuture<List<GrowthStore.Point>> series(Automation automation, String profileId,
            GrowthStore.Growth g, Instant since, Executor background) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return automation.growth().series(profileId, g.schema(), g.table(), since);
            } catch (SQLException e) {
                throw new java.util.concurrent.CompletionException(e);
            }
        }, background);
    }

    private void plot(List<GrowthStore.Point> points) {
        XYChart.Series<Number, Number> s = new XYChart.Series<>();
        long today = LocalDate.now().toEpochDay();
        // Senza nessuna stima delle righe si disegna la dimensione; una misura che non si sa non è un punto.
        boolean rows = points.stream().anyMatch(p -> p.rows() >= 0);
        yAxis.setLabel(rows ? I18n.t("growth.col.rows") : I18n.t("growth.col.size") + " (KB)");
        for (GrowthStore.Point p : points) {
            if ((rows ? p.rows() : p.bytes()) < 0) {
                continue;
            }
            long day = p.at().atZone(java.time.ZoneId.systemDefault()).toLocalDate().toEpochDay();
            s.getData().add(new XYChart.Data<>(day - today, rows ? p.rows() : p.bytes() / 1024.0));
        }
        chart.getData().setAll(List.of(s));
    }

    private void recordNow() {
        // La fotografia aspetta il database e il file: intanto la finestra si può chiudere.
        Fx.onWhileAlive(app.sessions().connect(profile).thenCompose(automation::recordGrowth), this, (w, done) -> {
            w.status.setText(I18n.t(done ? "growth.recorded" : "growth.already"));
            w.reload();
        }, (w, e) -> w.status.setText(I18n.t("growth.failed", Fx.message(e))));
    }

    private void forget() {
        if (!Fx.confirm(I18n.t("growth.forget"), I18n.t("growth.forgetConfirm", profile.name()))) {
            return;
        }
        // Aspetta il file e chi lo sta usando: fuori dal thread JavaFX. Si completa anche a finestra
        // chiusa, e l'errore si mostra comunque.
        CompletableFuture<Integer> done = forgotten(automation, profile.id());
        Fx.on(done, n -> { }, e -> Fx.error(I18n.t("growth.forget"), e));
        Fx.onWhileAlive(done, this, (w, n) -> {
            w.status.setText(I18n.t("growth.forgotten", n));
            w.reload();
        }, (w, e) -> { });
    }

    /** Statico: il lavoro in coda non deve tenere la finestra. */
    private static CompletableFuture<Integer> forgotten(Automation automation, String profileId) {
        return automation.growthFiles().submit(() -> automation.growth().forget(profileId));
    }

    private static TableColumn<GrowthStore.Growth, String> text(String title,
            java.util.function.Function<GrowthStore.Growth, String> fn, double width) {
        TableColumn<GrowthStore.Growth, String> c = new TableColumn<>(title);
        c.setCellValueFactory(v -> new ReadOnlyStringWrapper(fn.apply(v.getValue())));
        c.setPrefWidth(width);
        return c;
    }

    private static TableColumn<GrowthStore.Growth, Long> number(String title,
            java.util.function.Function<GrowthStore.Growth, Long> fn, NumberFormat nf) {
        TableColumn<GrowthStore.Growth, Long> c = new TableColumn<>(title);
        c.setCellValueFactory(v -> new ReadOnlyObjectWrapper<>(fn.apply(v.getValue())));
        c.setCellFactory(col -> new javafx.scene.control.TableCell<>() {
            @Override
            protected void updateItem(Long item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty ? null : item == null ? "?" : nf.format(item));
            }
        });
        c.setPrefWidth(100);
        return c;
    }

    /** Le ultime statistiche registrate, per le tessere «crescita» delle dashboard. */
    static List<TableStat> latest(Automation automation, String profileId) throws SQLException {
        return automation.growth().latest(profileId);
    }
}
