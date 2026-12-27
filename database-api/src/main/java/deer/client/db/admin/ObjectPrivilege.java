package deer.client.db.admin;

/**
 * Un privilegio di un utente o di un ruolo su un oggetto.
 *
 * @param object il nome dell'oggetto, senza schema
 * @param privilege il privilegio, come lo elenca {@link AdminDialect#tablePrivileges()}
 */
public record ObjectPrivilege(String object, String privilege) {}
