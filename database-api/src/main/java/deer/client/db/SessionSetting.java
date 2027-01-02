package deer.client.db;

import java.util.List;
import java.util.regex.Pattern;

/**
 * Un'impostazione di sessione che il motore dichiara. Il nome è la parola chiave del motore, e
 * l'istruzione è {@code sql} con il valore al posto di {@code {}}.
 */
public record SessionSetting(String name, Kind kind, List<String> choices, String fallback, String sql) {

    public enum Kind {
        CHOICE, NUMBER, TEXT
    }

    private static final Pattern NUMBER = Pattern.compile("-?\\d{1,10}");

    public static SessionSetting choice(String name, String sql, String fallback, String... choices) {
        return new SessionSetting(name, Kind.CHOICE, List.of(choices), fallback, sql);
    }

    public static SessionSetting number(String name, String sql, String fallback) {
        return new SessionSetting(name, Kind.NUMBER, List.of(), fallback, sql);
    }

    public static SessionSetting text(String name, String sql, String fallback) {
        return new SessionSetting(name, Kind.TEXT, List.of(), fallback, sql);
    }

    /** L'istruzione per quel valore; un valore fuori forma non diventa mai SQL. */
    public String statement(String value) {
        boolean valid = switch (kind) {
            case CHOICE -> choices.contains(value);
            case NUMBER -> NUMBER.matcher(value).matches();
            case TEXT -> !value.isBlank() && value.chars().noneMatch(c -> c < 32);
        };
        if (!valid) {
            throw new IllegalArgumentException(name + ": " + value);
        }
        return sql.replace("{}", kind == Kind.TEXT ? "'" + value.replace("'", "''") + "'" : value);
    }
}
