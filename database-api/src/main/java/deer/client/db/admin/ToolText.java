package deer.client.db.admin;

import deer.client.core.Explanation;

/** I testi delle aree di strumenti del server: titoli, pulsanti, campi e avvertenze. */
public enum ToolText implements Explanation.Code {
    EDITOR_NOTE("Il testo si apre nell'editor SQL: non si esegue da sé."),
    REQUIRED("Manca un valore:"),
    DATABASE("Database"),
    SCHEMA("Schema"),
    TABLE("Tabella"),
    PUBLICATION("Pubblicazione"),
    SUBSCRIBER("Server sottoscrittore"),
    SUBSCRIBER_DB("Database di destinazione"),
    REPL("Replica"),
    REPL_HELP("Serve un distributore configurato (database distribution) e il ruolo sysadmin o db_owner."),
    REPL_DISTRIBUTOR("Distributore"),
    REPL_PUBLICATIONS("Pubblicazioni e articoli"),
    REPL_SUBSCRIPTIONS("Sottoscrizioni"),
    REPL_ERRORS("Agenti ed errori"),
    REPL_TOKENS("Latenza dei token"),
    REPL_TOKEN("Invia un token di prova"),
    REPL_TOKEN_NOTE("Inserisce un segnaposto nel log: non tocca i dati. Le latenze compaiono nella scheda dei token."),
    REPL_CREATE("Nuova pubblicazione transazionale"),
    REPL_CREATE_NOTE("Abilita il database alla pubblicazione e crea pubblicazione e articolo. Il distributore deve esserci e il servizio degli agenti deve essere attivo; alcune edizioni non possono pubblicare e il server lo dice."),
    REPL_SUBSCRIBE("Aggiungi sottoscrizione"),
    REPL_SUBSCRIBE_NOTE("Crea una sottoscrizione push con l'account del servizio degli agenti (nessuna password) e avvia lo snapshot: i dati di destinazione possono essere sovrascritti."),
    REPL_DROP("Rimuovi pubblicazione"),
    REPL_DROP_NOTE("Toglie sottoscrizioni e pubblicazione. I database e le tabelle restano; per riaverle vanno ricreate."),
    REPL_REINIT("Reinizializza"),
    REPL_REINIT_NOTE("Al prossimo snapshot i dati di destinazione possono essere sovrascritti: le modifiche fatte sul sottoscrittore si perdono."),
    //+
    ;

    private final String italian;

    ToolText(String italian) {
        this.italian = italian;
    }

    public Explanation text() {
        return Explanation.of(this);
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "tool";
    }
}
