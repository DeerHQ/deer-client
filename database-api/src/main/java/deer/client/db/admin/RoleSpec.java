package deer.client.db.admin;

import deer.client.core.Secret;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.time.temporal.ChronoField;
import java.util.List;
import java.util.Set;

/**
 * Come deve essere un utente o un ruolo dopo un'istruzione di creazione o
 * di modifica.
 *
 * @param name il nome
 * @param host l'host dell'account, vuoto se il motore non lo usa
 * @param canLogin vero per un utente
 * @param options le opzioni accese, con le chiavi di {@link AdminDialect#roleOptions()}
 * @param validUntil la scadenza della password ({@code AAAA-MM-GG}), vuota per nessuna
 * @param connectionLimit le connessioni massime, -1 per nessun limite
 * @param memberOf i ruoli di cui è membro
 * @param password la password nuova, o {@code null} per lasciarla com'è; chi
 *     la passa la chiude dopo l'uso
 */
public record RoleSpec(String name, String host, boolean canLogin, Set<String> options, String validUntil,
        int connectionLimit, List<String> memberOf, Secret password) {
    private static final DateTimeFormatter EXPIRY = DateTimeFormatter.ofPattern("uuuu-MM-dd[ HH:mm[:ss]]")
            .withResolverStyle(ResolverStyle.STRICT);

    /** Normalizza i valori mancanti e copia le collezioni. */
    public RoleSpec {
        name = name == null ? "" : name.strip();
        host = host == null ? "" : host.strip();
        options = options == null ? Set.of() : Set.copyOf(options);
        validUntil = validUntil == null ? "" : validUntil.strip();
        memberOf = memberOf == null ? List.of() : List.copyOf(memberOf);
    }

    /** Vero se c'è una password nuova da impostare. */
    public boolean hasPassword() {
        return password != null && !password.isEmpty();
    }

    /** Una scadenza valida: vuota oppure una data che esiste, {@code AAAA-MM-GG}, con un'ora facoltativa. */
    public static boolean validDate(String text) {
        if (text == null || text.isBlank()) {
            return true;
        }
        try {
            // Nel calendario di PostgreSQL l'anno 0 non c'è.
            return EXPIRY.parse(text.strip()).get(ChronoField.YEAR) > 0;
        } catch (DateTimeParseException e) {
            return false;
        }
    }
}
