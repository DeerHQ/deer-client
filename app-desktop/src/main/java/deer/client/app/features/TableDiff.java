package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.db.SqlNames;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;

/**
 * Le istruzioni che portano una tabella da una struttura a un'altra.
 * Le colonne si riconoscono dal nome originale ({@link ColumnSpec#originalName()}),
 * così una colonna rinominata non diventa una colonna tolta e una aggiunta;
 * indici e chiavi esterne si riconoscono dal nome, e uno cambiato si toglie e
 * si ricrea.
 *
 * <p>L'ordine delle istruzioni evita i conflitti: prima si tolgono chiavi
 * esterne, indici, chiave primaria e colonne; poi si rinomina; poi si
 * modificano e si aggiungono le colonne; infine si ricreano chiave primaria,
 * indici e chiavi esterne e si scrivono i commenti.
 *
 * <p>Una colonna che il motore non sa cambiare sul posto
 * ({@link DdlDialect#recreatesColumn}) si toglie e si rifà: con lei il
 * database toglie da sé gli indici e i vincoli che la usano, e qui si
 * ricreano. Una colonna calcolata si toglie prima delle altre e si aggiunge
 * dopo, perché la sua formula le nomina. Una che smette di essere calcolata
 * si cambia prima di tutte, e tiene i valori che ha.
 */
public final class TableDiff {
    private TableDiff() {}

    /**
     * Le istruzioni che portano {@code before} a {@code after}; vuota se non
     * cambia nulla.
     */
    public static List<String> alterStatements(TableSpec before, TableSpec after, DdlDialect d) {
        return alterStatements(before, after, d, null);
    }

    /** Raccoglie le aggiunte di chiavi esterne da rimandare a fine migrazione, se richiesto. */
    static List<String> alterStatements(TableSpec before, TableSpec after, DdlDialect d,
            List<String> deferredForeignKeys) {
        return alterStatements(before, after, d, new ArrayList<>(), deferredForeignKeys);
    }

    /** @param moves riceve, nell'ordine dello script, dopo quale istruzione ogni colonna va, viene o cambia nome */
    private static List<String> alterStatements(TableSpec before, TableSpec after, DdlDialect d, List<Move> moves,
            List<String> deferredForeignKeys) {
        List<String> out = new ArrayList<>();
        TableRef ref = before.table();

        Columns columns = Columns.of(before, after, d);
        Map<String, String> renamed = columns.renamed();
        Set<String> recreated = columns.recreated();

        // 1. Chiavi esterne tolte o cambiate.
        TableRef owner = before.table();
        List<ForeignKeySpec> fksToAdd = new ArrayList<>();
        for (ForeignKeySpec fk : before.foreignKeys()) {
            ForeignKeySpec mapped = fk.renameColumns(renamed, fk.references(owner));
            if (!after.foreignKeys().contains(mapped) && Collections.disjoint(fk.columns(), recreated)) {
                out.addAll(d.dropForeignKey(ref, fk));
            }
        }
        for (ForeignKeySpec fk : after.foreignKeys()) {
            boolean existed = before.foreignKeys().stream()
                    .filter(b -> Collections.disjoint(b.columns(), recreated))
                    .map(b -> b.renameColumns(renamed, b.references(owner)))
                    .anyMatch(fk::equals);
            if (!existed) {
                fksToAdd.add(fk);
            }
        }
        // 2. Indici tolti o cambiati.
        List<IndexSpec> indexesToAdd = new ArrayList<>();
        for (IndexSpec index : before.indexes()) {
            // Un indice che qui non si può ricreare com'è resta quello che c'è, e lo script dice perché.
            boolean stuck = after.indexes().stream()
                    .anyMatch(i -> i.name().equals(index.name()) && !d.canCreateIndex(i));
            if (!stuck && !after.indexes().contains(renameColumns(index, renamed)) && !uses(index, recreated)) {
                out.addAll(d.dropIndex(ref, index));
            }
        }
        for (IndexSpec index : after.indexes()) {
            boolean existed = before.indexes().stream().filter(b -> !uses(b, recreated))
                    .map(b -> renameColumns(b, renamed)).anyMatch(index::equals);
            if (existed) {
                continue;
            }
            if (!namesRenamed(index, renamed)) {
                indexesToAdd.add(index);
                continue;
            }
            // La condizione e le espressioni sono testi del server, con i nomi di prima: l'indice si crea prima
            // di rinominare, e il server lo aggiorna da sé. Dopo, l'istruzione non troverebbe la colonna.
            IndexSpec old = beforeRename(index, renamed, recreated);
            if (old == null) {
                indexesToAdd.add(index);
            } else {
                out.addAll(d.createIndex(ref, old));
            }
        }
        // 3. Chiave primaria cambiata.
        List<String> beforePk = before.primaryKey().stream().map(n -> renamed.getOrDefault(n, n)).toList();
        boolean pkChanged = !beforePk.equals(after.primaryKey());
        boolean pkGone = !Collections.disjoint(before.primaryKey(), recreated);
        boolean pkStuck = false;
        if (pkChanged && !pkGone && !before.primaryKey().isEmpty()) {
            List<String> drop = d.dropPrimaryKey(ref, before.primaryKeyName());
            pkStuck = !DdlScript.hasStatements(drop);
            out.addAll(drop);
        }
        // 4. Colonne non più calcolate: finché una formula le usa, le altre non si tolgono e non cambiano tipo.
        for (ColumnSpec c : before.columns()) {
            if (!columns.freed(c.name())) {
                continue;
            }
            if (recreated.contains(c.name())) {
                out.add("-- " + I18n.t("features.ddl.recreatedKept", c.name()));
            }
            out.addAll(d.alterColumn(ref, c, columns.kept().get(c.name()).withName(c.name())));
        }
        // Colonne tolte.
        for (ColumnSpec c : before.columns().stream().sorted(Comparator.comparing(c -> !c.generated())).toList()) {
            if (columns.freed(c.name())) {
                continue;
            }
            if (recreated.contains(c.name())) {
                out.add("-- " + I18n.t(c.generated() ? "features.ddl.recreated" : "features.ddl.recreatedComputed",
                        c.name()));
            }
            if (!columns.kept().containsKey(c.name()) || recreated.contains(c.name())) {
                out.addAll(d.dropColumn(ref, c.name()));
                moves.add(new Move(DdlScript.count(out), c.name(), null));
            }
        }
        // 5. Tabella rinominata.
        if (!before.table().name().equals(after.table().name()) && !after.table().name().isEmpty()) {
            out.addAll(d.renameTable(ref, after.table().name()));
            ref = ref.withName(after.table().name());
        }
        // 6. Colonne rinominate, 7. modificate, 8. aggiunte.
        List<String> alters = new ArrayList<>();
        List<String> adds = new ArrayList<>();
        List<Move> added = new ArrayList<>();
        List<String> comments = new ArrayList<>();
        if (!before.comment().equals(after.comment())) {
            comments.addAll(d.tableComment(ref, after.comment()));
        }
        for (ColumnSpec c : after.columns().stream().sorted(Comparator.comparing(ColumnSpec::generated)).toList()) {
            boolean freed = columns.freed(c.originalName());
            boolean redone = recreated.contains(c.originalName());
            ColumnSpec old = redone && !freed ? null : before.column(c.originalName()).orElse(null);
            if (old == null) {
                adds.addAll(d.addColumn(ref, c));
                added.add(new Move(DdlScript.count(adds), null, c.name()));
                if (!c.comment().isEmpty()) {
                    comments.addAll(d.columnComment(ref, c.name(), c.comment()));
                }
                continue;
            }
            if (!old.name().equals(c.name())) {
                out.addAll(d.renameColumn(ref, old.name(), c.name()));
                moves.add(new Move(DdlScript.count(out), old.name(), c.name()));
            }
            if (!freed) {
                alters.addAll(d.alterColumn(ref, old, c));
            }
            if (redone ? !c.comment().isEmpty() : !old.comment().equals(c.comment())) {
                comments.addAll(d.columnComment(ref, c.name(), c.comment()));
            }
        }
        out.addAll(alters);
        int altered = DdlScript.count(out);
        added.forEach(m -> moves.add(new Move(altered + m.after(), m.from(), m.to())));
        out.addAll(adds);
        // 9. Chiave primaria, 10. indici, 11. chiavi esterne, 12. commenti.
        if ((pkChanged || pkGone) && !after.primaryKey().isEmpty()) {
            List<String> add = d.addPrimaryKey(ref, after.primaryKey());
            // Con la chiave di prima ancora lì il motore ne rifiuterebbe una seconda: resta il commento che lo dice.
            if (!pkStuck || !DdlScript.hasStatements(add)) {
                out.addAll(add);
            }
        }
        for (IndexSpec index : indexesToAdd) {
            out.addAll(d.createIndex(ref, index));
        }
        List<String> foreignKeys = deferredForeignKeys == null ? out : deferredForeignKeys;
        for (ForeignKeySpec fk : fksToAdd) {
            foreignKeys.addAll(d.addForeignKey(ref, fk));
        }
        out.addAll(comments);
        if (orderChanged(before, after)) {
            out.add("-- " + I18n.t("features.ddl.orderUnchanged"));
        }
        return out;
    }

    /**
     * Le colonne che restano, con il nome che hanno adesso.
     *
     * @param before le colonne di adesso
     * @param kept come le stesse colonne diventano
     * @param renamed il loro nome nuovo, anche se è lo stesso, per confrontare chiavi e indici
     * @param recreated quelle che vanno tolte e rifatte
     */
    private record Columns(Map<String, ColumnSpec> before, Map<String, ColumnSpec> kept, Map<String, String> renamed,
            Set<String> recreated) {
        static Columns of(TableSpec before, TableSpec after, DdlDialect d) {
            Map<String, ColumnSpec> old = new HashMap<>();
            before.columns().forEach(c -> old.put(c.name(), c));
            Map<String, ColumnSpec> kept = new HashMap<>();
            Map<String, String> renamed = new HashMap<>();
            Set<String> retyped = new HashSet<>();
            for (ColumnSpec c : after.columns()) {
                if (c.isNew() || !old.containsKey(c.originalName())) {
                    continue;
                }
                kept.put(c.originalName(), c);
                renamed.put(c.originalName(), c.name());
                if (!old.get(c.originalName()).sameType(c)) {
                    retyped.add(c.name());
                }
            }
            Set<String> recreated = new HashSet<>();
            kept.forEach((name, c) -> {
                if (d.recreatesColumn(old.get(name), c, retyped)) {
                    recreated.add(name);
                }
            });
            return new Columns(old, kept, renamed, recreated);
        }

        /** Vero se la colonna smette di essere calcolata: tiene i valori che ha. */
        boolean freed(String name) {
            return kept.containsKey(name) && before.get(name).generated() && !kept.get(name).generated();
        }
    }

    /** Vero se l'indice usa una di queste colonne, anche solo in un'espressione o nella condizione. */
    private static boolean uses(IndexSpec index, Set<String> columns) {
        return !Collections.disjoint(index.columns(), columns) || index.detail() != null && columns.stream()
                .anyMatch(c -> SqlNames.mentions(index.detail().body(), c)
                        || SqlNames.mentions(index.detail().predicate(), c));
    }

    /**
     * Una colonna che lo script toglie, aggiunge o rinomina.
     *
     * @param after quante istruzioni servono perché sia fatto
     * @param from il nome di prima, {@code null} se la colonna si aggiunge
     * @param to il nome di dopo, {@code null} se la colonna si toglie
     */
    private record Move(int after, String from, String to) {}

    /**
     * Dove sono arrivate le colonne con uno script fermato a metà. Il nome da solo non basta: quello che una
     * colonna lascia libero può averlo preso un'altra, e scambiarle ne butterebbe i valori.
     *
     * @param names dal nome prima dello script a quello di adesso, {@code null} se la colonna è stata tolta
     * @param added i nomi delle colonne che lo script ha aggiunto
     */
    record Progress(Map<String, String> names, Set<String> added) {
        /** Il nome che la colonna ha nel database, {@code null} se manca. */
        private String origin(ColumnSpec c) {
            String name = c.isNew() ? null : names.get(c.originalName());
            return name == null && added.contains(c.name()) ? c.name() : name;
        }
    }

    /**
     * Segue le colonne lungo lo script che porta {@code before} a {@code wanted}, fino a dove è arrivato.
     *
     * @param executed quante istruzioni sono riuscite
     * @param now la struttura che c'è adesso nel database
     * @return {@code null} se nel database le colonne non sono quelle che lo script doveva lasciare, per esempio
     *     perché il motore ha annullato tutto
     */
    static Progress progress(TableSpec before, TableSpec wanted, TableSpec now, int executed, DdlDialect d) {
        List<Move> moves = new ArrayList<>();
        alterStatements(before, wanted, d, moves, null);
        Map<String, String> names = new HashMap<>();
        Map<String, String> owner = new HashMap<>();
        before.columns().forEach(c -> {
            names.put(c.name(), c.name());
            owner.put(c.name(), c.name());
        });
        Set<String> added = new HashSet<>();
        for (Move m : moves) {
            if (m.after() > executed) {
                break;
            }
            if (m.from() == null) {
                added.add(m.to());
                continue;
            }
            String column = owner.remove(m.from());
            names.put(column, m.to());
            if (m.to() != null) {
                owner.put(m.to(), column);
            }
        }
        Set<String> expected = new HashSet<>(owner.keySet());
        expected.addAll(added);
        return expected.equals(new HashSet<>(now.columns().stream().map(ColumnSpec::name).toList()))
                ? new Progress(names, added) : null;
    }

    /**
     * Come {@link #remaining(TableSpec, TableSpec, TableSpec)}, quando si sa dove si è fermato lo script.
     *
     * @param progress dove sono arrivate le colonne, {@code null} se non si sa
     */
    static TableSpec remaining(TableSpec before, TableSpec wanted, TableSpec now, Progress progress) {
        return progress == null ? remaining(before, wanted, now)
                : remaining(wanted, now, wanted.columns().stream().map(progress::origin).toArray(String[]::new));
    }

    /**
     * Ciò che resta da fare quando il database è cambiato sotto il progettista: la struttura voluta, con ogni
     * colonna legata a quella che c'è ora. Serve dopo uno script fermato a metà, che non va ripetuto dall'inizio,
     * e dopo uno riuscito mentre l'utente scriveva ancora.
     *
     * @param before la struttura da cui partiva {@code wanted}, o {@code null} per una tabella nuova
     * @param wanted la struttura voluta
     * @param now la struttura che c'è adesso nel database
     */
    static TableSpec remaining(TableSpec before, TableSpec wanted, TableSpec now) {
        String[] origin = new String[wanted.columns().size()];
        Set<String> taken = new HashSet<>();
        for (int i = 0; i < origin.length; i++) {
            ColumnSpec c = wanted.columns().get(i);
            if (now.column(c.name()).isPresent() && (before == null || before.column(c.name()).isEmpty())) {
                // Un nome che prima non c'era: la colonna è già stata aggiunta, o già rinominata.
                origin[i] = c.name();
            } else if (!c.isNew() && now.column(c.originalName()).isPresent()) {
                origin[i] = c.originalName();
            }
            taken.add(origin[i]);
        }
        for (int i = 0; i < origin.length; i++) {
            String name = wanted.columns().get(i).name();
            if (origin[i] == null && now.column(name).isPresent() && taken.add(name)) {
                origin[i] = name;
            }
        }
        return remaining(wanted, now, origin);
    }

    /** @param origin il nome che ogni colonna di {@code wanted} ha nel database, {@code null} se non c'è */
    private static TableSpec remaining(TableSpec wanted, TableSpec now, String[] origin) {
        List<ColumnSpec> columns = new ArrayList<>();
        for (int i = 0; i < origin.length; i++) {
            ColumnSpec c = wanted.columns().get(i);
            // Una colonna si aggiunge in un colpo solo: vale come l'ha fatta il database. Commento e chiave sono a parte.
            columns.add(c.isNew() && origin[i] != null ? now.column(origin[i]).orElseThrow().withComment(c.comment())
                    .withPrimaryKey(c.primaryKey()).withKeyPosition(c.keyPosition())
                    : c.withOriginalName(origin[i]));
        }
        return wanted.withTable(now.table().withName(wanted.table().name())).withColumns(columns);
    }

    /** Vero se le colonne che restano hanno cambiato ordine tra loro. */
    static boolean orderChanged(TableSpec before, TableSpec after) {
        List<String> kept = after.columns().stream().filter(c -> !c.isNew()).map(ColumnSpec::originalName)
                .filter(n -> before.column(n).isPresent()).toList();
        List<String> original = before.columns().stream().map(ColumnSpec::name).filter(kept::contains).toList();
        return !kept.equals(original);
    }

    /**
     * Gli indici che non si possono riscrivere insieme al resto, già tradotti: la condizione nomina una colonna
     * con il nome di prima, e l'indice ne usa una che si crea o si rifà. Vuota se lo script si può fare.
     */
    static List<String> problems(TableSpec before, TableSpec after, DdlDialect d) {
        Columns columns = Columns.of(before, after, d);
        Map<String, String> renamed = columns.renamed();
        List<IndexSpec> same = before.indexes().stream().filter(i -> !uses(i, columns.recreated()))
                .map(i -> renameColumns(i, renamed)).toList();
        return after.indexes().stream().filter(i -> !same.contains(i) && namesRenamed(i, renamed)
                        && beforeRename(i, renamed, columns.recreated()) == null)
                .map(i -> I18n.t("features.designer.problem.indexRenamed", i.name())).toList();
    }

    /** Vero se i testi dell'indice possono nominare una colonna che cambia nome; nel dubbio vero. */
    private static boolean namesRenamed(IndexSpec index, Map<String, String> renamed) {
        if (index.detail() == null) {
            return false;
        }
        String text = index.detail().body() + ' ' + index.detail().predicate();
        return renamed.entrySet().stream().anyMatch(e -> !e.getKey().equals(e.getValue()) && names(text, e.getKey()));
    }

    /** Vero se il testo contiene il nome intero, con le virgolette di qualunque motore. */
    private static boolean names(String text, String column) {
        return java.util.regex.Pattern.compile("(?iU)(?<![\\w$#])" + java.util.regex.Pattern.quote(column)
                + "(?![\\w$#])").matcher(text).find();
    }

    /** L'indice con i nomi che le colonne hanno prima di cambiare; {@code null} se una è nuova o si rifà. */
    private static IndexSpec beforeRename(IndexSpec index, Map<String, String> renamed, Set<String> recreated) {
        Map<String, String> back = new HashMap<>();
        renamed.forEach((from, to) -> back.put(to, from));
        // Con una forma scritta dal server le colonne non si rileggono: una può essere un'espressione.
        if (index.detail().body().isEmpty() && !back.keySet().containsAll(index.columns())) {
            return null;
        }
        IndexSpec old = index.withColumns(rename(index.columns(), back));
        return uses(old, recreated) ? null : old;
    }

    private static List<String> rename(List<String> columns, Map<String, String> renamed) {
        return columns.stream().map(n -> renamed.getOrDefault(n, n)).toList();
    }

    private static IndexSpec renameColumns(IndexSpec index, Map<String, String> renamed) {
        return index.withColumns(rename(index.columns(), renamed));
    }

    /** Vero se le due strutture sono uguali per ciò che conta nel DDL. */
    public static boolean same(TableSpec before, TableSpec after, DdlDialect d) {
        return Objects.equals(before.table().name(), after.table().name())
                && !DdlScript.hasStatements(alterStatements(before, after, d));
    }
}
