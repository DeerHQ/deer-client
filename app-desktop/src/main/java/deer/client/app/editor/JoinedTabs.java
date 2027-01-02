package deer.client.app.editor;

import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;
import javafx.collections.ListChangeListener;
import javafx.collections.ObservableList;
import javafx.collections.ObservableListBase;

/**
 * Due elenchi visti come uno, il primo davanti al secondo. Le modifiche vanno
 * all'elenco che tiene la posizione, e gli avvisi tornano spostati del posto:
 * il resto della finestra continua a ragionare su un elenco solo.
 */
final class JoinedTabs<T> extends ObservableListBase<T> {
    private final ObservableList<T> first;
    private final ObservableList<T> second;
    private final Supplier<ObservableList<T>> target;

    /** @param target l'elenco in coda al quale va un elemento aggiunto senza posizione */
    JoinedTabs(ObservableList<T> first, ObservableList<T> second, Supplier<ObservableList<T>> target) {
        this.first = first;
        this.second = second;
        this.target = target;
        first.addListener((ListChangeListener<T>) c -> forward(c, false));
        second.addListener((ListChangeListener<T>) c -> forward(c, true));
    }

    private void forward(ListChangeListener.Change<? extends T> change, boolean after) {
        beginChange();
        while (change.next()) {
            int offset = after ? first.size() : 0;
            int from = offset + change.getFrom();
            if (change.wasPermutated()) {
                int[] moved = new int[change.getTo() - change.getFrom()];
                for (int i = 0; i < moved.length; i++) {
                    moved[i] = offset + change.getPermutation(change.getFrom() + i);
                }
                nextPermutation(from, offset + change.getTo(), moved);
            } else if (change.wasReplaced()) {
                nextReplace(from, offset + change.getTo(), new ArrayList<T>(change.getRemoved()));
            } else if (change.wasRemoved()) {
                nextRemove(from, new ArrayList<T>(change.getRemoved()));
            } else if (change.wasAdded()) {
                nextAdd(from, offset + change.getTo());
            }
        }
        endChange();
    }

    @Override
    public T get(int index) {
        return index < first.size() ? first.get(index) : second.get(index - first.size());
    }

    @Override
    public int size() {
        return first.size() + second.size();
    }

    @Override
    public boolean add(T element) {
        return target.get().add(element);
    }

    @Override
    public void add(int index, T element) {
        if (index <= first.size()) {
            first.add(index, element);
        } else {
            second.add(index - first.size(), element);
        }
    }

    @Override
    public T set(int index, T element) {
        return index < first.size() ? first.set(index, element) : second.set(index - first.size(), element);
    }

    @Override
    public T remove(int index) {
        return index < first.size() ? first.remove(index) : second.remove(index - first.size());
    }

    @Override
    public boolean remove(Object element) {
        return first.remove(element) || second.remove(element);
    }

    @Override
    public boolean removeAll(java.util.Collection<?> elements) {
        return first.removeAll(elements) | second.removeAll(elements);
    }

    /** Le parti, per chi deve sapere dove sta un elemento. */
    List<T> part(int index) {
        return index == 0 ? first : second;
    }
}
