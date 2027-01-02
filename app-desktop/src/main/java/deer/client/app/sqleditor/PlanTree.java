package deer.client.app.sqleditor;

import deer.client.db.plan.PlanNode;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il piano di esecuzione come albero di operazioni. Riconosce le forme che i
 * database restituiscono:
 *
 * <ul>
 *   <li>righe con identificatore e padre ({@code id},
 *       {@code parent}, {@code detail}) o ({@code NodeId},
 *       {@code Parent}, {@code StmtText});
 *   <li>testo indentato con {@code ->}, o di una sola operazione con il suo
 *       {@code cost=}, da cui prende costo e righe stimate ed effettive;
 *   <li>la tabella di testo con le colonne separate da {@code |}, con la colonna
 *       {@code Operation} indentata;
 *   <li>altrimenti, un nodo per riga.
 * </ul>
 */
public final class PlanTree {
    private static final Pattern PG_COST = Pattern.compile("cost=([0-9.]+)\\.\\.([0-9.]+)");
    private static final Pattern PG_ROWS = Pattern.compile("\\bcost=[^)]*?\\brows=(\\d+)");
    private static final Pattern PG_ACTUAL = Pattern.compile("actual\\b[^)]*?\\brows=(\\d+)");
    private static final Pattern PG_PAREN = Pattern.compile("\\s*\\((?:cost|actual)=?[^)]*\\)");

    /** Un'operazione del piano, con le sue figlie. */
    public static final class Node {
        private final String operation;
        private final String cost;
        private final String rows;
        private final String actualRows;
        private final List<String> details = new ArrayList<>();
        private final List<Node> children = new ArrayList<>();
        /** La forma strutturata, se il piano è nato così. */
        private PlanNode plan;

        /**
         * Crea un nodo.
         *
         * @param operation l'operazione
         * @param cost il costo stimato, vuoto se non c'è
         * @param rows le righe stimate, vuote se non ci sono
         * @param actualRows le righe effettive, vuote se il piano non è stato eseguito
         */
        public Node(String operation, String cost, String rows, String actualRows) {
            this.operation = operation;
            this.cost = cost == null ? "" : cost;
            this.rows = rows == null ? "" : rows;
            this.actualRows = actualRows == null ? "" : actualRows;
        }

        /** Il nodo di un piano strutturato, con le sue figlie. */
        public static Node of(PlanNode plan) {
            PlanNode.Metrics m = plan.metrics();
            Node n = new Node(plan.object().isEmpty() ? plan.operation() : plan.operation() + " " + plan.object(),
                    format(m.cost()), format(m.estimatedRows()), format(m.actualRows()));
            n.plan = plan;
            plan.warnings().forEach(w -> n.details.add("⚠ " + w));
            // Gli attributi solo numerici del piano XML riempirebbero la riga: restano nel file e nel confronto.
            plan.properties().forEach((k, v) -> {
                if (!v.matches("[0-9.eE+-]+|true|false|0|1")) {
                    n.details.add(k.equals("details") ? v : k + ": " + v);
                }
            });
            plan.children().forEach(c -> n.children.add(of(c)));
            return n;
        }

        /** @return il nodo in forma strutturata, con le figlie */
        public PlanNode toPlan() {
            if (plan != null) {
                return plan;
            }
            return new PlanNode(operation, "",
                    new PlanNode.Metrics(parsed(cost), parsed(rows), parsed(actualRows), null, null, null, null,
                            null, null),
                    details.isEmpty() ? Map.of() : Map.of("details", String.join("; ", details)), List.of(),
                    children.stream().map(Node::toPlan).toList());
        }

        /** @return di quanto le righe vere si allontanano dalla stima, se da 10 volte in su */
        public String deviation() {
            var d = toPlan().metrics().deviation();
            return d.isPresent() && d.getAsDouble() >= 10 ? "⚠ ×" + Math.round(d.getAsDouble()) : "";
        }

        /** @return le esecuzioni, vuote se non ci sono */
        public String executions() {
            return plan == null ? "" : format(plan.metrics().executions());
        }

        /** @return il tempo trascorso in ms, vuoto se non c'è */
        public String elapsed() {
            return plan == null ? "" : format(plan.metrics().elapsedMillis());
        }

        /** @return il tempo di CPU in ms, vuoto se non c'è */
        public String cpu() {
            return plan == null ? "" : format(plan.metrics().cpuMillis());
        }

        /** @return le letture logiche, vuote se non ci sono */
        public String logicalReads() {
            return plan == null ? "" : format(plan.metrics().logicalReads());
        }

        /** @return le letture fisiche, vuote se non ci sono */
        public String physicalReads() {
            return plan == null ? "" : format(plan.metrics().physicalReads());
        }

        /** @return la memoria in KB, vuota se non c'è */
        public String memory() {
            Double bytes = plan == null ? null : plan.metrics().memoryBytes();
            return bytes == null ? "" : format(bytes / 1024);
        }

        /** @return l'operazione */
        public String operation() {
            return operation;
        }

        /** @return il costo stimato, vuoto se non c'è */
        public String cost() {
            return cost;
        }

        /** @return le righe stimate, vuote se non ci sono */
        public String rows() {
            return rows;
        }

        /** @return le righe effettive, vuote se non ci sono */
        public String actualRows() {
            return actualRows;
        }

        /** @return le righe di dettaglio, come filtri e condizioni */
        public List<String> details() {
            return details;
        }

        /** @return le operazioni figlie */
        public List<Node> children() {
            return children;
        }

        @Override
        public String toString() {
            return operation;
        }
    }

    private PlanTree() {}

    private static String format(Double n) {
        if (n == null) {
            return "";
        }
        return n == Math.rint(n) && Math.abs(n) < 1e15 ? String.valueOf(n.longValue())
                : String.format(Locale.ROOT, "%.4f", n).replaceFirst("\\.?0+$", "");
    }

    private static Double parsed(String text) {
        try {
            return text.isEmpty() ? null : Double.valueOf(text);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Costruisce l'albero dalle righe del piano.
     *
     * @param labels i nomi delle colonne
     * @param rows le righe
     * @return le radici dell'albero
     */
    public static List<Node> parse(List<String> labels, List<List<Object>> rows) {
        int id = index(labels, "id", "nodeid", "node_id", "selectid");
        int parent = index(labels, "parent", "parentid", "parent_id");
        int detail = index(labels, "detail", "stmttext", "operation", "plan");
        if (id >= 0 && parent >= 0 && detail >= 0) {
            return byParent(labels, rows, id, parent, detail);
        }
        int textColumn = labels.size() == 1 ? 0 : -1;
        if (labels.size() == 2 && !rows.isEmpty() && String.valueOf(rows.getFirst().get(1)).contains("\n")) {
            // Coppie (explain_key, explain_value) con tutto il piano nel secondo valore.
            textColumn = 1;
        }
        if (textColumn >= 0) {
            List<String> lines = new ArrayList<>();
            for (List<Object> r : rows) {
                Object v = r.get(textColumn);
                if (v != null) {
                    lines.addAll(List.of(v.toString().split("\\R")));
                }
            }
            return text(lines);
        }
        return flat(labels, rows);
    }

    /**
     * Costruisce l'albero da un piano di solo testo.
     *
     * @param lines le righe del piano
     * @return le radici
     */
    public static List<Node> text(List<String> lines) {
        for (String l : lines) {
            if (l.contains("->")) {
                return arrowIndented(lines);
            }
        }
        // Un piano di PostgreSQL con una sola operazione non ha frecce: lo dice la prima riga.
        if (lines.stream().filter(l -> !l.isBlank()).findFirst()
                .filter(l -> PG_COST.matcher(l).find() || PG_ACTUAL.matcher(l).find()).isPresent()) {
            return arrowIndented(lines);
        }
        for (String l : lines) {
            if (l.strip().startsWith("|") && l.contains("Operation")) {
                return pipeTable(lines);
            }
        }
        List<Node> out = new ArrayList<>();
        for (String l : lines) {
            if (!l.isBlank()) {
                out.add(new Node(l.strip(), "", "", ""));
            }
        }
        return out;
    }

    private static List<Node> byParent(List<String> labels, List<List<Object>> rows, int id, int parent,
            int detail) {
        int cost = index(labels, "cost", "totalsubtreecost", "total_cost");
        // SQL Server con STATISTICS PROFILE dà sia «Rows» (le vere) sia «EstimateRows».
        int estimate = index(labels, "estimaterows", "estimate_rows", "rows");
        int actual = index(labels, "actualrows", "actual_rows");
        if (actual < 0 && estimate != index(labels, "rows")) {
            actual = index(labels, "rows");
        }
        int executions = index(labels, "executes");
        int warnings = index(labels, "warnings");
        int argument = index(labels, "argument");
        int defined = index(labels, "definedvalues");
        Map<String, Node> byId = new HashMap<>();
        List<Node> roots = new ArrayList<>();
        for (List<Object> r : rows) {
            Node n = new Node(text(r.get(detail)).strip(), cell(r, cost), cell(r, estimate), cell(r, actual));
            if (!cell(r, warnings).isEmpty()) {
                n.details.add("Warnings: " + cell(r, warnings));
            }
            for (int extra : new int[] {argument, defined}) {
                if (!cell(r, extra).isEmpty()) {
                    n.details.add(cell(r, extra));
                }
            }
            if (!cell(r, executions).isEmpty() && !cell(r, executions).equals("1")) {
                n.details.add("Executes: " + cell(r, executions));
            }
            String self = text(r.get(id));
            Node up = byId.get(text(r.get(parent)));
            if (up == null) {
                roots.add(n);
            } else {
                up.children.add(n);
            }
            byId.put(self, n);
        }
        return roots;
    }

    private static List<Node> arrowIndented(List<String> lines) {
        List<Node> roots = new ArrayList<>();
        Deque<Map.Entry<Integer, Node>> stack = new ArrayDeque<>();
        Node last = null;
        int rootIndent = -1;
        for (String line : lines) {
            if (line.isBlank()) {
                continue;
            }
            int arrow = line.indexOf("->");
            int indent = leading(line);
            boolean node = arrow >= 0 && line.substring(0, arrow).isBlank();
            if (!node && last != null && indent > rootIndent) {
                last.details.add(line.strip());
                continue;
            }
            String body = node ? line.substring(arrow + 2).strip() : line.strip();
            Node n = pgNode(body);
            int level = node ? arrow : indent;
            if (!node) {
                rootIndent = indent;
                stack.clear();
                roots.add(n);
            } else {
                while (!stack.isEmpty() && stack.peek().getKey() >= level) {
                    stack.pop();
                }
                if (stack.isEmpty()) {
                    roots.add(n);
                } else {
                    stack.peek().getValue().children.add(n);
                }
            }
            stack.push(Map.entry(level, n));
            last = n;
        }
        return roots;
    }

    private static Node pgNode(String body) {
        String cost = "";
        String rows = "";
        String actual = "";
        Matcher m = PG_COST.matcher(body);
        if (m.find()) {
            cost = m.group(2);
        }
        m = PG_ROWS.matcher(body);
        if (m.find()) {
            rows = m.group(1);
        }
        m = PG_ACTUAL.matcher(body);
        if (m.find()) {
            actual = m.group(1);
        }
        String operation = PG_PAREN.matcher(body).replaceAll("").strip();
        return new Node(operation.isEmpty() ? body : operation, cost, rows, actual);
    }

    private static List<Node> pipeTable(List<String> lines) {
        List<String> header = null;
        int operation = -1;
        int name = -1;
        int rows = -1;
        int cost = -1;
        List<Node> roots = new ArrayList<>();
        Deque<Map.Entry<Integer, Node>> stack = new ArrayDeque<>();
        for (String line : lines) {
            String s = line.strip();
            if (!s.startsWith("|")) {
                continue;
            }
            List<String> cells = cells(s);
            if (header == null) {
                if (s.contains("Operation")) {
                    header = cells.stream().map(c -> c.strip().toLowerCase(Locale.ROOT)).toList();
                    operation = header.indexOf("operation");
                    name = header.indexOf("name");
                    rows = header.indexOf("rows");
                    for (int i = 0; i < header.size(); i++) {
                        if (header.get(i).startsWith("cost")) {
                            cost = i;
                        }
                    }
                }
                continue;
            }
            if (operation < 0 || operation >= cells.size()) {
                continue;
            }
            String op = cells.get(operation);
            int level = leading(op);
            String label = op.strip();
            if (name >= 0 && name < cells.size() && !cells.get(name).isBlank()) {
                label += " " + cells.get(name).strip();
            }
            Node n = new Node(label, cost >= 0 && cost < cells.size() ? cells.get(cost).strip() : "",
                    rows >= 0 && rows < cells.size() ? cells.get(rows).strip() : "", "");
            while (!stack.isEmpty() && stack.peek().getKey() >= level) {
                stack.pop();
            }
            if (stack.isEmpty()) {
                roots.add(n);
            } else {
                stack.peek().getValue().children.add(n);
            }
            stack.push(Map.entry(level, n));
        }
        return roots;
    }

    /** Le celle tra le barre verticali, con gli spazi interni (servono per l'indentazione). */
    private static List<String> cells(String line) {
        String inner = line.substring(1, line.endsWith("|") && line.length() > 1 ? line.length() - 1 : line.length());
        List<String> out = new ArrayList<>();
        for (String c : inner.split("\\|", -1)) {
            out.add(c.startsWith(" ") ? c.substring(1) : c);
        }
        return out;
    }

    private static List<Node> flat(List<String> labels, List<List<Object>> rows) {
        int cost = index(labels, "cost", "totalsubtreecost", "total_cost");
        int estimate = index(labels, "rows", "estimaterows", "estimate_rows");
        List<Node> out = new ArrayList<>();
        for (List<Object> r : rows) {
            List<String> parts = new ArrayList<>();
            for (int i = 0; i < r.size(); i++) {
                String v = text(r.get(i)).strip();
                if (i != cost && i != estimate && !v.isEmpty()) {
                    parts.add(v);
                }
            }
            out.add(new Node(String.join(" · ", parts), cell(r, cost), cell(r, estimate), ""));
        }
        return out;
    }

    private static int leading(String s) {
        int i = 0;
        while (i < s.length() && s.charAt(i) == ' ') {
            i++;
        }
        return i;
    }

    private static String cell(List<Object> row, int index) {
        return index < 0 || index >= row.size() ? "" : text(row.get(index)).strip();
    }

    private static String text(Object o) {
        return o == null ? "" : o.toString();
    }

    private static int index(List<String> labels, String... names) {
        for (String n : names) {
            for (int i = 0; i < labels.size(); i++) {
                if (labels.get(i).toLowerCase(Locale.ROOT).equals(n)) {
                    return i;
                }
            }
        }
        return -1;
    }
}
