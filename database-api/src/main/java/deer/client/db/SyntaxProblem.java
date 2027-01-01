package deer.client.db;

/**
 * Un errore di sintassi detto dal server senza eseguire lo script.
 *
 * @param line la riga dello script, da 1
 * @param message il messaggio del server
 */
public record SyntaxProblem(int line, String message) {
}
