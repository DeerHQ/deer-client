package deer.client.db.admin;

/** Che cosa fare con un permesso. */
public enum PermissionAction {
    /** Concedi. */
    GRANT,
    /** Vieta, dove il motore ha i divieti. */
    DENY,
    /** Togli il permesso o il divieto. */
    REVOKE
}
