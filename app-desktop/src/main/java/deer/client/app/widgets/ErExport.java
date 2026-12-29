package deer.client.app.widgets;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import javafx.geometry.Dimension2D;
import javafx.geometry.Point2D;

/**
 * Le esportazioni del diagramma ER che non hanno bisogno della vista: l'SVG
 * con la disposizione automatica (per la documentazione dello schema) e il
 * GraphML, che si apre con yEd e con gli altri editor di grafi.
 */
public final class ErExport {
    private ErExport() {}

    /** L'SVG del modello, disposto con il layout automatico del diagramma. */
    public static String svg(ErModel model, ErNotation notation) {
        Map<String, Point2D> positions = ErLayout.compute(model, Map.of());
        return ErSvg.render(model, positions, Map.of(), List.of(), notation);
    }

    /** Il GraphML del modello con il layout automatico. */
    public static String graphml(ErModel model) {
        return graphml(model, ErLayout.compute(model, Map.of()), Map.of());
    }

    /** Il GraphML del modello con le posizioni e le dimensioni delle tabelle. */
    public static String graphml(ErModel model, Map<String, Point2D> positions, Map<String, Dimension2D> sizes) {
        return graphml(model, positions, sizes, List.of());
    }

    /**
     * Il GraphML del modello: un nodo per tabella, con il nome e le colonne
     * (chiave primaria segnata con {@code PK}, chiavi esterne con {@code FK}),
     * un arco per chiave esterna dalla tabella che punta a quella puntata. Le
     * posizioni e le dimensioni vanno nei dati grafici di yEd ({@code y:ShapeNode}).
     * Ogni nota è un nodo con il testo originale e un riquadro nella sua posizione.
     *
     * @param positions le posizioni delle tabelle, per id; quelle mancanti restano in alto a sinistra
     * @param sizes le dimensioni, per id; quelle mancanti si stimano
     * @param notes le note con il testo e la posizione nel diagramma
     */
    public static String graphml(ErModel model, Map<String, Point2D> positions, Map<String, Dimension2D> sizes,
            List<ErNote> notes) {
        StringBuilder sb = new StringBuilder(4096);
        sb.append("""
                <?xml version="1.0" encoding="UTF-8"?>
                <graphml xmlns="http://graphml.graphdrawing.org/xmlns"
                    xmlns:xsi="http://www.w3.org/2001/XMLSchema-instance"
                    xmlns:y="http://www.yworks.com/xml/graphml"
                    xsi:schemaLocation="http://graphml.graphdrawing.org/xmlns http://graphml.graphdrawing.org/xmlns/1.0/graphml.xsd">
                  <key id="name" for="node" attr.name="name" attr.type="string"/>
                  <key id="schema" for="node" attr.name="schema" attr.type="string"/>
                  <key id="columns" for="node" attr.name="columns" attr.type="string"/>
                  <key id="note" for="node" attr.name="note" attr.type="string"/>
                  <key id="ng" for="node" yfiles.type="nodegraphics"/>
                  <key id="fk" for="edge" attr.name="foreignKey" attr.type="string"/>
                  <key id="mapping" for="edge" attr.name="columns" attr.type="string"/>
                  <key id="eg" for="edge" yfiles.type="edgegraphics"/>
                  <graph id="er" edgedefault="directed">
                """);
        Map<String, String> ids = new HashMap<>();
        int n = 0;
        for (ErTable t : model.tables()) {
            if (ids.containsKey(t.id())) {
                continue;
            }
            String id = "n" + n++;
            ids.put(t.id(), id);
            StringBuilder cols = new StringBuilder();
            for (ErColumn c : t.columns()) {
                if (!cols.isEmpty()) {
                    cols.append('\n');
                }
                cols.append(c.name());
                if (!c.type().isEmpty()) {
                    cols.append(' ').append(c.type());
                }
                if (c.primaryKey()) {
                    cols.append(" PK");
                }
                if (c.foreignKey()) {
                    cols.append(" FK");
                }
            }
            Point2D p = positions.getOrDefault(t.id(), Point2D.ZERO);
            Dimension2D d = sizes.get(t.id());
            double w = d != null ? d.getWidth() : ErMetrics.estimateWidth(t);
            double h = d != null ? d.getHeight() : ErMetrics.height(t);
            sb.append("    <node id=\"").append(id).append("\">\n");
            data(sb, "name", t.name());
            data(sb, "schema", t.schema() == null ? "" : t.schema());
            data(sb, "columns", cols.toString());
            shapeNode(sb, new ErGeometry.Rect(p.getX(), p.getY(), w, h), "#FFFFFF", "rectangle", t.name() + "\n" + cols);
            sb.append("    </node>\n");
        }
        for (ErNote note : notes) {
            sb.append("    <node id=\"n").append(n++).append("\">\n");
            data(sb, "note", note.text());
            var bounds = new ErGeometry.Rect(note.x(), note.y(), ErDiagramView.NOTE_WIDTH, ErSvg.noteHeight(note));
            shapeNode(sb, bounds, "#FFF8C5", "roundrectangle", String.join("\n", ErSvg.noteLines(note)));
            sb.append("    </node>\n");
        }
        int e = 0;
        Set<String> known = ids.keySet();
        for (ErLink l : model.links()) {
            if (!known.contains(l.fromTableId()) || !known.contains(l.toTableId())) {
                continue;
            }
            sb.append("    <edge id=\"e").append(e++).append("\" source=\"").append(ids.get(l.fromTableId()))
                    .append("\" target=\"").append(ids.get(l.toTableId())).append("\">\n");
            data(sb, "fk", l.name() == null ? "" : l.name());
            data(sb, "mapping", String.join(", ", l.fromColumns()) + " -> " + String.join(", ", l.toColumns()));
            sb.append("      <data key=\"eg\"><y:PolyLineEdge><y:Arrows source=\"")
                    .append(l.childOne() ? "crows_foot_one_optional" : "crows_foot_many")
                    .append("\" target=\"crows_foot_one\"/></y:PolyLineEdge></data>\n");
            sb.append("    </edge>\n");
        }
        sb.append("  </graph>\n</graphml>\n");
        return sb.toString();
    }

    private static void data(StringBuilder sb, String key, String value) {
        sb.append("      <data key=\"").append(key).append("\">").append(ErSvg.escape(value)).append("</data>\n");
    }

    private static void shapeNode(StringBuilder sb, ErGeometry.Rect bounds, String fill, String shape, String text) {
        sb.append("      <data key=\"ng\"><y:ShapeNode><y:Geometry x=\"").append(ErSvg.num(bounds.x()))
                .append("\" y=\"").append(ErSvg.num(bounds.y())).append("\" width=\"").append(ErSvg.num(bounds.w()))
                .append("\" height=\"").append(ErSvg.num(bounds.h())).append("\"/><y:Fill color=\"").append(fill)
                .append("\"/><y:NodeLabel>").append(ErSvg.escape(text)).append("</y:NodeLabel><y:Shape type=\"")
                .append(shape).append("\"/></y:ShapeNode></data>\n");
    }
}
