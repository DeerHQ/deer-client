package deer.client.app.ui;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Il foglio che ingrandisce l'interfaccia: ripete ogni regola che fissa un
 * carattere in pixel, moltiplicato per la scala.
 */
final class ScaledStyles {
    private static final Pattern RULE = Pattern.compile("([^{}]+)\\{([^{}]*)\\}");
    private static final Pattern SIZE = Pattern.compile("-fx-font-size:\\s*([0-9.]+)px");

    private ScaledStyles() {}

    static String css(String source, int percent) {
        StringBuilder out = new StringBuilder();
        Matcher rule = RULE.matcher(source.replaceAll("(?s)/\\*.*?\\*/", ""));
        while (rule.find()) {
            Matcher size = SIZE.matcher(rule.group(2));
            if (size.find()) {
                out.append(rule.group(1).strip()).append(" { -fx-font-size: ")
                        .append(String.format(Locale.ROOT, "%.1f", Double.parseDouble(size.group(1)) * percent / 100))
                        .append("px; }\n");
            }
        }
        return out.toString();
    }

    static String stylesheet(List<String> sheets, int percent) {
        StringBuilder all = new StringBuilder();
        for (String sheet : sheets) {
            try (InputStream in = URI.create(sheet).toURL().openStream()) {
                all.append(new String(in.readAllBytes(), StandardCharsets.UTF_8)).append('\n');
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
        }
        return "data:text/css;charset=utf-8;base64,"
                + Base64.getEncoder().encodeToString(css(all.toString(), percent).getBytes(StandardCharsets.UTF_8));
    }
}
