package deer.client.app.review;

import deer.client.app.I18n;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.sql.SqlFlavor;
import deer.client.sql.review.CodeLanguage;
import deer.client.sql.review.CodeUnit;
import deer.client.sqltools.review.CodeAnalyzer.Source;
import deer.client.sqltools.review.PlanStatement;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.function.BooleanSupplier;

/**
 * Il piano stimato delle istruzioni scritte nel codice: segnala le scansioni
 * complete e i prodotti cartesiani. Chiede solo il piano, non esegue nulla.
 */
public final class ReviewPlans {
    private static final List<String> SIGNS = List.of("TABLE ACCESS FULL", "TABLE ACCESS STORAGE FULL",
            "MERGE JOIN CARTESIAN");

    private record Item(String place, String sql) {}

    private ReviewPlans() {}

    /** Una riga per ogni istruzione da rivedere o senza piano; le altre non compaiono. */
    public static CompletableFuture<List<String>> check(DatabaseSession session, CodeLanguage language,
            SqlFlavor flavor, List<Source> sources, BooleanSupplier cancelled) {
        return CompletableFuture.supplyAsync(() -> items(language, flavor, sources)).thenCompose(items -> {
            List<String> out = new ArrayList<>();
            CompletableFuture<Void> chain = CompletableFuture.completedFuture(null);
            for (Item item : items) {
                chain = chain.thenCompose(done -> cancelled.getAsBoolean()
                        ? CompletableFuture.failedFuture(new java.util.concurrent.CancellationException())
                        : session.explain(item.sql(), false, ExecutionOptions.DEFAULT).handle((plan, error) -> {
                            if (error != null) {
                                out.add(I18n.t("review.plans.unread", item.place(), error.getMessage()));
                                return null;
                            }
                            Set<String> found = new LinkedHashSet<>();
                            plan.rows().forEach(row -> SIGNS.forEach(sign -> {
                                if (String.valueOf(row).contains(sign)) {
                                    found.add(sign);
                                }
                            }));
                            if (!found.isEmpty()) {
                                out.add(item.place() + "  " + String.join(", ", found) + "  "
                                        + item.sql().replaceAll("\\s+", " "));
                            }
                            return null;
                        }));
            }
            return chain.thenApply(done -> out);
        });
    }

    private static List<Item> items(CodeLanguage language, SqlFlavor flavor, List<Source> sources) {
        List<Item> out = new ArrayList<>();
        for (Source source : sources) {
            String text = source.text().replace("\r\n", "\n").replace('\r', '\n');
            var units = language.parse(text).units();
            Set<String> variables = new HashSet<>();
            units.forEach(u -> variables.addAll(u.variables()));
            for (CodeUnit unit : units) {
                for (CodeUnit.Range r : unit.sql()) {
                    long line = text.substring(0, r.start()).chars().filter(c -> c == '\n').count() + 1;
                    PlanStatement.of(text.substring(r.start(), r.end()), variables, flavor).ifPresent(
                            sql -> out.add(new Item(source.name() + ":" + line + " " + unit.name(), sql)));
                }
            }
        }
        return out;
    }
}
