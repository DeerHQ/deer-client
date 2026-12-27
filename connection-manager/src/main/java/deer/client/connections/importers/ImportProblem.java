package deer.client.connections.importers;

import deer.client.core.Explanation;

/** Gli errori e le note dei formati d'importazione generici e della loro conversione in profili. */
public enum ImportProblem implements Explanation.Code {
    SECRET_PROPERTIES("Proprietà con password non importate: {0}"),
    SSH_SECRET("Password o passphrase SSH non importata: si chiede alla prima connessione."),
    URL_WITH_PASSWORD("L'URL JDBC non è stato importato perché contiene una password."),
    JETBRAINS_PASSWORD("Password non importata: l'IDE la tiene nel portachiavi del sistema, non nel file."),
    JETBRAINS_NO_SOURCES("Non è un file dataSources.xml: non ci sono sorgenti dati"),
    JETBRAINS_LOCAL_FILE("Questo è {0}: scegli dataSources.xml, che sta accanto"),
    JETBRAINS_SEPARATE_TUNNEL("Tunnel SSH non importato: l'IDE lo descrive in una sua configurazione a parte."),
    DBEAVER_PASSWORD("Password non importata: DBeaver la tiene cifrata in credentials-config.json, che non si legge."),
    DBEAVER_NOT_JSON("Non è un file JSON leggibile"),
    DBEAVER_NO_CONNECTIONS("Non è un file data-sources.json di DBeaver: manca «connections»"),
    DBEAVER_HANDLER("Gestore di rete non importato: {0}"),
    XML_DOCTYPE("Il file XML dichiara un DOCTYPE, che si rifiuta"),
    XML_UNREADABLE("Non è un file XML leggibile"),
    XML_UNREADABLE_AT("Non è un file XML leggibile: errore alla riga {0}, colonna {1}"),
    XML_NO_PARSER("Parser XML non disponibile");

    private final String italian;

    ImportProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "import";
    }
}
