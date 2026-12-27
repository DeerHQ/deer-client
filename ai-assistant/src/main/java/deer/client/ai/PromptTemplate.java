package deer.client.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un prompt salvato, con un nome e delle variabili: {@code {selection}} (il
 * testo scelto nell'editor), {@code {table}} (la tabella scelta) e
 * {@code {dialect}} (il dialetto SQL). Una variabile sconosciuta resta com'è.
 *
 * @param name il nome mostrato
 * @param text il testo, con le variabili
 */
public record PromptTemplate(String name, String text) {
    /** Le variabili che il client sa riempire. */
    public static final List<String> VARIABLES = List.of("selection", "table", "dialect");
    private static final Pattern VAR = Pattern.compile("\\{([a-z]+)\\}");

    /** Mai {@code null}. */
    public PromptTemplate {
        name = name == null ? "" : name.strip();
        text = text == null ? "" : text;
    }

    /**
     * Il testo con le variabili sostituite.
     *
     * @param values i valori, per nome di variabile; una variabile senza valore diventa vuota
     */
    public String expand(Map<String, String> values) {
        Matcher m = VAR.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String name = m.group(1);
            String value = VARIABLES.contains(name) ? values.getOrDefault(name, "") : m.group();
            m.appendReplacement(out, Matcher.quoteReplacement(value == null ? "" : value));
        }
        m.appendTail(out);
        return out.toString();
    }

    /** Le variabili note che il testo usa, nell'ordine in cui compaiono. */
    public List<String> variables() {
        List<String> out = new ArrayList<>();
        Matcher m = VAR.matcher(text);
        while (m.find()) {
            if (VARIABLES.contains(m.group(1)) && !out.contains(m.group(1))) {
                out.add(m.group(1));
            }
        }
        return out;
    }
}
