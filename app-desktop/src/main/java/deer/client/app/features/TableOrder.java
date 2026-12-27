package deer.client.app.features;

import deer.client.db.ForeignKeyDef;
import deer.client.db.TableInfo;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiPredicate;

/**
 * Le dipendenze tra un insieme di tabelle dello stesso schema, secondo le loro
 * chiavi esterne. Una tabella che punta a sé stessa non conta: si crea e si
 * toglie in un colpo solo. Le tabelle che si puntano a giro sono un ciclo, e
 * fra loro nessun ordine rispetta tutte le chiavi.
 */
final class TableOrder {
    /** Per nome, le tabelle dell'insieme che ciascuna punta, sé esclusa; nell'ordine dato. */
    private final Map<String, Set<String>> references = new LinkedHashMap<>();

    TableOrder(List<TableInfo> tables) {
        tables.forEach(t -> references.put(t.table().name(), new LinkedHashSet<>()));
        for (TableInfo t : tables) {
            for (ForeignKeyDef fk : t.foreignKeys()) {
                referenced(t, fk, references.keySet()).filter(n -> !n.equals(t.table().name()))
                        .ifPresent(references.get(t.table().name())::add);
            }
        }
    }

    /**
     * La tabella dell'insieme che la chiave di {@code table} punta, se è nello
     * stesso schema. Il nome è quello esatto, o l'unico uguale a meno delle
     * maiuscole, perché SQLite tiene il nome com'è scritto nel vincolo.
     */
    static Optional<String> referenced(TableInfo table, ForeignKeyDef fk, Set<String> names) {
        String schema = table.table().schema();
        String owner = schema == null || schema.isEmpty() ? table.table().catalog() : schema;
        String ref = fk.refSchema();
        if (ref != null && !ref.isEmpty() && !ref.equals(owner)) {
            return Optional.empty();
        }
        if (names.contains(fk.refTable())) {
            return Optional.of(fk.refTable());
        }
        List<String> alike = names.stream().filter(n -> n.equalsIgnoreCase(fk.refTable())).toList();
        return alike.size() == 1 ? Optional.of(alike.getFirst()) : Optional.empty();
    }

    /** Vero se la chiave di {@code from} verso {@code to} chiude un giro: {@code to} torna a {@code from}. */
    boolean cyclic(String from, String to) {
        if (from.equals(to)) {
            return false;
        }
        Set<String> seen = new LinkedHashSet<>();
        ArrayDeque<String> next = new ArrayDeque<>(List.of(to));
        while (!next.isEmpty()) {
            String name = next.pop();
            if (name.equals(from)) {
                return true;
            }
            if (seen.add(name)) {
                next.addAll(references.get(name));
            }
        }
        return false;
    }

    /** Le tabelle con quelle puntate prima di quelle che puntano, per il {@code CREATE}. */
    List<String> referencedFirst() {
        return sorted(references, this::cyclic);
    }

    /** Le tabelle con quelle che puntano prima di quelle puntate, per il {@code DROP}. */
    List<String> referencingFirst() {
        Map<String, Set<String>> referencing = new LinkedHashMap<>();
        references.keySet().forEach(name -> referencing.put(name, new LinkedHashSet<>()));
        references.forEach((name, to) -> to.forEach(t -> referencing.get(t).add(name)));
        return sorted(referencing, (name, from) -> cyclic(from, name));
    }

    /**
     * Ogni volta la prima tabella che non ne aspetta altre. Se restano solo cicli e ciò che ne dipende, la prima
     * che aspetta soltanto tabelle del suo ciclo: ce n'è sempre una, e così si rompono meno chiavi possibile.
     */
    private static List<String> sorted(Map<String, Set<String>> before, BiPredicate<String, String> cyclic) {
        Set<String> waiting = new LinkedHashSet<>(before.keySet());
        List<String> out = new ArrayList<>();
        while (!waiting.isEmpty()) {
            String next = waiting.stream().filter(n -> Collections.disjoint(before.get(n), waiting)).findFirst()
                    .or(() -> waiting.stream().filter(n -> before.get(n).stream()
                            .allMatch(b -> !waiting.contains(b) || cyclic.test(n, b))).findFirst())
                    .orElseThrow();
            waiting.remove(next);
            out.add(next);
        }
        return out;
    }
}
