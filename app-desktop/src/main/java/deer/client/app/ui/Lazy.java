package deer.client.app.ui;

import java.util.Objects;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Un oggetto dell'interfaccia costruito la prima volta che serve, non prima:
 * per i pannelli che la maggior parte delle volte non si aprono. Vive
 * sul thread JavaFX come i nodi che tiene, e non è sincronizzato.
 *
 * @param <T> che cosa si costruisce
 */
public final class Lazy<T> {
    private Supplier<? extends T> factory;
    private T value;

    /** @param factory costruisce e prepara l'oggetto, una volta sola */
    public Lazy(Supplier<? extends T> factory) {
        this.factory = Objects.requireNonNull(factory);
    }

    /** L'oggetto, costruito adesso se non c'era ancora. */
    public T get() {
        if (factory != null) {
            T made = Objects.requireNonNull(factory.get());
            factory = null;
            value = made;
        }
        return value;
    }

    /** Vero se l'oggetto è già stato costruito. */
    public boolean isBuilt() {
        return factory == null;
    }

    /** Fa {@code action} sull'oggetto solo se c'è già: un pannello mai aperto non ha nulla da aggiornare. */
    public void ifBuilt(Consumer<? super T> action) {
        if (factory == null) {
            action.accept(value);
        }
    }
}
