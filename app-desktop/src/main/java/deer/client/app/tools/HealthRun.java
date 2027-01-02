package deer.client.app.tools;

import deer.client.analysis.monitor.HealthReport;
import deer.client.analysis.monitor.MonitorStore;
import deer.client.analysis.monitor.Tables;
import deer.client.db.monitor.ServerMonitor;
import java.io.IOException;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

/** I controlli di salute, uguali per la finestra, il pianificatore e la riga di comando. */
public final class HealthRun {
    private static final int MAX_PROBLEMS = 500;

    private HealthRun() {}

    /** Esegue tutti i controlli; uno che fallisce resta «non eseguito» con il permesso. */
    public static HealthReport run(Connection c, ServerMonitor monitor) {
        List<HealthReport.Result> results = new ArrayList<>();
        for (var check : monitor.checks()) {
            results.add(run(c, check));
        }
        return new HealthReport(LocalDateTime.now().format(DateTimeFormatter.ISO_LOCAL_DATE_TIME), results);
    }

    private static HealthReport.Result run(Connection c, ServerMonitor.Check check) {
        try (Statement st = c.createStatement()) {
            st.setMaxRows(MAX_PROBLEMS);
            st.setQueryTimeout(30);
            List<HealthReport.Problem> problems = new ArrayList<>();
            try (ResultSet rs = st.executeQuery(check.sql())) {
                while (problems.size() < MAX_PROBLEMS && rs.next()) {
                    problems.add(new HealthReport.Problem(Objects.toString(rs.getString(1), ""),
                            Objects.toString(rs.getString(2), "")));
                }
            }
            return new HealthReport.Result(check.id(), check.area(),
                    problems.isEmpty() ? HealthReport.Status.PASSED : HealthReport.Status.FAILED, problems, "");
        } catch (SQLException e) {
            return new HealthReport.Result(check.id(), check.area(), HealthReport.Status.NOT_RUN, List.of(),
                    check.permission() + " · " + e.getMessage());
        }
    }

    /** Salva il rapporto di una connessione e restituisce il precedente. */
    public static Optional<HealthReport> store(MonitorStore store, String profile, HealthReport report)
            throws IOException {
        Optional<HealthReport> previous = store.lastReport(profile);
        store.saveReport(profile, report);
        return previous;
    }

    /** Vero se ogni controllo è stato eseguito ed è superato. */
    public static boolean passed(HealthReport report) {
        return report.results().stream().allMatch(r -> r.status() == HealthReport.Status.PASSED);
    }

    /** Una riga per esito o problema: controllo, esito, oggetto, valore o motivo. */
    public static List<List<String>> lines(HealthReport report) {
        List<List<String>> out = new ArrayList<>();
        for (var r : report.results()) {
            if (r.problems().isEmpty()) {
                out.add(List.of(r.check(), r.status().name(), "", r.detail()));
            }
            r.problems().forEach(p -> out.add(List.of(r.check(), r.status().name(), p.object(), p.value())));
        }
        return out;
    }

    public static String html(String title, HealthReport report) {
        return Tables.html(title + " · " + report.when(), List.of("check", "status", "object", "value"),
                lines(report));
    }
}
