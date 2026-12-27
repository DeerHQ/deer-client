package deer.client.app.features;

import deer.client.app.I18n;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** I problemi di una struttura che impediscono di generarne il DDL. */
public final class TableValidation {
    private TableValidation() {}

    /** I problemi, già tradotti; vuota se la struttura va bene. */
    public static List<String> problems(TableSpec spec) {
        List<String> out = new ArrayList<>();
        if (spec.table().name().isBlank()) {
            out.add(I18n.t("features.designer.problem.tableName"));
        }
        if (spec.columns().isEmpty()) {
            out.add(I18n.t("features.designer.problem.noColumns"));
        }
        Set<String> names = new HashSet<>();
        int position = 0;
        for (ColumnSpec c : spec.columns()) {
            position++;
            if (c.name().isEmpty()) {
                out.add(I18n.t("features.designer.problem.columnName", position));
                continue;
            }
            if (!names.add(c.name().toLowerCase(Locale.ROOT))) {
                out.add(I18n.t("features.designer.problem.duplicateColumn", c.name()));
            }
            if (c.type().isEmpty()) {
                out.add(I18n.t("features.designer.problem.columnType", c.name()));
            }
        }
        Set<String> indexNames = new HashSet<>();
        for (IndexSpec index : spec.indexes()) {
            if (index.name().isEmpty()) {
                out.add(I18n.t("features.designer.problem.indexName"));
            } else if (!indexNames.add(index.name().toLowerCase(Locale.ROOT))) {
                out.add(I18n.t("features.designer.problem.duplicateIndex", index.name()));
            }
            if (index.columns().isEmpty()) {
                out.add(I18n.t("features.designer.problem.indexColumns", index.name()));
            }
            for (String col : index.columns()) {
                // Una voce di un indice letto dal database può essere un'espressione.
                boolean read = index.detail() != null && !index.detail().body().isEmpty();
                if (!read && !names.contains(col.toLowerCase(Locale.ROOT))) {
                    out.add(I18n.t("features.designer.problem.unknownColumn", index.name(), col));
                }
            }
        }
        for (ForeignKeySpec fk : spec.foreignKeys()) {
            String label = fk.name().isEmpty() ? String.join(", ", fk.columns()) : fk.name();
            if (fk.columns().isEmpty() || fk.refTable().isEmpty() || fk.refColumns().isEmpty()) {
                out.add(I18n.t("features.designer.problem.foreignKeyIncomplete", label));
            } else if (fk.columns().size() != fk.refColumns().size()) {
                out.add(I18n.t("features.designer.problem.foreignKeyCount", label));
            }
            for (String col : fk.columns()) {
                if (!names.contains(col.toLowerCase(Locale.ROOT))) {
                    out.add(I18n.t("features.designer.problem.unknownColumn", label, col));
                }
            }
        }
        return out;
    }

    /**
     * Le colonne in cui «Auto» è cambiato e le istruzioni non lo direbbero al database: applicate, la richiesta si
     * perderebbe in silenzio.
     *
     * @param before la tabella com'è, o {@code null} se è nuova
     */
    static List<String> autoIncrementProblems(TableSpec before, TableSpec after, DdlDialect dialect) {
        List<String> out = new ArrayList<>();
        for (ColumnSpec c : after.columns()) {
            ColumnSpec old = before == null || c.isNew() ? null : before.column(c.originalName()).orElse(null);
            boolean changed = c.autoIncrement() != (old != null && old.autoIncrement());
            boolean onlyKey = before == null && after.primaryKey().equals(List.of(c.name()));
            if (changed && !c.generated() && !dialect.writesAutoIncrement(old, c, onlyKey)) {
                out.add(I18n.t(c.autoIncrement() ? "features.designer.problem.auto"
                        : "features.designer.problem.autoOff", c.name()));
            }
        }
        return out;
    }

    /** Divide un elenco di colonne scritto dall'utente: {@code "a, b"} diventa {@code [a, b]}. */
    public static List<String> splitList(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) {
            return out;
        }
        for (String part : text.split(",")) {
            String p = part.strip();
            if (!p.isEmpty()) {
                out.add(p);
            }
        }
        return out;
    }
}
