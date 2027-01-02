package deer.client.db.admin;

import java.util.List;
import java.util.Map;

/**
 * I permessi letti dal server.
 *
 * @param permissions i permessi e i divieti diretti
 * @param memberships per ogni utente o ruolo, i ruoli di cui è membro e di cui eredita i permessi
 * @param complete falso se chi legge vede solo una parte: l'elenco non va presentato come completo
 */
public record PermissionList(List<Permission> permissions, Map<String, List<String>> memberships, boolean complete) {
    /** Copia le collezioni. */
    public PermissionList {
        permissions = List.copyOf(permissions);
        memberships = Map.copyOf(memberships);
    }
}
