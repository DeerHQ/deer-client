package deer.client.app.model;

import deer.client.analysis.model.DataModel;
import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.app.widgets.ErColumn;
import deer.client.app.widgets.ErLink;
import deer.client.app.widgets.ErModel;
import deer.client.app.widgets.ErNote;
import deer.client.app.widgets.ErTable;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import javafx.geometry.Point2D;

/**
 * Il modello logico nel diagramma ER: un box per entità con i tipi astratti,
 * un collegamento per relazione. Una {@code 1:1} ha «uno» anche dal lato del
 * figlio, una {@code N:M} «molti» dai due lati. L'identificatore di ogni box
 * è il nome dell'entità.
 */
final class ModelDiagram {
    private ModelDiagram() {}

    /** Il diagramma del modello. */
    static ErModel toEr(DataModel model) {
        List<ErTable> tables = new ArrayList<>();
        for (Entity e : model.entities()) {
            Set<String> fk = new HashSet<>();
            for (Relationship r : model.relationships()) {
                if (r.from().equalsIgnoreCase(e.name())) {
                    r.fromAttributes().forEach(a -> fk.add(a.toLowerCase(Locale.ROOT)));
                }
            }
            List<ErColumn> cols = new ArrayList<>();
            for (Attribute a : e.attributes()) {
                boolean pk = e.inPrimaryKey(a.name());
                cols.add(new ErColumn(a.name(), a.type(), pk, fk.contains(a.name().toLowerCase(Locale.ROOT)),
                        !a.required() && (!pk || a.nullablePrimaryKey())));
            }
            tables.add(new ErTable(e.name(), e.name(), null, cols));
        }
        List<ErLink> links = new ArrayList<>();
        for (Relationship r : model.relationships()) {
            String from = model.entity(r.from()).map(Entity::name).orElse(r.from());
            String to = model.entity(r.to()).map(Entity::name).orElse(r.to());
            links.add(new ErLink(from, r.fromAttributes(), to, r.toAttributes(),
                    r.name() + " (" + r.cardinality().symbol() + ")", false,
                    r.cardinality() == Cardinality.ONE_TO_ONE, r.cardinality() == Cardinality.MANY_TO_MANY));
        }
        return new ErModel(tables, links);
    }

    /** Le posizioni salvate nel modello, per le entità che ne hanno una. */
    static Map<String, Point2D> positions(DataModel model) {
        Map<String, Point2D> out = new LinkedHashMap<>();
        for (Entity e : model.entities()) {
            if (e.x() != null && e.y() != null) {
                out.put(e.name(), new Point2D(e.x(), e.y()));
            }
        }
        return out;
    }

    /** Le note del modello come note del diagramma. */
    static List<ErNote> notes(DataModel model) {
        return model.notes().stream().map(n -> new ErNote(n.id(), n.text(), n.x(), n.y())).toList();
    }

    /** Il modello con le posizioni e le note che il diagramma mostra adesso. */
    static DataModel withLayout(DataModel model, Map<String, Point2D> positions, List<ErNote> notes) {
        DataModel placed = model.mapEntities(e -> {
            Point2D p = positions.get(e.name());
            return p == null ? e : e.at(p.getX(), p.getY());
        });
        return placed.withNotes(notes.stream().map(n -> new DataModel.Note(n.id(), n.text(),
                (int) Math.round(n.x()), (int) Math.round(n.y()))).toList());
    }
}
