package deer.client.db;

import java.util.Objects;

/**
 * Una colonna da aggregare in {@link DatabasePlugin#aggregateQuery}.
 *
 * @param function la funzione
 * @param column il nome della colonna del risultato, non quotato; {@code *} con {@code COUNT}
 *     conta le righe
 * @param alias il nome della colonna calcolata, non quotato
 */
public record AggregateColumn(Aggregation function, String column, String alias) {
    /** Nessuna parte è {@code null}. */
    public AggregateColumn {
        Objects.requireNonNull(function, "function");
        Objects.requireNonNull(column, "column");
        Objects.requireNonNull(alias, "alias");
    }
}
