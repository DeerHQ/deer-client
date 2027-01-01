package deer.client.sqltools.diff;

import java.util.ArrayList;
import java.util.List;
import java.util.Objects;

/**
 * L'unione in tre parti riga per riga: parti da una base comune, le modifiche
 * in punti diversi si uniscono da sole, quelle nello stesso punto restano un
 * conflitto da scegliere. Senza base ogni differenza è un conflitto.
 */
public final class ThreeWayMerge {
    private ThreeWayMerge() {}

    /** Un pezzo del risultato. */
    public record Chunk(boolean conflict, List<String> mine, List<String> theirs) {
        public Chunk {
            mine = List.copyOf(mine);
            theirs = List.copyOf(theirs);
        }
    }

    /** Come si risolve un conflitto. */
    public enum Choice {
        MINE,
        THEIRS,
        BOTH
    }

    /** I pezzi nell'ordine del testo; per quelli non in conflitto conta {@code mine}. */
    public static List<Chunk> merge(String base, String mine, String theirs) {
        List<String> m = LineDiff.lines(mine);
        List<String> t = LineDiff.lines(theirs);
        if (base == null) {
            return twoWay(m, t);
        }
        List<String> b = LineDiff.lines(base);
        List<Edit> left = edits(b, m);
        List<Edit> right = edits(b, t);
        List<Chunk> out = new ArrayList<>();
        int pos = 0;
        int i = 0;
        int j = 0;
        while (i < left.size() || j < right.size()) {
            int from = Math.min(i < left.size() ? left.get(i).from : Integer.MAX_VALUE,
                    j < right.size() ? right.get(j).from : Integer.MAX_VALUE);
            int to = from;
            int li = i;
            int rj = j;
            // Il gruppo cresce finché una modifica di una parte tocca quelle già prese.
            boolean grown = true;
            while (grown) {
                grown = false;
                while (li < left.size() && left.get(li).from <= to) {
                    to = Math.max(to, left.get(li++).to);
                    grown = true;
                }
                while (rj < right.size() && right.get(rj).from <= to) {
                    to = Math.max(to, right.get(rj++).to);
                    grown = true;
                }
            }
            add(out, b.subList(pos, from));
            List<String> a = apply(b, from, to, left.subList(i, li));
            List<String> c = apply(b, from, to, right.subList(j, rj));
            if (li == i) {
                add(out, c);
            } else if (rj == j || a.equals(c)) {
                add(out, a);
            } else {
                out.add(new Chunk(true, a, c));
            }
            pos = to;
            i = li;
            j = rj;
        }
        add(out, b.subList(pos, b.size()));
        return out;
    }

    /** Il testo unito; {@code choices} ha una scelta per ogni conflitto, nell'ordine. */
    public static String text(List<Chunk> chunks, List<Choice> choices) {
        List<String> lines = new ArrayList<>();
        int conflict = 0;
        for (Chunk c : chunks) {
            if (!c.conflict()) {
                lines.addAll(c.mine());
                continue;
            }
            Choice choice = Objects.requireNonNull(choices.get(conflict++), "conflitto senza scelta");
            if (choice != Choice.THEIRS) {
                lines.addAll(c.mine());
            }
            if (choice != Choice.MINE) {
                lines.addAll(c.theirs());
            }
        }
        return lines.isEmpty() ? "" : String.join("\n", lines) + "\n";
    }

    /** Le righe {@code [from, to)} della base sostituite da {@code lines}. */
    private record Edit(int from, int to, List<String> lines) {}

    private static List<Edit> edits(List<String> base, List<String> other) {
        List<Edit> out = new ArrayList<>();
        int at = 0;
        int from = -1;
        List<String> lines = new ArrayList<>();
        int removed = 0;
        for (LineDiff.Row r : LineDiff.compare(base, other).rows()) {
            if (r.kind() == LineDiff.Kind.EQUAL) {
                if (from >= 0) {
                    out.add(new Edit(from, from + removed, List.copyOf(lines)));
                    from = -1;
                    lines.clear();
                    removed = 0;
                }
                at++;
                continue;
            }
            if (from < 0) {
                from = at;
            }
            if (r.leftLine() >= 0) {
                removed++;
                at++;
            }
            if (r.rightLine() >= 0) {
                lines.add(r.right());
            }
        }
        if (from >= 0) {
            out.add(new Edit(from, from + removed, List.copyOf(lines)));
        }
        return out;
    }

    private static List<String> apply(List<String> base, int from, int to, List<Edit> edits) {
        List<String> out = new ArrayList<>();
        int pos = from;
        for (Edit e : edits) {
            out.addAll(base.subList(pos, e.from));
            out.addAll(e.lines);
            pos = e.to;
        }
        out.addAll(base.subList(pos, to));
        return out;
    }

    private static List<Chunk> twoWay(List<String> mine, List<String> theirs) {
        List<Chunk> out = new ArrayList<>();
        List<String> a = new ArrayList<>();
        List<String> c = new ArrayList<>();
        for (LineDiff.Row r : LineDiff.compare(mine, theirs).rows()) {
            if (r.kind() == LineDiff.Kind.EQUAL) {
                if (!a.isEmpty() || !c.isEmpty()) {
                    out.add(new Chunk(true, a, c));
                    a.clear();
                    c.clear();
                }
                add(out, List.of(r.left()));
                continue;
            }
            if (r.leftLine() >= 0) {
                a.add(r.left());
            }
            if (r.rightLine() >= 0) {
                c.add(r.right());
            }
        }
        if (!a.isEmpty() || !c.isEmpty()) {
            out.add(new Chunk(true, a, c));
        }
        return out;
    }

    private static void add(List<Chunk> out, List<String> lines) {
        if (!lines.isEmpty()) {
            out.add(new Chunk(false, lines, lines));
        }
    }
}
