package deer.client.sqltools;

/**
 * Un parametro trovato nel testo SQL.
 *
 * @param name nome del parametro: il nome di {@code :nome} o di {@code ${nome}},
 *     oppure la posizione ({@code "1"}, {@code "2"}...) di un {@code ?}
 * @param start posizione del primo carattere del parametro nel testo
 * @param end posizione dopo l'ultimo carattere del parametro
 */
public record Parameter(String name, int start, int end) {
}
