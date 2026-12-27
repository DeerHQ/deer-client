package deer.client.app.grid;

import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.function.BiPredicate;

/** Dove va la modifica da tastiera nella griglia: la cella dopo, quella prima, la prima di una riga nuova. */
public final class CellPath {
    private CellPath() {}

    /** Una cella: la riga mostrata e la colonna del risultato. */
    public record Cell(int row, int column) {}

    /**
     * La cella modificabile più vicina a {@code from} nel verso dato, riga per
     * riga: dopo l'ultima colonna viene la prima della riga dopo. Vuota alla
     * fine (o all'inizio) della griglia.
     *
     * @param columns le colonne visibili, nell'ordine in cui si vedono
     * @param rows quante righe sono mostrate
     * @param editable se la cella di una riga e di una colonna si modifica
     */
    public static Optional<Cell> next(Cell from, List<Integer> columns, int rows, boolean forward,
            BiPredicate<Integer, Integer> editable) {
        int step = forward ? 1 : -1;
        int row = from.row();
        int at = columns.indexOf(from.column());
        if (at < 0) {
            return Optional.empty();
        }
        while (true) {
            at += step;
            if (at < 0 || at >= columns.size()) {
                row += step;
                at = forward ? 0 : columns.size() - 1;
            }
            if (row < 0 || row >= rows) {
                return Optional.empty();
            }
            if (editable.test(row, columns.get(at))) {
                return Optional.of(new Cell(row, columns.get(at)));
            }
        }
    }

    /** La prima colonna visibile da scrivere in una riga nuova: modificabile, e non riempita dal database. */
    public static OptionalInt firstToWrite(List<Integer> columns, Set<Integer> editable, Set<Integer> automatic) {
        return columns.stream().filter(c -> editable.contains(c) && !automatic.contains(c))
                .mapToInt(Integer::intValue).findFirst();
    }
}
