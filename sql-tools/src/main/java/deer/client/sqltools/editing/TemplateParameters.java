package deer.client.sqltools.editing;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** I parametri dei modelli scritti come {@code <nome, tipo, valore>}. */
public final class TemplateParameters {
    // Il «<» non segue un nome e non ha spazi dopo: un confronto come «a < b» non è un parametro.
    private static final Pattern PARAMETER = Pattern.compile("(?<![\\p{L}\\p{N}_)\\]\"<])"
            + "<([\\p{L}_@][\\p{L}\\p{N}_@ ]*),\\s*"
            + "([\\p{L}_][\\p{L}\\p{N}_ ]*(?:\\(\\s*[\\p{L}\\p{N}]+(?:\\s*,\\s*\\d+)?\\s*\\))?)\\s*,"
            + "([^<>\\n]*)>");

    /** Un parametro con il valore proposto. */
    public record Parameter(String name, String type, String value) {}

    private TemplateParameters() {}

    /** I parametri, uno per nome, nell'ordine in cui compaiono. */
    public static List<Parameter> find(String text) {
        Map<String, Parameter> found = new LinkedHashMap<>();
        Matcher m = PARAMETER.matcher(text);
        while (m.find()) {
            String name = m.group(1).strip();
            found.putIfAbsent(name, new Parameter(name, m.group(2).strip(), m.group(3).strip()));
        }
        return new ArrayList<>(found.values());
    }

    /** Mette il valore di ogni parametro in tutte le sue occorrenze; senza valore resta com'è. */
    public static String fill(String text, Map<String, String> values) {
        return PARAMETER.matcher(text).replaceAll(m -> Matcher.quoteReplacement(
                values.getOrDefault(m.group(1).strip(), m.group())));
    }
}
