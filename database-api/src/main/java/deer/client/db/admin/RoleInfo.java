package deer.client.db.admin;

import deer.client.db.DbText;

import java.util.List;
import java.util.Set;

/**
 * Un utente o un ruolo del server, come lo legge il plugin.
 *
 * @param name il nome
 * @param host l'host da cui l'utente si collega, per i motori che lo hanno
 *     nel nome dell'account; vuoto altrimenti
 * @param canLogin vero per un utente (si collega), falso per un ruolo
 * @param options le opzioni accese, con le chiavi di {@link AdminDialect#roleOptions()}
 * @param validUntil la scadenza della password, vuota se non c'è
 * @param connectionLimit le connessioni massime, -1 per nessun limite
 * @param memberOf i ruoli di cui è membro
 */
public record RoleInfo(String name, String host, boolean canLogin, Set<String> options, String validUntil,
        int connectionLimit, List<String> memberOf) {

    /** Normalizza i valori mancanti e copia le collezioni. */
    public RoleInfo {
        host = host == null ? "" : host;
        options = options == null ? Set.of() : Set.copyOf(options);
        validUntil = validUntil == null ? "" : validUntil;
        memberOf = memberOf == null ? List.of() : List.copyOf(memberOf);
    }

    /** Il nome da mostrare: {@code nome@host} se c'è l'host. */
    public String displayName() {
        return host.isEmpty() ? name : name + "@" + host;
    }

    /**
     * Il dettaglio per il navigator: utente o ruolo, in italiano, e le opzioni accese. L'applicazione
     * traduce la prima parola.
     */
    public String detail() {
        StringBuilder sb = new StringBuilder((canLogin ? DbText.USER : DbText.ROLE).italian());
        options.stream().sorted().forEach(o -> sb.append(", ").append(o.toLowerCase(java.util.Locale.ROOT)));
        return sb.toString();
    }
}
