package deer.client.db.nosql;

/**
 * Una collezione di un database.
 *
 * @param name il nome
 * @param kind il tipo nel motore, per esempio {@code collection} o {@code view}
 * @param count quanti documenti, stimati dal motore; -1 se non si sa
 */
public record CollectionInfo(String name, String kind, long count) {}
