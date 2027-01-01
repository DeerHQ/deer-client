package deer.client.sqltools.review;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import deer.client.sql.review.CodeLanguage;
import deer.client.sql.review.CodeRule;
import deer.client.sql.review.CodeRule.Severity;
import deer.client.sql.review.CodeUnit;
import deer.client.sqltools.check.SqlLinter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.function.BooleanSupplier;
import java.util.function.IntConsumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Il motore comune delle regole: fa leggere il codice al linguaggio del plugin,
 * applica le sue regole, quelle dell'utente e quelle del linter SQL sulle
 * istruzioni scritte nel codice. Legge soltanto: niente si esegue.
 *
 * <p>Una segnalazione si ignora con {@code lint:ignore regola: motivo} sulla
 * sua riga o su quella prima; senza motivo resta, e lo si segnala.
 */
public final class CodeAnalyzer {
    /** La regola del motore per un {@code lint:ignore} senza motivo. */
    public static final String NO_REASON = "ignore-without-reason";
    private static final Pattern IGNORE = Pattern.compile(
            "lint:ignore\\s+([A-Za-z0-9_.-]+(?:\\s*,\\s*[A-Za-z0-9_.-]+)*)\\s*(?::|--)?\\s*(.*?)\\s*(?:\\*/)?$");

    /**
     * Un oggetto o un file da analizzare.
     *
     * @param error perché non si è potuto leggere, o {@code null}
     */
    public record Source(String name, String text, String error) {
        public Source(String name, String text) {
            this(name, text, null);
        }
    }

    private record Ignore(int line, int next, Set<String> rules, String reason) {}

    private final CodeLanguage language;
    private final SqlFlavor flavor;
    private final RuleSet rules;

    public CodeAnalyzer(CodeLanguage language, SqlFlavor flavor, RuleSet rules) {
        this.language = language;
        this.flavor = flavor;
        this.rules = rules;
    }

    /** @throws CancellationException se {@code cancelled} è diventato vero */
    public CodeReport analyze(List<Source> sources, BooleanSupplier cancelled, IntConsumer progress) {
        List<CodeReport.Finding> found = new ArrayList<>();
        List<CodeReport.Finding> ignored = new ArrayList<>();
        List<CodeReport.Metric> metrics = new ArrayList<>();
        List<CodeReport.Unread> unread = new ArrayList<>();
        int done = 0;
        for (Source source : sources) {
            if (cancelled.getAsBoolean()) {
                throw new CancellationException();
            }
            if (source.error() != null) {
                unread.add(new CodeReport.Unread(source.name(), "", 0, source.error()));
            } else {
                try {
                    one(source, found, ignored, metrics, unread);
                } catch (RuntimeException | StackOverflowError e) {
                    unread.add(new CodeReport.Unread(source.name(), "", 1, String.valueOf(e.getMessage())));
                }
            }
            progress.accept(++done);
        }
        return new CodeReport(found, ignored, metrics, unread, sources.size());
    }

    private void one(Source source, List<CodeReport.Finding> found, List<CodeReport.Finding> ignored,
            List<CodeReport.Metric> metrics, List<CodeReport.Unread> unread) {
        String text = source.text().replace("\r\n", "\n").replace('\r', '\n');
        String masked = SqlLinter.maskCommands(text);
        int[] starts = lineStarts(text);
        CodeLanguage.Parsed parsed = language.parse(masked);
        parsed.failures().forEach(f -> unread.add(new CodeReport.Unread(source.name(), f.name(),
                line(starts, f.offset()), f.reason())));
        if (parsed.units().isEmpty() && parsed.failures().isEmpty()
                && parsed(masked).stream().anyMatch(t -> t.text().equalsIgnoreCase("WRAPPED"))) {
            unread.add(new CodeReport.Unread(source.name(), "", 1, "unsupported"));
        }
        List<Raw> raw = new ArrayList<>();
        for (CodeUnit u : parsed.units()) {
            metrics.add(new CodeReport.Metric(source.name(), u.name(), u.kind(), line(starts, u.start()),
                    u.metrics().lines(), u.metrics().complexity(), u.metrics().depth()));
            for (CodeRule rule : language.rules()) {
                if (rules.enabled(rule.id())) {
                    rule.check(u, rules.limits()).forEach(h -> raw.add(new Raw(h.offset(), rule.id(),
                            rule.severity(), h.detail())));
                }
            }
            sqlRules(masked, u, raw);
        }
        for (UserRule rule : rules.userRules()) {
            if (rules.enabled(rule.id())) {
                rule.find(masked, flavor).forEach(at -> raw.add(new Raw(at, rule.id(), rule.severity(),
                        rule.message())));
            }
        }
        List<Ignore> ignores = ignores(masked, starts);
        for (Ignore i : ignores) {
            if (i.reason().isEmpty() && rules.enabled(NO_REASON)) {
                raw.add(new Raw(starts[i.line() - 1], NO_REASON, Severity.WARNING, String.join(", ", i.rules())));
            }
        }
        raw.sort(Comparator.comparingInt(Raw::offset).thenComparing(Raw::rule));
        for (Raw r : raw) {
            int line = line(starts, r.offset());
            int end = line < starts.length ? starts[line] : text.length();
            String code = text.substring(starts[line - 1], end).strip();
            String unit = parsed.units().stream()
                    .filter(u -> u.start() <= r.offset() && r.offset() < u.end())
                    .min(Comparator.comparingInt(u -> u.end() - u.start())).map(CodeUnit::name).orElse("");
            String normalized = String.join(" ", parsed(code).stream().map(t -> t.type() == TokenType.STRING
                    ? t.text() : t.text().toLowerCase(Locale.ROOT)).toList());
            String reason = r.rule().equals(NO_REASON) ? "" : ignores.stream()
                    .filter(i -> !i.reason().isEmpty() && (i.line() == line || i.next() == line)
                            && i.rules().contains(r.rule().toLowerCase(Locale.ROOT)))
                    .map(Ignore::reason).findFirst().orElse("");
            CodeReport.Finding f = new CodeReport.Finding(source.name(), unit, line, r.rule(), r.severity(), code,
                    r.detail(), reason, String.join("\t", source.name(), unit, r.rule(), normalized));
            (reason.isEmpty() ? found : ignored).add(f);
        }
    }

    private record Raw(int offset, String rule, Severity severity, String detail) {}

    /** I token significativi. */
    private List<Token> parsed(String text) {
        return new SqlLexer(flavor).tokenize(text).stream().filter(Token::significant).toList();
    }

    /** Le regole del linter, tranne il confronto con NULL che il linguaggio controlla già. */
    private void sqlRules(String text, CodeUnit unit, List<Raw> out) {
        Set<SqlLinter.Rule> on = EnumSet.noneOf(SqlLinter.Rule.class);
        Arrays.stream(SqlLinter.Rule.values())
                .filter(r -> r != SqlLinter.Rule.EQUALS_NULL && rules.enabled("sql." + r.id()))
                .forEach(on::add);
        SqlLinter linter = new SqlLinter(on, null);
        for (CodeUnit.Range range : unit.sql()) {
            linter.lint(text.substring(range.start(), range.end()), flavor).forEach(d -> out.add(new Raw(
                    range.start() + d.start(), "sql." + d.rule(),
                    d.severity() == deer.client.sqltools.check.Diagnostic.Severity.INFO ? Severity.INFO
                            : Severity.WARNING, String.join(", ", d.args()))));
        }
    }

    private List<Ignore> ignores(String text, int[] starts) {
        List<Ignore> out = new ArrayList<>();
        List<Token> all = new SqlLexer(flavor).tokenize(text);
        for (int i = 0; i < all.size(); i++) {
            Token t = all.get(i);
            if (t.type() != TokenType.COMMENT) {
                continue;
            }
            Matcher m = IGNORE.matcher(t.text().strip());
            if (!m.find()) {
                continue;
            }
            int next = all.subList(i + 1, all.size()).stream().filter(Token::significant).findFirst()
                    .map(n -> line(starts, n.start())).orElse(-1);
            Set<String> ids = new HashSet<>();
            Stream.of(m.group(1).split(",")).forEach(id -> ids.add(id.strip().toLowerCase(Locale.ROOT)));
            out.add(new Ignore(line(starts, t.start()), next, ids, m.group(2)));
        }
        return out;
    }

    private static int[] lineStarts(String text) {
        List<Integer> out = new ArrayList<>(List.of(0));
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                out.add(i + 1);
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /** La riga, da 1. */
    private static int line(int[] starts, int offset) {
        int i = Arrays.binarySearch(starts, offset);
        return i >= 0 ? i + 1 : -i - 1;
    }
}
