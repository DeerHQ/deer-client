package deer.client.app.shell;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;
import java.util.function.Predicate;

/**
 * La cronologia di navigazione tra le schede, come quella di un browser:
 * {@link #visit} registra la scheda selezionata, {@link #back} e
 * {@link #forward} si spostano. Le schede chiuse si saltano (con il
 * predicato {@code alive}) o si tolgono con {@link #remove}.
 *
 * @param <T> il tipo delle voci, di solito la scheda
 */
public final class NavigationHistory<T> {
    private final Deque<T> back = new ArrayDeque<>();
    private final Deque<T> forward = new ArrayDeque<>();
    private final int max;
    private T current;
    private boolean moving;

    /** Una cronologia che ricorda al massimo {@code max} voci all'indietro. */
    public NavigationHistory(int max) {
        this.max = Math.max(1, max);
    }

    /**
     * Registra una visita. Durante {@link #back} e {@link #forward} non fa
     * nulla: la selezione che cambia è quella chiesta dalla cronologia.
     */
    public void visit(T item) {
        if (moving || item == null || item.equals(current)) {
            return;
        }
        if (current != null) {
            back.push(current);
            while (back.size() > max) {
                back.removeLast();
            }
        }
        current = item;
        forward.clear();
    }

    /** La voce precedente ancora valida, se c'è; diventa quella corrente. */
    public Optional<T> back(Predicate<T> alive) {
        return move(back, forward, alive);
    }

    /** La voce successiva ancora valida, se c'è; diventa quella corrente. */
    public Optional<T> forward(Predicate<T> alive) {
        return move(forward, back, alive);
    }

    private Optional<T> move(Deque<T> from, Deque<T> to, Predicate<T> alive) {
        while (!from.isEmpty()) {
            T next = from.pop();
            if (alive.test(next)) {
                if (current != null) {
                    to.push(current);
                }
                current = next;
                return Optional.of(next);
            }
        }
        return Optional.empty();
    }

    /**
     * Esegue {@code action} senza registrare visite: per selezionare la voce
     * restituita da {@link #back} o {@link #forward}.
     */
    public void quietly(Runnable action) {
        moving = true;
        try {
            action.run();
        } finally {
            moving = false;
        }
    }

    /** Toglie una voce, per esempio una scheda chiusa. */
    public void remove(T item) {
        back.removeIf(item::equals);
        forward.removeIf(item::equals);
        if (item.equals(current)) {
            current = null;
        }
    }

    public boolean canGoBack() {
        return !back.isEmpty();
    }

    public boolean canGoForward() {
        return !forward.isEmpty();
    }

    /** La voce corrente, se c'è. */
    public Optional<T> current() {
        return Optional.ofNullable(current);
    }
}
