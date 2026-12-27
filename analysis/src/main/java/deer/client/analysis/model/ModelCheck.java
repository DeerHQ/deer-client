package deer.client.analysis.model;

import deer.client.analysis.model.DataModel.Attribute;
import deer.client.analysis.model.DataModel.Cardinality;
import deer.client.analysis.model.DataModel.Entity;
import deer.client.analysis.model.DataModel.Index;
import deer.client.analysis.model.DataModel.Relationship;
import deer.client.analysis.model.DataModel.Unique;
import deer.client.core.Explanation;
import deer.client.db.LogicalType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/**
 * I controlli di un modello prima di salvarlo o di scriverne il DDL: nomi
 * presenti e unici, tipi validi, chiavi e indici su attributi che esistono,
 * relazioni tra entità che esistono con colonne compatibili.
 */
public final class ModelCheck {
    private ModelCheck() {}

    /** I problemi del modello in italiano, uno per riga; vuota se il modello è a posto. */
    public static List<String> problems(DataModel model) {
        return issues(model).stream().map(Explanation::message).toList();
    }

    /** Come {@link #problems}, con ogni problema come dato: chi mostra il modello lo dice nella sua lingua. */
    public static List<Explanation> issues(DataModel model) {
        List<Explanation> out = new ArrayList<>();
        Set<String> tables = new HashSet<>();
        for (Entity e : model.entities()) {
            if (e.name().isEmpty()) {
                out.add(of(ModelProblem.ENTITY_NO_NAME));
                continue;
            }
            if (!tables.add(lower(e.name()))) {
                out.add(of(ModelProblem.DUPLICATE_ENTITY, e.name()));
            }
            entity(e, out);
        }
        Set<String> names = new HashSet<>();
        for (Relationship r : model.relationships()) {
            if (r.name().isEmpty()) {
                out.add(of(ModelProblem.RELATION_NO_NAME, r.from(), r.to()));
            } else if (!names.add(lower(r.name()))) {
                out.add(of(ModelProblem.DUPLICATE_RELATION, r.name()));
            }
            relationship(model, r, tables, out);
        }
        Set<String> notes = new HashSet<>();
        for (DataModel.Note n : model.notes()) {
            if (n.id().isEmpty() || !notes.add(n.id())) {
                out.add(of(ModelProblem.NOTE_NO_ID));
            }
        }
        return out;
    }

    private static Explanation of(ModelProblem problem, Object... args) {
        return Explanation.of(problem, args);
    }

    private static void entity(Entity e, List<Explanation> out) {
        if (e.attributes().isEmpty()) {
            out.add(of(ModelProblem.NO_ATTRIBUTES, e.name()));
        }
        Set<String> seen = new HashSet<>();
        for (Attribute a : e.attributes()) {
            if (a.name().isEmpty()) {
                out.add(of(ModelProblem.ATTRIBUTE_NO_NAME, e.name()));
                continue;
            }
            if (!seen.add(lower(a.name()))) {
                out.add(of(ModelProblem.DUPLICATE_ATTRIBUTE, e.name(), a.name()));
            }
            try {
                LogicalType.parse(a.type());
            } catch (IllegalArgumentException ex) {
                out.add(of(ModelProblem.ATTRIBUTE_TYPE, e.name(), a.name(), Explanation.detail(ex)));
            }
        }
        columns(e, of(ModelProblem.PRIMARY_KEY), e.primaryKey(), out, false);
        Set<String> constraints = new HashSet<>();
        for (Unique u : e.uniques()) {
            named(e, u.name(), ModelProblem.UNIQUE_NO_NAME, constraints, out);
            columns(e, of(ModelProblem.CONSTRAINT, u.name()), u.columns(), out, true);
        }
        for (Index i : e.indexes()) {
            named(e, i.name(), ModelProblem.INDEX_NO_NAME, constraints, out);
            columns(e, of(ModelProblem.INDEX, i.name()), i.columns(), out, true);
        }
    }

    private static void named(Entity e, String name, ModelProblem missing, Set<String> seen, List<Explanation> out) {
        if (name.isEmpty()) {
            out.add(of(missing, e.name()));
        } else if (!seen.add(lower(name))) {
            out.add(of(ModelProblem.DUPLICATE_KEY_NAME, e.name(), name));
        }
    }

    private static void columns(Entity e, Explanation what, List<String> columns, List<Explanation> out,
            boolean required) {
        if (required && columns.isEmpty()) {
            out.add(of(ModelProblem.KEY_EMPTY, e.name(), what));
        }
        for (String c : columns) {
            if (e.attribute(c).isEmpty()) {
                out.add(of(ModelProblem.KEY_UNKNOWN_ATTRIBUTE, e.name(), what, c));
            }
        }
    }

    private static void relationship(DataModel model, Relationship r, Set<String> tables, List<Explanation> out) {
        Entity from = model.entity(r.from()).orElse(null);
        Entity to = model.entity(r.to()).orElse(null);
        if (from == null || to == null) {
            out.add(of(ModelProblem.RELATION_UNKNOWN_ENTITY, r.name(), from == null ? r.from() : r.to()));
            return;
        }
        if (r.cardinality() == Cardinality.MANY_TO_MANY) {
            if (from.primaryKey().isEmpty() || to.primaryKey().isEmpty()) {
                out.add(of(ModelProblem.MANY_NEEDS_KEYS, r.name(), r.from(), r.to()));
            }
            if (tables.contains(lower(r.junctionTable()))) {
                out.add(of(ModelProblem.JUNCTION_IS_ENTITY, r.junctionTable()));
            }
            return;
        }
        if (r.fromAttributes().isEmpty() || r.fromAttributes().size() != r.toAttributes().size()) {
            out.add(of(ModelProblem.UNEVEN_SIDES, r.name()));
            return;
        }
        for (int i = 0; i < r.fromAttributes().size(); i++) {
            Attribute child = from.attribute(r.fromAttributes().get(i)).orElse(null);
            Attribute parent = to.attribute(r.toAttributes().get(i)).orElse(null);
            if (child == null) {
                out.add(of(ModelProblem.RELATION_UNKNOWN_ATTRIBUTE, r.name(), r.from(), r.fromAttributes().get(i)));
            }
            if (parent == null) {
                out.add(of(ModelProblem.RELATION_UNKNOWN_ATTRIBUTE, r.name(), r.to(), r.toAttributes().get(i)));
            }
        }
    }

    private static String lower(String s) {
        return s.toLowerCase(Locale.ROOT);
    }
}
