package deer.client.app.features;

import deer.client.app.I18n;
import deer.client.app.features.ObjectComparison.Difference;
import deer.client.app.features.SchemaComparison.Change;
import deer.client.db.DatabasePlugin;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.SqlComment;
import deer.client.engine.MetadataService;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/** La lettura dei sorgenti di uno schema e le istruzioni che portano quelli della destinazione alla sorgente. */
final class ObjectScripts {
    private ObjectScripts() {}

    private static final Set<MetaKind> COMPARED = Set.of(MetaKind.VIEW, MetaKind.MATERIALIZED_VIEW,
            MetaKind.PROCEDURE, MetaKind.FUNCTION, MetaKind.PACKAGE, MetaKind.TRIGGER, MetaKind.SEQUENCE,
            MetaKind.SYNONYM, MetaKind.TYPE, MetaKind.JOB);

    /** Gli eventi pianificati stanno fra gli «altri» oggetti: del resto di quel tipo non si sa il sorgente. */
    private static boolean compared(deer.client.db.ObjectFolder f) {
        return COMPARED.contains(f.kind())
                || f.kind() == MetaKind.OTHER && f.label().equals(deer.client.db.DbText.EVENTS.text());
    }

    /** Uno schema letto, con il plugin che serve a scrivere lo script. */
    record Read(ObjectComparison.Side side, DatabasePlugin plugin) {}

    static CompletableFuture<Read> read(MetadataService md, SchemaCompareView.SchemaRef ref, String label,
            AtomicBoolean cancelled) {
        return md.read((c, plugin) -> plugin).thenCompose(plugin -> {
            List<MetaNode> folders = new ArrayList<>();
            folders.add(MetadataService.viewsFolder(ref.catalog(), ref.schema()));
            folders.add(MetaNode.folder(MetaKind.PROCEDURE, "", ref.catalog(), ref.schema(), null));
            plugin.extraFolders().stream().filter(ObjectScripts::compared).forEach(f -> folders.add(
                    new MetaNode(MetaKind.FOLDER, f.label().message(), ref.catalog(), ref.schema(), null, f.kind(),
                            f.sql(), false)));
            List<MetaNode> nodes = new ArrayList<>();
            List<ObjectComparison.Unreadable> unreadable = new ArrayList<>();
            CompletableFuture<Void> listed = CompletableFuture.completedFuture(null);
            for (MetaNode folder : folders) {
                listed = listed.thenCompose(v -> md.children(folder).handle((found, e) -> {
                    if (e != null) {
                        unreadable.add(new ObjectComparison.Unreadable(folder.folderOf(), "", label,
                                deer.client.app.Fx.message(e)));
                    } else {
                        found.stream().filter(n -> COMPARED.contains(n.kind())
                                || n.kind() == MetaKind.OTHER && folder.folderOf() == MetaKind.OTHER)
                                .forEach(nodes::add);
                    }
                    return null;
                }));
            }
            return listed.thenCompose(v -> md.read((c, p) -> {
                // L'elenco del navigator tace se le routine non si leggono: qui va detto.
                try (var rs = c.getMetaData().getProcedures(ref.catalog(), ref.schema(), "%")) {
                    rs.next();
                } catch (java.sql.SQLFeatureNotSupportedException e) {
                    // Il driver non ha routine.
                } catch (java.sql.SQLException e) {
                    unreadable.add(new ObjectComparison.Unreadable(MetaKind.PROCEDURE, "", label, e.getMessage()));
                }
                List<ObjectComparison.Source> sources = new ArrayList<>();
                Set<String> seen = new java.util.HashSet<>();
                for (MetaNode n : nodes) {
                    if (cancelled.get()) {
                        break;
                    }
                    // Un sovraccarico ha lo stesso testo degli altri con lo stesso nome.
                    if (!seen.add(n.kind() + " " + n.name() + " " + n.triggerTable())) {
                        continue;
                    }
                    try {
                        var admin = p.admin().ddl(c, n);
                        // Le proprietà si confrontano da sole, non dentro il testo dell'oggetto.
                        String text = admin.isPresent() ? admin.get() : p.ddlWithoutProperties(c, n);
                        if (ObjectComparison.blank(text, p.flavor())) {
                            unreadable.add(new ObjectComparison.Unreadable(n.kind(), n.name(), label,
                                    I18n.t("features.compare.noDefinition")));
                        } else {
                            sources.add(new ObjectComparison.Source(n, text.strip()));
                        }
                    } catch (java.sql.SQLException | RuntimeException e) {
                        unreadable.add(new ObjectComparison.Unreadable(n.kind(), n.name(), label, e.getMessage()));
                    }
                }
                String schema = ref.schema() != null ? ref.schema() : ref.catalog();
                return new Read(new ObjectComparison.Side(schema, p.flavor(), sources, unreadable), p);
            }));
        });
    }

    /**
     * Aggiunge al confronto le proprietà descrittive dei due schemi, con le istruzioni scritte per la
     * destinazione. Una lettura che fallisce è detta fra le cose non lette.
     */
    static CompletableFuture<ObjectComparison.Result> withProperties(ObjectComparison.Result r,
            MetadataService source, SchemaCompareView.SchemaRef from, MetadataService target,
            SchemaCompareView.SchemaRef to, ObjectComparison.Options options) {
        String as = to.schema() != null ? to.schema() : to.catalog();
        var a = source.read((c, p) -> p.schemaProperties(c, from.catalog(), from.schema(), as));
        var b = target.read((c, p) -> p.schemaProperties(c, to.catalog(), to.schema(), as));
        return a.thenCombine(b, (left, right) -> {
            var x = new ObjectComparison.Side(r.source().schema(), r.source().flavor(), sources(left, from), List.of());
            var y = new ObjectComparison.Side(r.target().schema(), r.target().flavor(), sources(right, to), List.of());
            var found = ObjectComparison.compare(x, y, options, () -> false);
            List<Difference> all = new ArrayList<>(r.objects());
            all.addAll(found.objects());
            return new ObjectComparison.Result(List.copyOf(all), r.unreadable(), r.source(), r.target());
        }).exceptionally(e -> {
            List<ObjectComparison.Unreadable> unreadable = new ArrayList<>(r.unreadable());
            unreadable.add(new ObjectComparison.Unreadable(MetaKind.OTHER, "", from.label(),
                    deer.client.app.Fx.message(e)));
            return new ObjectComparison.Result(r.objects(), unreadable, r.source(), r.target());
        });
    }

    private static List<ObjectComparison.Source> sources(List<deer.client.db.SchemaProperty> properties,
            SchemaCompareView.SchemaRef ref) {
        return properties.stream().map(p -> new ObjectComparison.Source(new MetaNode(MetaKind.OTHER, p.key(),
                ref.catalog(), ref.schema(), null, null, null, true), p.type() + " " + p.value(), p)).toList();
    }

    /** Le istruzioni prima e dopo quelle delle tabelle. */
    record Script(List<String> before, List<String> after) {}

    static Script script(ObjectComparison.Result r, List<Difference> chosen, DatabasePlugin plugin,
            SchemaCompareView.SchemaRef target, boolean drops) {
        List<Difference> properties = chosen.stream()
                .filter(d -> (d.source() != null ? d.source() : d.target()).property() != null).toList();
        var order = ObjectComparison.order(chosen.stream().filter(d -> !properties.contains(d)).toList(),
                r.source().flavor());
        List<String> before = new ArrayList<>();
        List<String> after = new ArrayList<>();
        if (!order.cycle().isEmpty()) {
            before.add(SqlComment.text(I18n.t("features.compare.cycle", String.join(", ", order.cycle()))));
        }
        // Le eliminazioni vanno per prime, da chi usa a chi è usato.
        for (Difference d : order.objects().reversed()) {
            if (d.change() == Change.REMOVED) {
                String drop = plugin.dropSql(d.target().node(), false);
                before.add(drops ? closed(drop, plugin) : skipped(drop));
            }
        }
        for (Difference d : order.objects()) {
            if (d.change() == Change.REMOVED) {
                continue;
            }
            List<String> out = d.kind() == MetaKind.SEQUENCE || d.kind() == MetaKind.TYPE ? before : after;
            MetaNode from = d.source().node();
            String text = d.source().text();
            String schema = target.schema() != null ? target.schema() : target.catalog();
            if (r.source().schema() != null && schema != null && !r.source().schema().equals(schema)) {
                text = ObjectComparison.remap(text, r.source().flavor(), r.source().schema(),
                        plugin.quoteIdentifier(schema));
            }
            if (d.change() == Change.ADDED) {
                out.add(closed(text, plugin));
                continue;
            }
            MetaNode node = new MetaNode(from.kind(), d.target().node().name(), target.catalog(), target.schema(),
                    d.target().node().table(), null, d.target().node().detail(), true);
            try {
                // Tipi, job ed eventi non si riscrivono sul posto: rifarli vuol dire eliminarli, e si chiede.
                if (d.kind() == MetaKind.SEQUENCE || d.kind() == MetaKind.SYNONYM || d.kind() == MetaKind.TYPE
                        || d.kind() == MetaKind.JOB || d.kind() == MetaKind.OTHER) {
                    // Rifare una sequenza perde il valore a cui è arrivata: come le eliminazioni, si chiede.
                    String drop = plugin.dropSql(node, false);
                    out.add(drops ? closed(drop, plugin) : skipped(drop));
                    out.add(drops ? closed(text, plugin) : skipped(text));
                } else {
                    out.add(closed(plugin.replaceSourceSql(node, text), plugin));
                }
            } catch (RuntimeException e) {
                out.add(SqlComment.text(node.name() + ": " + e.getMessage()));
            }
        }
        for (Difference d : properties) {
            if (d.change() == Change.REMOVED) {
                String drop = d.target().property().drop();
                before.add(drops ? closed(drop, plugin) : skipped(drop));
            } else {
                var wanted = d.source().property();
                after.add(closed(d.change() == Change.ADDED ? wanted.add() : wanted.change(), plugin));
            }
        }
        return new Script(before, after);
    }

    private static String skipped(String statement) {
        return SqlComment.text(I18n.t("features.compare.skippedDrop") + "\n" + statement);
    }

    private static String closed(String statement, DatabasePlugin plugin) {
        String s = statement.strip();
        if (s.startsWith("--") && s.lines().allMatch(l -> l.startsWith("--"))) {
            return s;
        }
        if (plugin.flavor().batches()) {
            return s.endsWith("\nGO") ? s : s + "\nGO";
        }
        // Su una riga sua, se l'ultima finisce con un commento.
        return s.endsWith(";") || s.endsWith("\n/") ? s : s + "\n;";
    }
}
