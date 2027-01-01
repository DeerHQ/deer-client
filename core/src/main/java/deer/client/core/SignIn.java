package deer.client.core;

/**
 * Come si accede al database. Qui non c'è nessun segreto: quello dell'applicazione e i
 * gettoni stanno nell'archivio credenziali del sistema.
 *
 * @param kind il tipo di accesso
 * @param authorizationUrl indirizzo di accesso del servizio di identità (solo browser)
 * @param tokenUrl indirizzo che rilascia il gettone; per l'identità della macchina, quello
 *     del servizio locale dei metadati
 * @param clientId identificativo dell'applicazione presso il servizio di identità
 * @param scope ambito richiesto
 */
public record SignIn(Kind kind, String authorizationUrl, String tokenUrl, String clientId, String scope) {

    /** I tipi di accesso. */
    public enum Kind {
        STANDARD, BROWSER, MACHINE, APPLICATION
    }

    /** Utente e password, come sempre. */
    public static final SignIn STANDARD = new SignIn(Kind.STANDARD, "", "", "", "");

    public SignIn {
        kind = kind == null ? Kind.STANDARD : kind;
        authorizationUrl = Strings.clean(authorizationUrl);
        tokenUrl = Strings.clean(tokenUrl);
        clientId = Strings.clean(clientId);
        scope = Strings.clean(scope);
    }

    /** Vero se l'accesso usa un gettone e non una password. */
    public boolean token() {
        return kind != Kind.STANDARD;
    }
}
