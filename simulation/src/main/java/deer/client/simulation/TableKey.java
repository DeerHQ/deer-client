package deer.client.simulation;

import deer.client.db.TableInfo;
import java.util.Locale;

/**
 * Il nome di una tabella nel mondo simulato: schema (o catalogo) e nome,
 * senza differenze tra maiuscole e minuscole.
 *
 * @param schema lo schema in minuscolo, vuoto se il motore non ne ha
 * @param name il nome in minuscolo
 */
record TableKey(String schema, String name) {
    TableKey {
        schema = schema == null ? "" : schema.toLowerCase(Locale.ROOT);
        name = name.toLowerCase(Locale.ROOT);
    }

    /** Il nome della tabella descritta dal catalogo. */
    static TableKey of(TableInfo info) {
        return new TableKey(schemaOf(info), info.table().name());
    }

    /** Lo schema della tabella, o il catalogo nei motori senza schemi; vuoto se non c'è. */
    static String schemaOf(TableInfo info) {
        String s = info.table().schema();
        if (s == null || s.isBlank()) {
            s = info.table().catalog();
        }
        return s == null ? "" : s;
    }

    /** Il nome come lo legge il modello: {@code schema.nome}, o solo il nome. */
    String qualified() {
        return schema.isEmpty() ? name : schema + "." + name;
    }
}
