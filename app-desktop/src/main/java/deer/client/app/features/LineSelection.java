package deer.client.app.features;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;
import java.util.function.IntSupplier;
import java.util.stream.IntStream;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.ObservableListBase;
import javafx.scene.control.MultipleSelectionModel;
import javafx.scene.control.SelectionMode;

/**
 * Le righe scelte della vista a testo, al posto di quelle che la {@code ListView}
 * tiene da sé.
 *
 * <p>Quelle di JavaFX (25.0.5) stanno in un {@code BitSet}, e la lista degli
 * indici ritrova l'i-esimo ripartendo dal primo quando il suo valore supera il
 * numero delle righe scelte ({@code SelectedIndicesList.get}). Con tutte le
 * righe scelte e altre che entrano in mezzo gli indici si diradano, e
 * succede per metà di loro: leggere la lista una volta costa il quadrato
 * delle righe, e JavaFX la rilegge a ogni cambiamento della scelta. Qui gli
 * indici sono un array crescente, e l'i-esimo si legge e basta.
 *
 * <p>Le righe nuove entrano da {@link #insert}: le scelte si spostano in un
 * passaggio solo, con un avviso solo per gli indici e nessuno per le righe,
 * che sono le stesse. Le righe nuove non diventano scelte.
 */
class LineSelection extends MultipleSelectionModel<String> {
    private static final int[] NONE = new int[0];

    private final TextLines lines;
    private final IntConsumer focus;
    private final IntSupplier focused;
    private final IntConsumer anchor;
    private final Indices indices = new Indices();
    private final Items items = new Items();
    /** Le righe scelte, crescenti. L'array non si modifica: a ogni cambiamento è un altro. */
    private int[] chosen = NONE;

    /**
     * @param focus porta il fuoco su una riga, o lo toglie con -1
     * @param focused la riga col fuoco, o -1
     * @param anchor segna la riga da cui parte Maiusc con le frecce o con il clic
     */
    LineSelection(TextLines lines, IntConsumer focus, IntSupplier focused, IntConsumer anchor) {
        this.lines = lines;
        this.focus = focus;
        this.focused = focused;
        this.anchor = anchor;
        setSelectionMode(SelectionMode.MULTIPLE);
        lines.addListener((ListChangeListener<String>) c -> {
            while (c.next()) {
                // TextLines toglie righe solo sostituendole tutte; quelle in più passano da insert.
                if (c.wasRemoved()) {
                    replaced(c.getRemoved());
                }
            }
        });
    }

    /** Un indice scelto: ogni lettura passa di qui, e la prova le conta. */
    int read(int[] from, int i) {
        return from[i];
    }

    /**
     * Mette righe nella lista ({@link TextLines#insert}) e sposta le scelte e
     * quella corrente. Prima la lista e poi la scelta: la {@code ListView}
     * sposta intanto la riga da cui parte Maiusc+clic, e all'avviso degli
     * indici la trova ancora scelta.
     */
    void insert(int[] at, List<String> added) {
        lines.insert(at, added);
        int count = chosen.length;
        if (added.isEmpty() || count == 0) {
            return;
        }
        int lead = PendingLines.shifted(getSelectedIndex(), at);
        if (read(chosen, count - 1) < at[0]) {
            // Quella corrente può stare dopo tutte le scelte: clearSelection(int) la lascia dov'era.
            setSelectedIndex(lead);
            return;
        }
        int[] moved = new int[count];
        int before = 0;
        int first = -1;
        for (int i = 0; i < count; i++) {
            int index = read(chosen, i);
            while (before < at.length && at[before] - before <= index) {
                before++;
            }
            if (before > 0 && first < 0) {
                first = i;
            }
            moved[i] = index + before;
        }
        change(moved, lead, first, count, count, null);
    }

    /**
     * Le righe sono state sostituite tutte. Se quella corrente ha ancora lo
     * stesso testo restano scelte le righe col testo di prima allo stesso
     * posto, se no nessuna. Il fuoco lo sistema la {@code ListView}.
     */
    private void replaced(List<? extends String> before) {
        if (chosen.length == 0) {
            return;
        }
        int lead = getSelectedIndex();
        int[] kept = unchanged(before, lead)
                ? IntStream.range(0, chosen.length).map(i -> read(chosen, i)).filter(i -> unchanged(before, i)).toArray()
                : NONE;
        replace(kept, kept.length == 0 ? -1 : lead, before);
    }

    private boolean unchanged(List<? extends String> before, int index) {
        return index >= 0 && index < lines.size() && index < before.size()
                && Objects.equals(before.get(index), lines.get(index));
    }

    /** Sceglie queste righe al posto di quelle di prima, e annuncia il solo tratto diverso. */
    private void replace(int[] next, int lead, List<? extends String> before) {
        int from = 0;
        int oldTo = chosen.length;
        int newTo = next.length;
        while (from < oldTo && from < newTo && read(chosen, from) == read(next, from)) {
            from++;
        }
        while (oldTo > from && newTo > from && read(chosen, oldTo - 1) == read(next, newTo - 1)) {
            oldTo--;
            newTo--;
        }
        change(next, lead, from, oldTo, newTo, before);
    }

    /**
     * Le righe scelte diventano {@code next}: il tratto da {@code from} a
     * {@code oldTo} è ora quello da {@code from} a {@code newTo}.
     * {@code before} ha il testo delle righe che non sono più scelte; è null
     * se cambiano gli indici ma non le righe.
     */
    private void change(int[] next, int lead, int from, int oldTo, int newTo, List<? extends String> before) {
        int[] old = chosen;
        int gone = oldTo - from;
        chosen = next;
        setSelectedIndex(lead);
        setSelectedItem(lead >= 0 && lead < lines.size() ? lines.get(lead) : null);
        if (gone == 0 && newTo == from) {
            return;
        }
        // Gli indici di prima si leggono solo se qualcuno li chiede: a ogni pagina sono tutti quelli scelti.
        indices.changed(from, newTo, ReadyChange.view(gone, i -> read(old, from + i)));
        if (before != null) {
            List<String> goneText = new ArrayList<>(gone);
            for (int i = from; i < oldTo; i++) {
                goneText.add(before.get(read(old, i)));
            }
            items.changed(from, newTo, goneText);
        }
    }

    /** La posizione di una riga tra le scelte, o -(dove andrebbe) - 1. */
    private int find(int index) {
        int low = 0;
        int high = chosen.length - 1;
        while (low <= high) {
            int middle = (low + high) >>> 1;
            int value = read(chosen, middle);
            if (value == index) {
                return middle;
            }
            if (value < index) {
                low = middle + 1;
            } else {
                high = middle - 1;
            }
        }
        return -low - 1;
    }

    private boolean valid(int index) {
        return index >= 0 && index < lines.size();
    }

    @Override
    public ObservableList<Integer> getSelectedIndices() {
        return indices;
    }

    @Override
    public ObservableList<String> getSelectedItems() {
        return items;
    }

    @Override
    public void selectIndices(int index, int... more) {
        int[] all = IntStream.concat(IntStream.of(index), more == null ? IntStream.empty() : IntStream.of(more))
                .filter(this::valid).toArray();
        if (all.length == 0) {
            return;
        }
        // L'ultima data è quella corrente.
        int lead = all[all.length - 1];
        if (getSelectionMode() == SelectionMode.SINGLE) {
            clearAndSelect(lead);
            return;
        }
        int[] next = IntStream.concat(Arrays.stream(chosen), Arrays.stream(all)).sorted().distinct().toArray();
        replace(next, lead, lines);
        focus.accept(lead);
    }

    @Override
    public void selectAll() {
        if (getSelectionMode() == SelectionMode.SINGLE || lines.isEmpty()) {
            return;
        }
        int lead = valid(focused.getAsInt()) ? focused.getAsInt() : lines.size() - 1;
        replace(IntStream.range(0, lines.size()).toArray(), lead, lines);
        focus.accept(lead);
    }

    @Override
    public void clearAndSelect(int index) {
        if (!valid(index)) {
            clearSelection();
            return;
        }
        // Prima della scelta, come in JavaFX: se la riga era già scelta l'avviso dice solo quelle tolte,
        // e la ListView terrebbe il punto di partenza di prima.
        anchor.accept(index);
        focus.accept(index);
        replace(new int[] {index}, index, lines);
    }

    @Override
    public void select(int index) {
        if (index == -1) {
            clearSelection();
            return;
        }
        if (!valid(index)) {
            return;
        }
        if (getSelectionMode() == SelectionMode.SINGLE) {
            clearAndSelect(index);
            return;
        }
        // Prima il fuoco: Maiusc+clic parte da lì.
        focus.accept(index);
        int found = find(index);
        if (found >= 0) {
            change(chosen, index, found, found, found, lines);
            return;
        }
        int at = -found - 1;
        int[] next = new int[chosen.length + 1];
        System.arraycopy(chosen, 0, next, 0, at);
        next[at] = index;
        System.arraycopy(chosen, at, next, at + 1, chosen.length - at);
        change(next, index, at, at, at + 1, lines);
    }

    /** La prima riga con questo testo, se c'è. */
    @Override
    public void select(String text) {
        int index = lines.indexOf(text);
        if (index >= 0 && !isSelected(index)) {
            select(index);
        }
    }

    @Override
    public void clearSelection(int index) {
        int at = find(index);
        if (at < 0) {
            return;
        }
        if (chosen.length == 1) {
            clearSelection();
            return;
        }
        int[] next = new int[chosen.length - 1];
        System.arraycopy(chosen, 0, next, 0, at);
        System.arraycopy(chosen, at + 1, next, at, next.length - at);
        // Come in JavaFX, la riga corrente resta quella anche se non è più scelta.
        change(next, getSelectedIndex(), at, at + 1, at, lines);
    }

    @Override
    public void clearSelection() {
        replace(NONE, -1, lines);
        focus.accept(-1);
    }

    @Override
    public boolean isSelected(int index) {
        return find(index) >= 0;
    }

    @Override
    public boolean isEmpty() {
        return chosen.length == 0;
    }

    @Override
    public void selectPrevious() {
        int from = focused.getAsInt();
        if (from == -1) {
            select(lines.size() - 1);
        } else if (from > 0) {
            select(from - 1);
        }
    }

    @Override
    public void selectNext() {
        select(focused.getAsInt() + 1);
    }

    @Override
    public void selectFirst() {
        select(0);
    }

    @Override
    public void selectLast() {
        select(lines.size() - 1);
    }

    private final class Indices extends ObservableListBase<Integer> {
        @Override
        public Integer get(int i) {
            return read(chosen, i);
        }

        @Override
        public int size() {
            return chosen.length;
        }

        void changed(int from, int to, List<Integer> gone) {
            fireChange(ReadyChange.replaced(this, from, to, gone));
        }
    }

    private final class Items extends ObservableListBase<String> {
        @Override
        public String get(int i) {
            return lines.get(read(chosen, i));
        }

        @Override
        public int size() {
            return chosen.length;
        }

        void changed(int from, int to, List<String> gone) {
            fireChange(ReadyChange.replaced(this, from, to, gone));
        }
    }
}
