package deer.client.driver.sqlserver;

import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.advisor.MissingIndex;
import deer.client.db.advisor.PlanPredicate;
import deer.client.db.advisor.PlanSortKey;
import deer.client.db.advisor.PlanStep;
import deer.client.db.advisor.PlanWarning;
import java.io.StringReader;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import javax.xml.parsers.DocumentBuilderFactory;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.InputSource;

/** Legge lo showplan XML nella forma del consigliere. */
final class SqlServerAdvisorPlan {
    private static final Pattern BRACKETED = Pattern.compile("\\[((?:[^\\]]|]])*)]");

    private SqlServerAdvisorPlan() {}

    static MetaNode table(String schema, String name) {
        return new MetaNode(MetaKind.TABLE, name, null, schema == null || schema.isEmpty() ? null : schema, null,
                null, "", false);
    }

    /** I nomi di un elenco {@code [a], [b]}. */
    static List<String> names(String list) {
        List<String> out = new ArrayList<>();
        Matcher m = BRACKETED.matcher(list == null ? "" : list);
        while (m.find()) {
            out.add(m.group(1).replace("]]", "]"));
        }
        return out;
    }

    private static String name(String bracketed) {
        List<String> n = names(bracketed);
        return n.isEmpty() ? bracketed : n.getFirst();
    }

    static PlanStep read(String xml) throws SQLException {
        Element root;
        try {
            DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
            factory.setFeature("http://apache.org/xml/features/disallow-doctype-decl", true);
            root = factory.newDocumentBuilder().parse(new InputSource(new StringReader(xml))).getDocumentElement();
        } catch (Exception e) {
            throw new SQLException("SHOWPLAN: " + e.getMessage(), e);
        }
        // La query può dare più istruzioni: conta la prima che ha un piano.
        var plans = root.getElementsByTagName("QueryPlan");
        if (plans.getLength() == 0) {
            throw new SQLException("SHOWPLAN: no plan");
        }
        Element queryPlan = (Element) plans.item(0);
        List<Element> top = children(queryPlan, "RelOp");
        if (top.isEmpty()) {
            throw new SQLException("SHOWPLAN: no plan");
        }
        List<PlanWarning> warnings = new ArrayList<>();
        for (Element w : children(queryPlan, "Warnings")) {
            warnings(w, warnings);
        }
        List<MissingIndex> missing = new ArrayList<>();
        var groups = queryPlan.getElementsByTagName("MissingIndexGroup");
        for (int i = 0; i < groups.getLength(); i++) {
            Element group = (Element) groups.item(i);
            for (Element index : children(group, "MissingIndex")) {
                List<String> equality = new ArrayList<>();
                List<String> inequality = new ArrayList<>();
                List<String> included = new ArrayList<>();
                for (Element g : children(index, "ColumnGroup")) {
                    List<String> into = switch (g.getAttribute("Usage")) {
                        case "EQUALITY" -> equality;
                        case "INEQUALITY" -> inequality;
                        default -> included;
                    };
                    children(g, "Column").forEach(c -> into.add(name(c.getAttribute("Name"))));
                }
                missing.add(new MissingIndex(table(name(index.getAttribute("Schema")),
                        name(index.getAttribute("Table"))), equality, inequality, included, -1,
                        number(group, "Impact")));
            }
        }
        PlanStep step = step(top.getFirst());
        List<PlanWarning> all = new ArrayList<>(warnings);
        all.addAll(step.warnings());
        return new PlanStep(step.kind(), step.operation(), step.schema(), step.table(), step.alias(), step.index(),
                step.filterText(), step.filter(), step.joinText(), step.join(), step.sortKeys(), step.cost(),
                step.estimatedRows(), step.actualRows(), step.loops(), step.removedRows(), step.actualMillis(),
                step.diskSort(), step.sortKilobytes(), step.children(), all, missing);
    }

    private static PlanStep step(Element op) {
        String physical = op.getAttribute("PhysicalOp");
        List<Element> own = new ArrayList<>();
        List<Element> below = new ArrayList<>();
        collect(op, own, below);
        String schema = "";
        String table = "";
        String alias = "";
        String index = "";
        String filterText = "";
        String joinText = "";
        List<PlanPredicate> filter = new ArrayList<>();
        List<PlanPredicate> join = new ArrayList<>();
        List<PlanSortKey> sortKeys = new ArrayList<>();
        List<PlanWarning> warnings = new ArrayList<>();
        double rows = -1;
        double read = -1;
        double loops = 1;
        double millis = -1;
        for (Element e : own) {
            switch (e.getTagName()) {
                case "Object" -> {
                    if (table.isEmpty() && !e.getAttribute("Table").isEmpty()) {
                        schema = name(e.getAttribute("Schema"));
                        table = name(e.getAttribute("Table"));
                        alias = name(e.getAttribute("Alias"));
                        index = name(e.getAttribute("Index"));
                    }
                }
                case "Predicate" -> {
                    for (Element scalar : children(e, "ScalarOperator")) {
                        String text = scalar.getAttribute("ScalarString");
                        if (physical.equals("Nested Loops")) {
                            joinText = text;
                            conditions(scalar, join);
                        } else {
                            filterText = text;
                            conditions(scalar, filter);
                        }
                    }
                }
                case "OrderByColumn" -> {
                    boolean descending = !truth(e.getAttribute("Ascending"));
                    children(e, "ColumnReference").forEach(c -> sortKeys.add(new PlanSortKey(
                            name(c.getAttribute("Alias")), name(c.getAttribute("Column")), descending)));
                }
                case "Warnings" -> warnings(e, warnings);
                case "RunTimeInformation" -> {
                    double total = 0;
                    double scanned = -1;
                    double executions = 0;
                    double most = 0;
                    for (Element c : children(e, "RunTimeCountersPerThread")) {
                        total += Math.max(number(c, "ActualRows"), 0);
                        double r = number(c, "ActualRowsRead");
                        scanned = r < 0 ? scanned : Math.max(scanned, 0) + r;
                        double x = Math.max(number(c, "ActualExecutions"), 0);
                        executions += x;
                        most = Math.max(most, x);
                        millis = Math.max(millis, number(c, "ActualElapsedms"));
                    }
                    // In parallelo ogni thread conta la sua esecuzione: le ripetizioni sono quelle di un thread.
                    loops = Math.max(truth(op.getAttribute("Parallel")) ? most : executions, 1);
                    rows = total / loops;
                    read = scanned < 0 ? -1 : Math.max(scanned - total, 0) / loops;
                }
                default -> { }
            }
        }
        boolean spill = own.stream().anyMatch(e -> e.getTagName().equals("SpillToTempDb"));
        PlanStep.Kind kind = switch (physical) {
            case "Table Scan", "Clustered Index Scan" -> PlanStep.Kind.FULL_SCAN;
            case "Index Seek", "Index Scan", "Clustered Index Seek" -> PlanStep.Kind.INDEX_SCAN;
            case "Sort" -> PlanStep.Kind.SORT;
            case "Nested Loops" -> PlanStep.Kind.NESTED_LOOP;
            case "Hash Match", "Merge Join", "Adaptive Join" -> PlanStep.Kind.OTHER_JOIN;
            default -> PlanStep.Kind.OTHER;
        };
        // L'ordinamento su disco ha già la sua segnalazione.
        if (kind == PlanStep.Kind.SORT) {
            warnings.removeIf(w -> w.kind() == PlanWarning.Kind.SPILL);
        }
        return new PlanStep(kind, physical, schema, table, alias, index, filterText, filter, joinText, join,
                sortKeys, number(op, "EstimatedTotalSubtreeCost"), number(op, "EstimateRows"), rows, loops, read,
                millis, kind == PlanStep.Kind.SORT && spill, -1,
                below.stream().map(SqlServerAdvisorPlan::step).toList(), warnings, List.of());
    }

    /** Gli elementi di un operatore, senza entrare in quelli sotto. */
    private static void collect(Element e, List<Element> own, List<Element> below) {
        for (Node n = e.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element child) {
                if (child.getTagName().equals("RelOp")) {
                    below.add(child);
                } else {
                    own.add(child);
                    collect(child, own, below);
                }
            }
        }
    }

    private static void warnings(Element w, List<PlanWarning> out) {
        for (Element c : children(w, "PlanAffectingConvert")) {
            out.add(new PlanWarning(PlanWarning.Kind.IMPLICIT_CONVERSION,
                    c.getAttribute("ConvertIssue") + ": " + c.getAttribute("Expression")));
        }
        for (Element c : children(w, "ColumnsWithNoStatistics")) {
            out.add(new PlanWarning(PlanWarning.Kind.MISSING_STATISTICS, String.join(", ",
                    children(c, "ColumnReference").stream().map(r -> name(r.getAttribute("Column"))).toList())));
        }
        for (Element c : children(w, "SpillToTempDb")) {
            out.add(new PlanWarning(PlanWarning.Kind.SPILL, "SpillLevel " + c.getAttribute("SpillLevel")));
        }
    }

    /** Le condizioni unite da AND; tutto il resto un indice semplice non lo aiuta. */
    private static void conditions(Element scalar, List<PlanPredicate> out) {
        for (Element logical : children(scalar, "Logical")) {
            if (logical.getAttribute("Operation").equals("AND")) {
                children(logical, "ScalarOperator").forEach(s -> conditions(s, out));
            } else {
                out.add(PlanPredicate.other());
            }
        }
        for (Element compare : children(scalar, "Compare")) {
            PlanPredicate.Kind kind = switch (compare.getAttribute("CompareOp")) {
                case "EQ", "IS" -> PlanPredicate.Kind.EQUALITY;
                case "LT", "LE", "GT", "GE" -> PlanPredicate.Kind.RANGE;
                default -> PlanPredicate.Kind.OTHER;
            };
            boolean found = false;
            for (Element side : children(compare, "ScalarOperator")) {
                // Solo la colonna nuda: dentro una funzione o una conversione l'indice non la trova.
                for (Element identifier : children(side, "Identifier")) {
                    for (Element c : children(identifier, "ColumnReference")) {
                        if (!c.getAttribute("Table").isEmpty()) {
                            out.add(new PlanPredicate(name(c.getAttribute("Alias").isEmpty()
                                    ? c.getAttribute("Table") : c.getAttribute("Alias")),
                                    name(c.getAttribute("Column")), kind));
                            found = true;
                        }
                    }
                }
            }
            if (!found) {
                out.add(PlanPredicate.other());
            }
        }
    }

    private static List<Element> children(Element parent, String tag) {
        List<Element> out = new ArrayList<>();
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e && e.getTagName().equals(tag)) {
                out.add(e);
            }
        }
        return out;
    }

    private static boolean truth(String s) {
        return s.equals("1") || s.equals("true");
    }

    private static double number(Element e, String attribute) {
        String s = e.getAttribute(attribute);
        return s.isEmpty() ? -1 : Double.parseDouble(s);
    }
}
