package deer.client.analysis.quality;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.Objects;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Una regola di qualità dei dati su una tabella: che cosa deve essere vero.
 * Una regola non scrive mai: si traduce in una lettura ({@link QualitySql}).
 * Nel file si scrivono solo i campi che il tipo usa.
 *
 * @param id identificatore stabile dentro l'insieme, anche nella storia
 * @param name il nome mostrato; vuoto per mostrare la descrizione, che compone l'applicazione
 * @param kind il tipo di controllo
 * @param schema lo schema della tabella, vuoto per quello predefinito
 * @param table la tabella; vuota solo per {@link Kind#CUSTOM_SQL}
 * @param column la colonna controllata
 * @param min il minimo ammesso di {@link Kind#RANGE}, vuoto se non c'è
 * @param max il massimo ammesso di {@link Kind#RANGE}, vuoto se non c'è
 * @param pattern l'espressione regolare di {@link Kind#REGEX}: il valore intero deve corrispondere
 * @param refSchema lo schema della tabella riferita da {@link Kind#FOREIGN_KEY}
 * @param refTable la tabella riferita
 * @param refColumn la colonna riferita
 * @param maxAgeHours per {@link Kind#FRESHNESS}, quante ore può avere al più la riga più recente
 * @param sql per {@link Kind#CUSTOM_SQL}, la query che deve dare zero righe
 * @param disabled vera per sospendere la regola senza cancellarla
 */
@JsonInclude(JsonInclude.Include.NON_DEFAULT)
public record QualityRule(String id, String name, Kind kind, String schema, String table, String column, String min,
        String max, String pattern, String refSchema, String refTable, String refColumn, int maxAgeHours, String sql,
        boolean disabled) {
    /** Il tipo di controllo. */
    public enum Kind {
        /** La colonna non ha valori nulli. */
        NOT_NULL,
        /** La colonna non ha valori ripetuti (i nulli non contano). */
        UNIQUE,
        /** I valori numerici stanno tra il minimo e il massimo, estremi inclusi. */
        RANGE,
        /** Ogni valore non nullo corrisponde per intero all'espressione regolare. */
        REGEX,
        /** Ogni valore non nullo esiste nella colonna riferita: nessuna chiave orfana. */
        FOREIGN_KEY,
        /** La riga più recente, per la colonna di data, ha al più N ore. */
        FRESHNESS,
        /** Una query scritta a mano che deve dare zero righe. */
        CUSTOM_SQL
    }

    /** Ore massime di una regola di freschezza: dieci anni. */
    public static final int MAX_AGE_LIMIT = 10 * 366 * 24;

    /** Normalizza i campi e controlla quelli del tipo scelto. */
    public QualityRule {
        Objects.requireNonNull(kind, "kind");
        id = text(id);
        name = text(name);
        schema = text(schema);
        table = text(table);
        column = text(column);
        min = text(min);
        max = text(max);
        pattern = pattern == null ? "" : pattern;
        refSchema = text(refSchema);
        refTable = text(refTable);
        refColumn = text(refColumn);
        sql = text(sql);
        if (id.isEmpty()) {
            throw QualityProblem.NO_ID.refuse();
        }
        if (kind == Kind.CUSTOM_SQL) {
            if (sql.isEmpty()) {
                throw QualityProblem.NO_QUERY.refuse();
            }
        } else {
            if (table.isEmpty()) {
                throw QualityProblem.NO_TABLE.refuse();
            }
            if (column.isEmpty()) {
                throw QualityProblem.NO_COLUMN.refuse();
            }
        }
        switch (kind) {
            case RANGE -> {
                if (min.isEmpty() && max.isEmpty()) {
                    throw QualityProblem.NO_BOUND.refuse();
                }
                BigDecimal lo = number(min, QualityProblem.MIN_NOT_A_NUMBER);
                BigDecimal hi = number(max, QualityProblem.MAX_NOT_A_NUMBER);
                if (lo != null && hi != null && lo.compareTo(hi) > 0) {
                    throw QualityProblem.MIN_OVER_MAX.refuse(min, max);
                }
            }
            case REGEX -> {
                if (pattern.isEmpty()) {
                    throw QualityProblem.NO_PATTERN.refuse();
                }
                try {
                    Pattern.compile(pattern);
                } catch (PatternSyntaxException e) {
                    throw QualityProblem.BAD_PATTERN.refuse(e.getDescription());
                }
            }
            case FOREIGN_KEY -> {
                if (refTable.isEmpty() || refColumn.isEmpty()) {
                    throw QualityProblem.NO_REFERENCE.refuse();
                }
            }
            case FRESHNESS -> {
                if (maxAgeHours < 1 || maxAgeHours > MAX_AGE_LIMIT) {
                    throw QualityProblem.HOURS_OUT_OF_RANGE.refuse(MAX_AGE_LIMIT, maxAgeHours);
                }
            }
            default -> { }
        }
    }

    private static String text(String s) {
        return s == null ? "" : s.strip();
    }

    private static BigDecimal number(String s, QualityProblem notANumber) {
        if (s.isEmpty()) {
            return null;
        }
        try {
            return new BigDecimal(s);
        } catch (NumberFormatException e) {
            throw notANumber.refuse(s);
        }
    }

    /** La colonna non ha nulli. */
    public static QualityRule notNull(String id, String table, String column) {
        return new QualityRule(id, "", Kind.NOT_NULL, "", table, column, "", "", "", "", "", "", 0, "", false);
    }

    /** La colonna non ha valori ripetuti. */
    public static QualityRule unique(String id, String table, String column) {
        return new QualityRule(id, "", Kind.UNIQUE, "", table, column, "", "", "", "", "", "", 0, "", false);
    }

    /** I valori stanno tra minimo e massimo; uno dei due può essere vuoto. */
    public static QualityRule range(String id, String table, String column, String min, String max) {
        return new QualityRule(id, "", Kind.RANGE, "", table, column, min, max, "", "", "", "", 0, "", false);
    }

    /** I valori corrispondono all'espressione regolare. */
    public static QualityRule regex(String id, String table, String column, String pattern) {
        return new QualityRule(id, "", Kind.REGEX, "", table, column, "", "", pattern, "", "", "", 0, "", false);
    }

    /** Ogni valore esiste nella colonna riferita. */
    public static QualityRule foreignKey(String id, String table, String column, String refTable, String refColumn) {
        return new QualityRule(id, "", Kind.FOREIGN_KEY, "", table, column, "", "", "", "", refTable, refColumn, 0,
                "", false);
    }

    /** La riga più recente ha al più quelle ore. */
    public static QualityRule freshness(String id, String table, String column, int maxAgeHours) {
        return new QualityRule(id, "", Kind.FRESHNESS, "", table, column, "", "", "", "", "", "", maxAgeHours, "",
                false);
    }

    /** La query deve dare zero righe. */
    public static QualityRule customSql(String id, String name, String sql) {
        return new QualityRule(id, name, Kind.CUSTOM_SQL, "", "", "", "", "", "", "", "", "", 0, sql, false);
    }

    /** La stessa regola con un altro nome. */
    public QualityRule named(String newName) {
        return new QualityRule(id, newName, kind, schema, table, column, min, max, pattern, refSchema, refTable,
                refColumn, maxAgeHours, sql, disabled);
    }

    /** La stessa regola con un altro id. */
    public QualityRule withId(String newId) {
        return new QualityRule(newId, name, kind, schema, table, column, min, max, pattern, refSchema, refTable,
                refColumn, maxAgeHours, sql, disabled);
    }

    /** La stessa regola sospesa o riattivata. */
    public QualityRule withDisabled(boolean off) {
        return new QualityRule(id, name, kind, schema, table, column, min, max, pattern, refSchema, refTable,
                refColumn, maxAgeHours, sql, off);
    }

    /** La tabella e la colonna controllate, come si scrivono nella descrizione. */
    @JsonIgnore
    public String target() {
        return (schema.isEmpty() ? "" : schema + ".") + table + "." + column;
    }

    /**
     * L'impronta di ciò che la regola controlla, per sapere se un esito è ancora il suo. Nome, id e
     * sospensione non contano. È un'impronta, non il testo: la storia non deve contenere la query.
     */
    @JsonIgnore
    public String definition() {
        String all = String.join("\0", kind.name(), schema, table, column, min, max, pattern, refSchema, refTable,
                refColumn, String.valueOf(maxAgeHours), sql);
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
                    .digest(all.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
