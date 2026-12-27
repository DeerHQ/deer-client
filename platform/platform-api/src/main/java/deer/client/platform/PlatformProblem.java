package deer.client.platform;

import deer.client.core.Explanation;

/** Gli errori degli archivi delle credenziali e dell'apertura di indirizzi e file con il sistema. */
public enum PlatformProblem implements Explanation.Code {
    SECRET_SERVICE_REFUSED("Secret Service ha rifiutato la password: {0}"),
    SECRET_TOOL_MISSING("secret-tool non installato"),
    SECRET_SERVICE_UNREACHABLE("Secret Service non raggiungibile"),
    KEYCHAIN_REFUSED("Il portachiavi ha rifiutato la password: {0}"),
    KEYCHAIN_NOT_READ("Il portachiavi non ha restituito la password: {0}"),
    KEYCHAIN_NOT_DELETED("Il portachiavi non ha eliminato la password: {0}"),
    KEYCHAIN_UNREACHABLE("Portachiavi di macOS non raggiungibile"),
    WINDOWS_REFUSED("Gestione credenziali ha rifiutato la password (errore {0})"),
    WINDOWS_NOT_READ("Gestione credenziali non ha restituito la password (errore {0})"),
    WINDOWS_NOT_DELETED("Gestione credenziali non ha eliminato la password (errore {0})"),
    WINDOWS_NO_LIBRARY("Advapi32.dll non disponibile"),
    ONLY_HTTP("Solo indirizzi http e https: {0}"),
    CANNOT_OPEN("Impossibile aprire {0}: {1}");

    private final String italian;

    PlatformProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "platform";
    }
}
