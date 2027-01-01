package deer.client.app.review;

import deer.client.app.I18n;
import deer.client.sqltools.review.CodeReport;
import deer.client.sqltools.review.HtmlReport;
import java.util.Locale;

/** I testi di regole e segnalazioni, gli stessi nella finestra, nel rapporto e da riga di comando. */
public final class ReviewTexts {
    private ReviewTexts() {}

    /** {@code select-star} diventa {@code selectStar}, la forma delle chiavi del linter. */
    private static String camel(String id) {
        StringBuilder out = new StringBuilder();
        boolean up = false;
        for (char c : id.toCharArray()) {
            if (c == '-') {
                up = true;
            } else {
                out.append(up ? String.valueOf(c).toUpperCase(Locale.ROOT) : String.valueOf(c));
                up = false;
            }
        }
        return out.toString();
    }

    /** Il titolo della regola; per una regola dell'utente, il suo nome. */
    public static String title(String rule) {
        String key = rule.startsWith("sql.") ? "writing.rule." + camel(rule.substring(4))
                : "review.rule." + rule + ".title";
        String text = I18n.t(key);
        return text.equals(key) ? rule : text;
    }

    public static String name(CodeReport.Finding f) {
        return title(f.rule()) + " [" + f.rule() + "]" + (f.detail().isEmpty() || f.rule().startsWith("sql.")
                ? "" : " (" + f.detail() + ")");
    }

    /** Il rischio; una regola dell'utente lo porta con sé. */
    public static String why(CodeReport.Finding f) {
        String key = f.rule().startsWith("sql.") ? "writing.lint." + camel(f.rule().substring(4))
                : "review.rule." + f.rule() + ".why";
        String text = I18n.t(key, f.detail());
        return text.equals(key) ? f.detail() : text;
    }

    public static String line(CodeReport.Finding f) {
        String severity = "review.severity." + f.severity().name();
        return I18n.t(severity) + "  " + f.source() + ":" + f.line() + "  " + f.unit() + "  " + name(f);
    }

    public static String line(CodeReport.Metric m) {
        return I18n.t("review.metricLine", m.source(), m.unit(), String.valueOf(m.line()), m.lines(), m.complexity(),
                m.depth());
    }

    public static String line(CodeReport.Unread u) {
        String reason = u.reason();
        if (reason.equals("unterminated") || reason.equals("mismatched") || reason.equals("unsupported")) {
            String key = "review.unread." + reason;
            reason = I18n.t(key);
        }
        return u.source() + ":" + u.line() + "  " + u.unit() + "  " + reason;
    }

    public static String html(CodeReport report) {
        return HtmlReport.of(report, I18n::t, ReviewTexts::name, ReviewTexts::why);
    }
}
