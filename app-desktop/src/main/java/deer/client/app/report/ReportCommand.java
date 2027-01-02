package deer.client.app.report;

import deer.client.app.I18n;
import deer.client.core.ConnectionProfile;
import deer.client.engine.DatabaseSession;
import deer.client.sql.SqlFlavor;
import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;

/** Un report senza finestra, per la riga di comando e le attività: blocca il thread di chi chiama. */
public final class ReportCommand {
    private ReportCommand() {}

    /**
     * @param definition il file della definizione
     * @param values i parametri
     * @param out il file d'uscita: pdf, html o xlsx
     * @return quante righe di dati ha il report
     */
    public static long run(DatabaseSession session, ConnectionProfile profile, SqlFlavor flavor, Path definition,
            Map<String, String> values, Path out) throws Exception {
        ReportDefinition d = ReportDefinition.read(definition);
        List<String> missing = d.parameterNames(flavor).stream().filter(n -> !values.containsKey(n)).toList();
        if (!missing.isEmpty()) {
            throw new IOException(I18n.t("report.missingParameters", String.join(", ", missing)));
        }
        List<ReportData.Part> parts = new ReportRunner(session, profile, flavor)
                .parts(d, values, I18n.t("report.total")).get();
        ReportOutput.write(out, ReportOutput.texts(d, values), parts, I18n.t("print.page"));
        return parts.stream().flatMap(p -> p.rows().stream()).filter(r -> r.kind() == ReportData.Kind.DATA).count();
    }
}
