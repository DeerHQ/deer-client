package deer.client.analysis.dashboard;

import deer.client.db.DatabasePlugin;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;

/**
 * I modelli di dashboard costruiti con le query del plugin della
 * connessione: «Server» (sessioni, transazioni, letture, cache, spazio,
 * tabelle più grandi) e «Tabelle» (tabelle più grandi e quelle cresciute
 * di più). Una tessera la cui query il motore non ha resta fuori.
 */
public final class DashboardTemplates {
    /** I nomi dei modelli e i titoli delle tessere. */
    public enum Text {
        SERVER("Server"),
        TABLES("Tabelle"),
        SESSIONS("Sessioni attive"),
        TRANSACTIONS("Transazioni al secondo"),
        READS("Letture al secondo"),
        CACHE_READS("Letture dalla cache"),
        DATABASE_SIZE("Spazio del database"),
        LARGEST_TABLES("Tabelle più grandi (byte)"),
        MOST_ROWS("Tabelle con più righe (stima)"),
        ROWS_AND_SIZE("Righe e spazio"),
        GROWTH("Tabelle cresciute di più (30 giorni)");

        private final String italian;

        Text(String italian) {
            this.italian = italian;
        }

        /** Il testo italiano. */
        public String italian() {
            return italian;
        }
    }

    private DashboardTemplates() {}

    /**
     * Il modello «Server» per la connessione.
     *
     * @param words i nomi e i titoli: li dà chi crea la dashboard, nella sua lingua, e si salvano così
     */
    public static Dashboard server(DatabasePlugin plugin, String connectionId, String connectionName,
            Function<Text, String> words) {
        List<Tile> tiles = new ArrayList<>();
        Optional<String> stats = plugin.statsQuery();
        if (stats.isPresent()) {
            tiles.add(new Tile("sessioni", words.apply(Text.SESSIONS), Tile.Source.SQL, connectionId, stats.get(),
                    Tile.Viz.LINE, 5, 0, 0, 2, 1, 0, 0, false, 0, 100, ""));
            tiles.add(new Tile("transazioni", words.apply(Text.TRANSACTIONS), Tile.Source.SQL, connectionId,
                    stats.get(), Tile.Viz.LINE, 5, 2, 0, 2, 1, 1, 0, true, 0, 100, ""));
            tiles.add(new Tile("letture", words.apply(Text.READS), Tile.Source.SQL, connectionId, stats.get(),
                    Tile.Viz.LINE, 5, 0, 1, 2, 1, 2, 0, true, 0, 100, ""));
        }
        int row = stats.isPresent() ? 1 : 0;
        int column = stats.isPresent() ? 2 : 0;
        Optional<String> cache = plugin.cacheHitQuery();
        if (cache.isPresent()) {
            tiles.add(new Tile("cache", words.apply(Text.CACHE_READS), Tile.Source.SQL, connectionId, cache.get(),
                    Tile.Viz.GAUGE, 10, column, row, 1, 1, 0, 0, false, 0, 100, "%"));
            column++;
        }
        Optional<String> size = plugin.databaseSizeQuery();
        if (size.isPresent()) {
            tiles.add(new Tile("spazio", words.apply(Text.DATABASE_SIZE), Tile.Source.SQL, connectionId, size.get(),
                    Tile.Viz.NUMBER, 60, column, row, 1, 1, 0, 0, false, 0, 100, "bytes"));
        }
        int next = tiles.stream().mapToInt(t -> t.row() + t.rowSpan()).max().orElse(0);
        plugin.biggestTablesQuery(10).ifPresent(q -> tiles.add(new Tile("grandi", words.apply(Text.LARGEST_TABLES),
                Tile.Source.SQL, connectionId, q, Tile.Viz.BAR, 300, 0, next, 4, 2, 3, 1, false, 0, 100, "bytes")));
        return Dashboard.of(words.apply(Text.SERVER) + " · " + connectionName, 4, tiles);
    }

    /** Il modello «Tabelle» per la connessione; {@code words} come in {@link #server}. */
    public static Dashboard tables(DatabasePlugin plugin, String connectionId, String connectionName,
            Function<Text, String> words) {
        List<Tile> tiles = new ArrayList<>();
        plugin.largestTablesQuery(15).ifPresent(q -> {
            tiles.add(new Tile("righe", words.apply(Text.MOST_ROWS), Tile.Source.SQL, connectionId, q,
                    Tile.Viz.BAR, 300, 0, 0, 2, 2, 2, 1, false, 0, 100, ""));
            tiles.add(new Tile("elenco", words.apply(Text.ROWS_AND_SIZE), Tile.Source.SQL, connectionId, q,
                    Tile.Viz.TABLE, 300, 2, 0, 2, 2, 0, 0, false, 0, 100, ""));
        });
        int next = tiles.isEmpty() ? 0 : 2;
        tiles.add(new Tile("crescita", words.apply(Text.GROWTH), Tile.Source.GROWTH, connectionId, "",
                Tile.Viz.BAR, 0, 0, next, 4, 2, 0, 0, false, 0, 100, ""));
        return Dashboard.of(words.apply(Text.TABLES) + " · " + connectionName, 4, tiles);
    }
}
