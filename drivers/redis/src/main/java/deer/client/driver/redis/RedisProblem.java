package deer.client.driver.redis;

import deer.client.core.Explanation;

/** Gli errori di Redis e i rifiuti della console. */
enum RedisProblem implements Explanation.Code {
    EMPTY_COMMAND("Comando vuoto"),
    PASSWORD_IN_CONSOLE("Le password non passano dalla console: usa il campo Password della "
            + "connessione, che le tiene nell'archivio del sistema"),
    ACL_SETUSER("ACL SETUSER può contenere una password: si esegue da redis-cli, non da qui"),
    BLOCKING_COMMAND("{0} aspetta dati e terrebbe ferma la connessione: si esegue da redis-cli"),
    STATEFUL_COMMAND("{0} cambia lo stato della connessione che lo spazio di lavoro usa: non si "
            + "esegue dalla console (per un altro database, cambia il profilo)"),
    ENTRY_WITHOUT_FIELDS("Una voce del flusso ha almeno un campo"),
    SCORE_NAN("Il punteggio non può essere NaN"),
    KEY_GONE("La chiave {0} non esiste più"),
    KEY_EXISTS("La chiave {0} esiste già: non si sovrascrive"),
    LIST_CHANGED("La lista {0} è cambiata: non si è tolto niente. Aprila di nuovo e riprova"),
    UNEXPECTED_REPLY("Risposta inattesa dal server: {0}"),
    NUMBER_EXPECTED("atteso un numero"),
    LIST_EXPECTED("attesa una lista"),
    INVALID_ADDRESS("Indirizzo Redis non valido: errore al carattere {0}"),
    SCHEME("Un indirizzo Redis comincia con redis:// o rediss://"),
    DATABASE_NOT_NUMBER("Il database Redis è un numero (0, 1, 2…), non «{0}»"),
    DATABASE_NEGATIVE("Il database Redis è un numero da 0 in su");

    private final String italian;

    RedisProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "redis";
    }
}
