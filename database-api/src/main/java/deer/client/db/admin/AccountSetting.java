package deer.client.db.admin;

/** Le impostazioni di un utente che alcuni motori hanno. */
public enum AccountSetting {
    /** Lo schema predefinito. */
    DEFAULT_SCHEMA,
    /** Il profilo con limiti di risorse e regole della password. */
    PROFILE,
    /** Il tablespace predefinito. */
    DEFAULT_TABLESPACE,
    /** Il tablespace temporaneo. */
    TEMPORARY_TABLESPACE,
    /** La quota su un tablespace. */
    QUOTA,
    /** I ruoli attivi al collegamento. */
    DEFAULT_ROLE
}
