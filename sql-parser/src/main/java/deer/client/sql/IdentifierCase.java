package deer.client.sql;

import java.util.Collection;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Come un database legge un nome scritto in una query: serve a dire quale
 * oggetto ha letto il server, prima di scriverci. Nel dubbio non sceglie.
 */
public enum IdentifierCase {
    /** Senza virgolette diventa minuscolo, tra virgolette resta com'è (PostgreSQL). */
    LOWER,
    /** Senza virgolette diventa maiuscolo, tra virgolette resta com'è (Oracle, Snowflake). */
    UPPER,
    /** Sempre com'è scritto: le maiuscole contano (ClickHouse). */
    EXACT,
    /**
     * Il nome scritto, così com'è, porta il server all'oggetto giusto: le maiuscole non contano, o
     * quando contano vanno scritte uguali (MySQL, SQL Server, SQLite, DuckDB, Trino).
     */
    PRESERVED,
    /** Non si sa, perché dipende dalla configurazione: si sceglie solo se non c'è altra possibilità. */
    UNKNOWN;

    /**
     * Il nome com'è nel database, quando lo si sa anche senza il catalogo.
     *
     * @param written il nome scritto, senza virgolette
     * @param quoted vero se era tra virgolette, o se è già il nome del database
     * @return vuoto se non lo si sa
     */
    public Optional<String> stored(String written, boolean quoted) {
        return switch (this) {
            case LOWER -> Optional.of(quoted ? written : lowerAscii(written));
            case UPPER -> Optional.of(quoted ? written : written.toUpperCase(Locale.ROOT));
            case EXACT, PRESERVED -> Optional.of(written);
            case UNKNOWN -> quoted ? Optional.of(written) : Optional.empty();
        };
    }

    /**
     * Il nome, tra quelli dati, che il server ha inteso.
     *
     * @param written il nome scritto, senza virgolette
     * @param quoted vero se era tra virgolette, o se è già il nome del database
     * @param names i nomi che ci sono
     * @return vuoto se non c'è, o se più nomi possono essere quello
     */
    public Optional<String> resolve(String written, boolean quoted, Collection<String> names) {
        if (this == LOWER || this == UPPER || this == EXACT) {
            return stored(written, quoted).filter(names::contains);
        }
        if ((this == PRESERVED || quoted) && names.contains(written)) {
            return Optional.of(written);
        }
        List<String> similar = names.stream().filter(n -> n.equalsIgnoreCase(written)).toList();
        return similar.size() == 1 ? Optional.of(similar.getFirst()) : Optional.empty();
    }

    /** PostgreSQL con UTF-8 abbassa solo le lettere ASCII: {@code Città È} diventa {@code città È}. */
    private static String lowerAscii(String s) {
        StringBuilder out = new StringBuilder(s);
        for (int i = 0; i < out.length(); i++) {
            char c = out.charAt(i);
            if (c >= 'A' && c <= 'Z') {
                out.setCharAt(i, (char) (c + ('a' - 'A')));
            }
        }
        return out.toString();
    }
}
