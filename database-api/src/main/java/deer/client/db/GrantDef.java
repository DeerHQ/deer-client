package deer.client.db;

/**
 * Un permesso concesso su un oggetto, come lo descrive
 * {@link java.sql.DatabaseMetaData#getTablePrivileges}.
 *
 * @param grantee chi lo riceve
 * @param privilege il permesso: {@code SELECT}, {@code INSERT}, {@code UPDATE}...
 * @param grantor chi lo ha concesso, vuoto se il database non lo dice
 * @param grantable vero se chi lo riceve può concederlo ad altri
 */
public record GrantDef(String grantee, String privilege, String grantor, boolean grantable) {

    /** Sostituisce i valori mancanti con stringhe vuote. */
    public GrantDef {
        grantee = grantee == null ? "" : grantee;
        privilege = privilege == null ? "" : privilege;
        grantor = grantor == null ? "" : grantor;
    }
}
