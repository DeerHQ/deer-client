package deer.client.engine;

import java.nio.file.Path;

/**
 * Chiede all'utente se fidarsi della chiave di un server SSH mai visto. La
 * chiave si registra in {@code known_hosts} solo dopo un sì: chi sta in mezzo
 * alla prima connessione non diventa fidato in silenzio.
 */
@FunctionalInterface
public interface HostKeyPrompt {
    /**
     * Mostra l'impronta e chiede. Può essere chiamato da un thread in
     * background e può aspettare la risposta quanto serve.
     *
     * @param host il server SSH scritto nel profilo
     * @param port la porta del server SSH
     * @param keyType il tipo della chiave, per esempio {@code ssh-ed25519}
     * @param fingerprint l'impronta SHA-256 della chiave, nella forma di {@code ssh-keygen -l}
     * @return vero per fidarsi e registrare la chiave
     */
    boolean accept(String host, int port, String keyType, String fingerprint);

    /**
     * La chiave accettata non si è potuta registrare: la connessione continua, ma la prossima volta si
     * chiederà di nuovo. Chiamato dal thread che apre la connessione, che non aspetta nessuno.
     *
     * @param host il server SSH
     * @param port la sua porta
     * @param knownHosts il file che non si è potuto scrivere
     * @param error la causa
     */
    default void notRecorded(String host, int port, Path knownHosts, Throwable error) {}
}
