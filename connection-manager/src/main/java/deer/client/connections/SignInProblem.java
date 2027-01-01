package deer.client.connections;

import deer.client.core.Explanation;

/** I motivi per cui l'accesso con l'identità aziendale non riesce ({@link SignInService}). */
public enum SignInProblem implements Explanation.Code {
    CANCELLED("Accesso annullato o non completato nel browser."),
    SECOND_FACTOR("Il servizio di identità chiede il secondo fattore, che non è stato completato."),
    EXPIRED("L'accesso è scaduto: riapri la connessione per rifarlo."),
    REFUSED("Il servizio di identità ha rifiutato l'accesso: {0}"),
    BROWSER_REQUIRED("Questo accesso richiede il browser: aprilo prima dall'applicazione."),
    NOT_CONFIGURED("Accesso incompleto: mancano l'indirizzo o l'identificativo dell'applicazione."),
    SECRET_MISSING("Manca il segreto dell'applicazione: salvalo nella connessione."),
    INSECURE_URL("L'indirizzo del servizio di identità deve usare https: {0}"),
    UNREACHABLE("Il servizio di identità non risponde: {0}");

    private final String italian;

    SignInProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "signin";
    }
}
