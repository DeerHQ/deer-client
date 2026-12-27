package deer.client.app.features;

import java.util.ArrayList;
import java.util.List;

/**
 * Le righe di testo che aspettano il fotogramma, in fondo o in mezzo:
 * per ognuna la posizione che avrà nella lista quando saranno entrate tutte.
 * Le posizioni di una pagina successiva spostano quelle di prima.
 */
final class PendingLines {
    private int[] at = new int[0];
    private List<String> lines = new ArrayList<>();

    boolean isEmpty() {
        return lines.isEmpty();
    }

    /** Le posizioni, crescenti. */
    int[] at() {
        return at;
    }

    /** Il testo, nell'ordine delle posizioni. */
    List<String> lines() {
        return lines;
    }

    void clear() {
        at = new int[0];
        lines = new ArrayList<>();
    }

    /**
     * Una pagina in più: {@code added.get(i)} andrà alla posizione
     * {@code where[i]} (crescente) della lista con queste righe e con quelle
     * già in attesa.
     */
    void add(int[] where, List<String> added) {
        if (added.isEmpty()) {
            return;
        }
        int[] merged = new int[at.length + where.length];
        // Una pagina in fondo si accoda: le righe già in attesa restano dove sono.
        boolean after = at.length == 0 || where[0] > at[at.length - 1];
        if (after) {
            System.arraycopy(at, 0, merged, 0, at.length);
            System.arraycopy(where, 0, merged, at.length, where.length);
            lines.addAll(added);
            at = merged;
            return;
        }
        List<String> text = new ArrayList<>(merged.length);
        int next = 0;
        for (int old = 0; old < at.length; old++) {
            // La riga nuova i va prima di quella vecchia se, senza le nuove prima di lei, non la supera.
            while (next < where.length && where[next] - next <= at[old]) {
                merged[old + next] = where[next];
                text.add(added.get(next++));
            }
            merged[old + next] = at[old] + next;
            text.add(lines.get(old));
        }
        while (next < where.length) {
            merged[at.length + next] = where[next];
            text.add(added.get(next++));
        }
        at = merged;
        lines = text;
    }

    /**
     * Dove finisce la riga che era alla posizione {@code index}, dopo aver
     * inserito righe alle posizioni {@code where} (crescenti, nella lista che
     * ne risulta).
     */
    static int shifted(int index, int[] where) {
        // where[i] - i non decresce: sono quante righe di prima stanno davanti alla riga nuova i.
        int low = 0;
        int high = where.length;
        while (low < high) {
            int middle = (low + high) >>> 1;
            if (where[middle] - middle <= index) {
                low = middle + 1;
            } else {
                high = middle;
            }
        }
        return index + low;
    }
}
