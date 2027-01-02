package deer.client.sql.tsql;

/**
 * Un errore che il server darebbe di sicuro.
 *
 * @param start la posizione del primo carattere nello script
 * @param end la posizione dopo l'ultimo carattere
 * @param expected che cosa ci si aspettava: una parola o un simbolo, vuoto per un valore o un nome
 * @param found il testo trovato lì, vuoto alla fine del lotto
 * @param from l'inizio dell'istruzione che lo contiene
 */
public record TsqlSyntaxError(int start, int end, String expected, String found, int from) {}
