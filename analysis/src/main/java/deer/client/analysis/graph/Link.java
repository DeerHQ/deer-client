package deer.client.analysis.graph;

import java.util.List;
import java.util.Objects;

/**
 * Una chiave esterna tra due tabelle, vera o virtuale: {@code from}
 * ({@code fromColumns}) punta a {@code to} ({@code toColumns}).
 *
 * @param name il nome del vincolo, vuoto se non c'è
 * @param from la tabella che punta
 * @param fromColumns le sue colonne
 * @param to la tabella puntata
 * @param toColumns le colonne puntate, nello stesso ordine
 * @param virtual vera se la chiave viene dal file delle chiavi virtuali e non dal database
 */
public record Link(String name, TableKey from, List<String> fromColumns, TableKey to, List<String> toColumns,
        boolean virtual) {
    /** Copia le liste. */
    public Link {
        name = name == null ? "" : name;
        Objects.requireNonNull(from, "from");
        Objects.requireNonNull(to, "to");
        fromColumns = List.copyOf(fromColumns);
        toColumns = List.copyOf(toColumns);
    }
}
