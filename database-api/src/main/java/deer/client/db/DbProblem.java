package deer.client.db;

import deer.client.core.Explanation;

/**
 * Gli errori dell'SPI dei database, quelli comuni a più driver, dei tipi del modello, dei documenti NoSQL e
 * dei certificati.
 */
public enum DbProblem implements Explanation.Code {
    HISTOGRAM_WIDTH("Larghezza delle classi non valida: {0}"),
    NUL_CHARACTER("Una stringa non può contenere il carattere nullo"),
    CONTROL_CHARACTER("Il testo ha caratteri di controllo, e per questo database non c'è un modo sicuro di scriverli in SQL"),
    BAD_SESSION_ID("Identificatore di sessione non valido: {0}"),
    NOT_FINITE("Numero non finito: {0}"),
    BAD_TYPE("Tipo non valido: «{0}»"),
    UNKNOWN_TYPE("Tipo sconosciuto: «{0}»"),
    TYPE_WITHOUT_LENGTH("Il tipo {0} non ha lunghezza: «{1}»"),
    SCALE_ONLY_DECIMAL("Solo decimal ha la scala: «{0}»"),
    TEXT_AFTER_ARRAY("Testo dopo la fine dell'array, riga {0}"),
    DOCUMENT_EXPECTED("Atteso un documento «{», riga {0}"),
    UNCLOSED_ARRAY("Array non chiuso"),
    UNCLOSED_DOCUMENT("Documento non chiuso, dalla riga {0}"),
    UNCLOSED_QUOTES("Virgolette non chiuse"),
    NOSQL_READ_ONLY("Connessione in sola lettura: «{0}» non si esegue"),
    NO_CLIENT_KEY("Manca la chiave del certificato del client"),
    NO_CERTIFICATE("Nessun certificato in {0}"),
    ENCRYPTED_CLIENT_KEY("La chiave del client è cifrata: serve una chiave PKCS#8 senza cifratura"),
    CLIENT_KEY_NOT_PKCS8("La chiave del client deve essere PEM PKCS#8 («BEGIN PRIVATE KEY»)"),
    UNKNOWN_CLIENT_KEY("Chiave del client non riconosciuta (RSA, EC o Ed25519)"),
    NO_DATABASE_FILE("Indica il file del database {0}"),
    BAD_QUERY_ID("Identificatore di query non valido: {0}"),
    NAME_REQUIRED("Il nome è obbligatorio."),
    PASSWORD_REQUIRED("Scrivi la password del nuovo utente nei due campi."),
    UNKNOWN_PRIVILEGE("Privilegio sconosciuto: {0}"),
    TABLE_REQUIRED("{0} vuole una tabella."),
    TABLE_OR_INDEX_REQUIRED("{0} vuole una tabella o un indice."),
    BOUNDS_REQUIRED("Scrivi i limiti, per esempio {0}."),
    PASSWORD_IN_ADDRESS("L'indirizzo contiene una password: toglila e scrivila nel campo Password, che "
            + "la salva nell'archivio del sistema"),
    ARRAY_NOT_WRITTEN("Gli elementi della colonna «{0}» di tipo {1} non si possono scrivere a partire dal testo: usa "
            + "un'istruzione SQL"),
    TLS("TLS: {0}");

    private final String italian;

    DbProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "db";
    }
}
