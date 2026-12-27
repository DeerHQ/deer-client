package deer.client.db.nosql;

/**
 * Un indice di una collezione.
 *
 * @param name il nome
 * @param keys le chiavi, come JSON del motore
 * @param unique vero se l'indice è unico
 * @param options le altre opzioni (parziale, sparso, scadenza…), come JSON; vuoto se nessuna
 */
public record IndexInfo(String name, String keys, boolean unique, String options) {}
