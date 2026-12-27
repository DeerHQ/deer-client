package deer.client.app.grid;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Le corrispondenze di una ricerca nella griglia ({@link GridFind}) e quella
 * corrente. Quando arriva una pagina in fondo alle righe già cercate si cerca
 * solo lì ({@link #extend}): le corrispondenze nuove vanno in fondo, che è
 * l'ordine in cui si leggono, e la corrente resta quella che era. Cercare da
 * capo a ogni pagina costa in proporzione alle righe già caricate. Con
 * un ordinamento le righe nuove finiscono in mezzo: {@link #insert}.
 */
public final class GridMatches {
    private static final GridFind NOTHING = new GridFind("", false, false, false);

    private GridFind query = NOTHING;
    private List<Integer> columns = List.of();
    private final List<GridFind.Match> matches = new ArrayList<>();
    private final Set<Long> cells = new HashSet<>();
    private int rows;
    private int current = -1;

    /**
     * Cerca da capo in tutte le righe: la corrispondenza corrente torna la prima.
     *
     * @param query che cosa cercare
     * @param rows le righe mostrate, con i valori come si vedono
     * @param columns le colonne in cui cercare, nell'ordine in cui si vedono
     */
    public void search(GridFind query, List<? extends List<?>> rows, List<Integer> columns) {
        this.query = query;
        this.columns = List.copyOf(columns);
        this.rows = rows.size();
        matches.clear();
        cells.clear();
        add(query.find(rows, this.columns));
        current = matches.isEmpty() ? -1 : 0;
    }

    /**
     * Vero se le righe da {@code from} in poi si possono solo aggiungere: la
     * ricerca e le colonne sono quelle dell'ultima volta e le righe già
     * cercate sono proprio le prime {@code from}.
     */
    public boolean continues(GridFind query, List<Integer> columns, int from) {
        return from == rows && this.query.equals(query) && this.columns.equals(columns);
    }

    /**
     * Cerca nelle sole righe nuove, che stanno in fondo a quelle già cercate.
     * La corrispondenza corrente non cambia; se non ce n'erano, diventa la
     * prima delle nuove.
     *
     * @param added le righe nuove, con i valori come si vedono
     * @return quante corrispondenze si sono aggiunte
     */
    public int extend(List<? extends List<?>> added) {
        List<GridFind.Match> found = query.find(added, columns, rows);
        rows += added.size();
        add(found);
        if (current < 0 && !matches.isEmpty()) {
            current = 0;
        }
        return found.size();
    }

    /**
     * Cerca nelle sole righe nuove, finite in mezzo a quelle già cercate (una
     * pagina con un ordinamento acceso): le corrispondenze di prima scendono
     * quanto serve, quelle nuove entrano al loro posto. La corrispondenza
     * corrente resta la stessa cella; se non ce n'erano, diventa la prima.
     *
     * @param at le posizioni delle righe nuove dopo l'inserimento, in ordine crescente
     * @param added le righe nuove, nello stesso ordine, con i valori come si vedono
     * @return quante corrispondenze si sono aggiunte
     */
    public int insert(int[] at, List<? extends List<?>> added) {
        List<GridFind.Match> found = query.find(added, columns);
        List<GridFind.Match> merged = new ArrayList<>(matches.size() + found.size());
        int before = 0;
        int next = 0;
        int moved = -1;
        for (int i = 0; i < matches.size(); i++) {
            GridFind.Match m = matches.get(i);
            // La riga inserita numero «before» sta prima di questa se prima di lei ci sono al più m.row() vecchie.
            while (before < at.length && at[before] - before <= m.row()) {
                before++;
            }
            int row = m.row() + before;
            while (next < found.size() && at[found.get(next).row()] < row) {
                merged.add(new GridFind.Match(at[found.get(next).row()], found.get(next++).column()));
            }
            if (i == current) {
                moved = merged.size();
            }
            merged.add(before == 0 ? m : new GridFind.Match(row, m.column()));
        }
        while (next < found.size()) {
            merged.add(new GridFind.Match(at[found.get(next).row()], found.get(next++).column()));
        }
        rows += at.length;
        matches.clear();
        cells.clear();
        add(merged);
        current = moved >= 0 ? moved : matches.isEmpty() ? -1 : 0;
        return found.size();
    }

    private void add(List<GridFind.Match> found) {
        matches.addAll(found);
        for (GridFind.Match m : found) {
            cells.add(key(m.row(), m.column()));
        }
    }

    /** Toglie tutto: la barra si è chiusa. */
    public void clear() {
        query = NOTHING;
        columns = List.of();
        rows = 0;
        matches.clear();
        cells.clear();
        current = -1;
    }

    /** Le corrispondenze, nell'ordine in cui si leggono. */
    public List<GridFind.Match> list() {
        return Collections.unmodifiableList(matches);
    }

    public int size() {
        return matches.size();
    }

    public boolean isEmpty() {
        return matches.isEmpty();
    }

    /** Vero se la cella corrisponde. */
    public boolean contains(int row, int column) {
        return !cells.isEmpty() && cells.contains(key(row, column));
    }

    /** La posizione della corrispondenza corrente, da 0; {@code -1} se non ce ne sono. */
    public int current() {
        return current;
    }

    /** La corrispondenza corrente, o {@code null}. */
    public GridFind.Match currentMatch() {
        return current >= 0 && current < matches.size() ? matches.get(current) : null;
    }

    /** Sceglie la corrispondenza corrente; una posizione oltre l'ultima diventa l'ultima. */
    public void setCurrent(int position) {
        current = matches.isEmpty() ? -1 : Math.max(0, Math.min(position, matches.size() - 1));
    }

    /** Passa alla corrispondenza successiva ({@code +1}) o precedente ({@code -1}), in tondo. */
    public int step(int delta) {
        if (matches.isEmpty()) {
            return -1;
        }
        current = Math.floorMod(current + delta, matches.size());
        return current;
    }

    private static long key(int row, int column) {
        return ((long) row << 32) | (column & 0xffffffffL);
    }
}
