package deer.client.app.cli;

import java.io.PrintStream;
import java.time.Duration;
import java.util.List;

import deer.client.analysis.querystats.QueryStatsSettings;
import deer.client.analysis.querystats.QueryStatsStore;
import deer.client.app.automation.QueryStats;
import deer.client.core.ConnectionProfile;
import deer.client.db.admin.QueryHistory;
import deer.client.db.admin.SlowQueries;
import deer.client.engine.DatabaseSession;
import deer.client.engine.TextRows;

/** Le fotografie dei contatori senza interfaccia: si leggono soltanto, e vanno nello stesso file dell'app. */
final class CliQueryStats {
    private CliQueryStats() {}

    static int run(CliContext ctx, CliArgs.QueryStatsTake command, PrintStream out, PrintStream err) {
        List<ConnectionProfile> found = ctx.connections(command.connection());
        if (found.size() != 1) {
            err.println("deer-client: connessione non trovata o ambigua: «" + command.connection() + "»");
            return found.isEmpty() ? Cli.MISSING : Cli.USAGE;
        }
        try (QueryStatsStore store = new QueryStatsStore(ctx.directories().data())) {
            DatabaseSession session = ctx.open(found.getFirst());
            var admin = session.plugin().admin();
            if (admin.queryHistory().isEmpty()) {
                err.println("deer-client: questo database non dà i contatori delle query");
                return Cli.FAILED;
            }
            QueryHistory history = admin.queryHistory().get();
            String precheck = admin.slowQueries().map(SlowQueries::precheckSql).orElse("");
            var settings = new QueryStatsSettings(ctx.directories().config());
            for (int i = 0; i < command.count(); i++) {
                if (i > 0) {
                    Thread.sleep(Duration.ofMinutes(command.everyMinutes()));
                }
                var metadata = session.metadata();
                if (!precheck.isEmpty()) {
                    TextRows check = metadata.query(precheck, 1).get();
                    if (!check.rows().isEmpty() && check.rows().getFirst().getFirst() != null) {
                        err.println("deer-client: le statistiche delle query non sono attive sul server");
                        return Cli.FAILED;
                    }
                }
                TextRows start = metadata.query(history.startSql(), 1).get();
                TextRows rows = metadata.query(history.countersSql(), QueryHistory.MAX_COUNTERS).get();
                QueryStats.record(store, settings.read(), session, start, rows);
                out.println("Fotografia registrata: " + rows.rows().size() + " query.");
            }
            return Cli.OK;
        } catch (CliContext.MissingException e) {
            err.println("deer-client: " + e.getMessage());
            return Cli.MISSING;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return Cli.FAILED;
        } catch (Exception e) {
            err.println("deer-client: errore: " + e.getMessage());
            return Cli.FAILED;
        }
    }
}
