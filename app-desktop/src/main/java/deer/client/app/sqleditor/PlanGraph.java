package deer.client.app.sqleditor;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.OptionalDouble;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il piano come diagramma: dalle stesse operazioni dell'albero calcola le
 * posizioni (radice a sinistra), lo spessore dei collegamenti, gli avvisi,
 * l'operazione più costosa e il peso di ogni istruzione. Non disegna nulla.
 */
public final class PlanGraph {
    /** Larghezza di un nodo. */
    public static final double WIDTH = 240;
    /** Altezza di un nodo. */
    public static final double HEIGHT = 92;
    /** Spazio tra un livello e il successivo. */
    public static final double GAP_X = 64;
    /** Spazio tra due nodi uno sotto l'altro. */
    public static final double GAP_Y = 14;
    /** Altezza dell'intestazione di ogni istruzione. */
    public static final double HEADER = 32;

    /** Che cosa non va in un'operazione. */
    public enum Warning {
        /** Righe stimate e vere lontane di dieci volte o più. */
        BAD_ESTIMATE,
        /** Lavoro finito su disco. */
        SPILL,
        /** Conversione implicita. */
        CONVERSION,
        /** Statistiche mancanti. */
        NO_STATISTICS
    }

    private static final Pattern NUMBER = Pattern.compile("^\\s*([0-9]+(?:\\.[0-9]+)?(?:[eE][+-]?[0-9]+)?)\\s*([KMG])?");
    private static final Pattern SPILL = Pattern.compile("(?i)external (merge|sort)|\\bdisk( usage)?: *[1-9]"
            + "|temp (read|written)=[1-9]|spill");
    private static final Pattern CONVERSION = Pattern.compile("CONVERT_IMPLICIT");
    private static final Pattern NO_STATISTICS = Pattern.compile("(?i)\\bNO STATS\\b|missing statistics|NoStatistics"
            + "|statistics not collected");

    /** Un'operazione messa al suo posto. */
    public static final class Box {
        private final PlanTree.Node node;
        private final Box parent;
        private final int statement;
        private final int depth;
        private final List<Box> children = new ArrayList<>();
        private final Set<Warning> warnings;
        private double y;
        private boolean costliest;

        private Box(PlanTree.Node node, Box parent, int statement, int depth) {
            this.node = node;
            this.parent = parent;
            this.statement = statement;
            this.depth = depth;
            this.warnings = findWarnings(node);
        }

        /** @return l'operazione, la stessa dell'albero */
        public PlanTree.Node node() {
            return node;
        }

        /** @return il padre, {@code null} per una radice */
        public Box parent() {
            return parent;
        }

        /** @return le figlie */
        public List<Box> children() {
            return children;
        }

        /** @return l'istruzione, da 0 */
        public int statement() {
            return statement;
        }

        /** @return la distanza dalla radice */
        public int depth() {
            return depth;
        }

        /** @return la posizione orizzontale */
        public double x() {
            return depth * (WIDTH + GAP_X);
        }

        /** @return la posizione verticale */
        public double y() {
            return y;
        }

        /** @return gli avvisi */
        public Set<Warning> warnings() {
            return warnings;
        }

        /** @return vero per l'operazione con il costo proprio più alto */
        public boolean costliest() {
            return costliest;
        }
    }

    /**
     * Un'istruzione del lotto.
     *
     * @param top dove comincia la sua intestazione
     * @param weight la quota del costo totale, da 0 a 1; vuota se il piano non dà costi
     */
    public record Statement(double top, OptionalDouble weight) {}

    private final List<Box> boxes = new ArrayList<>();
    private final List<Statement> statements = new ArrayList<>();
    private double width;
    private double height;
    private double cursor;

    private PlanGraph() {}

    /**
     * @param plans le radici del piano di ogni istruzione
     * @return il diagramma
     */
    public static PlanGraph of(List<List<PlanTree.Node>> plans) {
        PlanGraph g = new PlanGraph();
        List<OptionalDouble> costs = plans.stream().map(PlanGraph::cost).toList();
        boolean known = costs.stream().allMatch(OptionalDouble::isPresent);
        double total = known ? costs.stream().mapToDouble(OptionalDouble::getAsDouble).sum() : 0;
        for (int i = 0; i < plans.size(); i++) {
            g.statements.add(new Statement(g.cursor, total > 0
                    ? OptionalDouble.of(costs.get(i).getAsDouble() / total) : OptionalDouble.empty()));
            g.cursor += HEADER;
            for (PlanTree.Node root : plans.get(i)) {
                g.place(root, null, i, 0);
            }
            g.cursor += GAP_Y;
        }
        g.height = g.cursor;
        g.markCostliest();
        return g;
    }

    private Box place(PlanTree.Node node, Box parent, int statement, int depth) {
        Box box = new Box(node, parent, statement, depth);
        boxes.add(box);
        width = Math.max(width, box.x() + WIDTH);
        for (PlanTree.Node child : node.children()) {
            box.children.add(place(child, box, statement, depth + 1));
        }
        if (box.children.isEmpty()) {
            box.y = cursor;
            cursor += HEIGHT + GAP_Y;
        } else {
            box.y = (box.children.getFirst().y + box.children.getLast().y) / 2;
        }
        return box;
    }

    private void markCostliest() {
        boolean costs = boxes.stream().anyMatch(b -> number(b.node.cost()).isPresent());
        Box best = null;
        double most = 0;
        for (Box b : boxes) {
            double own = costs ? number(b.node.cost()).orElse(0)
                    - b.children.stream().mapToDouble(c -> number(c.node.cost()).orElse(0)).sum()
                    : rows(b.node).orElse(0);
            if (own > most) {
                most = own;
                best = b;
            }
        }
        if (best != null) {
            best.costliest = true;
        }
    }

    private static OptionalDouble cost(List<PlanTree.Node> roots) {
        double sum = 0;
        for (PlanTree.Node n : roots) {
            OptionalDouble c = number(n.cost());
            if (c.isEmpty()) {
                return OptionalDouble.empty();
            }
            sum += c.getAsDouble();
        }
        return roots.isEmpty() ? OptionalDouble.empty() : OptionalDouble.of(sum);
    }

    /** @return le operazioni, ogni padre prima dei figli, nell'ordine dell'albero */
    public List<Box> boxes() {
        return boxes;
    }

    /** @return le istruzioni */
    public List<Statement> statements() {
        return statements;
    }

    /** @return la larghezza del diagramma */
    public double width() {
        return width;
    }

    /** @return l'altezza del diagramma */
    public double height() {
        return height;
    }

    /**
     * La prima operazione dopo {@code from} che contiene il testo, ricominciando dall'inizio.
     *
     * @param from l'indice da cui si parte, escluso; {@code -1} per l'inizio
     * @return l'indice in {@link #boxes()}, {@code -1} se non c'è
     */
    public int find(String text, int from) {
        String wanted = text.strip().toLowerCase(Locale.ROOT);
        for (int i = 1; i <= boxes.size() && !wanted.isEmpty(); i++) {
            int at = Math.floorMod(from + i, boxes.size());
            PlanTree.Node n = boxes.get(at).node;
            if ((n.operation() + " " + String.join(" ", n.details())).toLowerCase(Locale.ROOT).contains(wanted)) {
                return at;
            }
        }
        return -1;
    }

    /** @return lo spessore del collegamento che porta al padre le righe di questa operazione */
    public static double thickness(PlanTree.Node node) {
        return Math.min(14, 1.5 + 2 * Math.log10(Math.max(1, rows(node).orElse(1))));
    }

    /** Le righe vere, o quelle stimate. */
    private static OptionalDouble rows(PlanTree.Node node) {
        OptionalDouble actual = number(node.actualRows());
        return actual.isPresent() ? actual : number(node.rows());
    }

    /** Il numero con cui comincia un testo del piano, con i suffissi K, M e G di Oracle. */
    static OptionalDouble number(String text) {
        Matcher m = NUMBER.matcher(text);
        if (!m.find()) {
            return OptionalDouble.empty();
        }
        double factor = m.group(2) == null ? 1 : switch (m.group(2)) {
            case "K" -> 1e3;
            case "M" -> 1e6;
            default -> 1e9;
        };
        return OptionalDouble.of(Double.parseDouble(m.group(1)) * factor);
    }

    private static Set<Warning> findWarnings(PlanTree.Node node) {
        Set<Warning> out = EnumSet.noneOf(Warning.class);
        String text = node.operation() + "\n" + String.join("\n", node.details());
        OptionalDouble estimate = number(node.rows());
        OptionalDouble actual = number(node.actualRows());
        if (estimate.isPresent() && actual.isPresent()) {
            double runs = !node.executions().isEmpty() ? number(node.executions()).orElse(1) : node.details().stream().filter(d -> d.startsWith("Executes: "))
                    .mapToDouble(d -> number(d.substring(10)).orElse(1)).findFirst().orElse(1);
            double e = Math.max(1, estimate.getAsDouble());
            double a = Math.max(1, actual.getAsDouble() / Math.max(1, runs));
            if (Math.max(e, a) >= 100 && Math.max(e, a) / Math.min(e, a) >= 10) {
                out.add(Warning.BAD_ESTIMATE);
            }
        }
        if (SPILL.matcher(text).find()) {
            out.add(Warning.SPILL);
        }
        if (CONVERSION.matcher(text).find()) {
            out.add(Warning.CONVERSION);
        }
        if (NO_STATISTICS.matcher(text).find()) {
            out.add(Warning.NO_STATISTICS);
        }
        return out;
    }
}
