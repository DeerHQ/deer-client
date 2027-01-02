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
    GROUP("Gruppo di disponibilità"),
    PRIMARY("Nome di questo server"),
    PRIMARY_URL("Endpoint di questo server (tcp://nome:porta)"),
    REPLICA("Nome della replica"),
    REPLICA_URL("Endpoint della replica (tcp://nome:porta)"),
    CLUSTER_OPT("Tipo di cluster: WSFC, EXTERNAL o NONE (facoltativo)"),
    PORT("Porta"),
    MODE("SYNCHRONOUS_COMMIT o ASYNCHRONOUS_COMMIT"),
    BACKUP_PREFERENCE("PRIMARY, SECONDARY_ONLY, SECONDARY o NONE"),
    ROUTING_URL("Indirizzo per le letture di questa replica (tcp://nome:porta)"),
    ROUTING_LIST("Repliche per le letture quando è primaria, separate da virgola"),
    LISTENER_NAME("Nome del listener"),
    IP_ADDRESS("Indirizzo IP"),
    SUBNET_MASK("Maschera di sottorete"),
    AG("Gruppi di disponibilità"),
    AG_PREREQUISITES("Requisiti"),
    AG_HELP("Serve VIEW SERVER STATE e la lettura di msdb. Ogni comando si esegue sul server collegato: collegati a ciascuno a turno."),
    AG_IN_GROUP("Il database è già in un gruppo."),
    AG_NO_HADR("Su questo server i gruppi di disponibilità sono spenti: abilitali nella configurazione del servizio e riavvia."),
    AG_EDITION("Questa edizione non ha i gruppi di disponibilità: serve Standard o Enterprise, con la relativa licenza."),
    AG_NOT_FULL("Il modello di recupero non è FULL: cambialo e fai un backup completo."),
    AG_NO_BACKUP("Manca un backup completo del database: fallo prima."),
    AG_NO_ENDPOINT("Su questo server manca l'endpoint di mirroring: crealo."),
    AG_ENDPOINT("Crea endpoint"),
    AG_ENDPOINT_NOTE("Va creato su ogni server. Usa l'autenticazione di Windows; gli account dei servizi devono avere il permesso CONNECT."),
    AG_CREATE("Crea gruppo"),
    AG_CREATE_NOTE("Crea il gruppo sulla primaria con due repliche sincrone, failover manuale e inizializzazione automatica. Poi unisci la replica collegandoti a quel server."),
    AG_JOIN("Unisci questo server al gruppo"),
    AG_JOIN_NOTE("Da eseguire sulla replica secondaria, dopo la creazione del gruppo."),
    AG_ADD_DATABASE("Aggiungi al gruppo"),
    AG_ADD_DATABASE_NOTE("Il database viene copiato sulle repliche con inizializzazione automatica."),
    AG_REMOVE_DATABASE("Togli dal gruppo"),
    AG_REMOVE_DATABASE_NOTE("Il database resta sulla primaria; sulle secondarie resta in stato RESTORING finché non lo recuperi o elimini."),
    AG_ADD_REPLICA("Aggiungi replica"),
    AG_ADD_REPLICA_NOTE("Poi unisci il nuovo server al gruppo collegandoti a quello."),
    AG_MODE("Cambia sincronizzazione"),
    AG_MODE_NOTE("In asincrono un failover può perdere dati."),
    AG_BACKUP("Preferenza dei backup"),
    AG_BACKUP_NOTE("Vale per i job di backup che la consultano."),
    AG_ROUTING("Instradamento delle letture"),
    AG_ROUTING_NOTE("Le connessioni di sola lettura al listener vanno alle repliche elencate."),
    AG_REMOVE_REPLICA("Togli replica"),
    AG_REMOVE_REPLICA_NOTE("La replica esce dal gruppo; i suoi database restano su quel server in stato RESTORING."),
    AG_DROP("Elimina gruppo"),
    AG_DROP_NOTE("Il gruppo e i listener spariscono; i database restano sui server. Non si torna indietro se non ricreandolo."),
    AG_ADD_LISTENER("Aggiungi listener"),
    AG_ADD_LISTENER_NOTE("Richiede un indirizzo libero nella sottorete e i permessi sul cluster."),
    AG_REMOVE_LISTENER("Togli listener"),
    AG_REMOVE_LISTENER_NOTE("Le applicazioni che usano quel nome non si collegano più."),
    LS("Log shipping"),
    LS_HELP("Servono il servizio degli agenti, il ruolo sysadmin e l'accesso a msdb. Alcune edizioni non hanno il servizio dei job."),
    LS_PRIMARY("Primario"),
    LS_SECONDARY("Secondario"),
    LS_ERRORS("Errori"),
    LS_LATE("{0}: in ritardo di {1} minuti, la soglia è {2}."),
    FOLDER("Cartella vista dal server"),
    SHARE("Percorso di rete dei backup"),
    RETENTION_HOURS("Conservazione (ore)"),
    THRESHOLD_MINUTES("Soglia di ritardo (minuti)"),
    EVERY_MINUTES("Ogni quanti minuti"),
    SECONDARY("Server secondario"),
    PRIMARY_SERVER("Server primario"),
    FILE("File di backup del log"),
    LS_CHECK_FOLDER("Controlla una cartella"),
    LS_ADD_PRIMARY("Configura un primario"),
    LS_ADD_PRIMARY_NOTE("Crea il job di backup del log e la sua schedulazione. Controlla prima la cartella; il database deve essere in recupero FULL o BULK_LOGGED."),
    LS_REGISTER("Registra un secondario"),
    LS_REGISTER_NOTE("Da eseguire sul primario dopo aver preparato il secondario."),
    LS_ADD_SECONDARY("Configura un secondario"),
    LS_ADD_SECONDARY_NOTE("Da eseguire sul secondario, con il database già ripristinato con NORECOVERY. Crea i job di copia e ripristino."),
    LS_MISSING("Log ancora da applicare"),
    LS_TAIL("Copia la coda del log"),
    LS_TAIL_NOTE("Primo passo del passaggio, sul primario: il database resta in RESTORING e non accetta più scritture."),
    LS_SWITCH("Passa al secondario"),
    LS_SWITCH_NOTE("Sul secondario, dopo la copia della coda: prima applica i log ancora mancanti, poi la coda indicata, e apre il database. Il log shipping si interrompe."),
    LS_REMOVE_PRIMARY("Rimuovi dal primario"),
    LS_REMOVE_SECONDARY("Rimuovi dal secondario"),
    LS_REMOVE_NOTE("Toglie job e configurazione; i database non si eliminano."),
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
