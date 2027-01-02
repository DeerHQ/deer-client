package deer.client.app.report;

import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.app.I18n;
import deer.client.app.privacy.Masking;
import deer.client.core.ConnectionProfile;
import deer.client.db.DatabaseException;
import deer.client.engine.DatabaseSession;
import deer.client.engine.MetadataService;
import deer.client.sql.SqlFlavor;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

/** Legge le query di un report: sola lettura, parametri come valori, colonne mascherate, annullabile. */
final class ReportRunner {
    static final int MAX_ROWS = 10_000;

    private final DatabaseSession session;
    private final ConnectionProfile profile;
    private final SqlFlavor flavor;
    private volatile Runnable stop = () -> { };
    private volatile boolean cancelled;

    ReportRunner(DatabaseSession session, ConnectionProfile profile, SqlFlavor flavor) {
        this.session = session;
        this.profile = profile;
        this.flavor = flavor;
    }

    void cancel() {
        cancelled = true;
        stop.run();
    }

    /** Un risultato già mascherato. */
    record Result(List<String> columns, List<List<String>> rows) {}

    CompletableFuture<Result> query(String sql, Map<String, String> values) {
        if (ReadOnlySql.problem(sql, flavor).isPresent()) {
            return CompletableFuture.failedFuture(new IllegalArgumentException(I18n.t("report.readOnly")));
        }
        if (cancelled) {
            return CompletableFuture.failedFuture(new java.util.concurrent.CancellationException());
        }
        ReportDefinition.Statement statement = ReportDefinition.bind(sql, values, flavor);
        try {
            return session.metadata().queryBound(statement.sql(), statement.values(), MAX_ROWS, s -> stop = s)
                    .thenApply(this::masked);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }

    private Result masked(MetadataService.Bound bound) {
        List<List<String>> out = new ArrayList<>();
        for (List<String> row : bound.rows().rows()) {
            List<String> values = new ArrayList<>(row.size());
            for (int i = 0; i < row.size(); i++) {
                Object v = Masking.apply(profile, bound.tables().get(i), bound.rows().columns().get(i), row.get(i));
                values.add(v == null ? null : v.toString());
            }
            out.add(values);
        }
        return new Result(bound.rows().columns(), out);
    }

    /** La query principale e poi le sezioni, una dopo l'altra. */
    CompletableFuture<List<ReportData.Part>> parts(ReportDefinition d, Map<String, String> values, String totalWord) {
        CompletableFuture<List<ReportData.Part>> chain = query(d.query(), values).thenApply(r -> {
            List<ReportData.Part> parts = new ArrayList<>();
            parts.add(ReportData.part("", r.columns(), r.rows(), d.groups(), d.totals(), totalWord, d.highlights(),
                    d.chart(), false, d.pageBreakByGroup()));
            return parts;
        });
        for (ReportDefinition.Section s : d.sections()) {
            chain = chain.thenCompose(parts -> query(s.query(), values).thenApply(r -> {
                parts.add(ReportData.part(s.title(), r.columns(), r.rows(), s.groups(), s.totals(), totalWord,
                        s.highlights(), s.chart(), s.newPage(), false));
                return parts;
            }));
        }
        return chain.whenComplete((p, e) -> {
            if (cancelled && e == null) {
                throw new CompletionException(new java.util.concurrent.CancellationException());
            }
        });
    }
}
