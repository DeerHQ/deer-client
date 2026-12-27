package deer.client.sql;

/**
 * Un errore di sintassi trovato dall'analizzatore.
 *
 * @param offset la posizione nello script del token che non torna
 * @param message la descrizione dell'errore, come la dà il parser
 */
public record SqlSyntaxError(int offset, String message) {
}
