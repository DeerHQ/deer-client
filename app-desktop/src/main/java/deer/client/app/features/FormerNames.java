package deer.client.app.features;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Come si chiamavano le colonne di una tabella prima degli «Applica» di una transazione ancora aperta. Se la
 * transazione si annulla, una colonna rinominata va cercata con quel nome: con il nuovo parrebbe una colonna da
 * aggiungere, e quella vera, con i suoi dati, una da togliere.
 *
 * @param names dal nome di adesso a quello di prima, {@code null} per una colonna aggiunta nella transazione; di
 *     una che manca il nome non è cambiato
 */
record FormerNames(Map<String, String> names) {
    /** Prima del primo script: nessun nome è cambiato. */
    static final FormerNames UNCHANGED = new FormerNames(Map.of());

    /** I nomi dopo uno script riuscito, che chiedeva {@code wanted}. */
    FormerNames applied(TableSpec wanted) {
        return then(wanted.columns(), wanted.columns().stream().map(ColumnSpec::name).toList());
    }

    /**
     * I nomi dopo uno script fermato a metà, che da {@code before} ha portato la tabella solo fino a {@code now}.
     *
     * @param progress dove sono arrivate le colonne, {@code null} se non si sa
     */
    FormerNames stopped(TableSpec before, TableSpec wanted, TableSpec now, TableDiff.Progress progress) {
        return then(wanted.columns(), TableDiff.remaining(before, wanted, now, progress).columns().stream()
                .map(ColumnSpec::originalName).toList());
    }

    /** @param now il nome che ogni colonna di {@code wanted} ha nel database, {@code null} se non c'è ancora */
    private FormerNames then(List<ColumnSpec> wanted, List<String> now) {
        // Una mappa che accetta null: dice di una colonna che prima non c'era.
        Map<String, String> out = new HashMap<>(names);
        for (int i = 0; i < now.size(); i++) {
            if (now.get(i) != null) {
                out.put(now.get(i), before(wanted.get(i).originalName()));
            }
        }
        return new FormerNames(out);
    }

    /** Le colonne di {@code wanted} legate ai nomi che avevano prima della transazione. */
    TableSpec restore(TableSpec wanted) {
        return wanted.withColumns(wanted.columns().stream()
                .map(c -> c.withOriginalName(before(c.originalName()))).toList());
    }

    private String before(String name) {
        return name == null || !names.containsKey(name) ? name : names.get(name);
    }
}
