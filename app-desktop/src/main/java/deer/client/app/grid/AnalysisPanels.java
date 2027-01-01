package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.save.FileWork;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import deer.client.app.ui.Lazy;
import deer.client.db.ColumnInfo;
import java.util.ArrayList;
import java.util.List;
import java.util.function.IntConsumer;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.scene.Node;
import javafx.scene.control.CheckMenuItem;
import javafx.scene.control.MenuButton;
import javafx.util.Duration;

/**
 * I pannelli di analisi della griglia, «Grafico», «Pivot» e «Mappa», con il
 * menu che li apre. La griglia aggiunge {@link #button()} alla sua barra e
 * mette {@link #openPanels()} accanto alla tabella; quando le righe cambiano
 * chiama {@link #refresh(Supplier)}, che ricalcola dopo una breve pausa così
 * le pagine che arrivano una dopo l'altra non rifanno il calcolo a ogni
 * pagina.
 */
public final class AnalysisPanels {
    /** Un pannello. */
    public enum Kind {
        /** Il grafico. */
        CHART,
        /** La tabella pivot. */
        PIVOT,
        /** Le geometrie. */
        MAP
    }

    /**
     * Le righe da analizzare.
     *
     * @param columns le colonne
     * @param rows le righe visibili, nell'ordine della griglia
     * @param allLoaded vero se sono tutte le righe del risultato
     */
    public record Data(List<ColumnInfo> columns, List<List<Object>> rows, boolean allLoaded) {}

    private final MenuButton button = new MenuButton(I18n.t("grid.analysis.menu"));
    private final CheckMenuItem chartItem = new CheckMenuItem(I18n.t("grid.chart.title"));
    private final CheckMenuItem pivotItem = new CheckMenuItem(I18n.t("grid.pivot.title"));
    private final CheckMenuItem mapItem = new CheckMenuItem(I18n.t("grid.geo.title"));
    /** I pannelli nascono la prima volta che servono: quasi nessuna griglia ne apre uno. */
    private final Lazy<ChartPanel> chart = new Lazy<>(this::makeChart);
    private final Lazy<PivotPanel> pivot = new Lazy<>(this::makePivot);
    private final Lazy<GeoPanel> map = new Lazy<>(this::makeMap);
    private ServerSource serverSource;
    /** Vero dopo il primo {@link #setServerSource}: un pannello che nasce dopo la riceve come se fosse già stato lì. */
    private boolean sourceGiven;
    private IntConsumer onRowPicked;
    private FileWork files = FileWork.alone();
    private final PauseTransition pause = new PauseTransition(Duration.millis(250));
    private Supplier<Data> pending;
    private Runnable onLayout = () -> {};

    /** I pannelli chiusi. */
    public AnalysisPanels() {
        Icons.only(button, Icon.PLAN, I18n.t("grid.analysis.tip"));
        button.getItems().addAll(chartItem, pivotItem, mapItem);
        for (CheckMenuItem item : List.of(chartItem, pivotItem, mapItem)) {
            item.setOnAction(e -> onLayout.run());
        }
        pause.setOnFinished(e -> flush());
    }

    /** Il pulsante con il menu dei pannelli, per la barra della griglia. */
    public MenuButton button() {
        return button;
    }

    /** Chi ridispone i pannelli quando se ne apre o chiude uno. */
    public void setOnLayout(Runnable onLayout) {
        this.onLayout = onLayout == null ? () -> {} : onLayout;
    }

    /** Chi seleziona nella griglia la riga scelta sulla mappa (posizione nelle righe date). */
    public void setOnRowPicked(IntConsumer onRowPicked) {
        this.onRowPicked = onRowPicked;
        map.ifBuilt(m -> m.setOnRowPicked(onRowPicked));
    }

    /** Da dove rileggere l'intero risultato; {@code null} se non si può. */
    public void setServerSource(ServerSource source) {
        this.serverSource = source;
        this.sourceGiven = true;
        chart.ifBuilt(c -> c.setServerSource(source));
        map.ifBuilt(m -> m.setServerSource(source));
        pivot.ifBuilt(p -> p.setServerSource(source));
    }

    /** Come i pannelli scrivono i file; prima di aprirne uno. */
    public void setFileWork(FileWork files) {
        this.files = files;
    }

    private PivotPanel makePivot() {
        PivotPanel p = new PivotPanel();
        p.setFileWork(files);
        if (sourceGiven) {
            p.setServerSource(serverSource);
        }
        return p;
    }

    private ChartPanel makeChart() {
        ChartPanel c = new ChartPanel();
        c.setFileWork(files);
        if (sourceGiven) {
            c.setServerSource(serverSource);
        }
        return c;
    }

    private GeoPanel makeMap() {
        GeoPanel m = new GeoPanel();
        if (sourceGiven) {
            m.setServerSource(serverSource);
        }
        if (onRowPicked != null) {
            m.setOnRowPicked(onRowPicked);
        }
        return m;
    }

    /** I pannelli aperti, nell'ordine del menu. */
    public List<Node> openPanels() {
        List<Node> out = new ArrayList<>();
        if (chartItem.isSelected()) {
            out.add(chart.get());
        }
        if (pivotItem.isSelected()) {
            out.add(pivot.get());
        }
        if (mapItem.isSelected()) {
            out.add(map.get());
        }
        return out;
    }

    /** Vero se almeno un pannello è aperto. */
    public boolean anyOpen() {
        return chartItem.isSelected() || pivotItem.isSelected() || mapItem.isSelected();
    }

    /** La proprietà che apre e chiude un pannello: per legarla al cassetto e al menu «Vista». */
    public javafx.beans.property.BooleanProperty openProperty(Kind kind) {
        return item(kind).selectedProperty();
    }

    /** Il nome del pannello, come nel menu. */
    public String name(Kind kind) {
        return item(kind).getText();
    }

    /** Il pannello, costruito adesso se non c'era ancora. */
    public Node panel(Kind kind) {
        return switch (kind) {
            case CHART -> chart.get();
            case PIVOT -> pivot.get();
            case MAP -> map.get();
        };
    }

    /** Apre o chiude un pannello. */
    public void setOpen(Kind kind, boolean open) {
        item(kind).setSelected(open);
        onLayout.run();
    }

    private CheckMenuItem item(Kind kind) {
        return switch (kind) {
            case CHART -> chartItem;
            case PIVOT -> pivotItem;
            case MAP -> mapItem;
        };
    }

    /** Ricalcola i pannelli aperti fra poco, con le righe che il fornitore darà allora. */
    public void refresh(Supplier<Data> data) {
        if (!anyOpen()) {
            return;
        }
        pending = data;
        pause.playFromStart();
    }

    /** Ricalcola subito i pannelli aperti. */
    public void refreshNow(Supplier<Data> data) {
        pending = data;
        pause.stop();
        flush();
    }

    private void flush() {
        Supplier<Data> s = pending;
        pending = null;
        if (s == null || !anyOpen()) {
            return;
        }
        Data d = s.get();
        if (chartItem.isSelected()) {
            chart.get().setData(d.columns(), d.rows(), d.allLoaded());
        }
        if (pivotItem.isSelected()) {
            pivot.get().setData(d.columns(), d.rows(), d.allLoaded());
        }
        if (mapItem.isSelected()) {
            map.get().setData(d.columns(), d.rows());
        }
    }

    /** Il pannello del grafico. */
    public ChartPanel chart() {
        return chart.get();
    }

    /** Il pannello della pivot. */
    public PivotPanel pivot() {
        return pivot.get();
    }

    /** Il pannello della mappa. */
    public GeoPanel map() {
        return map.get();
    }
}
