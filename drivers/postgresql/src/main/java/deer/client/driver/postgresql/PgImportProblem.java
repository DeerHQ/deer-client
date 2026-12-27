package deer.client.driver.postgresql;

import deer.client.core.Explanation;

/** Gli errori e le note dei formati d'importazione di PostgreSQL. */
enum PgImportProblem implements Explanation.Code {
    PGPASS_TOO_LARGE("Il file è troppo grande per essere un file delle password di PostgreSQL"),
    PGPASS_BINARY("Il file è binario: non è un file delle password di PostgreSQL"),
    LINE_TOO_LONG("Riga {0} saltata: troppo lunga."),
    LINE_FIELDS("Riga {0} saltata: servono cinque campi separati da «:»."),
    LINE_PORT("Riga {0} saltata: la porta non è valida."),
    LINE_EMPTY_FIELDS("Riga {0} saltata: server, database e utente non possono essere vuoti."),
    PGPASS_NO_ENTRIES("Nessuna voce valida nel file delle password di PostgreSQL: {0}"),
    PGADMIN_NO_PASSWORD("pgAdmin non esporta le password: si chiede alla prima connessione."),
    PGADMIN_EMPTY("Il file è vuoto: non è un'esportazione dei server di pgAdmin"),
    PGADMIN_TOO_LARGE("Il file è troppo grande per essere un'esportazione dei server di pgAdmin"),
    PGADMIN_NOT_JSON("Il file non è un JSON valido: non è un'esportazione dei server di pgAdmin"),
    PGADMIN_NO_SERVERS("Il file non ha l'oggetto «Servers» di un'esportazione di pgAdmin"),
    SERVER_NOT_AN_OBJECT("Server «{0}» saltato: non è un oggetto."),
    SERVER_SKIPPED("Server «{0}» saltato: {1}"),
    PGADMIN_NO_VALID_SERVER("Nessun server valido nel file di pgAdmin. {0}"),
    NO_HOST("manca il server (Host)."),
    SERVICE("Usa il servizio «{0}» di pg_service.conf: indica il server a mano."),
    PARAMETER_IGNORED("Parametro «{0}» non importato."),
    PASSFILE("La password è nel file «{0}»: importalo come file delle password di PostgreSQL."),
    TUNNEL_NO_HOST("Il tunnel SSH non ha un server: non importato."),
    TUNNEL_SECRET("pgAdmin non esporta la password né la passphrase del tunnel SSH."),
    PORT_NOT_A_NUMBER("la porta «{0}» non è un numero."),
    PORT_OUT_OF_RANGE("la porta {0} è fuori intervallo."),
    TUNNEL_PORT_NOT_A_NUMBER("la porta del tunnel «{0}» non è un numero."),
    TUNNEL_PORT_OUT_OF_RANGE("la porta del tunnel {0} è fuori intervallo.");

    private final String italian;

    PgImportProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "postgres";
    }
}
