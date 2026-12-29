package deer.client.app.objects;

import deer.client.app.I18n;
import deer.client.db.AssignedColumns;
import deer.client.db.ColumnDef;
import deer.client.db.DatabasePlugin;
import deer.client.db.ForeignKeyDef;
import deer.client.db.IndexDef;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.db.TableInfo;
import deer.client.sql.SqlKeywords;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;

/**
 * Le istruzioni che il navigator genera dalla struttura delle tabelle, nel
 * dialetto del plugin: SELECT per chiave, MERGE/UPSERT, SELECT con JOIN tra
 * tabelle collegate da chiavi esterne. I valori sono parametri
 * {@code :colonna}: l'editor li chiede all'esecuzione.
 */
public final class ObjectSql {
    private ObjectSql() {}

    /**
     * Il parametro di ogni colonna, distinto dagli altri: {@code :nome}, con i caratteri che un parametro non può
     * avere sostituiti da {@code _}. Chi ha già un nome adatto lo tiene; se due nomi diventano uguali il secondo
     * prende un numero, e un nome che non comincia per lettera ha davanti una {@code p}.
     */
    static Map<String, String> params(List<String> columns) {
        Map<String, String> out = new LinkedHashMap<>();
        // L'ordine è quello delle colonne: l'INSERT scrive i valori così come escono da qui.
        columns.forEach(c -> out.put(c, null));
        Set<String> used = new HashSet<>();
        for (String c : columns) {
            if (c.matches("[A-Za-z][A-Za-z0-9_]*") && used.add(c.toLowerCase(Locale.ROOT))) {
                out.put(c, ":" + c);
            }
        }
        for (String c : columns) {
            if (out.get(c) != null) {
                continue;
            }
            String plain = c.replaceAll("[^A-Za-z0-9_]", "_");
            String base = plain.matches("[A-Za-z].*") ? plain : "p" + plain;
            String name = base;
            for (int n = 2; !used.add(name.toLowerCase(Locale.ROOT)); n++) {
                name = base + "_" + n;
            }
            out.put(c, ":" + name);
        }
        return out;
    }

    /**
     * Le colonne che identificano una riga: la chiave primaria, altrimenti
     * il primo indice univoco, altrimenti tutte le colonne.
     */
    public static List<String> keyOf(TableInfo info) {
        return uniqueKey(info).orElseGet(() -> columns(info));
    }

    /** La chiave primaria o il primo indice univoco fatto di sole colonne; vuoto se la tabella non ne ha. */
    private static Optional<List<String>> uniqueKey(TableInfo info) {
        if (!info.primaryKey().isEmpty()) {
            return Optional.of(info.primaryKey());
        }
        return info.indexes().stream().filter(IndexDef::uniqueEverywhere).map(IndexDef::columns)
                .filter(c -> !c.isEmpty() && columns(info).containsAll(c)).findFirst();
    }

    /** I nomi delle colonne nell'ordine della tabella. */
    public static List<String> columns(TableInfo info) {
        return info.columns().stream().map(ColumnDef::name).toList();
    }

    /** {@code SELECT} di tutte le colonne con la condizione sulla chiave, con parametri. */
    public static String selectByKey(DatabasePlugin plugin, TableInfo info) {
        List<String> cols = columns(info);
        List<String> key = keyOf(info);
        return "SELECT " + (cols.isEmpty() ? "*" : String.join(",\n       ", cols.stream()
                .map(plugin::quoteIdentifier).toList())) + "\nFROM " + plugin.qualified(info.table()) + "\nWHERE "
                + where(plugin, key, params(cols), "\n  AND ") + ";\n";
    }

    /**
     * Le colonne a cui un modello può dare un valore: non quelle calcolate da una formula né quelle che
     * assegna il server.
     */
    private static List<String> written(TableInfo info, AssignedColumns assigned) {
        return info.columns().stream()
                .filter(c -> !c.generated() && !assigned.never().contains(c.name())
                        && !assigned.identity().contains(c.name()))
                .map(ColumnDef::name).toList();
    }

    /** {@code INSERT} delle colonne che si possono scrivere, con un parametro per ciascuna. */
    public static String insert(DatabasePlugin plugin, TableInfo info, AssignedColumns assigned) {
        List<String> cols = written(info, assigned);
        if (cols.isEmpty()) {
            return "INSERT INTO " + plugin.qualified(info.table()) + " DEFAULT VALUES;\n";
        }
        Map<String, String> params = params(columns(info));
        return "INSERT INTO " + plugin.qualified(info.table()) + " (" + String.join(", ", cols.stream()
                .map(plugin::quoteIdentifier).toList()) + ")\nVALUES (" + String.join(", ", cols.stream()
                .map(params::get).toList()) + ");\n";
    }

    /** Perché per una tabella non si può scrivere un {@code UPDATE}; vuoto se si può. */
    public static Optional<String> updateProblem(TableInfo info, AssignedColumns assigned) {
        if (uniqueKey(info).isEmpty()) {
            return Optional.of(I18n.t("objects.update.noKey", info.table().name()));
        }
        if (keyOf(info).containsAll(columns(info))) {
            return Optional.of(I18n.t("objects.update.onlyKey", info.table().name()));
        }
        return keyOf(info).containsAll(written(info, assigned))
                ? Optional.of(I18n.t("objects.update.onlyAssigned", info.table().name())) : Optional.empty();
    }

    /** {@code UPDATE} delle colonne scrivibili fuori dalla chiave; se non si può, un commento che dice perché. */
    public static String update(DatabasePlugin plugin, TableInfo info, AssignedColumns assigned) {
        Optional<String> problem = updateProblem(info, assigned);
        if (problem.isPresent()) {
            return SqlComment.text(problem.get()) + "\n";
        }
        List<String> key = keyOf(info);
        Map<String, String> params = params(columns(info));
        return "UPDATE " + plugin.qualified(info.table()) + "\nSET " + String.join(",\n    ", written(info, assigned).stream()
                .filter(c -> !key.contains(c)).map(c -> plugin.quoteIdentifier(c) + " = " + params.get(c)).toList())
                + "\nWHERE " + where(plugin, key, params, " AND ") + ";\n";
    }

    /** {@code DELETE} della riga con quella chiave. */
    public static String delete(DatabasePlugin plugin, TableInfo info) {
        return "DELETE FROM " + plugin.qualified(info.table()) + "\nWHERE "
                + where(plugin, keyOf(info), params(columns(info)), " AND ") + ";\n";
    }

    private static String where(DatabasePlugin plugin, List<String> key, Map<String, String> params, String and) {
        return String.join(and, key.stream().map(c -> plugin.quoteIdentifier(c) + " = " + params.get(c)).toList());
    }

    /** Perché per una tabella non si può scrivere il {@code MERGE}; vuoto se si può. */
    public static Optional<String> mergeProblem(DatabasePlugin plugin, TableInfo info) {
        return plugin.mergeRequiresUniqueKey() && uniqueKey(info).isEmpty()
                ? Optional.of(I18n.t("objects.merge.noKey", info.table().name())) : Optional.empty();
    }

    /** L'inserimento che aggiorna la riga se la chiave c'è già, con {@link DatabasePlugin#mergeSql}. */
    public static String merge(DatabasePlugin plugin, TableInfo info, AssignedColumns assigned) {
        Optional<String> problem = mergeProblem(plugin, info);
        if (problem.isPresent()) {
            return SqlComment.text(problem.get()) + "\n";
        }
        List<String> cols = written(info, assigned);
        // Nei dialetti che lo ammettono, senza chiave si confrontano tutte le colonne scrivibili.
        List<String> key = uniqueKey(info).orElse(cols);
        if (!cols.containsAll(key)) {
            List<String> computed = info.columns().stream().filter(ColumnDef::generated).map(ColumnDef::name).toList();
            List<String> omittedKey = key.stream().filter(c -> !cols.contains(c)).toList();
            if (cols.isEmpty() || !plugin.supportsComputedUpsertKey()
                    || !computed.containsAll(omittedKey)) {
                return SqlComment.text(I18n.t("objects.merge.assignedKey", info.table().name())) + "\n";
            }
        }
        Map<String, String> params = params(columns(info));
        return plugin.mergeSql(info.table(), cols, key, cols.stream().map(params::get).toList()) + "\n";
    }

    /** Il vincolo {@code fk} della tabella {@code from} che punta alla tabella {@code to}, per posizione. */
    private record Link(int from, int to, ForeignKeyDef fk) {}

    /**
     * Un {@code SELECT} che unisce le tabelle date lungo le chiavi esterne
     * che le collegano tra loro: la prima tabella fa da partenza, ogni altra
     * entra con {@code JOIN ... ON} appena una chiave la collega a una già
     * presente. La condizione è di un vincolo solo: un secondo vincolo della
     * stessa tabella verso la stessa tabella è un altro ruolo, e la tabella
     * puntata entra una volta in più con un altro alias; gli altri vincoli
     * restano in un commento. Quando nessuna chiave collega le tabelle rimaste,
     * la prima di loro entra con {@code CROSS JOIN} e un commento che lo dice,
     * e le altre si cercano anche a partire da lei.
     */
    public static String join(DatabasePlugin plugin, List<TableInfo> tables) {
        if (tables.isEmpty()) {
            return "";
        }
        List<String> aliases = new ArrayList<>(aliases(tables.stream().map(t -> t.table().name()).toList()));
        Set<String> used = new HashSet<>(aliases);
        List<Integer> joined = new ArrayList<>(List.of(0));
        List<String> lines = new ArrayList<>();
        lines.add("FROM " + plugin.qualified(tables.getFirst().table()) + " " + aliases.getFirst());
        // Le tabelle entrate una seconda volta, per un altro ruolo: posizione e alias, per il SELECT.
        List<Map.Entry<Integer, String>> roles = new ArrayList<>();
        List<Integer> left = new ArrayList<>();
        for (int i = 1; i < tables.size(); i++) {
            left.add(i);
        }
        while (!left.isEmpty()) {
            boolean progress = false;
            for (Integer i : List.copyOf(left)) {
                Link chosen = null;
                List<Link> unused = new ArrayList<>();
                List<Link> parallel = new ArrayList<>();
                // Prima le tabelle entrate per ultime: sono le più vicine a quella che entra.
                for (int j : joined.reversed()) {
                    for (List<Link> same : List.of(links(tables, i, j), links(tables, j, i))) {
                        if (same.isEmpty()) {
                            continue;
                        }
                        if (chosen == null) {
                            chosen = same.getFirst();
                        } else {
                            unused.add(same.getFirst());
                        }
                        parallel.addAll(same.subList(1, same.size()));
                    }
                }
                if (chosen == null) {
                    continue;
                }
                for (Link link : unused) {
                    lines.add(SqlComment.text(I18n.t("objects.join.unusedKey",
                            on(plugin, link.fk(), aliases.get(link.from()), aliases.get(link.to())))));
                }
                lines.add("JOIN " + plugin.qualified(tables.get(i).table()) + " " + aliases.get(i) + " ON "
                        + on(plugin, chosen.fk(), aliases.get(chosen.from()), aliases.get(chosen.to())));
                for (Link link : parallel) {
                    String base = aliases.get(link.to());
                    String alias = base;
                    for (int n = 2; !used.add(alias); n++) {
                        alias = base + n;
                    }
                    lines.add("JOIN " + plugin.qualified(tables.get(link.to()).table()) + " " + alias + " ON "
                            + on(plugin, link.fk(), aliases.get(link.from()), alias));
                    roles.add(Map.entry(link.to(), alias));
                }
                joined.add(i);
                left.remove(i);
                progress = true;
            }
            if (!progress) {
                int i = left.removeFirst();
                boolean linked = left.stream()
                        .anyMatch(j -> !links(tables, i, j).isEmpty() || !links(tables, j, i).isEmpty());
                lines.add(SqlComment.text(I18n.t(linked ? "objects.join.otherGroup" : "objects.join.noForeignKey",
                        tables.get(i).table().name())));
                lines.add("CROSS JOIN " + plugin.qualified(tables.get(i).table()) + " " + aliases.get(i));
                joined.add(i);
            }
        }
        List<String> select = new ArrayList<>();
        for (int i = 0; i < tables.size(); i++) {
            select(plugin, tables.get(i), aliases.get(i), select);
        }
        roles.forEach(r -> select(plugin, tables.get(r.getKey()), r.getValue(), select));
        return "SELECT " + String.join(",\n       ", select) + "\n" + String.join("\n", lines) + ";\n";
    }

    private static void select(DatabasePlugin plugin, TableInfo table, String alias, List<String> out) {
        List<String> cols = columns(table);
        if (cols.isEmpty()) {
            out.add(alias + ".*");
        } else {
            cols.forEach(c -> out.add(alias + "." + plugin.quoteIdentifier(c)));
        }
    }

    /** I vincoli distinti della tabella in posizione {@code from} che puntano a quella in posizione {@code to}. */
    private static List<Link> links(List<TableInfo> tables, int from, int to) {
        TableInfo source = tables.get(from);
        Map<List<List<String>>, Link> out = new LinkedHashMap<>();
        for (ForeignKeyDef fk : source.foreignKeys()) {
            if (!fk.columns().isEmpty() && !fk.refColumns().isEmpty()
                    && pointsTo(fk, source.table(), tables.get(to).table())) {
                out.putIfAbsent(List.of(fk.columns(), fk.refColumns()), new Link(from, to, fk));
            }
        }
        return List.copyOf(out.values());
    }

    /**
     * La condizione di un vincolo, con {@code AND} fra le colonne di una chiave composta. La colonna puntata
     * sta a sinistra: SQLite confronta con la collazione di quella, la stessa con cui controlla la chiave.
     */
    private static String on(DatabasePlugin plugin, ForeignKeyDef fk, String fromAlias, String toAlias) {
        List<String> out = new ArrayList<>();
        for (int k = 0; k < fk.columns().size() && k < fk.refColumns().size(); k++) {
            out.add(toAlias + "." + plugin.quoteIdentifier(fk.refColumns().get(k)) + " = " + fromAlias + "."
                    + plugin.quoteIdentifier(fk.columns().get(k)));
        }
        return String.join("\n    AND ", out);
    }

    private static boolean pointsTo(ForeignKeyDef fk, MetaNode from, MetaNode to) {
        if (!fk.refTable().equals(to.name())) {
            return false;
        }
        MetaNode target = fk.target(from);
        String toSchema = to.schema() == null || to.schema().isEmpty() ? null : to.schema();
        return target.samePlace(to) && (toSchema == null || target.schema() == null
                || Objects.equals(target.schema(), toSchema));
    }

    /**
     * Alias brevi e distinti per le tabelle: l'iniziale di ogni parola del
     * nome (separata da {@code _} o da una maiuscola), in minuscolo, con un
     * numero se si ripete.
     */
    public static List<String> aliases(List<String> names) {
        List<String> out = new ArrayList<>();
        Set<String> used = new HashSet<>();
        for (String name : names) {
            StringBuilder sb = new StringBuilder();
            boolean start = true;
            for (int i = 0; i < name.length(); i++) {
                char c = name.charAt(i);
                if (!Character.isLetterOrDigit(c)) {
                    start = true;
                    continue;
                }
                boolean upperStart = Character.isUpperCase(c) && i > 0 && Character.isLowerCase(name.charAt(i - 1));
                if ((start || upperStart) && Character.isLetter(c)) {
                    sb.append(Character.toLowerCase(c));
                }
                start = false;
            }
            String base = sb.isEmpty() ? "t" : sb.toString();
            if (SqlKeywords.isReservedAlias(base)) {
                base = base + "_";
            }
            String alias = base;
            for (int n = 2; !used.add(alias); n++) {
                alias = base + n;
            }
            out.add(alias);
        }
        return out;
    }

    /** I nomi qualificati degli oggetti, uno per riga. */
    public static String names(List<MetaNode> nodes, java.util.function.Function<MetaNode, String> name) {
        return String.join("\n", nodes.stream().map(name).toList());
    }
}
