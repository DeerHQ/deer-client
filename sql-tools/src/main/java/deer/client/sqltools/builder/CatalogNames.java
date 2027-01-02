package deer.client.sqltools.builder;

import deer.client.sql.SqlFlavor;
import deer.client.sqltools.builder.QueryModel.Column;
import deer.client.sqltools.builder.QueryModel.Condition;
import deer.client.sqltools.builder.QueryModel.Join;
import deer.client.sqltools.builder.QueryModel.Order;
import deer.client.sqltools.builder.QueryModel.Table;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * I nomi di una query letta da {@link QueryParser}, con le maiuscole che
 * hanno nel catalogo: {@link QuerySql} li scrive tra virgolette, e lì le
 * maiuscole contano.
 */
public final class CatalogNames {
    private CatalogNames() {}

    /**
     * Il nome del catalogo che corrisponde a quello della query.
     *
     * @param name il nome letto da {@link QueryParser}
     * @param known i nomi del catalogo
     * @param flavor il dialetto della query
     * @return il nome del catalogo; {@code name} se non c'è; vuoto se più nomi differiscono solo per
     *     le maiuscole e non si sa quale legge il server
     */
    public static Optional<String> match(String name, List<String> known, SqlFlavor flavor) {
        List<String> same = known.stream().filter(k -> k.equalsIgnoreCase(name)).distinct().toList();
        if (same.size() <= 1) {
            return Optional.of(same.isEmpty() ? name : same.getFirst());
        }
        // Del dialetto standard non si sa se un nome senza virgolette passa in maiuscolo o resta com'è.
        return same.contains(name) && !flavor.equals(SqlFlavor.STANDARD) ? Optional.of(name) : Optional.empty();
    }

    /**
     * Il modello con le colonne scritte come nel catalogo.
     *
     * @param model il modello, con le colonne note di ogni tabella ({@link Table#columnNames()})
     * @param flavor il dialetto della query
     * @return il modello, o vuoto se una colonna è ambigua
     */
    public static Optional<QueryModel> resolve(QueryModel model, SqlFlavor flavor) {
        Resolver r = new Resolver(model, flavor);
        List<Join> joins = new ArrayList<>();
        for (Join j : model.joins()) {
            joins.add(new Join(j.type(), j.leftAlias(), r.column(j.leftAlias(), j.leftColumn()), j.rightAlias(),
                    r.column(j.rightAlias(), j.rightColumn())));
        }
        List<Column> columns = model.columns().stream()
                .map(c -> new Column(c.alias(), r.column(c.alias(), c.column()), c.aggregate(), c.label())).toList();
        List<Condition> conditions = model.conditions().stream()
                .map(c -> new Condition(c.alias(), r.column(c.alias(), c.column()), c.operator(), c.value(),
                        c.expression(), c.aggregate(), c.or(), c.open(), c.close(), c.not())).toList();
        List<Order> order = model.orderBy().stream()
                .map(o -> new Order(o.alias(), r.column(o.alias(), o.column()), o.aggregate(), o.descending()))
                .toList();
        return r.ambiguous ? Optional.empty() : Optional.of(new QueryModel(model.tables(), joins, columns, conditions,
                order, model.distinct(), model.limit()));
    }

    private static final class Resolver {
        final QueryModel model;
        final SqlFlavor flavor;
        boolean ambiguous;

        Resolver(QueryModel model, SqlFlavor flavor) {
            this.model = model;
            this.flavor = flavor;
        }

        String column(String alias, String column) {
            List<String> known = model.table(alias).map(Table::columnNames).orElse(List.of());
            Optional<String> found = match(column, known, flavor);
            ambiguous |= found.isEmpty();
            return found.orElse(column);
        }
    }
}
