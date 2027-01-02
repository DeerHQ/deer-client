package deer.client.db;

import java.util.function.BiFunction;

/**
 * Ciò che accompagna un file di dati per gli strumenti di caricamento del motore.
 *
 * @param control il file di controllo del caricatore
 * @param externalTable il DDL di una tabella esterna che legge lo stesso file
 * @param field il testo di un campo del file di dati, dalla posizione della colonna e dal valore (mai nullo)
 */
public record BulkLoadFiles(String control, String externalTable, BiFunction<Integer, Object, String> field) {}
