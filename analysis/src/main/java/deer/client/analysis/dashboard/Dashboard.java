package deer.client.analysis.dashboard;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * Una dashboard: un nome e una griglia di tessere. Si salva in JSON.
 *
 * @param format la versione del formato
 * @param name il nome, unico
 * @param columns le colonne della griglia
 * @param tiles le tessere
 */
public record Dashboard(int format, String name, int columns, List<Tile> tiles) {
    /** Versione del formato del file. */
    public static final int FORMAT = 1;

    /** Normalizza i campi. */
    public Dashboard {
        Objects.requireNonNull(name, "name");
        format = format <= 0 ? FORMAT : format;
        columns = Math.max(1, Math.min(12, columns <= 0 ? 4 : columns));
        tiles = tiles == null ? List.of() : List.copyOf(tiles);
    }

    /** Una dashboard nuova. */
    public static Dashboard of(String name, int columns, List<Tile> tiles) {
        return new Dashboard(FORMAT, name, columns, tiles);
    }

    /** La stessa dashboard con un altro nome. */
    public Dashboard named(String newName) {
        return new Dashboard(format, newName, columns, tiles);
    }

    /** La stessa dashboard con la tessera aggiunta o sostituita (stesso id). */
    public Dashboard with(Tile tile) {
        List<Tile> next = new ArrayList<>(tiles);
        int i = indexOf(tile.id());
        if (i >= 0) {
            next.set(i, tile);
        } else {
            next.add(tile);
        }
        return new Dashboard(format, name, columns, next);
    }

    /** La stessa dashboard senza la tessera. */
    public Dashboard without(String tileId) {
        return new Dashboard(format, name, columns, tiles.stream().filter(t -> !t.id().equals(tileId)).toList());
    }

    /** La stessa dashboard con tutte le tessere sulla connessione data. */
    public Dashboard onConnection(String connectionId) {
        return new Dashboard(format, name, columns, tiles.stream().map(t -> t.onConnection(connectionId)).toList());
    }

    private int indexOf(String id) {
        for (int i = 0; i < tiles.size(); i++) {
            if (tiles.get(i).id().equals(id)) {
                return i;
            }
        }
        return -1;
    }

    /** La prima riga libera sotto tutte le tessere. */
    public int nextFreeRow() {
        return tiles.stream().mapToInt(t -> t.row() + t.rowSpan()).max().orElse(0);
    }
}
