package deer.client.db;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlScriptSplitter;
import deer.client.sql.SqlStatement;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** «Crea solo se manca»: la clausola {@code IF NOT EXISTS} e la divisione di un DDL in istruzioni. */
public final class IfMissing {
    private static final Pattern CREATE = Pattern.compile("(?is)^((?:\\s|--[^\\r\\n]*[\\r\\n]|/\\*.*?\\*/)*CREATE\\s+"
            + "(?:OR\\s+REPLACE\\s+)?(?:(?:UNIQUE|TEMPORARY|TEMP)\\s+)?(TABLE|VIEW|INDEX|TRIGGER|SEQUENCE|PROCEDURE"
            + "|FUNCTION)\\s+)(IF\\s+NOT\\s+EXISTS\\s+)?");

    private IfMissing() {}

    /** Le istruzioni del testo, senza terminatori. */
    public static List<String> statements(SqlFlavor flavor, String ddl) {
        return new SqlScriptSplitter(flavor).split(ddl).stream().map(SqlStatement::text).toList();
    }

    /**
     * Il testo con {@code IF NOT EXISTS} in ogni istruzione.
     *
     * @param kinds le parole dopo {@code CREATE} per cui il motore accetta la clausola
     * @return vuoto se un'istruzione non la può avere: la seconda volta darebbe errore o cambierebbe qualcosa
     */
    public static Optional<String> clause(SqlFlavor flavor, String ddl, Set<String> kinds) {
        StringBuilder out = new StringBuilder();
        for (String statement : statements(flavor, ddl)) {
            Matcher m = CREATE.matcher(statement);
            if (!m.find() || !kinds.contains(m.group(2).toUpperCase(Locale.ROOT))) {
                return Optional.empty();
            }
            String head = m.group(1).replaceFirst("(?i)OR\\s+REPLACE\\s+", "");
            out.append(head).append("IF NOT EXISTS ").append(statement.substring(m.end())).append(";\n");
        }
        return out.isEmpty() ? Optional.empty() : Optional.of(out.toString());
    }
}
