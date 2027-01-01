package deer.client.db.admin;

import deer.client.core.Secret;

/**
 * Un accesso del server da creare.
 *
 * @param name il nome
 * @param kind come si identifica
 * @param password la password, solo per {@link Kind#PASSWORD}; chi la passa la chiude
 * @param certificate il certificato, solo per {@link Kind#CERTIFICATE}
 * @param database il database predefinito, vuoto per quello del server
 * @param language la lingua predefinita, vuota per quella del server
 */
public record LoginSpec(String name, Kind kind, Secret password, String certificate, String database,
        String language) {
    /** Come si identifica l'accesso. */
    public enum Kind {
        /** Con password. */
        PASSWORD,
        /** Con l'identità di dominio. */
        DOMAIN,
        /** Con l'identità aziendale, dove il server la accetta. */
        EXTERNAL,
        /** Da certificato. */
        CERTIFICATE
    }

    /** Normalizza i valori mancanti. */
    public LoginSpec {
        name = name == null ? "" : name.strip();
        certificate = certificate == null ? "" : certificate.strip();
        database = database == null ? "" : database.strip();
        language = language == null ? "" : language.strip();
    }
}
