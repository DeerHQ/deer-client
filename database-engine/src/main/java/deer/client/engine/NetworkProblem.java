package deer.client.engine;

import deer.client.core.Explanation;

/** Gli errori della strada verso il server: proxy, tunnel SSH, agente, comandi esterni e ricerca in Docker. */
public enum NetworkProblem implements Explanation.Code {
    JUMP_HOST_INCOMPLETE("Il jump host {0} vuole server e utente"),
    PROXY_ADDRESS_MISSING("Indica l'indirizzo del proxy"),
    FORWARDER_FAILED("Inoltro attraverso il proxy non riuscito: {0}"),
    TUNNEL_INCOMPLETE("Il tunnel SSH vuole server e utente"),
    NO_AGENT("Nessun agente SSH in esecuzione: la variabile SSH_AUTH_SOCK non è impostata"),
    SSH_TIMEOUT("tempo scaduto in attesa del server SSH"),
    UNKNOWN_HOST(
            "Il server SSH {0} non è tra quelli conosciuti e nessuno può confermarne la chiave ({1}, impronta "
            + "{2}). Controlla l'impronta e aggiungi il server a known_hosts."),
    HOST_KEY_REFUSED("La chiave del server SSH {0} non è stata accettata ({1}, impronta {2})."),
    HOST_KEY_UNCONFIRMED("La chiave del server SSH {0} non è stata confermata ({1}, impronta {2})."),
    TUNNEL_FAILED("Tunnel SSH verso {0} non riuscito: {1}"),
    NO_KEY_FILE("Indica il file della chiave privata SSH"),
    KEY_FILE_MISSING("La chiave privata SSH non esiste: {0}"),
    NO_READABLE_KEY("Nessuna chiave leggibile in {0}"),
    AGENT_UNREACHABLE("Agente SSH non raggiungibile: {0}"),
    AGENT_CLOSED("L'agente SSH ha chiuso la connessione"),
    AGENT_BAD_LENGTH("Risposta dell'agente SSH di lunghezza {0}"),
    COMMAND_EXIT("{0}: il comando è uscito con il codice {1}{2}"),
    COMMAND_NO_PASSWORD("{0}: il comando non ha stampato nessuna password"),
    COMMAND_MISSING("{0}: nessun comando"),
    COMMAND_NOT_STARTED("{0}: il comando non parte: {1}"),
    COMMAND_TIMEOUT("{0}: il comando non è finito entro {1} s{2}"),
    COMMAND_OUTPUT("{0}: output del comando non leggibile"),
    PORT_CLOSED("{0}: la porta {1}:{2} non si è aperta entro {3} s ({4}){5}"),
    DOCKER_PS_FAILED("docker ps non è riuscito{0}");

    private final String italian;

    NetworkProblem(String italian) {
        this.italian = italian;
    }

    @Override
    public String italian() {
        return italian;
    }

    @Override
    public String group() {
        return "network";
    }
}
