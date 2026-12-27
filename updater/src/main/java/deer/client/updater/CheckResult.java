package deer.client.updater;

/** L'esito di un controllo degli aggiornamenti. */
public sealed interface CheckResult {

    /** La build non ha feed o chiave: nessuna richiesta di rete. */
    record NotConfigured() implements CheckResult {}

    /**
     * Nessuna versione più nuova con un pacchetto per questa piattaforma.
     *
     * @param current la versione installata
     */
    record UpToDate(Version current) implements CheckResult {}

    /**
     * C'è una versione più nuova.
     *
     * @param update la versione e il pacchetto da scaricare
     */
    record Available(Update update) implements CheckResult {}
}
