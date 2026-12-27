package deer.client.db.admin;

import java.util.List;
import java.util.Objects;

/**
 * Un'istruzione di amministrazione, con il testo da eseguire e quello da
 * mostrare. Sono diversi quando l'istruzione porta un segreto, come la
 * password di un utente: l'anteprima, i messaggi d'errore e i log vedono
 * solo {@link #shown()}, con il segreto sostituito da {@link #MASK}.
 * {@link #toString()} restituisce il testo mostrato.
 *
 * @param sql il testo da eseguire, che può contenere il segreto
 * @param shown il testo da mostrare, senza segreti
 * @param hidden i frammenti segreti di {@code sql}, da togliere anche dai
 *     messaggi d'errore del database
 */
public record AdminStatement(String sql, String shown, List<String> hidden) {
    /** Ciò che si mostra al posto di un segreto. */
    public static final String MASK = "********";

    /** Controlla i valori e copia la lista. */
    public AdminStatement {
        Objects.requireNonNull(sql, "sql");
        Objects.requireNonNull(shown, "shown");
        hidden = hidden == null ? List.of() : hidden.stream().filter(h -> h != null && !h.isEmpty()).toList();
    }

    /** Un'istruzione senza segreti: si mostra com'è. */
    public static AdminStatement of(String sql) {
        return new AdminStatement(sql, sql, List.of());
    }

    /** Le istruzioni senza segreti, una per testo. */
    public static List<AdminStatement> of(List<String> sql) {
        return sql.stream().map(AdminStatement::of).toList();
    }

    /** Vero se l'istruzione porta un segreto. */
    public boolean hasSecret() {
        return !hidden.isEmpty();
    }

    /**
     * Toglie i segreti da un testo, per esempio dal messaggio d'errore del
     * database, che a volte ripete un pezzo dell'istruzione.
     */
    public String scrub(String text) {
        if (text == null) {
            return "";
        }
        String out = text;
        for (String h : hidden) {
            out = out.replace(h, MASK);
        }
        return out;
    }

    @Override
    public String toString() {
        return shown;
    }
}
