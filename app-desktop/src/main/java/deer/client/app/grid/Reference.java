package deer.client.app.grid;

import java.util.List;

/**
 * Un riferimento tra la riga della griglia e le righe di un'altra tabella,
 * dato da una chiave esterna. {@code columns} sono le colonne della riga da
 * cui si prendono i valori; {@code targetColumns} quelle della tabella
 * d'arrivo che devono avere quei valori, nello stesso ordine.
 *
 * @param name nome del vincolo, vuoto se il database non lo dà
 * @param direction {@link Direction#OUTGOING} se la riga punta all'altra
 *     tabella, {@link Direction#INCOMING} se è l'altra tabella a puntare qui
 * @param columns colonne della riga, nell'ordine della chiave
 * @param targetSchema schema della tabella d'arrivo, o {@code null}
 * @param targetTable la tabella d'arrivo
 * @param targetColumns colonne della tabella d'arrivo, nello stesso ordine di {@code columns}
 */
public record Reference(String name, Direction direction, List<String> columns, String targetSchema,
        String targetTable, List<String> targetColumns) {

    /** Il verso del riferimento. */
    public enum Direction {
        /** La riga punta a una riga di un'altra tabella. */
        OUTGOING,
        /** Le righe di un'altra tabella puntano a questa. */
        INCOMING
    }

    /** Copia le liste e normalizza il nome. */
    public Reference {
        name = name == null ? "" : name;
        columns = List.copyOf(columns);
        targetColumns = List.copyOf(targetColumns);
        if (columns.size() != targetColumns.size()) {
            throw new IllegalArgumentException("colonne e colonne d'arrivo di numero diverso");
        }
    }

    /** La tabella d'arrivo, qualificata con lo schema se c'è. */
    public String targetQualifiedName() {
        return targetSchema == null || targetSchema.isEmpty() ? targetTable : targetSchema + "." + targetTable;
    }

    /** Come mostrarlo in un menu: tabella d'arrivo e colonne. */
    public String label() {
        return targetQualifiedName() + " (" + String.join(", ", targetColumns) + ")"
                + (name.isEmpty() ? "" : " · " + name);
    }
}
