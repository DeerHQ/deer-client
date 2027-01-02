package deer.client.engine;

import deer.client.db.VersionFeature;
import deer.client.db.VersionTarget;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** Cerca e toglie clausole in un DDL senza toccare stringhe, commenti e nomi tra virgolette. */
public final class ScriptClauses {
    private ScriptClauses() {}

    /** Il testo con stringhe, commenti e nomi tra virgolette coperti, lungo quanto l'originale. */
    private static String masked(String sql) {
        StringBuilder out = new StringBuilder(sql.length());
        for (String t : SchemaScript.tokens(sql)) {
            boolean hidden = t.startsWith("'") || t.startsWith("\"") || t.startsWith("`") || t.startsWith("[")
                    || t.startsWith("--") || t.startsWith("/*")
                    || t.length() > 2 && (t.startsWith("N'") || t.startsWith("n'"));
            out.append(hidden ? "_".repeat(t.length()) : t);
        }
        return out.toString();
    }

    /** Le funzioni usate dal DDL che la versione di destinazione non ha. */
    public static List<VersionFeature> unavailable(String ddl, List<VersionFeature> features, VersionTarget target) {
        String text = masked(ddl);
        return features.stream().filter(f -> target.before(f.since())
                && Pattern.compile(f.regex(), Pattern.CASE_INSENSITIVE).matcher(text).find()).toList();
    }

    /** Il DDL senza le clausole date. */
    public static String without(String ddl, List<String> clauses) {
        String out = ddl;
        for (String clause : clauses) {
            Matcher m = Pattern.compile("[ \\t]*(?:" + clause + ")", Pattern.CASE_INSENSITIVE).matcher(masked(out));
            List<int[]> found = new ArrayList<>();
            while (m.find()) {
                found.add(new int[] {m.start(), m.end()});
            }
            StringBuilder b = new StringBuilder(out);
            for (int i = found.size() - 1; i >= 0; i--) {
                b.delete(found.get(i)[0], found.get(i)[1]);
            }
            out = b.toString();
        }
        return out;
    }

    /** Vero se l'istruzione crea o accende un trigger: nella copia va dopo i dati. */
    public static boolean isTrigger(String statement) {
        return Pattern.compile("^\\s*(?:CREATE|ALTER)\\s+(?:(?:OR\\s+(?:REPLACE|ALTER)|EDITIONABLE|NONEDITIONABLE"
                + "|CONSTRAINT|DEFINER\\s*=\\s*\\S+)\\s+)*TRIGGER\\b", Pattern.CASE_INSENSITIVE)
                .matcher(masked(statement).replaceAll("__+", " ")).find();
    }
}
