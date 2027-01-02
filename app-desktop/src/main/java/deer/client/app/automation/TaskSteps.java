package deer.client.app.automation;

import deer.client.analysis.composite.CompositeTask;
import deer.client.app.I18n;
import deer.client.app.features.PluginDdlDialect;
import deer.client.app.features.SchemaCompareView;
import deer.client.app.features.SchemaCompareView.SchemaRef;
import deer.client.app.features.SchemaComparison;
import deer.client.app.features.SchemaDocumentation;
import deer.client.app.review.ReviewSources;
import deer.client.app.review.ReviewTexts;
import deer.client.app.tools.HealthRun;
import deer.client.db.DatabaseException;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import deer.client.db.TableInfo;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import deer.client.engine.TableSetCompare;
import deer.client.sqltools.review.CodeAnalyzer;
import deer.client.sqltools.review.RuleSet;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/**
 * I passi di un'attività che leggono e scrivono un file di rapporto: confronto di schemi e di dati,
 * documentazione, controllo di salute e analisi del codice. Nessuno modifica un database: gli script dei
 * confronti si scrivono e basta.
 */
final class TaskSteps {

    private TaskSteps() {
    }

    /** La riga {@code n} del campo di testo: schema sorgente, schema di destinazione, tabelle. */
    static String line(CompositeTask.Step step, int n) {
        List<String> lines = step.sql().lines().toList();
        return n < lines.size() ? lines.get(n).strip() : "";
    }

    private static SchemaRef schema(MetadataService md, String wanted) {
        SchemaRef current = md.read(c -> new SchemaRef(c.getCatalog(), c.getSchema())).join();
        if (wanted.isEmpty()) {
            return current;
        }
        // I motori senza schemi chiamano così il database.
        return current.schema() == null ? new SchemaRef(wanted, null) : new SchemaRef(current.catalog(), wanted);
    }

    private static List<TableInfo> tables(MetadataService md, SchemaRef ref) {
        return md.schemaModel(ref.catalog(), ref.schema())
                .thenCompose(all -> SchemaCompareView.withIndexes(md, all))
                .thenCompose(md::comparableTables).join();
    }

    private static void save(Path file, String text, Consumer<String> log) throws IOException {
        Path parent = file.toAbsolutePath().getParent();
        if (parent != null) {
            Files.createDirectories(parent);
        }
        Files.writeString(file, text, StandardCharsets.UTF_8);
        log.accept(I18n.t("task.report.saved", file.toString()));
    }

    static void compareSchemas(CompositeTask.Step step, DatabaseSession source, DatabaseSession target,
            Consumer<String> log) throws IOException, DatabaseException {
        MetadataService a = source.metadata();
        MetadataService b = target.metadata();
        SchemaRef from = schema(a, line(step, 0));
        SchemaRef to = schema(b, line(step, 1));
        var result = SchemaComparison.compare(tables(a, from), tables(b, to),
                a.unmigratedTraits(from.catalog(), from.schema()).join(),
                b.unmigratedTraits(to.catalog(), to.schema()).join(), SchemaComparison.Options.DEFAULT);
        log.accept(I18n.t("task.compare.found", String.valueOf(result.differences().size())));
        // Senza eliminazioni: quelle si decidono guardando il confronto.
        List<String> script = SchemaComparison.migration(result, new PluginDdlDialect(target.plugin()),
                from.schema(), to.catalog(), to.schema(), false);
        save(Path.of(step.file()), String.join("\n", script) + "\n", log);
    }

    static void compareData(CompositeTask.Step step, DatabaseSession source, DatabaseSession target,
            Consumer<String> log) throws IOException, DatabaseException {
        MetadataService a = source.metadata();
        MetadataService b = target.metadata();
        SchemaRef from = schema(a, line(step, 0));
        SchemaRef to = schema(b, line(step, 1));
        List<String> wanted = TableSetCompare.Item.names(line(step, 2));
        List<MetaNode> right = b.schemaModel(to.catalog(), to.schema()).join().stream().map(TableInfo::table)
                .filter(n -> n.kind() == MetaKind.TABLE).toList();
        List<TableSetCompare.Item> items = a.schemaModel(from.catalog(), from.schema()).join().stream()
                .map(TableInfo::table).filter(n -> n.kind() == MetaKind.TABLE)
                .filter(n -> wanted.isEmpty() || wanted.stream().anyMatch(n.name()::equalsIgnoreCase))
                .map(n -> new TableSetCompare.Item(n,
                        right.stream().filter(r -> r.name().equalsIgnoreCase(n.name())).findFirst().orElse(null)))
                .toList();
        var outcomes = new TableSetCompare().run(source, target, items, List.of(),
                o -> log.accept(o.item().left().name() + ": " + o.status())).join();
        String verdict = I18n.t(TableSetCompare.allEqual(outcomes) ? "datasets.allEqual" : "datasets.notEqual");
        log.accept(verdict);
        save(Path.of(step.file()), "-- " + verdict + "\n" + TableSetCompare.script(outcomes, target), log);
    }

    static void document(CompositeTask.Step step, String connection, DatabaseSession session, Consumer<String> log)
            throws IOException, DatabaseException {
        MetadataService md = session.metadata();
        SchemaRef ref = schema(md, line(step, 0));
        List<TableInfo> all = md.schemaModelWithViews(ref.catalog(), ref.schema(), names -> { }).join();
        List<SchemaDocumentation.SourceObject> views = new ArrayList<>();
        List<TableInfo> tables = new ArrayList<>();
        for (TableInfo t : all) {
            MetaNode node = t.table();
            if (node.kind() == MetaKind.VIEW || node.kind() == MetaKind.MATERIALIZED_VIEW) {
                views.add(new SchemaDocumentation.SourceObject(node.kind(), node.name(),
                        md.source(node).exceptionally(e -> "").join(), t));
            } else {
                tables.add(t);
            }
        }
        Path file = Path.of(step.file());
        var format = step.file().toLowerCase(java.util.Locale.ROOT).endsWith(".md")
                ? SchemaDocumentation.Format.MARKDOWN : SchemaDocumentation.Format.HTML_FILE;
        var model = new SchemaDocumentation.Model(ref.label(), connection,
                SchemaCompareView.withIndexes(md, tables).join(), views, List.of(), "");
        SchemaDocumentation.write(model, format, file);
        log.accept(I18n.t("task.report.saved", file.toString()));
    }

    static void health(CompositeTask.Step step, String connection, DatabaseSession session, Consumer<String> log)
            throws IOException, DatabaseException {
        var monitor = session.plugin().monitor();
        var report = session.metadata().read(c -> HealthRun.run(c, monitor)).join();
        log.accept(I18n.t(HealthRun.passed(report) ? "task.health.passed" : "task.health.failed"));
        save(Path.of(step.file()), HealthRun.html(connection, report), log);
    }

    static void analyze(CompositeTask.Step step, DatabaseSession session, Consumer<String> log) throws IOException {
        var plugin = session.plugin();
        var language = plugin.codeLanguage()
                .orElseThrow(() -> new IOException(I18n.t("task.analyze.unsupported", plugin.id())));
        Path input = Path.of(step.file());
        List<CodeAnalyzer.Source> sources = ReviewSources.folder(input);
        var report = new CodeAnalyzer(language, plugin.flavor(), RuleSet.DEFAULT).analyze(sources, () -> false,
                n -> { });
        log.accept(I18n.t("task.analyze.found", String.valueOf(report.findings().size())));
        save(Path.of(step.taskName()), ReviewTexts.html(report), log);
    }
}
