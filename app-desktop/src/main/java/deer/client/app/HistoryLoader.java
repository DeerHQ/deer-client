package deer.client.app;

import java.lang.ref.WeakReference;
import java.sql.SQLException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.Executor;
import java.util.function.Consumer;
import java.util.function.Supplier;
import javafx.animation.PauseTransition;
import javafx.util.Duration;

/**
 * Le letture della finestra «Cronologia»: i cambi del filtro ravvicinati
 * diventano una sola lettura, dopo una breve pausa che riparte a ogni cambio.
 * Di una lettura superata, o arrivata a finestra chiusa, non si usa niente: né
 * il risultato né l'errore.
 *
 * <p>I metodi si chiamano dal thread dell'interfaccia; solo {@code reader} gira
 * sull'esecutore {@code background}.
 */
final class HistoryLoader<T> {

    /** Legge la cronologia filtrata. */
    interface Reader<T> {
        T read(String text) throws SQLException;
    }

    /** La pausa riavviabile. */
    interface Pause {
        /** Ricomincia da capo; alla fine chiama {@code then} sul thread dell'interfaccia. */
        void restart(Runnable then);

        void stop();

        /** La pausa di JavaFX. */
        static Pause of(Duration duration) {
            PauseTransition pause = new PauseTransition(duration);
            return new Pause() {
                @Override
                public void restart(Runnable then) {
                    pause.setOnFinished(e -> then.run());
                    pause.playFromStart();
                }

                @Override
                public void stop() {
                    pause.stop();
                }
            };
        }
    }

    private final Supplier<String> filter;
    private final Reader<T> reader;
    private final Executor background;
    private final Executor ui;
    private final Pause pause;
    private final Consumer<T> show;
    private final Consumer<Throwable> error;
    private long asked;
    /** Si legge anche in background: una lettura ancora in coda alla chiusura non parte. */
    private volatile boolean closed;

    HistoryLoader(Supplier<String> filter, Reader<T> reader, Executor background, Executor ui, Pause pause,
            Consumer<T> show, Consumer<Throwable> error) {
        this.filter = filter;
        this.reader = reader;
        this.background = background;
        this.ui = ui;
        this.pause = pause;
        this.show = show;
        this.error = error;
    }

    /** Il filtro è cambiato: la lettura in corso è superata, quella nuova parte dopo la pausa. */
    void filterChanged() {
        if (closed) {
            return;
        }
        asked++;
        pause.restart(this::load);
    }

    /** Legge subito il filtro di adesso, al posto dell'eventuale lettura in attesa. */
    void load() {
        if (closed) {
            return;
        }
        pause.stop();
        long mine = ++asked;
        String text = filter.get();
        ask(new WeakReference<>(this), reader, text, mine, background, ui);
    }

    /**
     * Statico, con un riferimento debole a chi legge: la cronologia fa un'operazione alla volta, e chi
     * aspetta il suo turno non deve tenere in memoria la finestra già chiusa.
     */
    private static <T> void ask(WeakReference<HistoryLoader<T>> self, Reader<T> reader, String text, long mine,
            Executor background, Executor ui) {
        CompletableFuture.supplyAsync(() -> {
            if (gone(self)) {
                return null;
            }
            try {
                return reader.read(text);
            } catch (SQLException e) {
                throw new CompletionException(e);
            }
        }, background).whenComplete((value, failure) -> ui.execute(() -> {
            HistoryLoader<T> loader = self.get();
            if (loader != null) {
                loader.deliver(mine, value, failure);
            }
        }));
    }

    private static boolean gone(WeakReference<? extends HistoryLoader<?>> self) {
        HistoryLoader<?> loader = self.get();
        return loader == null || loader.closed;
    }

    private void deliver(long mine, T value, Throwable failure) {
        if (closed || mine != asked) {
            return;
        }
        if (failure == null) {
            show.accept(value);
        } else {
            error.accept(Fx.unwrap(failure));
        }
    }

    /** La finestra è chiusa: non parte più niente e non arriva più niente. */
    void close() {
        closed = true;
        pause.stop();
    }
}
