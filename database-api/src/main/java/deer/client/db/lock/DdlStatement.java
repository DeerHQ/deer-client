package deer.client.db.lock;

import java.util.Locale;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Un DDL che può bloccare un oggetto esistente. Il riconoscimento è volutamente stretto: nel dubbio
 * l'operazione è {@link DdlOperation#OTHER}.
 *
 * @param operation che cosa fa
 * @param object il nome come è scritto, o {@code null} se non si legge
 * @param index vero se {@code object} è un indice e non la tabella
 * @param sql l'istruzione senza commenti in testa e senza terminatore
 */
public record DdlStatement(DdlOperation operation, String object, boolean index, String sql) {
    private static final String ID = "(?:\"(?:[^\"]|\"\")+\"|\\[[^\\]]+\\]|`[^`]+`|[\\p{L}\\p{N}_$#@]+)";
    private static final String NAME = "(" + ID + "(?:\\." + ID + ")*)";
    private static final Pattern NOISE =
            Pattern.compile("--[^\n]*|/\\*.*?\\*/|'(?:[^']|'')*'", Pattern.DOTALL);
    private static final Pattern START =
            Pattern.compile("^(ALTER|DROP|TRUNCATE|RENAME|REINDEX|CLUSTER|CREATE (UNIQUE )?((NON)?CLUSTERED )?INDEX)\\b");
    private static final Pattern ALTER = p("ALTER TABLE (?:IF EXISTS )?(?:ONLY )?" + NAME + " (.*)");
    private static final Pattern CREATE_INDEX = p("CREATE (?:UNIQUE )?(CLUSTERED |NONCLUSTERED )?INDEX "
            + "(CONCURRENTLY )?(?:IF NOT EXISTS )?(?:(?!ON )" + ID + " )?ON (?:ONLY )?" + NAME + ".*");
    private static final Pattern DROP_INDEX =
            p("DROP INDEX (CONCURRENTLY )?(?:IF EXISTS )?" + NAME + "(?: ON " + NAME + ")?(.*)");
    private static final Pattern DROP_TABLE = p("DROP TABLE (?:IF EXISTS )?" + NAME + "( CASCADE| RESTRICT)?");
    private static final Pattern TRUNCATE = p("TRUNCATE (?:TABLE )?(?:ONLY )?" + NAME + ".*");

    private static Pattern p(String regex) {
        return Pattern.compile(regex, Pattern.CASE_INSENSITIVE | Pattern.DOTALL);
    }

    /** Vuoto se l'istruzione non è un DDL su qualcosa che esiste già. */
    public static Optional<DdlStatement> parse(String text) {
        String sql = text.strip();
        while (sql.startsWith("--") || sql.startsWith("/*")) {
            int end = sql.startsWith("--") ? sql.indexOf('\n') : sql.indexOf("*/") + 1;
            sql = end <= 0 ? "" : sql.substring(end + 1).strip();
        }
        while (sql.endsWith(";")) {
            sql = sql.substring(0, sql.length() - 1).strip();
        }
        String flat = NOISE.matcher(sql).replaceAll(m -> m.group().startsWith("'") ? "0" : " ")
                .replaceAll("\\s+", " ").strip();
        if (!START.matcher(flat.toUpperCase(Locale.ROOT)).find()) {
            return Optional.empty();
        }
        Matcher m = ALTER.matcher(flat);
        if (m.matches()) {
            return found(alter(m.group(2).toUpperCase(Locale.ROOT)), m.group(1), false, sql);
        }
        m = CREATE_INDEX.matcher(flat);
        if (m.matches()) {
            DdlOperation op = m.group(2) != null ? DdlOperation.CREATE_INDEX_CONCURRENTLY
                    : m.group(1) != null && m.group(1).strip().equalsIgnoreCase("CLUSTERED")
                            ? DdlOperation.CREATE_CLUSTERED_INDEX : DdlOperation.CREATE_INDEX;
            return found(op, m.group(3), false, sql);
        }
        m = DROP_INDEX.matcher(flat);
        if (m.matches() && !m.group(4).strip().startsWith(",")) {
            DdlOperation op = m.group(1) != null ? DdlOperation.DROP_INDEX_CONCURRENTLY : DdlOperation.DROP_INDEX;
            return m.group(3) != null ? found(op, m.group(3), false, sql) : found(op, m.group(2), true, sql);
        }
        m = DROP_TABLE.matcher(flat);
        if (m.matches()) {
            return found(DdlOperation.DROP_TABLE, m.group(1), false, sql);
        }
        m = TRUNCATE.matcher(flat);
        if (m.matches() && !flat.contains(",")) {
            return found(DdlOperation.TRUNCATE, m.group(1), false, sql);
        }
        return found(DdlOperation.OTHER, null, false, sql);
    }

    private static Optional<DdlStatement> found(DdlOperation op, String object, boolean index, String sql) {
        return Optional.of(new DdlStatement(op, object, index, sql));
    }

    private static DdlOperation alter(String action) {
        String bare = action;
        String previous;
        do {
            previous = bare;
            bare = bare.replaceAll("\\([^()]*\\)", "");
        } while (!bare.equals(previous));
        // Più azioni insieme: l'effetto è quello della peggiore, e non si indovina.
        if (bare.contains(",")) {
            return DdlOperation.OTHER;
        }
        boolean notValid = bare.strip().endsWith("NOT VALID");
        if (bare.startsWith("ADD ")) {
            String what = bare.substring(4).replaceFirst("^CONSTRAINT \\S+ ", "");
            if (what.startsWith("FOREIGN KEY")) {
                return notValid ? DdlOperation.ADD_FOREIGN_KEY_NOT_VALID : DdlOperation.ADD_FOREIGN_KEY;
            }
            if (what.startsWith("CHECK")) {
                return notValid ? DdlOperation.ADD_CHECK_NOT_VALID : DdlOperation.ADD_CHECK;
            }
            if (what.startsWith("PRIMARY KEY")) {
                return what.contains("USING INDEX") ? DdlOperation.OTHER : DdlOperation.ADD_PRIMARY_KEY;
            }
            if (what.startsWith("UNIQUE")) {
                return what.contains("USING INDEX") ? DdlOperation.OTHER : DdlOperation.ADD_UNIQUE;
            }
            return addColumn(what);
        }
        if (bare.startsWith("DROP COLUMN ")) {
            return DdlOperation.DROP_COLUMN;
        }
        if (bare.startsWith("VALIDATE CONSTRAINT ")) {
            return DdlOperation.VALIDATE_CONSTRAINT;
        }
        if (bare.startsWith("RENAME ")) {
            return DdlOperation.RENAME;
        }
        if (bare.matches("ALTER (COLUMN )?\\S+ SET NOT NULL")) {
            return DdlOperation.SET_NOT_NULL;
        }
        if (bare.matches("ALTER (COLUMN )?\\S+ (SET DATA )?TYPE .*")
                || bare.matches("ALTER COLUMN \\S+ (?!SET |DROP |ADD |RESET |RESTART )\\S+.*")) {
            return DdlOperation.ALTER_COLUMN_TYPE;
        }
        return DdlOperation.OTHER;
    }

    /** SQL Server scrive {@code ADD nome tipo}, senza {@code COLUMN}. */
    private static DdlOperation addColumn(String what) {
        String column = what.replaceFirst("^COLUMN (IF NOT EXISTS )?", "");
        if (column.matches("(INDEX|KEY|EXCLUDE|FULLTEXT|SPATIAL|PARTITION|PERIOD)\\b.*")
                || column.matches(".*\\b(REFERENCES|UNIQUE|PRIMARY|CHECK)\\b.*")) {
            return DdlOperation.OTHER;
        }
        if (column.matches(".*\\b(SERIAL|BIGSERIAL|SMALLSERIAL|GENERATED|IDENTITY|AS)\\b.*")) {
            return DdlOperation.ADD_COLUMN_EXPRESSION;
        }
        int at = column.indexOf(" DEFAULT ");
        if (at < 0) {
            return DdlOperation.ADD_COLUMN;
        }
        // Costante: numero, testo (ridotto a 0), vero, falso o NULL, senza chiamate.
        return column.substring(at + 9).matches("(-?[0-9.]+|TRUE|FALSE|NULL)( NOT NULL| NULL)?")
                ? DdlOperation.ADD_COLUMN_CONSTANT : DdlOperation.ADD_COLUMN_EXPRESSION;
    }
}
