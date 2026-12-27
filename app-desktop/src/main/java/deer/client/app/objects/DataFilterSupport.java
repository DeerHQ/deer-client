package deer.client.app.objects;

import deer.client.app.Fx;
import deer.client.app.I18n;
import deer.client.app.grid.FieldCompletion;
import deer.client.app.grid.FilterCompletion;
import deer.client.app.grid.FilterHistory;
import deer.client.app.ui.Icon;
import deer.client.app.ui.Icons;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;
import java.util.function.UnaryOperator;
import javafx.geometry.Pos;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.control.MenuItem;
import javafx.scene.control.TextField;
import javafx.scene.control.Tooltip;
import javafx.scene.layout.HBox;

/**
 * I campi {@code WHERE} e {@code ORDER BY} della scheda Dati: cronologia per
 * tabella (Giù apre le ultime condizioni usate), completamento di colonne,
 * operatori e parole chiave, e il filtro predefinito della tabella, applicato
 * quando la tabella si apre, con un segno visibile e un clic per toglierlo.
 */
public final class DataFilterSupport {
    /** {@code null} finché il file della cronologia non è letto. */
    private FilterHistory store;
    private final String key;
    private final TextField where;
    private final TextField orderBy;
    private final FieldCompletion whereCompletion;
    private final FieldCompletion orderCompletion;
    private final Label marker = new Label();
    private final Button clearDefault;
    private final HBox markerBox;
    private final Runnable reload;

    /**
     * @param key la chiave della tabella ({@link FilterHistory#key})
     * @param columns i nomi delle colonne, letti quando servono
     * @param quoter quota un identificatore, come il dialetto
     * @param reload rilegge i dati con i campi come sono
     */
    public DataFilterSupport(String key, TextField where, TextField orderBy,
            Supplier<List<String>> columns, UnaryOperator<String> quoter, Runnable reload) {
        this.key = key;
        this.where = where;
        this.orderBy = orderBy;
        this.reload = reload;
        whereCompletion = new FieldCompletion(where, (text, caret) -> new FilterCompletion(columns.get(), quoter,
                false).complete(text, caret), () -> store == null ? List.of() : store.whereHistory(key));
        orderCompletion = new FieldCompletion(orderBy, (text, caret) -> new FilterCompletion(columns.get(), quoter,
                true).complete(text, caret), () -> store == null ? List.of() : store.orderHistory(key));
        where.setTooltip(new Tooltip(I18n.t("data.filter.fieldTip")));
        orderBy.setTooltip(new Tooltip(I18n.t("data.filter.fieldTip")));
        marker.getStyleClass().add("default-filter-marker");
        marker.setGraphic(Icons.get(Icon.FILTER));
        clearDefault = Icons.only(new Button(), Icon.CLOSE, I18n.t("data.filter.clearDefault"));
        clearDefault.getStyleClass().add("default-filter-clear");
        clearDefault.setOnAction(e -> clearDefault());
        markerBox = new HBox(2, marker, clearDefault);
        markerBox.setAlignment(Pos.CENTER_LEFT);
        markerBox.getStyleClass().add("default-filter");
        updateMarker();
    }

    /** Vero quando la cronologia è arrivata. */
    boolean ready() {
        return store != null;
    }

    /**
     * La cronologia è letta: da qui valgono suggerimenti, voci del menu e
     * filtro predefinito. Il predefinito non sostituisce ciò che nel frattempo
     * è stato scritto nei campi.
     */
    void attach(FilterHistory history) {
        store = history;
        if (text(where).isEmpty() && text(orderBy).isEmpty()) {
            applyDefault();
        }
        updateMarker();
    }

    /** Il campo WHERE. */
    public TextField whereField() {
        return where;
    }

    /** Il segno del filtro predefinito, con il pulsante che lo toglie; nascosto se non c'è. */
    public HBox marker() {
        return markerBox;
    }

    /** Il completamento del campo {@code WHERE}. */
    public FieldCompletion whereCompletion() {
        return whereCompletion;
    }

    /** Il completamento del campo {@code ORDER BY}. */
    public FieldCompletion orderCompletion() {
        return orderCompletion;
    }

    /** Le voci del menu «Altro» per il filtro predefinito. */
    public List<MenuItem> menuItems() {
        MenuItem save = new MenuItem(I18n.t("data.filter.saveDefault"));
        save.setOnAction(e -> saveDefault());
        MenuItem clear = new MenuItem(I18n.t("data.filter.clearDefault"));
        clear.setOnAction(e -> clearDefault());
        MenuItem history = new MenuItem(I18n.t("data.filter.history"));
        history.setOnAction(e -> {
            where.requestFocus();
            whereCompletion.showHistory();
        });
        return List.of(save, clear, history);
    }

    /** Mette nei campi il filtro predefinito, se c'è. */
    private void applyDefault() {
        store.defaultFilter(key).ifPresent(f -> {
            where.setText(f.where());
            orderBy.setText(f.orderBy());
        });
    }

    /** Ricorda le condizioni appena usate. */
    public void remember() {
        if (store == null) {
            return;
        }
        store.remember(key, where.getText(), orderBy.getText()).whenComplete((done, e) -> {
            if (e != null) {
                // La cronologia è una comodità: un file non scrivibile non ferma la lettura dei dati.
                org.slf4j.LoggerFactory.getLogger(DataFilterSupport.class).warn("Cronologia dei filtri: {}",
                        Fx.message(e));
            }
        });
        updateMarker();
    }

    /** Salva i campi come filtro predefinito della tabella. */
    public void saveDefault() {
        if (store == null) {
            return;
        }
        FilterHistory.DefaultFilter f = new FilterHistory.DefaultFilter(where.getText(), orderBy.getText());
        if (f.isEmpty()) {
            Fx.info(I18n.t("data.filter.saveDefault"), I18n.t("data.filter.emptyDefault"));
            return;
        }
        report(store.setDefault(key, f), I18n.t("data.filter.saveDefault"));
        updateMarker();
    }

    /** Toglie il filtro predefinito e, se i campi lo stavano usando, rilegge senza. */
    public void clearDefault() {
        if (store == null) {
            return;
        }
        var current = store.defaultFilter(key);
        report(store.setDefault(key, null), I18n.t("data.filter.clearDefault"));
        if (current.isPresent() && current.get().where().equals(text(where))
                && current.get().orderBy().equals(text(orderBy))) {
            where.clear();
            orderBy.clear();
            reload.run();
        }
        updateMarker();
    }

    /** L'errore di una scrittura si mostra, anche se arriva dopo. */
    private void report(CompletableFuture<?> written, String title) {
        Fx.onWhileAlive(written, this, (filters, done) -> { }, (filters, e) -> Fx.error(title, e));
    }

    private static String text(TextField f) {
        return f.getText() == null ? "" : f.getText().strip();
    }

    private void updateMarker() {
        Optional<FilterHistory.DefaultFilter> f = store == null ? Optional.empty() : store.defaultFilter(key);
        markerBox.setVisible(f.isPresent());
        markerBox.setManaged(f.isPresent());
        f.ifPresent(d -> {
            boolean active = d.where().equals(text(where)) && d.orderBy().equals(text(orderBy));
            marker.setText(active ? I18n.t("data.filter.defaultActive") : I18n.t("data.filter.defaultSaved"));
            marker.setTooltip(new Tooltip(I18n.t("data.filter.defaultTip",
                    d.where().isEmpty() ? "—" : d.where(), d.orderBy().isEmpty() ? "—" : d.orderBy())));
            marker.getStyleClass().remove("default-filter-active");
            if (active) {
                marker.getStyleClass().add("default-filter-active");
            }
        });
    }
}
