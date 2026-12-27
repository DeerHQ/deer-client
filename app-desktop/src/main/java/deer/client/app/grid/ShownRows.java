package deer.client.app.grid;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import javafx.beans.property.ObjectProperty;
import javafx.beans.property.ObjectPropertyBase;
import javafx.collections.ListChangeListener.Change;
import javafx.collections.ObservableList;
import javafx.collections.transformation.TransformationList;

/**
 * Le righe che la griglia mostra: quelle della sorgente, filtrate da un
 * predicato e ordinate da un comparatore. Fa da sola il lavoro di una
 * {@code SortedList} sopra una {@code FilteredList}, e avvisa chi ascolta
 * con gli stessi cambiamenti: una permutazione quando cambia il comparatore,
 * tutto tolto e rimesso quando cambia il predicato, aggiunte e rimozioni
 * quando cambia la sorgente.
 *
 * <p>La differenza è nel costo di un'aggiunta. {@code SortedList} tiene per
 * ogni riga la sua posizione e a ogni aggiunta le riscrive tutte, anche
 * senza ordinamento: con un milione di righe una pagina costava millisecondi. Qui:
 *
 * <ul>
 * <li>senza predicato e senza comparatore non c'è nessuna tabella: la lista
 *     è la sorgente, e un'aggiunta costa quanto dirlo a chi ascolta;</li>
 * <li>con il solo predicato si provano le righe nuove, e quelle che passano
 *     vanno in fondo;</li>
 * <li>con un comparatore le righe nuove si ordinano tra loro e si fondono
 *     con le altre in un passaggio: una ricerca binaria per riga nuova e uno
 *     spostamento di interi, senza riordinare né riscrivere il resto.</li>
 * </ul>
 *
 * <p>Tra righe uguali per il comparatore l'ordine è quello di
 * {@code SortedList} quando si ordina (resta quello che si vedeva) e quando
 * si filtra (quello della sorgente); una riga aggiunta dopo va in fondo alle
 * sue uguali, dove {@code SortedList} la mette in un punto qualsiasi tra
 * loro.
 *
 * <p>Come le liste di JavaFX, si usa da un solo thread.
 *
 * @param <E> il tipo di una riga
 */
public final class ShownRows<E> extends TransformationList<E, E> {
    /** Sotto queste righe un tratto si ordina per inserimento. */
    private static final int INSERTION_BELOW = 8;

    /**
     * Per ogni posizione mostrata, l'indice nella sorgente; {@code null}
     * quando la lista è la sorgente (nessun predicato, nessun comparatore).
     * Può essere più lungo di {@link #size}.
     */
    private int[] index;
    private int size;
    /** Le righe della sorgente di cui {@link #index} tiene conto: la segue cambiamento per cambiamento. */
    private int sourceSize;
    private Predicate<? super E> predicate;
    private final ObjectProperty<Comparator<? super E>> comparator = new ObjectPropertyBase<>() {
        @Override
        protected void invalidated() {
            resort(get());
        }

        @Override
        public Object getBean() {
            return ShownRows.this;
        }

        @Override
        public String getName() {
            return "comparator";
        }
    };

    public ShownRows(ObservableList<? extends E> source) {
        super(source);
        sourceSize = source.size();
        size = sourceSize;
    }

    /**
     * Il comparatore delle righe; {@code null} le lascia nell'ordine della
     * sorgente. Di solito è legato a quello della tabella.
     */
    public ObjectProperty<Comparator<? super E>> comparatorProperty() {
        return comparator;
    }

    public Comparator<? super E> getComparator() {
        return comparator.get();
    }

    public void setComparator(Comparator<? super E> value) {
        comparator.set(value);
    }

    public Predicate<? super E> getPredicate() {
        return predicate;
    }

    /**
     * Cambia il predicato; {@code null} mostra tutte le righe. Come con
     * {@code FilteredList}: se l'oggetto è quello di prima non succede
     * niente, altrimenti le righe si provano tutte da capo e chi ascolta le
     * vede tolte e rimesse, anche quando restano le stesse.
     */
    public void setPredicate(Predicate<? super E> value) {
        if (value == predicate) {
            return;
        }
        predicate = value;
        List<E> before = hasListeners() ? new ArrayList<>(this) : null;
        rebuild();
        if (before != null) {
            beginChange();
            nextRemove(0, before);
            nextAdd(0, size);
            endChange();
        }
    }

    /** Vero se la lista è la sorgente: nessun predicato e nessun comparatore. */
    public boolean isPlain() {
        return index == null;
    }

    @Override
    public E get(int i) {
        if (i < 0 || i >= size) {
            throw new IndexOutOfBoundsException("Index: " + i + ", Size: " + size);
        }
        return getSource().get(index == null ? i : index[i]);
    }

    @Override
    public int size() {
        return size;
    }

    @Override
    public int getSourceIndex(int i) {
        if (i < 0 || i >= size) {
            throw new IndexOutOfBoundsException("Index: " + i + ", Size: " + size);
        }
        return index == null ? i : index[i];
    }

    @Override
    public int getViewIndex(int sourceIndex) {
        if (index == null) {
            return sourceIndex >= 0 && sourceIndex < size ? sourceIndex : -1;
        }
        if (comparator.get() == null) {
            int at = Arrays.binarySearch(index, 0, size, sourceIndex);
            return at >= 0 ? at : -1;
        }
        for (int i = 0; i < size; i++) {
            if (index[i] == sourceIndex) {
                return i;
            }
        }
        return -1;
    }

    // ------------------------------------------------------------------ predicato e comparatore

    /** Rifà la tabella dalla sorgente: filtra, poi ordina. */
    private void rebuild() {
        List<? extends E> source = getSource();
        Comparator<? super E> order = comparator.get();
        sourceSize = source.size();
        if (predicate == null && order == null) {
            index = null;
            size = sourceSize;
            return;
        }
        int[] built = new int[sourceSize];
        int n = 0;
        if (predicate == null) {
            while (n < sourceSize) {
                built[n] = n;
                n++;
            }
        } else {
            int i = 0;
            for (E row : source) {
                if (predicate.test(row)) {
                    built[n++] = i;
                }
                i++;
            }
        }
        if (order != null) {
            sort(built, n, source, order);
        }
        index = built;
        size = n;
    }

    /**
     * Il comparatore è cambiato: le righe mostrate restano le stesse, in un
     * altro ordine. Si riparte dall'ordine che si vede, così le righe uguali
     * per il comparatore nuovo restano come erano; senza comparatore si
     * torna all'ordine della sorgente.
     */
    private void resort(Comparator<? super E> order) {
        if (index == null && order == null) {
            return;
        }
        int n = size;
        int[] before = index;
        int[] after;
        if (order == null) {
            if (predicate == null) {
                after = null;
            } else {
                after = Arrays.copyOf(before, n);
                Arrays.sort(after);
            }
        } else {
            after = new int[n];
            if (before == null) {
                for (int i = 0; i < n; i++) {
                    after[i] = i;
                }
            } else {
                System.arraycopy(before, 0, after, 0, n);
            }
            sort(after, n, getSource(), order);
        }
        index = after;
        if (!hasListeners()) {
            return;
        }
        // Dove è finita ogni riga: dalla posizione di prima a quella di adesso, passando per la sorgente.
        int[] shownAt = new int[sourceSize];
        for (int i = 0; i < n; i++) {
            shownAt[after == null ? i : after[i]] = i;
        }
        int[] moved = new int[n];
        for (int i = 0; i < n; i++) {
            moved[i] = shownAt[before == null ? i : before[i]];
        }
        beginChange();
        nextPermutation(0, n, moved);
        endChange();
    }

    // ------------------------------------------------------------------------- la sorgente cambia

    @Override
    protected void sourceChanged(Change<? extends E> c) {
        beginChange();
        while (c.next()) {
            if (c.wasPermutated()) {
                permuted(c);
            } else if (c.wasUpdated()) {
                updated(c);
            } else {
                if (c.wasRemoved()) {
                    removed(c);
                }
                if (c.wasAdded()) {
                    added(c);
                }
            }
        }
        endChange();
    }

    private void removed(Change<? extends E> c) {
        int from = c.getFrom();
        List<? extends E> gone = c.getRemoved();
        int count = gone.size();
        if (index == null) {
            nextRemove(from, gone);
            sourceSize -= count;
            size = sourceSize;
            return;
        }
        if (from == 0 && count == sourceSize) {
            // Tutta la sorgente (setAll, clear): le righe mostrate vanno via insieme.
            List<E> shown = new ArrayList<>(size);
            for (int i = 0; i < size; i++) {
                shown.add(gone.get(index[i]));
            }
            nextRemove(0, shown);
            size = 0;
            sourceSize = 0;
            return;
        }
        int end = from + count;
        int kept = 0;
        for (int i = 0; i < size; i++) {
            int s = index[i];
            if (s >= from && s < end) {
                // «kept» è la posizione di questa riga ora che quelle tolte prima non ci sono più.
                nextRemove(kept, gone.get(s - from));
            } else {
                index[kept++] = s >= end ? s - count : s;
            }
        }
        size = kept;
        sourceSize -= count;
    }

    private void added(Change<? extends E> c) {
        int from = c.getFrom();
        int to = c.getTo();
        int count = to - from;
        if (index == null) {
            nextAdd(from, to);
            sourceSize += count;
            size = sourceSize;
            return;
        }
        if (from < sourceSize) {
            // In mezzo alla sorgente: le righe dopo scalano.
            for (int i = 0; i < size; i++) {
                if (index[i] >= from) {
                    index[i] += count;
                }
            }
        }
        sourceSize += count;
        List<? extends E> source = c.getList();
        int[] fresh = new int[count];
        int n = 0;
        for (int s = from; s < to; s++) {
            if (predicate == null || predicate.test(source.get(s))) {
                fresh[n++] = s;
            }
        }
        if (n == 0) {
            return;
        }
        Comparator<? super E> order = comparator.get();
        if (order != null) {
            sort(fresh, n, source, order);
        }
        // Dove va ogni riga nuova tra quelle di prima; le posizioni non tornano mai indietro.
        int[] at = new int[n];
        int low = 0;
        for (int j = 0; j < n; j++) {
            low = order == null ? firstNotBelow(fresh[j], low) : firstAbove(source, source.get(fresh[j]), order, low);
            at[j] = low;
        }
        if (index.length < size + n) {
            index = Arrays.copyOf(index, Math.max(size + n, size + (size >> 1) + 16));
        }
        // Dal fondo: ogni tratto delle righe di prima si sposta una volta sola.
        int tail = size;
        for (int j = n - 1; j >= 0; j--) {
            System.arraycopy(index, at[j], index, at[j] + j + 1, tail - at[j]);
            index[at[j] + j] = fresh[j];
            tail = at[j];
        }
        size += n;
        int start = 0;
        for (int j = 1; j <= n; j++) {
            if (j == n || at[j] != at[start]) {
                nextAdd(at[start] + start, at[start] + j);
                start = j;
            }
        }
    }

    /** La prima posizione, da {@code low}, con un indice di sorgente non minore di {@code s}. */
    private int firstNotBelow(int s, int low) {
        int lo = low;
        int hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (index[mid] < s) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** La prima posizione, da {@code low}, con una riga che viene dopo {@code row}: dopo le sue uguali. */
    private int firstAbove(List<? extends E> source, E row, Comparator<? super E> order, int low) {
        int lo = low;
        int hi = size;
        while (lo < hi) {
            int mid = (lo + hi) >>> 1;
            if (order.compare(source.get(index[mid]), row) <= 0) {
                lo = mid + 1;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /**
     * La sorgente è stata riordinata. Senza tabella la permutazione è la
     * stessa; altrimenti le righe mostrate si tolgono e si rimettono.
     */
    private void permuted(Change<? extends E> c) {
        int from = c.getFrom();
        int to = c.getTo();
        if (index == null) {
            int[] moved = new int[to - from];
            for (int i = from; i < to; i++) {
                moved[i - from] = c.getPermutation(i);
            }
            nextPermutation(from, to, moved);
            return;
        }
        List<? extends E> source = c.getList();
        List<E> shown = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            int s = index[i];
            shown.add(source.get(s >= from && s < to ? c.getPermutation(s) : s));
        }
        nextRemove(0, shown);
        rebuild();
        nextAdd(0, size);
    }

    /**
     * Una riga della sorgente dice di essere cambiata (succede solo con un
     * estrattore, che la griglia non usa): lo si riferisce per le righe
     * mostrate, senza provare di nuovo il predicato né riordinare.
     */
    private void updated(Change<? extends E> c) {
        for (int s = c.getFrom(); s < c.getTo(); s++) {
            int at = getViewIndex(s);
            if (at >= 0) {
                nextUpdate(at);
            }
        }
    }

    // ------------------------------------------------------------------------------ ordinamento

    /**
     * Ordina {@code a[0..n)}, indici di righe di {@code rows}, con una
     * fusione stabile: le righe uguali restano nell'ordine in cui erano.
     * Un tratto già in ordine costa un confronto per riga.
     */
    private static <E> void sort(int[] a, int n, List<? extends E> rows, Comparator<? super E> order) {
        if (n < 2) {
            return;
        }
        sort(a, new int[n], 0, n, rows, order);
    }

    private static <E> void sort(int[] a, int[] spare, int lo, int hi, List<? extends E> rows,
            Comparator<? super E> order) {
        if (hi - lo < INSERTION_BELOW) {
            for (int i = lo + 1; i < hi; i++) {
                int moving = a[i];
                E row = rows.get(moving);
                int j = i;
                while (j > lo && order.compare(rows.get(a[j - 1]), row) > 0) {
                    a[j] = a[j - 1];
                    j--;
                }
                a[j] = moving;
            }
            return;
        }
        int mid = (lo + hi) >>> 1;
        sort(a, spare, lo, mid, rows, order);
        sort(a, spare, mid, hi, rows, order);
        if (order.compare(rows.get(a[mid - 1]), rows.get(a[mid])) <= 0) {
            return;
        }
        System.arraycopy(a, lo, spare, lo, mid - lo);
        int left = lo;
        int right = mid;
        int out = lo;
        while (left < mid && right < hi) {
            // A parità vince la sinistra: è la stabilità.
            if (order.compare(rows.get(a[right]), rows.get(spare[left])) < 0) {
                a[out++] = a[right++];
            } else {
                a[out++] = spare[left++];
            }
        }
        while (left < mid) {
            a[out++] = spare[left++];
        }
    }
}
