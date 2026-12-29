package deer.client.analysis.keys;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.db.ForeignKeyDef;
import java.util.List;
import java.util.Locale;

/**
 * Una chiave esterna virtuale: dichiarata solo nel client, per una
 * connessione, quando il database non ha il vincolo (tabelle storiche,
 * motori senza chiavi esterne, viste). Vale come una vera per seguire i
 * riferimenti, per il pannello «Riferimenti», nel diagramma ER (tratteggiata)
 * e nel completamento dei JOIN; il database non la vede mai.
 *
 * @param schema schema della tabella con la chiave, anche {@code null}
 * @param table la tabella con la chiave
 * @param columns le colonne della chiave
 * @param refSchema schema della tabella puntata, anche {@code null}
 * @param refTable la tabella puntata
 * @param refColumns le colonne puntate, nello stesso ordine
 */
public record VirtualKey(String schema, String table, List<String> columns, String refSchema, String refTable,
        List<String> refColumns) {
    /** Il prefisso del nome delle chiavi virtuali, per riconoscerle tra quelle del catalogo. */
    public static final String NAME_PREFIX = "virtuale:";

    /** Controlla le colonne e normalizza gli schemi. */
    public VirtualKey {
        schema = schema == null || schema.isBlank() ? null : schema;
        refSchema = refSchema == null || refSchema.isBlank() ? null : refSchema;
        columns = List.copyOf(columns);
        refColumns = List.copyOf(refColumns);
        if (table == null || table.isBlank() || refTable == null || refTable.isBlank()) {
            throw new ExplainedArgumentException(Explanation.of(VirtualKeyProblem.NO_TABLES));
        }
        if (columns.isEmpty() || columns.size() != refColumns.size()) {
            throw new ExplainedArgumentException(Explanation.of(VirtualKeyProblem.COLUMN_COUNT));
        }
    }

    /** Il nome con cui si mostra: {@code virtuale:tabella(colonne)}. */
    public String name() {
        return NAME_PREFIX + table + "(" + String.join(",", columns) + ")";
    }

    /** Vero se il nome di una chiave esterna è quello di una chiave virtuale. */
    public static boolean isVirtual(String foreignKeyName) {
        return foreignKeyName != null && foreignKeyName.startsWith(NAME_PREFIX);
    }

    /** Vero se la chiave parte dalla tabella data, secondo le regole del motore sulle maiuscole. */
    public boolean from(String schemaName, String tableName, boolean caseSensitive) {
        return same(table, tableName, caseSensitive) && sameSchema(schema, schemaName, caseSensitive);
    }

    /** Vero se la chiave punta alla tabella data, secondo le regole del motore sulle maiuscole. */
    public boolean to(String schemaName, String tableName, boolean caseSensitive) {
        return same(refTable, tableName, caseSensitive) && sameSchema(refSchema, schemaName, caseSensitive);
    }

    /** La chiave come chiave esterna del catalogo, con il nome che la distingue. */
    public ForeignKeyDef toForeignKey() {
        return new ForeignKeyDef(name(), columns, refSchema, refTable, refColumns, null, null);
    }

    private static boolean same(String a, String b, boolean caseSensitive) {
        return b != null && (caseSensitive ? a.equals(b)
                : a.toLowerCase(Locale.ROOT).equals(b.toLowerCase(Locale.ROOT)));
    }

    /** Uno schema mancante vale per qualunque schema: i database senza schemi non lo danno. */
    private static boolean sameSchema(String a, String b, boolean caseSensitive) {
        return a == null || b == null || b.isEmpty() || same(a, b, caseSensitive);
    }
}
