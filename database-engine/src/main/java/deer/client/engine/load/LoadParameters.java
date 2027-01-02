package deer.client.engine.load;

import deer.client.db.ExecutionResult;
import deer.client.engine.DatabaseSession;
import deer.client.engine.ExecutionOptions;
import deer.client.engine.ScriptRunner;
import deer.client.sql.SqlClassifier;
import deer.client.sql.StatementKind;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.UnaryOperator;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * I valori dei segnaposto {@code ${colonna}} di uno scenario, già scritti come letterali SQL: una riga a
 * caso per ogni transazione.
 */
public record LoadParameters(List<String> names, List<List<String>> rows) {
    public static final LoadParameters NONE = new LoadParameters(List.of(), List.of());
    private static final Pattern PLACEHOLDER = Pattern.compile("\\$\\{([^}]+)}");
    private static final Pattern NUMBER = Pattern.compile("-?(0|[1-9]\\d*)(\\.\\d+)?");

    /**
     * @param source una query di lettura, o il percorso di un CSV con i titoli nella prima riga
     * @param base la cartella da cui partono i percorsi relativi, o {@code null}
     * @param session la sessione su cui gira la query e che scrive i letterali
     * @return i valori; {@link #NONE} senza sorgente
     */
    public static LoadParameters load(String source, Path base, DatabaseSession session) throws Exception {
        if (source == null || source.isBlank()) {
            return NONE;
        }
        String head = source.stripLeading().toLowerCase(Locale.ROOT);
        if (!head.startsWith("select") && !head.startsWith("with")) {
            Path file = base == null ? Path.of(source) : base.resolve(source);
            return fromCsv(Files.readString(file), t -> session.plugin().textLiteral(t, Types.VARCHAR));
        }
        var flavor = session.plugin().flavor();
        var statements = ScriptRunner.statements(source, flavor);
        if (statements.size() != 1 || SqlClassifier.classify(statements.getFirst(), flavor) != StatementKind.QUERY) {
            throw new IllegalArgumentException(source);
        }
        var result = (ExecutionResult.Rows) session.execute(statements.getFirst(), ExecutionOptions.DEFAULT).get();
        List<List<String>> rows = new ArrayList<>();
        for (List<Object> row : result.rows()) {
            List<String> literals = new ArrayList<>();
            for (int i = 0; i < row.size(); i++) {
                literals.add(row.get(i) == null ? "NULL"
                        : session.plugin().valueLiteral(row.get(i), result.columns().get(i).jdbcType()));
            }
            rows.add(literals);
        }
        return checked(result.columns().stream().map(c -> c.label()).toList(), rows);
    }

    static LoadParameters fromCsv(String csv, UnaryOperator<String> quote) {
        List<List<String>> lines = ReplayWorkload.rows(csv);
        if (lines.isEmpty()) {
            throw new IllegalArgumentException("CSV");
        }
        List<String> names = lines.getFirst().stream().map(String::strip).toList();
        List<List<String>> rows = new ArrayList<>();
        for (List<String> line : lines.subList(1, lines.size())) {
            if (line.size() == names.size()) {
                rows.add(line.stream().map(v -> v.isEmpty() ? "NULL"
                        : NUMBER.matcher(v).matches() ? v : quote.apply(v)).toList());
            }
        }
        return checked(names, rows);
    }

    private static LoadParameters checked(List<String> names, List<List<String>> rows) {
        if (rows.isEmpty()) {
            throw new IllegalArgumentException("0");
        }
        return new LoadParameters(names.stream().map(n -> n.toLowerCase(Locale.ROOT)).toList(), rows);
    }

    /** @throws IllegalArgumentException se un segnaposto non ha una colonna */
    public String fill(String sql, int row) {
        Matcher m = PLACEHOLDER.matcher(sql);
        StringBuilder out = new StringBuilder();
        while (m.find()) {
            int column = names.indexOf(m.group(1).strip().toLowerCase(Locale.ROOT));
            if (column < 0 || rows.isEmpty()) {
                throw new IllegalArgumentException(m.group());
            }
            m.appendReplacement(out, Matcher.quoteReplacement(rows.get(row % rows.size()).get(column)));
        }
        return m.appendTail(out).toString();
    }

    /** Lancia se lo scenario usa un segnaposto che i parametri non hanno. */
    public void check(LoadScenario scenario) {
        scenario.transactions().forEach(t -> fill(t.sql(), 0));
    }
}
