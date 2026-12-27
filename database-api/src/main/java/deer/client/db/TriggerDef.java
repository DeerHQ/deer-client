package deer.client.db;

/**
 * Un trigger di una tabella.
 *
 * @param name nome del trigger
 * @param timing momento: {@code BEFORE}, {@code AFTER}, {@code INSTEAD OF}; vuoto se il database non lo dice
 * @param event evento: {@code INSERT}, {@code UPDATE}, {@code DELETE}; vuoto se il database non lo dice
 * @param source il testo del trigger o della sua azione, vuoto se il database non lo dà
 */
public record TriggerDef(String name, String timing, String event, String source) {

    /** Sostituisce i valori mancanti con stringhe vuote. */
    public TriggerDef {
        name = name == null ? "" : name;
        timing = timing == null ? "" : timing.strip();
        event = event == null ? "" : event.strip();
        source = source == null ? "" : source;
    }
}
