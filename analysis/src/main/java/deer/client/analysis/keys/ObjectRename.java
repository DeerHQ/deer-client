package deer.client.analysis.keys;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

/**
 * Uno schema, una tabella o delle colonne con un nome nuovo nel database: ciò che il client ricorda per nome, note e
 * chiavi virtuali, lo segue, e non resta a chi prenderà il nome di prima. I nomi valgono esatti: dove il
 * database distingue le maiuscole, {@code ORDINI} e {@code Ordini} sono due tabelle.
 *
 * @param schema lo schema di prima, vuoto se il database non lo dice
 * @param table la tabella o vista di prima, vuota se cambia lo schema
 * @param newSchema lo schema di adesso
 * @param newTable la tabella di adesso, vuota se cambia lo schema
 * @param columns le colonne della tabella con un nome nuovo, dal nome di prima a quello di adesso
 */
public record ObjectRename(String schema, String table, String newSchema, String newTable,
        Map<String, String> columns) {
    /** Copia le colonne; uno schema mancante diventa vuoto. */
    public ObjectRename {
        schema = schema == null ? "" : schema;
        newSchema = newSchema == null ? "" : newSchema;
        columns = Map.copyOf(columns);
    }

    /** Una tabella o vista, che resta nel suo schema, e le sue colonne. */
    public static ObjectRename table(String schema, String table, String newTable, Map<String, String> columns) {
        return new ObjectRename(schema, table, schema, newTable, columns);
    }

    /** Uno schema con tutto ciò che contiene. */
    public static ObjectRename schema(String schema, String newSchema) {
        return new ObjectRename(schema, "", newSchema, "", Map.of());
    }

    /** Vero se non cambia nessun nome. */
    public boolean unchanged() {
        return schema.equals(newSchema) && table.equals(newTable)
                && columns.entrySet().stream().allMatch(e -> e.getKey().equals(e.getValue()));
    }

    /** Il contrario, per una rinomina annullata con la sua transazione. */
    public ObjectRename undone() {
        return new ObjectRename(newSchema, newTable, schema, table, columns.entrySet().stream()
                .collect(Collectors.toMap(Map.Entry::getValue, Map.Entry::getKey)));
    }

    /** Vero se la rinomina tocca questa tabella; senza tabella, se tocca lo schema. */
    public boolean covers(String schemaName, String tableName) {
        return schema.equals(schemaName == null ? "" : schemaName) && (table.isEmpty() || table.equals(tableName));
    }

    /** Il nome di adesso di una colonna di una tabella che la rinomina tocca. */
    public String column(String name) {
        return columns.getOrDefault(name, name);
    }

    /** Il nome di adesso di una tabella che la rinomina tocca. */
    public String tableNow(String name) {
        return table.isEmpty() ? name : newTable;
    }

    /** La chiave virtuale con i nomi di adesso, da tutte e due le parti; la stessa se non la riguarda. */
    VirtualKey apply(VirtualKey k) {
        boolean from = covers(k.schema(), k.table());
        boolean to = covers(k.refSchema(), k.refTable());
        return !from && !to ? k : new VirtualKey(from ? newSchema : k.schema(), from ? tableNow(k.table()) : k.table(),
                from ? columns(k.columns()) : k.columns(), to ? newSchema : k.refSchema(),
                to ? tableNow(k.refTable()) : k.refTable(), to ? columns(k.refColumns()) : k.refColumns());
    }

    private List<String> columns(List<String> names) {
        return names.stream().map(this::column).toList();
    }

    /** I dizionari con le chiavi di {@link VirtualKeyStore#dictionaryKey} e i nomi di adesso. */
    Map<String, VirtualKeyStore.Dictionary> apply(Map<String, VirtualKeyStore.Dictionary> dictionaries) {
        Map<String, VirtualKeyStore.Dictionary> out = new LinkedHashMap<>(dictionaries);
        String prefix = schema + "." + (table.isEmpty() ? "" : table + "(");
        List<String> old = new ArrayList<>(dictionaries.keySet().stream().filter(k -> k.startsWith(prefix)).toList());
        old.forEach(out::remove);
        for (String key : old) {
            String rest = key.substring(prefix.length());
            out.put(newSchema + "." + (table.isEmpty() ? rest : newTable + "(" + String.join(",",
                    columns(List.of(rest.substring(0, rest.length() - 1).split(",")))) + ")"), dictionaries.get(key));
        }
        return out;
    }
}
