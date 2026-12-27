package deer.client.db.nosql;

/**
 * La risposta a un comando della console, già scritta come testo.
 *
 * @param text la risposta
 * @param error vero se il server ha risposto con un errore
 */
public record ConsoleReply(String text, boolean error) {}
