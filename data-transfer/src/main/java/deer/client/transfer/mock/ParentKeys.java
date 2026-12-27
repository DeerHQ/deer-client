package deer.client.transfer.mock;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Le chiavi che esistono nella tabella puntata da una chiave esterna, lette
 * dal database: i valori delle colonne della chiave esterna si prendono da
 * qui, una tupla per riga, così una chiave composta resta coerente.
 *
 * @param columns le colonne della chiave esterna, nella tabella da riempire
 * @param tuples le tuple di valori delle colonne puntate, nello stesso ordine
 */
public record ParentKeys(List<String> columns, List<List<Object>> tuples) {
    /** Copia le liste (le tuple possono contenere {@code NULL}). */
    public ParentKeys {
        columns = List.copyOf(columns);
        List<List<Object>> copy = new ArrayList<>();
        for (List<Object> t : tuples) {
            copy.add(Collections.unmodifiableList(new ArrayList<>(t)));
        }
        tuples = List.copyOf(copy);
    }
}
