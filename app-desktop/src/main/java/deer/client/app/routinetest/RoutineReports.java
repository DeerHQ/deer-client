package deer.client.app.routinetest;

import deer.client.app.I18n;
import deer.client.engine.RoutineTests.Failure;
import deer.client.engine.RoutineTests.Result;
import deer.client.engine.RoutineTests.Status;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Gli esiti dei test come testo e come rapporto XML nel formato di JUnit. */
public final class RoutineReports {
    private RoutineReports() {}

    /** Le righe di un esito, senza il nome del caso. */
    public static List<String> lines(Result r) {
        List<String> out = new ArrayList<>();
        switch (r.status()) {
            case PASSED -> out.add(I18n.t("routinetest.status.PASSED"));
            case FAILED -> {
                out.add(I18n.t("routinetest.status.FAILED"));
                for (Failure f : r.failures()) {
                    String kind = "routinetest.kind." + f.check().kind().name();
                    String what = I18n.t(kind) + (f.check().target().isEmpty() ? "" : " " + f.check().target());
                    out.add(I18n.t("routinetest.failure", what, f.expected(),
                            f.actual() == null ? I18n.t("routinetest.missing") : f.actual()));
                }
            }
            case OUTDATED -> out.add(I18n.t("routinetest.outdated", r.detail()));
            case ERROR -> out.add(I18n.t("routinetest.error", r.detail()));
            case REFUSED -> {
                String key = "routinetest.refusal." + r.refusal().name();
                out.add(I18n.t(key, r.detail()));
            }
        }
        if (r.committed()) {
            out.add(I18n.t("routinetest.committed"));
        }
        return out;
    }

    public static String xml(String suite, List<Result> results) {
        long errors = results.stream().filter(r -> r.status() == Status.ERROR || r.status() == Status.REFUSED).count();
        long failures = results.stream()
                .filter(r -> r.status() == Status.FAILED || r.status() == Status.OUTDATED).count();
        StringBuilder x = new StringBuilder("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n");
        x.append(String.format(Locale.ROOT, "<testsuite name=\"%s\" tests=\"%d\" failures=\"%d\" errors=\"%d\">%n",
                escape(suite), results.size(), failures, errors));
        for (Result r : results) {
            x.append("  <testcase name=\"").append(escape(r.name())).append('"');
            if (r.status() == Status.PASSED && !r.committed()) {
                x.append("/>\n");
                continue;
            }
            x.append(">\n");
            String text = escape(String.join("\n", lines(r)));
            if (r.status() == Status.PASSED) {
                x.append("    <system-out>").append(text).append("</system-out>\n");
            } else {
                String tag = r.status() == Status.ERROR || r.status() == Status.REFUSED ? "error" : "failure";
                x.append("    <").append(tag).append(" message=\"").append(r.status()).append("\">").append(text)
                        .append("</").append(tag).append(">\n");
            }
            x.append("  </testcase>\n");
        }
        return x.append("</testsuite>\n").toString();
    }

    private static String escape(String text) {
        StringBuilder out = new StringBuilder();
        text.codePoints().forEach(c -> {
            switch (c) {
                case '&' -> out.append("&amp;");
                case '<' -> out.append("&lt;");
                case '>' -> out.append("&gt;");
                case '"' -> out.append("&quot;");
                default -> out.appendCodePoint(c >= 32 && c != 0xFFFE && c != 0xFFFF || c == '\n' || c == '\t'
                        ? c : '?');
            }
        });
        return out.toString();
    }
}
