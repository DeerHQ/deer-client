package deer.client.app.features;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import javafx.collections.ObservableListBase;

/**
 * Le righe di testo della vista a testo. {@link #insert} mette righe in molti
 * punti della lista con un passaggio solo e un avviso solo: con un
 * ordinamento acceso una pagina si divide in decine di tratti, e un
 * {@code addAll} per tratto sposta ogni volta la coda della lista e avvisa
 * ogni volta la {@code ListView}, la selezione e il fuoco. {@link #setAll}
 * annuncia in un avviso solo prima tutte le righe tolte e poi tutte quelle
 * nuove ({@link ReadyChange#all}).
 */
final class TextLines extends ObservableListBase<String> {
    private List<String> lines = new ArrayList<>();

    @Override
    public String get(int index) {
        return lines.get(index);
    }

    @Override
    public int size() {
        return lines.size();
    }

    /**
     * Mette {@code added.get(i)} alla posizione {@code at[i]} della lista che ne
     * risulta; {@code at} è crescente.
     */
    void insert(int[] at, List<String> added) {
        if (added.isEmpty()) {
            return;
        }
        TextResultsView.insertAt(lines, at, added);
        modCount++;
        beginChange();
        int i = 0;
        while (i < at.length) {
            int j = i + 1;
            while (j < at.length && at[j] == at[j - 1] + 1) {
                j++;
            }
            nextAdd(at[i], at[i] + j - i);
            i = j;
        }
        endChange();
    }

    @Override
    public boolean setAll(Collection<? extends String> all) {
        // La lista di prima passa a chi ascolta com'è, senza copie: da qui non si tocca più.
        List<String> before = Collections.unmodifiableList(lines);
        lines = new ArrayList<>(all);
        modCount++;
        if (!before.isEmpty() || !lines.isEmpty()) {
            fireChange(ReadyChange.all(this, before));
        }
        return true;
    }

    @Override
    public void clear() {
        if (!lines.isEmpty()) {
            setAll(List.of());
        }
    }
}
