package deer.client.sqltools.refactor;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlStatement;
import deer.client.sqltools.CatalogView;
import deer.client.sqltools.refactor.QuickFixes.Edit;
import deer.client.sqltools.refactor.SqlOutline.Block;
import deer.client.sqltools.refactor.SqlOutline.Cte;
import deer.client.sqltools.refactor.SqlOutline.Item;
import deer.client.sqltools.refactor.SqlOutline.Ref;
import deer.client.sqltools.refactor.SqlOutline.Source;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/** Rinomina un alias di tabella, una CTE o un alias di colonna, toccando solo gli usi veri. */
public final class Renaming {
    /**
     * @param edits le modifiche; vuote se non si può rinominare con certezza
     * @param conflict vero se il nome nuovo è già usato e cambierebbe il significato
     * @param ambiguous vero se non si sa a quale tabella si riferisce un uso
     */
    public record Result(List<Edit> edits, boolean conflict, boolean ambiguous) {}

    private final SqlFlavor flavor;
    private final QuickFixes fixes;

    public Renaming(SqlFlavor flavor, CatalogView catalog) {
        this.flavor = flavor;
        this.fixes = new QuickFixes(flavor, catalog, name -> name);
    }

    /** Il nome sotto il cursore, se è un alias o una CTE che si può rinominare. */
    public Optional<String> target(String script, int caret) {
        return rename(script, caret, "deer_nuovo_nome").flatMap(r -> fixes.statementAt(script, caret)
                .flatMap(s -> {
                    SqlOutline o = new SqlOutline(s.text(), flavor);
                    return o.t.stream().filter(k -> k.start() <= caret - s.start() && caret - s.start() <= k.end())
                            .filter(k -> o.isName(o.t.indexOf(k))).map(k -> k.text()).findFirst();
                }));
    }

    /** Vero se il testo può essere un nome. */
    public static boolean validName(String name) {
        return name.matches("\"[^\"]+\"|`[^`]+`|\\[[^\\]]+\\]")
                || name.matches("[\\p{L}_][\\p{L}\\p{N}_$]*")
                        && !SqlOutline.RESERVED.contains(name.toUpperCase(java.util.Locale.ROOT));
    }

    /** Vuoto se sotto il cursore non c'è nulla da rinominare. */
    public Optional<Result> rename(String script, int caret, String newName) {
        Optional<SqlStatement> statement = fixes.statementAt(script, caret);
        if (!fixes.fullGrammar() || statement.isEmpty()) {
            return Optional.empty();
        }
        int offset = statement.get().start();
        SqlOutline o = new SqlOutline(statement.get().text(), flavor);
        if (!o.balanced) {
            return Optional.empty();
        }
        for (int i = 0; i < o.t.size(); i++) {
            if (o.isName(i) && o.t.get(i).start() <= caret - offset && caret - offset <= o.t.get(i).end()) {
                return at(o, i, newName).map(r -> new Result(r.edits().stream()
                        .map(e -> new Edit(e.start() + offset, e.end() + offset, e.text())).toList(),
                        r.conflict(), r.ambiguous()));
            }
        }
        return Optional.empty();
    }

    private Optional<Result> at(SqlOutline o, int token, String newName) {
        for (Cte c : o.ctes) {
            if (c.name == token) {
                return Optional.of(cte(o, c, newName));
            }
        }
        for (Block b : o.blocks) {
            for (Source s : b.sources) {
                if (s.alias == token) {
                    return Optional.of(tableAlias(o, s, newName));
                }
                if (s.cte != null && s.last == token) {
                    return Optional.of(cte(o, s.cte, newName));
                }
            }
            for (Item item : b.items) {
                if (item.alias == token) {
                    return Optional.of(columnAlias(o, b, item, newName));
                }
            }
        }
        for (Ref r : o.refs) {
            if (token < r.first() || token > r.last()) {
                continue;
            }
            int qualifierEnd = r.star() ? r.last() : r.last() - 2;
            if (token <= qualifierEnd) {
                Source s = o.resolve(r.block(), o.name(token));
                if (s == null) {
                    return Optional.empty();
                }
                return s.alias >= 0 ? Optional.of(tableAlias(o, s, newName))
                        : s.cte != null ? Optional.of(cte(o, s.cte, newName)) : Optional.empty();
            }
            // Un uso di un alias di colonna: si risale alla sua definizione.
            Block where = r.block();
            if (r.parts() > 1) {
                Source s = o.resolve(where, o.name(r.last() - 2));
                where = s == null ? null : s.derived != null ? s.derived : s.cte != null ? s.cte.body : null;
                return definition(o, where, o.name(token), newName);
            }
            Optional<Result> own = definition(o, where.first, o.name(token), newName);
            for (Source s : r.block().sources) {
                if (own.isEmpty()) {
                    own = definition(o, s.derived != null ? s.derived : s.cte != null ? s.cte.body : null,
                            o.name(token), newName);
                }
            }
            return own;
        }
        return Optional.empty();
    }

    private Optional<Result> definition(SqlOutline o, Block b, String name, String newName) {
        if (b == null) {
            return Optional.empty();
        }
        return b.items.stream().filter(i -> i.alias >= 0 && o.name(i.alias).equals(name)).findFirst()
                .map(i -> columnAlias(o, b, i, newName));
    }

    private static Edit edit(SqlOutline o, int token, String text) {
        return new Edit(o.t.get(token).start(), o.t.get(token).end(), text);
    }

    private static Result tableAlias(SqlOutline o, Source s, String newName) {
        String key = o.key(newName);
        boolean same = key.equals(o.name(s.alias));
        List<Edit> edits = new ArrayList<>(List.of(edit(o, s.alias, newName)));
        boolean conflict = !same && o.blocks.stream().filter(b -> SqlOutline.inside(b, s.block))
                .anyMatch(b -> b.sources.stream().anyMatch(x -> x != s && o.visible(x).equals(key)));
        for (Ref r : o.refs) {
            int qualifier = r.star() ? r.last() : r.last() - 2;
            if (qualifier < r.first()) {
                continue;
            }
            if (o.resolve(r.block(), o.name(qualifier)) == s) {
                edits.add(edit(o, qualifier, newName));
            } else if (!same && o.name(qualifier).equals(key) && SqlOutline.inside(r.block(), s.block)) {
                conflict = true;
            }
        }
        return new Result(edits, conflict, false);
    }

    private static Result cte(SqlOutline o, Cte c, String newName) {
        String key = o.key(newName);
        List<Edit> edits = new ArrayList<>(List.of(edit(o, c.name, newName)));
        boolean conflict = !key.equals(o.name(c.name)) && (o.ctes.stream().anyMatch(x -> o.name(x.name).equals(key))
                || o.blocks.stream().anyMatch(b -> b.sources.stream().anyMatch(x -> o.visible(x).equals(key)
                        || x.last >= 0 && o.name(x.last).equals(key))));
        for (Block b : o.blocks) {
            for (Source s : b.sources) {
                if (s.cte == c) {
                    edits.add(edit(o, s.last, newName));
                }
            }
        }
        for (Ref r : o.refs) {
            int qualifier = r.star() ? r.last() : r.last() - 2;
            if (qualifier >= r.first()) {
                Source s = o.resolve(r.block(), o.name(qualifier));
                if (s != null && s.cte == c && s.alias < 0) {
                    edits.add(edit(o, qualifier, newName));
                }
            }
        }
        return new Result(edits, conflict, false);
    }

    private static final class Columns {
        final Set<Edit> edits = new LinkedHashSet<>();
        final Set<Block> seen = new java.util.HashSet<>();
        boolean conflict;
        boolean ambiguous;
    }

    private static Result columnAlias(SqlOutline o, Block b, Item item, String newName) {
        Columns c = new Columns();
        String old = o.name(item.alias);
        String key = o.key(newName);
        c.edits.add(edit(o, item.alias, newName));
        c.conflict = !key.equals(old) && b.items.stream().anyMatch(other -> other != item
                && (other.alias >= 0 ? o.name(other.alias).equals(key)
                        : o.isName(other.to - 1) && o.name(other.to - 1).equals(key)));
        for (Ref r : o.refs) {
            if ((r.block() == b || r.block() == b.last) && r.parts() == 1) {
                for (String word : List.of("ORDER", "GROUP", "HAVING")) {
                    int[] clause = r.block().clause(word, o);
                    if (clause != null && r.first() >= clause[0] && r.first() < clause[1]) {
                        if (o.name(r.first()).equals(old)) {
                            c.edits.add(edit(o, r.first(), newName));
                        } else if (o.name(r.first()).equals(key) && !key.equals(old)) {
                            c.conflict = true;
                        }
                    }
                }
            }
        }
        if (b.first == b) {
            outward(o, b, old, newName, c);
        }
        return new Result(c.ambiguous ? List.of() : List.copyOf(c.edits), c.conflict, c.ambiguous);
    }

    /** Gli usi fuori dal blocco che dà la colonna: la query che lo legge, e così via. */
    private static void outward(SqlOutline o, Block from, String old, String newName, Columns c) {
        if (!c.seen.add(from) || from.cteOf != null && !from.cteOf.columns.isEmpty()) {
            return;
        }
        for (Block p : o.blocks) {
            for (Source s : p.sources) {
                boolean reads = from.derivedOf == s && s.columns.isEmpty()
                        || from.cteOf != null && s.cte == from.cteOf;
                if (!reads) {
                    continue;
                }
                List<Integer> used = new ArrayList<>();
                for (Ref r : o.refs) {
                    if (r.star()) {
                        continue;
                    }
                    if (r.parts() > 1 && o.name(r.last()).equals(old)
                            && o.resolve(r.block(), o.name(r.last() - 2)) == s) {
                        used.add(r.last());
                    } else if (r.parts() == 1 && r.block() == p && o.name(r.first()).equals(old)) {
                        // Senza qualificatore è certo solo se la sorgente è una sola.
                        if (p.sources.size() > 1) {
                            c.ambiguous = true;
                        } else {
                            used.add(r.first());
                        }
                    } else if (r.parts() == 1 && r.block() == p && o.name(r.first()).equals(o.key(newName))
                            && !o.key(newName).equals(old)) {
                        c.conflict = true;
                    }
                }
                used.forEach(u -> c.edits.add(edit(o, u, newName)));
                boolean passes = p.items.stream().anyMatch(i -> o.is(i.to - 1, "*")
                        || i.alias < 0 && used.contains(i.to - 1));
                if (passes && p.first == p) {
                    outward(o, p, old, newName, c);
                }
            }
        }
    }
}
