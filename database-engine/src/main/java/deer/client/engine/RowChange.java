package deer.client.engine;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Una modifica a una riga, fatta nella griglia dell'editor dati. I nomi delle
 * colonne sono quelli esatti del catalogo. I valori sono oggetti Java pronti
 * per il driver, oppure stringhe: una stringa destinata a una colonna non
 * testuale si converte con {@link DataEditor#coerce(String, deer.client.db.ColumnDef)}.
 * Le mappe accettano valori {@code null}.
 */
public sealed interface RowChange {

    /**
     * Aggiorna una riga esistente.
     *
     * @param keyValues i valori originali della riga: servono almeno le colonne
     *     della chiave, le altre si ignorano
     * @param newValues le colonne cambiate con il valore nuovo
     */
    record Update(Map<String, Object> keyValues, Map<String, Object> newValues) implements RowChange {
        /** Copia le mappe, che possono contenere {@code null}. */
        public Update {
            keyValues = copy(keyValues);
            newValues = copy(newValues);
        }
    }

    /**
     * Inserisce una riga.
     *
     * @param values i valori delle colonne indicate; le altre prendono il predefinito
     */
    record Insert(Map<String, Object> values) implements RowChange {
        /** Copia la mappa, che può contenere {@code null}. */
        public Insert {
            values = copy(values);
        }
    }

    /**
     * Cancella una riga.
     *
     * @param keyValues i valori originali della riga: servono almeno le colonne della chiave
     */
    record Delete(Map<String, Object> keyValues) implements RowChange {
        /** Copia la mappa, che può contenere {@code null}. */
        public Delete {
            keyValues = copy(keyValues);
        }
    }

    private static Map<String, Object> copy(Map<String, Object> map) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(map));
    }
}
