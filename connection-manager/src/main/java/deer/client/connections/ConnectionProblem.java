package deer.client.connections;

import deer.client.core.Explanation;

/** Gli errori delle connessioni, dei profili di rete e della password principale. Nessuno ripete un segreto. */
public enum ConnectionProblem implements Explanation.Code {
    PASSWORD_IN_URL("La connessione «{0}» ha una password nell'URL. Toglila dall'URL e scrivila nel campo "
            + "Password: finisce nell'archivio delle credenziali del sistema, non nel file delle connessioni."),
    PASSWORD_IN_PROPERTIES("La connessione «{0}» ha una password tra le proprietà ({1}). Le proprietà si "
            + "salvano in chiaro: togli quelle con una password e usa il campo Password o l'archivio delle "
            + "credenziali del sistema."),
    FILE_NOT_FOUND("File non trovato: {0}"),
    PROFILES_UNREADABLE("Il file delle connessioni è illeggibile.\n{0}\n\n"
            + "Chiudi Deer Client e conserva una copia del file.\n"
            + "Sostituiscilo con una copia valida e riavvia l’applicazione."),
    NETWORK_MISSING("La connessione «{0}» usa un profilo di rete che non esiste più: sceglilo di nuovo "
            + "nella finestra della connessione."),
    WRONG_MASTER_PASSWORD("La password principale non è quella giusta"),
    SECRET_OF_REMOVED_MASTER("Il segreto «{0}» è cifrato con una password principale che non è più attiva: "
            + "va scritto di nuovo"),
    MASTER_PASSWORD_FAILED("Password principale: {0}"),
    CANNOT_ENCRYPT("Il segreto non si cifra: {0}"),
    CANNOT_DECRYPT("Il segreto «{0}» non si decifra: è stato alterato o cifrato con un'altra password principale"),
    MASTER_PASSWORD_NOT_ENTERED("Le password salvate sono protette dalla password principale, che non è "
            + "stata inserita"),
    INVALID_FILE("{0} non è valido"),
    INVALID_FILE_BECAUSE("{0} non è valido: {1}"),
    CANNOT_DERIVE_KEY("La chiave della password principale non si ricava: {0}");

    private final String italian;

    ConnectionProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "connection";
    }
}
