package deer.client.driver.sqlserver;

import deer.client.core.Explanation;
import deer.client.db.plan.PlanNode;
import deer.client.db.plan.PlanReader;
import deer.client.db.plan.PlanXml;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

/** Il piano XML di {@code SET STATISTICS XML}, {@code SHOWPLAN_XML} e dei file {@code .sqlplan}. */
final class SqlServerPlanReader implements PlanReader {
    private static final int MAX_DEPTH = 500;

    @Override
    public Optional<List<PlanNode>> read(List<String> labels, List<List<Object>> rows) {
        if (labels.size() != 1 || rows.isEmpty() || rows.getFirst().getFirst() == null) {
            return Optional.empty();
        }
        // Il valore può arrivare come testo o come SQLXML già convertito in testo.
        return readFile(rows.getFirst().getFirst().toString());
    }

    @Override
    public Optional<List<PlanNode>> readFile(String text) {
        if (!text.contains("<ShowPlanXML")) {
            return Optional.empty();
        }
        Element root = PlanXml.parse(text).getDocumentElement();
        var statements = root.getElementsByTagName("StmtSimple");
        List<PlanNode> out = new ArrayList<>();
        for (int i = 0; i < statements.getLength(); i++) {
            Element statement = (Element) statements.item(i);
            for (Element plan : children(statement, "QueryPlan")) {
                for (Element op : children(plan, "RelOp")) {
                    out.add(operation(op, statement, plan, 0));
                }
            }
        }
        if (out.isEmpty()) {
            throw new IllegalArgumentException("RelOp");
        }
        return Optional.of(out);
    }

    /** {@code statement} e {@code plan} sono valorizzati solo per la radice. */
    private static PlanNode operation(Element op, Element statement, Element plan, int depth) {
        if (depth > MAX_DEPTH) {
            throw new IllegalArgumentException("depth");
        }
        Map<String, String> properties = new LinkedHashMap<>();
        List<String> warnings = new ArrayList<>();
        var attributes = op.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            String name = attributes.item(i).getNodeName();
            if (!List.of("PhysicalOp", "EstimateRows", "EstimatedTotalSubtreeCost", "NodeId").contains(name)) {
                properties.put(name, attributes.item(i).getNodeValue());
            }
        }
        List<Element> inner = new ArrayList<>();
        List<Element> own = new ArrayList<>();
        collect(op, inner, own);
        String object = "";
        List<String> predicates = new ArrayList<>();
        for (Element e : own) {
            if (e.getTagName().equals("Object") && object.isEmpty()) {
                object = List.of(e.getAttribute("Schema"), e.getAttribute("Table"), e.getAttribute("Index"))
                        .stream().filter(s -> !s.isEmpty()).reduce((a, b) -> a + "." + b).orElse("");
            } else if (e.getTagName().equals("ScalarOperator") && e.hasAttribute("ScalarString")) {
                predicates.add(e.getAttribute("ScalarString"));
            }
        }
        if (!predicates.isEmpty()) {
            properties.put("ScalarString", String.join("; ", predicates));
        }
        for (Element w : children(op, "Warnings")) {
            warnings(w, warnings);
        }
        Double rows = null;
        Double executions = null;
        Double elapsed = null;
        Double cpu = null;
        Double logical = null;
        Double physical = null;
        for (Element runtime : children(op, "RunTimeInformation")) {
            for (Element t : children(runtime, "RunTimeCountersPerThread")) {
                rows = sum(rows, number(t, "ActualRows"));
                // Con il parallelismo ogni thread conta la sua: la somma dividerebbe le righe per il grado.
                executions = max(executions, number(t, "ActualExecutions"));
                elapsed = max(elapsed, number(t, "ActualElapsedms"));
                cpu = sum(cpu, number(t, "ActualCPUms"));
                logical = sum(logical, number(t, "ActualLogicalReads"));
                physical = sum(physical, number(t, "ActualPhysicalReads"));
            }
        }
        Double memory = null;
        if (plan != null) {
            for (Element m : children(plan, "MemoryGrantInfo")) {
                Double kb = number(m, "GrantedMemory");
                memory = kb == null ? null : kb * 1024;
            }
            for (Element w : children(plan, "Warnings")) {
                warnings(w, warnings);
            }
            for (Element stats : children(plan, "WaitStats")) {
                for (Element w : children(stats, "Wait")) {
                    properties.put("Wait " + w.getAttribute("WaitType"), w.getAttribute("WaitTimeMs") + " ms");
                }
            }
            // Da qui viene spesso il perché di una stima diversa.
            for (Element usage : children(plan, "OptimizerStatsUsage")) {
                for (Element s : children(usage, "StatisticsInfo")) {
                    properties.put("Statistics " + s.getAttribute("Table") + " " + s.getAttribute("Statistics"),
                            "LastUpdate " + s.getAttribute("LastUpdate") + ", ModificationCount "
                                    + s.getAttribute("ModificationCount") + ", SamplingPercent "
                                    + s.getAttribute("SamplingPercent"));
                }
            }
        }
        if (statement != null && statement.hasAttribute("CardinalityEstimationModelVersion")) {
            properties.put("CardinalityEstimationModelVersion",
                    statement.getAttribute("CardinalityEstimationModelVersion"));
        }
        List<PlanNode> childNodes = inner.stream().map(c -> operation(c, null, null, depth + 1)).toList();
        return new PlanNode(op.getAttribute("PhysicalOp"), object,
                new PlanNode.Metrics(number(op, "EstimatedTotalSubtreeCost"), number(op, "EstimateRows"), rows,
                        executions, elapsed, cpu, logical, physical, memory),
                properties, warnings, childNodes);
    }

    /** Le operazioni figlie (i RelOp più vicini) e gli elementi che descrivono questa. */
    private static void collect(Element parent, List<Element> operations, List<Element> own) {
        for (Node n = parent.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (!(n instanceof Element e)) {
                continue;
            }
            if (e.getTagName().equals("RelOp")) {
                operations.add(e);
            } else if (!e.getTagName().equals("RunTimeInformation") && !e.getTagName().equals("Warnings")) {
                own.add(e);
                collect(e, operations, own);
            }
        }
    }

    private static void warnings(Element warnings, List<String> out) {
        var attributes = warnings.getAttributes();
        for (int i = 0; i < attributes.getLength(); i++) {
            out.add(attributes.item(i).getNodeName());
        }
        for (Node n = warnings.getFirstChild(); n != null; n = n.getNextSibling()) {
            if (n instanceof Element e) {
                StringBuilder text = new StringBuilder(e.getTagName());
                var a = e.getAttributes();
                for (int i = 0; i < a.getLength(); i++) {
                    text.append(' ').append(a.item(i).getNodeName()).append('=').append(a.item(i).getNodeValue());
                }
                out.add(text.toString());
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

    private static Double number(Element e, String attribute) {
        try {
            return e.hasAttribute(attribute) ? Double.valueOf(e.getAttribute(attribute)) : null;
        } catch (NumberFormatException x) {
            return null;
        }
    }

    private static Double sum(Double a, Double b) {
        return b == null ? a : a == null ? b : Double.valueOf(a + b);
    }

    private static Double max(Double a, Double b) {
        return b == null ? a : a == null ? b : Double.valueOf(Math.max(a, b));
    }

    @Override
    public Optional<Explanation> failure(String message) {
        return message.contains("SHOWPLAN permission")
                ? Optional.of(Explanation.of(SqlServerPlanProblem.NO_SHOWPLAN))
                : Optional.empty();
    }
}
