package deer.client.app.editor;

import deer.client.db.ColumnDef;
import deer.client.db.TableInfo;
import deer.client.engine.RowChange;
import deer.client.sql.IdentifierCase;
import deer.client.sql.SingleTableSelect;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

/**
 * Il legame tra le colonne di un risultato dell'editor SQL e quelle della
 * tabella da cui viene: quali colonne si modificano, con quale nome nel
 * catalogo, e se la chiave della tabella è tutta nel risultato. Le modifiche
 * della griglia usano le etichette del risultato; {@link #translate} le
 * riporta ai nomi del catalogo per {@link deer.client.engine.DataEditor}.
 *
 * @param labelToColumn etichetta del risultato → colonna della tabella, solo per le colonne riconducibili
 * @param editableColumns indici delle colonne del risultato modificabili; quelle calcolate non lo sono
 * @param keyLabels le etichette, nel risultato, delle colonne chiave
 * @param missingKeyColumns le colonne chiave che il risultato non ha; vuota se la chiave c'è tutta
 */
public record ResultTableBinding(Map<String, String> labelToColumn, Set<Integer> editableColumns,
        List<String> keyLabels, List<String> missingKeyColumns) {

    /** Copia le collezioni. */
    public ResultTableBinding {
        labelToColumn = java.util.Collections.unmodifiableMap(new LinkedHashMap<>(labelToColumn));
        editableColumns = Set.copyOf(editableColumns);
        keyLabels = List.copyOf(keyLabels);
        missingKeyColumns = List.copyOf(missingKeyColumns);
    }

    /**
     * Collega un risultato alla sua tabella.
     *
     * @param source la lettura riconosciuta nel testo della query
     * @param resultLabels le etichette delle colonne del risultato, in ordine
     * @param table la tabella dal catalogo
     * @param keyColumns le colonne che identificano una riga (la chiave primaria)
     */
    public static ResultTableBinding bind(SingleTableSelect source, List<String> resultLabels, TableInfo table,
            List<String> keyColumns) {
        return bind(source, resultLabels, table, keyColumns, IdentifierCase.UNKNOWN);
    }

    /**
     * Come {@link #bind(SingleTableSelect, List, TableInfo, List)}, sapendo come il server legge un nome
     * scritto nella query.
     */
    public static ResultTableBinding bind(SingleTableSelect source, List<String> resultLabels, TableInfo table,
            List<String> keyColumns, IdentifierCase names) {
        List<String> tableColumns = table.columns().stream().map(ColumnDef::name).toList();
        Map<String, String> mapping = new LinkedHashMap<>();
        Set<Integer> editable = new TreeSet<>();
        for (int i = 0; i < resultLabels.size(); i++) {
            String label = resultLabels.get(i);
            int index = i;
            source.sourceColumn(label, resultLabels, tableColumns, names).ifPresent(column -> {
                mapping.put(label, column);
                if (!table.column(column).map(ColumnDef::generated).orElse(false)) {
                    editable.add(index);
                }
            });
        }
        List<String> keyLabels = new ArrayList<>();
        List<String> missing = new ArrayList<>();
        for (String key : keyColumns) {
            String label = mapping.entrySet().stream().filter(e -> e.getValue().equals(key)).map(Map.Entry::getKey)
                    .findFirst().orElse(null);
            if (label == null) {
                missing.add(key);
            } else {
                keyLabels.add(label);
            }
        }
        return new ResultTableBinding(mapping, editable, keyLabels, missing);
    }

    /**
     * Le colonne del risultato, per indice, che vengono da una delle colonne
     * della tabella accettate da {@code filled}.
     */
    public Set<Integer> columnsWhere(List<String> resultLabels, TableInfo table, Predicate<ColumnDef> filled) {
        Set<Integer> out = new TreeSet<>();
        for (int i = 0; i < resultLabels.size(); i++) {
            String column = labelToColumn.get(resultLabels.get(i));
            if (column != null && table.column(column).filter(filled).isPresent()) {
                out.add(i);
            }
        }
        return out;
    }

    /** Per ogni colonna del risultato ripetuta sotto più alias, gli indici delle altre che la mostrano. */
    public Map<Integer, List<Integer>> twins(List<String> resultLabels) {
        Map<Integer, List<Integer>> out = new LinkedHashMap<>();
        for (int i = 0; i < resultLabels.size(); i++) {
            String column = labelToColumn.get(resultLabels.get(i));
            List<Integer> others = new ArrayList<>();
            for (int j = 0; column != null && j < resultLabels.size(); j++) {
                if (j != i && column.equals(labelToColumn.get(resultLabels.get(j)))) {
                    others.add(j);
                }
            }
            if (!others.isEmpty()) {
                out.put(i, List.copyOf(others));
            }
        }
        return out;
    }

    /**
     * La colonna della tabella a cui una modifica assegna due valori diversi sotto due alias: scriverla
     * ne perderebbe uno.
     */
    public java.util.Optional<String> conflict(RowChange change) {
        Map<String, Object> byLabel = switch (change) {
            case RowChange.Update u -> u.newValues();
            case RowChange.Insert in -> in.values();
            case RowChange.Delete d -> Map.of();
        };
        Map<String, Object> seen = new LinkedHashMap<>();
        for (var e : byLabel.entrySet()) {
            String column = labelToColumn.get(e.getKey());
            if (column == null) {
                continue;
            }
            if (seen.containsKey(column) && !java.util.Objects.equals(seen.get(column), e.getValue())) {
                return java.util.Optional.of(column);
            }
            seen.put(column, e.getValue());
        }
        return java.util.Optional.empty();
    }

    /** Vero se le righe si possono identificare: c'è una chiave ed è tutta nel risultato. */
    public boolean editable() {
        return !keyLabels.isEmpty() && missingKeyColumns.isEmpty();
    }

    /** Una modifica della griglia, con le etichette del risultato, riportata ai nomi del catalogo. */
    public RowChange translate(RowChange change) {
        return switch (change) {
            case RowChange.Update u -> new RowChange.Update(names(u.keyValues()), names(u.newValues()));
            case RowChange.Insert in -> new RowChange.Insert(names(in.values()));
            case RowChange.Delete d -> new RowChange.Delete(names(d.keyValues()));
        };
    }

    private Map<String, Object> names(Map<String, Object> byLabel) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (var e : byLabel.entrySet()) {
            String column = labelToColumn.get(e.getKey());
            if (column != null) {
                out.put(column, e.getValue());
            }
        }
        return out;
    }
}
