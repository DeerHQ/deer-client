package deer.client.app.objects;

import java.util.List;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.beans.Observable;
import javafx.beans.value.ObservableValue;

/**
 * Ciò che una finestra con l'anteprima mostra adesso, ricalcolato quando
 * cambia il modulo. Chi esegue prende {@link #get()}, cioè il valore mostrato,
 * e non ne calcola un altro: ciò che si legge è ciò che si esegue.
 *
 * @param <T> il valore mostrato, per esempio il testo dell'SQL
 */
public final class ShownValue<T> {
    private final Supplier<T> source;
    private final Consumer<T> show;
    private T shown;

    /**
     * Calcola e mostra il primo valore, poi segue le dipendenze.
     *
     * <p>Di un valore osservabile si ascolta il cambiamento, non
     * l'invalidazione: JavaFX avvisa prima tutti gli ascoltatori
     * dell'invalidazione e poi quelli del cambiamento, nell'ordine in cui si
     * sono aggiunti. Gli ascoltatori del modulo, aggiunti prima, hanno così già
     * aggiornato i loro dati quando il valore si ricalcola.
     *
     * @param source calcola il valore dal modulo
     * @param dependencies i valori del modulo da cui dipende
     * @param show mostra il valore nella finestra
     */
    public ShownValue(Supplier<T> source, List<Observable> dependencies, Consumer<T> show) {
        this.source = source;
        this.show = show;
        for (Observable o : dependencies) {
            if (o instanceof ObservableValue<?> value) {
                value.addListener((x, before, after) -> refresh());
            } else {
                o.addListener(x -> refresh());
            }
        }
        refresh();
    }

    /** Ricalcola il valore e lo mostra. */
    public void refresh() {
        T next = source.get();
        shown = next;
        show.accept(next);
    }

    /** Il valore mostrato adesso. */
    public T get() {
        return shown;
    }
}
