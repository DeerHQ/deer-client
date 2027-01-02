package deer.client.engine;

import java.util.ArrayList;
import java.util.List;
import java.util.function.ToLongFunction;

import deer.client.db.IndexDef;

/** Quanto spazio prenderebbero gli indici proposti, e quali entrano in un limite scelto. */
public final class IndexBudget {
    /** Stima grezza per riga: puntatore e intestazione, più una misura media per colonna. */
    private static final long ROW_BYTES = 12;
    private static final long COLUMN_BYTES = 16;

    private IndexBudget() {}

    public record Selection<T>(List<T> kept, List<T> excluded, long bytes) {}

    public static long estimateBytes(long rows, int columns) {
        return rows * (ROW_BYTES + COLUMN_BYTES * columns);
    }

    /** Nell'ordine dato, dal più utile: entra chi ci sta ancora. */
    public static <T> Selection<T> select(List<T> ranked, ToLongFunction<T> size, long limit) {
        List<T> kept = new ArrayList<>();
        List<T> excluded = new ArrayList<>();
        long total = 0;
        for (T item : ranked) {
            long bytes = size.applyAsLong(item);
            if (bytes >= 0 && total + bytes <= limit) {
                total += bytes;
                kept.add(item);
            } else {
                excluded.add(item);
            }
        }
        return new Selection<>(kept, excluded, total);
    }

    /**
     * Gli indici che il nuovo renderebbe superflui: le loro colonne ne sono l'inizio. Restano fuori gli unici e
     * quelli che sostengono un vincolo.
     */
    public static List<String> redundant(List<IndexDef> existing, List<String> columns) {
        return existing.stream()
                .filter(i -> !i.unique() && !i.constraint() && !i.columns().isEmpty()
                        && i.columns().size() < columns.size())
                .filter(i -> {
                    for (int c = 0; c < i.columns().size(); c++) {
                        if (!i.columns().get(c).equalsIgnoreCase(columns.get(c))) {
                            return false;
                        }
                    }
                    return true;
                })
                .map(IndexDef::name).toList();
    }
}
