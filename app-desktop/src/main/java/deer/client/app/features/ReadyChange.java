package deer.client.app.features;

import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.function.IntFunction;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;

/**
 * L'avviso di un tratto di lista sostituito, composto senza passare le righe
 * una per una. Quello di {@code ObservableListBase.nextReplace} copia ogni
 * riga tolta con una chiamata sua: con 50.000 righe è lavoro del thread JavaFX
 * per una lista che quasi nessuno legge. Qui le righe tolte sono una vista, e
 * costano solo a chi le chiede.
 */
final class ReadyChange<E> extends ListChangeListener.Change<E> {
    private static final int[] NOT_PERMUTED = new int[0];

    private final int from;
    private final int to;
    private final List<E> removed;
    /** Vero se le righe tolte e quelle aggiunte sono due tratti, uno dopo l'altro. */
    private final boolean apart;
    /** Il tratto di adesso, o -1 prima del primo {@link #next}. */
    private int step = -1;

    private ReadyChange(ObservableList<E> list, int from, int to, List<E> removed, boolean apart) {
        super(list);
        this.from = from;
        this.to = to;
        this.removed = removed;
        this.apart = apart && from < to && !removed.isEmpty();
    }

    /** Le righe da {@code from} a {@code to} (esclusa) hanno preso il posto di {@code removed}: un tratto solo. */
    static <E> ReadyChange<E> replaced(ObservableList<E> list, int from, int to, List<E> removed) {
        return new ReadyChange<>(list, from, to, removed, false);
    }

    /**
     * Tutta la lista è un'altra: prima le righe tolte, poi quelle aggiunte, in
     * un avviso solo. Come tratto unico direbbe «sostituite», e allora la
     * {@code ListView} (JavaFX 25.0.5) segna da rifare ogni riga, anche quelle
     * che non si vedono, e per ognuna chiede il layout a tutti i contenitori
     * sopra ({@code VirtualFlow.setCellDirty}). Così rifà le sole righe in vista.
     */
    static <E> ReadyChange<E> all(ObservableList<E> list, List<E> removed) {
        return new ReadyChange<>(list, 0, list.size(), removed, true);
    }

    /** Una vista di {@code size} elementi, che non si modifica. */
    static <E> List<E> view(int size, IntFunction<E> at) {
        return new AbstractList<>() {
            @Override
            public E get(int index) {
                Objects.checkIndex(index, size);
                return at.apply(index);
            }

            @Override
            public int size() {
                return size;
            }
        };
    }

    @Override
    public boolean next() {
        if (step >= (apart ? 1 : 0)) {
            return false;
        }
        step++;
        return true;
    }

    @Override
    public void reset() {
        step = -1;
    }

    private void started() {
        if (step < 0) {
            throw new IllegalStateException("next() non ancora chiamato");
        }
    }

    @Override
    public int getFrom() {
        started();
        return from;
    }

    @Override
    public int getTo() {
        started();
        return apart && step == 0 ? from : to;
    }

    @Override
    public List<E> getRemoved() {
        started();
        return apart && step == 1 ? List.of() : removed;
    }

    @Override
    protected int[] getPermutation() {
        started();
        return NOT_PERMUTED;
    }
}
