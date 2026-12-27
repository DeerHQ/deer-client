package deer.client.transfer;

import deer.client.db.ColumnInfo;
import deer.client.db.IdentityInsert;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;

/**
 * Quali colonne di un risultato riempie il database, e come le tratta l'SQL generato. A una colonna calcolata
 * ({@code GENERATED ALWAYS AS}) un {@code INSERT} o un {@code UPDATE} non può dare un valore, nemmeno quello
 * giusto. Una chiave {@code GENERATED ALWAYS AS IDENTITY} si può inserire, se l'istruzione lo chiede,
 * ma non aggiornare.
 *
 * @param finder date le colonne del risultato, gli indici di quelle calcolate; vuoto se non si può sapere
 * @param unknownNote che cosa dire in un commento SQL, su una riga, quando non si può sapere; vuoto per niente
 * @param identityFinder date le colonne del risultato, gli indici delle chiavi identity
 * @param identityInsert come un {@code INSERT} scrive una chiave identity
 * @param refusedNote che cosa dire in un commento SQL quando il database non la accetta in nessun modo
 */
public record ComputedColumns(Function<List<ColumnInfo>, Optional<Set<Integer>>> finder, String unknownNote,
        Function<List<ColumnInfo>, Set<Integer>> identityFinder, IdentityInsert identityInsert,
        String refusedNote) {

    /** Nessuna colonna calcolata. */
    public static final ComputedColumns NONE = new ComputedColumns(columns -> Optional.of(Set.of()), "");

    /** Solo colonne calcolate, senza chiavi identity. */
    public ComputedColumns(Function<List<ColumnInfo>, Optional<Set<Integer>>> finder, String unknownNote) {
        this(finder, unknownNote, columns -> Set.of(), IdentityInsert.OVERRIDING, "");
    }

    /** Le colonne calcolate, per indice; vuoto se non si può sapere. */
    public Optional<Set<Integer>> in(List<ColumnInfo> columns) {
        return finder.apply(columns);
    }

    /** Le chiavi identity, per indice; nessuna anche se non si può sapere. */
    public Set<Integer> identityIn(List<ColumnInfo> columns) {
        return identityFinder.apply(columns);
    }

    /** Il commento SQL che dice che non si sa, con l'a capo; vuoto se si sa. */
    public String note(List<ColumnInfo> columns) {
        return in(columns).isPresent() ? "" : comment();
    }

    /** Il commento SQL per un {@code INSERT} con una chiave che il database non accetta; vuoto se la accetta. */
    public String refused(List<ColumnInfo> columns) {
        return identityInsert == IdentityInsert.REFUSED && !identityIn(columns).isEmpty() ? line(refusedNote) : "";
    }

    /** {@link #unknownNote()} come riga di commento SQL. */
    String comment() {
        return line(unknownNote);
    }

    private static String line(String note) {
        return note.isEmpty() ? "" : "-- " + note + "\n";
    }
}
