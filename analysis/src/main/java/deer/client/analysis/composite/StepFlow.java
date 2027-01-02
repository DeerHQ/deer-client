package deer.client.analysis.composite;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Variabili e condizioni dei passi di un'attività composta. */
public final class StepFlow {
    private static final Pattern VARIABLE = Pattern.compile("\\$\\{([A-Za-z_]\\w*)}");
    private static final Pattern COMPARE = Pattern.compile("(.*?)\\s*(!=|=|>|<)\\s*(.*)");

    private StepFlow() {}

    /** Il passo con le variabili al loro posto. */
    public static CompositeTask.Step substitute(CompositeTask.Step s, Map<String, String> variables) {
        boolean sql = s.kind() == CompositeTask.Kind.QUERY_EXPORT || s.kind() == CompositeTask.Kind.SET;
        return new CompositeTask.Step(s.kind(), text(s.taskName(), variables, false),
                text(s.connectionId(), variables, false), text(s.file(), variables, false),
                text(s.sql(), variables, sql), s.format(), s.seconds(), s.continueOnFailure(), s.condition(),
                s.forEach().startsWith("rows ") ? "rows " + text(s.forEach().substring(5), variables, true)
                        : text(s.forEach(), variables, false));
    }

    /**
     * Sostituisce {@code ${nome}}; una variabile sconosciuta è un errore.
     *
     * @param sql vero se il testo è SQL: un valore che potrebbe cambiare l'istruzione si rifiuta
     */
    public static String text(String text, Map<String, String> variables, boolean sql) {
        Matcher m = VARIABLE.matcher(text);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            String value = variables.get(m.group(1));
            if (value == null) {
                throw new IllegalArgumentException("${" + m.group(1) + "} ?");
            }
            if (sql && (value.matches("(?s).*[;'\"\\\\\\r\\n].*") || value.contains("--") || value.contains("/*"))) {
                throw new IllegalArgumentException("${" + m.group(1) + "} = " + value);
            }
            m.appendReplacement(out, Matcher.quoteReplacement(value));
        }
        m.appendTail(out);
        return out.toString();
    }

    /**
     * Vero se il passo va eseguito. La condizione è vuota, {@code ok} o {@code failed} (il passo eseguito
     * prima), {@code exists percorso}, oppure un confronto come {@code ${n} > 0}.
     */
    public static boolean holds(String condition, boolean previousFailed, Map<String, String> variables) {
        String c = condition.strip();
        if (c.isEmpty()) {
            return true;
        }
        if (c.equalsIgnoreCase("ok") || c.equalsIgnoreCase("failed")) {
            return c.equalsIgnoreCase("failed") == previousFailed;
        }
        if (c.regionMatches(true, 0, "exists ", 0, 7)) {
            try {
                return Files.exists(Path.of(text(c.substring(7).strip(), variables, false)));
            } catch (IllegalArgumentException e) {
                return false;
            }
        }
        Matcher m = COMPARE.matcher(c);
        if (!m.matches()) {
            throw new IllegalArgumentException(c);
        }
        String left = text(m.group(1), variables, false);
        String right = text(m.group(3), variables, false);
        return switch (m.group(2)) {
            case "=" -> left.equals(right);
            case "!=" -> !left.equals(right);
            case ">" -> new java.math.BigDecimal(left.strip()).compareTo(new java.math.BigDecimal(right.strip())) > 0;
            default -> new java.math.BigDecimal(left.strip()).compareTo(new java.math.BigDecimal(right.strip())) < 0;
        };
    }
}
