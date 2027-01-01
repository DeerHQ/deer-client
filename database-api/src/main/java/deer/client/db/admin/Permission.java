package deer.client.db.admin;

/**
 * Un permesso o un divieto diretto.
 *
 * @param grantee l'utente o il ruolo che lo riceve
 * @param on l'oggetto
 * @param privilege il privilegio, come lo scrive il motore
 * @param denied vero per un divieto
 * @param grantable vero se chi lo riceve può concederlo ad altri
 * @param grantor chi lo ha concesso, vuoto se il server non lo dice
 */
public record Permission(String grantee, Securable on, String privilege, boolean denied, boolean grantable,
        String grantor) {
    /** Normalizza chi concede. */
    public Permission {
        grantor = grantor == null ? "" : grantor;
    }
}
