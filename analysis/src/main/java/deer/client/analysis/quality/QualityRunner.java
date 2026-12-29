package deer.client.analysis.quality;

import deer.client.analysis.dashboard.ReadOnlySql;
import deer.client.db.DatabasePlugin;
import deer.client.db.ExactValues;
import deer.client.engine.TextRows;
import deer.client.sql.SqlFlavor;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeFormatterBuilder;
import java.time.format.DateTimeParseException;
import java.time.format.ResolverStyle;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletionException;
import java.util.function.UnaryOperator;
import java.util.regex.Pattern;

/**
 * Esegue un insieme di regole su una connessione, una regola alla volta.
 * Ogni query, anche quelle generate, passa da {@link ReadOnlySql}: una regola
 * che non è una lettura singola non parte e risulta in errore. Una regola
 * che fallisce non ferma le altre.
 */
public final class QualityRunner {
    /** Valori diversi letti al più per una regola con espressione regolare. */
    public static final int REGEX_LIMIT = 100_000;
    /** Date diverse lette al più per la freschezza di una colonna di testo. */
    public static final int DATES_LIMIT = 100_000;
    /** Righe contate al più per una query personalizzata. */
    public static final int CUSTOM_LIMIT = 1_000;

    private static final long EPOCH_MILLIS_THRESHOLD = 100_000_000_000L;

    /** Chi esegue una lettura sulla connessione e dà le righe come testo. */
    @FunctionalInterface
    public interface Reader {
        TextRows query(String sql, int maxRows) throws Exception;
    }

    /** Ciò che un controllo ha da dire, come dato: le parole le dà {@link Texts}. */
    public enum Note {
        NO_VIOLATIONS,
        /** Con il numero dei valori nulli. */
        NULL_VALUES,
        /** Con il numero dei valori ripetuti. */
        REPEATED_VALUES,
        /** Con il numero dei valori fuori intervallo. */
        OUT_OF_RANGE,
        /** Con il numero delle chiavi orfane. */
        ORPHAN_KEYS,
        FORMAT_OK,
        /** Con il numero dei valori diversi fuori formato. */
        FORMAT_BAD,
        /** Con il numero dei valori controllati, quando non sono tutti. */
        ONLY_FIRST_VALUES,
        NO_DATE,
        /** Il valore più recente non si legge come data. Senza il valore: l'esito finisce nella storia. */
        NOT_A_DATE,
        /** Con le ore della riga più recente, e i minuti che avanzano. */
        FRESH,
        /** Con le ore della riga più recente, i minuti che avanzano e le ore ammesse. */
        STALE,
        NO_ROWS,
        /** Con il numero delle righe. */
        ROWS,
        /** Con il numero delle righe contate, quando ce ne sono altre. */
        AT_LEAST_ROWS,
        NO_COUNT,
        /** Con il motivo del rifiuto. */
        REJECTED,
        INTERRUPTED,
        /** Con il messaggio dell'errore. */
        FAILED
    }

    /**
     * Le parole dell'esito. Le dà chi usa il {@code QualityRunner}: questo modulo non traduce.
     * Finiscono nella storia così come sono.
     */
    public interface Texts {
        /** Il nome di una regola: quello dato, o la sua descrizione. */
        String rule(QualityRule rule);

        /** Il nome dell'esito di una connessione che manca o non si apre. */
        String connection();

        /** La frase di {@code note}, con i suoi valori. */
        String note(Note note, String... args);

        /** Il motivo per cui una query non è una lettura. */
        String refusal(ReadOnlySql.Problem problem);

        /** Che cosa dire di un errore di un controllo: di base il suo messaggio. */
        default String error(Throwable error) {
            Throwable t = error;
            while (t.getCause() != null && (t.getMessage() == null || t instanceof CompletionException)) {
                t = t.getCause();
            }
            return t.getMessage() == null ? t.getClass().getSimpleName() : t.getMessage();
        }
    }

    /** Stretti: il 29 febbraio di un anno non bisestile non è il 28, è un errore. */
    private static final DateTimeFormatter LOCAL = new DateTimeFormatterBuilder()
            .append(DateTimeFormatter.ISO_LOCAL_DATE).optionalStart().appendLiteral(' ').optionalEnd()
            .optionalStart().appendLiteral('T').optionalEnd().append(DateTimeFormatter.ISO_LOCAL_TIME).toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);
    private static final DateTimeFormatter OFFSET = new DateTimeFormatterBuilder().append(LOCAL)
            .optionalStart().appendLiteral(' ').optionalEnd().appendOffset("+HH:mm:ss", "Z").toFormatter()
            .withResolverStyle(ResolverStyle.STRICT);

    private final Reader reader;
    private final UnaryOperator<String> quote;
    private final UnaryOperator<String> distinctText;
    private final SqlFlavor flavor;
    private final Clock clock;
    private final Texts texts;

    /**
     * @param reader le letture sulla connessione controllata
     * @param quote il quoting degli identificatori del motore
     * @param flavor il dialetto, per riconoscere le letture
     * @param clock l'ora, anche per la freschezza
     * @param texts le parole dell'esito
     */
    public QualityRunner(Reader reader, UnaryOperator<String> quote, SqlFlavor flavor, Clock clock, Texts texts) {
        this(reader, quote, UnaryOperator.identity(), flavor, clock, texts);
    }

    /** Usa le espressioni del plugin per confrontare i valori letti con una regola. */
    public QualityRunner(Reader reader, DatabasePlugin plugin, Clock clock, Texts texts) {
        this(reader, plugin::quoteIdentifier, plugin::distinctTextExpression, plugin.flavor(), clock, texts);
    }

    private QualityRunner(Reader reader, UnaryOperator<String> quote, UnaryOperator<String> distinctText,
            SqlFlavor flavor, Clock clock, Texts texts) {
        this.reader = reader;
        this.quote = quote;
        this.distinctText = distinctText;
        this.flavor = flavor;
        this.clock = clock;
        this.texts = texts;
    }

    /** Esegue le regole attive dell'insieme. */
    public QualityRun run(QualityRuleSet set, String trigger) {
        long started = clock.millis();
        List<QualityRun.Result> results = new ArrayList<>();
        for (QualityRule rule : set.rules()) {
            if (!rule.disabled()) {
                results.add(check(rule));
            }
        }
        return new QualityRun(UUID.randomUUID().toString(), set.name(), set.connectionId(), trigger, started,
                Math.max(started, clock.millis()), results);
    }

    /** Un'esecuzione che non è partita: la connessione manca o non si apre. */
    public static QualityRun failed(QualityRuleSet set, String trigger, Clock clock, Texts texts, String error) {
        long now = clock.millis();
        return new QualityRun(UUID.randomUUID().toString(), set.name(), set.connectionId(), trigger, now, now,
                List.of(new QualityRun.Result("", texts.connection(), QualityRun.Status.ERROR, 0, error, 0)));
    }

    /** Controlla una regola. */
    public QualityRun.Result check(QualityRule rule) {
        long start = System.nanoTime();
        QualityRun.Status status;
        long violations = 0;
        String message;
        try {
            Outcome o = evaluate(rule);
            violations = o.violations();
            status = o.violations() == 0 ? QualityRun.Status.OK : QualityRun.Status.VIOLATED;
            message = o.message();
        } catch (ReadOnlySql.RefusedException e) {
            status = QualityRun.Status.ERROR;
            message = texts.note(Note.REJECTED, texts.refusal(e.problem()));
        } catch (IllegalArgumentException e) {
            status = QualityRun.Status.ERROR;
            message = texts.note(Note.REJECTED, texts.error(e));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            status = QualityRun.Status.ERROR;
            message = texts.note(Note.INTERRUPTED);
        } catch (Exception e) {
            status = QualityRun.Status.ERROR;
            message = texts.note(Note.FAILED, texts.error(e));
        }
        return new QualityRun.Result(rule.id(), texts.rule(rule), status, violations, message,
                (System.nanoTime() - start) / 1_000_000, rule.definition());
    }

    private record Outcome(long violations, String message) {}

    private Outcome evaluate(QualityRule rule) throws Exception {
        String sql = ReadOnlySql.require(QualitySql.of(rule, quote, distinctText), flavor);
        return switch (rule.kind()) {
            case NOT_NULL -> counted(sql, Note.NULL_VALUES);
            case UNIQUE -> counted(sql, Note.REPEATED_VALUES);
            case RANGE -> counted(sql, Note.OUT_OF_RANGE);
            case FOREIGN_KEY -> counted(sql, Note.ORPHAN_KEYS);
            case REGEX -> {
                Pattern p = Pattern.compile(rule.pattern());
                TextRows rows = reader.query(sql, REGEX_LIMIT);
                long bad = rows.rows().stream().map(r -> r.getFirst()).filter(v -> v != null && !p.matcher(v)
                        .matches()).count();
                String cut = rows.rows().size() >= REGEX_LIMIT
                        ? " " + texts.note(Note.ONLY_FIRST_VALUES, String.valueOf(REGEX_LIMIT)) : "";
                yield new Outcome(bad, (bad == 0 ? texts.note(Note.FORMAT_OK)
                        : texts.note(Note.FORMAT_BAD, String.valueOf(bad))) + cut);
            }
            case FRESHNESS -> {
                TextRows rows = reader.query(sql, 1);
                String value = rows.rows().isEmpty() ? null : rows.rows().getFirst().getFirst();
                if (value == null || value.isBlank()) {
                    yield new Outcome(1, texts.note(Note.NO_DATE));
                }
                int type = rows.types().isEmpty() ? Types.OTHER : rows.types().getFirst();
                Instant latest = switch (type) {
                    case Types.DATE, Types.TIMESTAMP, Types.TIMESTAMP_WITH_TIMEZONE -> requireInstant(value);
                    case Types.TINYINT, Types.SMALLINT, Types.INTEGER, Types.BIGINT, Types.DECIMAL, Types.NUMERIC,
                            Types.REAL, Types.FLOAT, Types.DOUBLE -> latestEpoch(rule).orElse(null);
                    default -> latest(rule, requireInstant(value));
                };
                if (latest == null) {
                    yield new Outcome(1, texts.note(Note.NO_DATE));
                }
                Duration age = Duration.between(latest, clock.instant());
                boolean stale = age.compareTo(Duration.ofHours(rule.maxAgeHours())) > 0;
                // Per eccesso se è vecchia: un minuto cominciato basta a passare il limite, e il testo lo deve dire.
                long minutes = Math.max(0, stale ? age.plusMinutes(1).minusNanos(1).toMinutes() : age.toMinutes());
                String hours = String.valueOf(minutes / 60);
                String rest = String.valueOf(minutes % 60);
                yield stale ? new Outcome(1, texts.note(Note.STALE, hours, rest, String.valueOf(rule.maxAgeHours())))
                        : new Outcome(0, texts.note(Note.FRESH, hours, rest));
            }
            case CUSTOM_SQL -> {
                int n = reader.query(sql, CUSTOM_LIMIT).rows().size();
                yield new Outcome(n, n == 0 ? texts.note(Note.NO_ROWS)
                        : texts.note(n >= CUSTOM_LIMIT ? Note.AT_LEAST_ROWS : Note.ROWS, String.valueOf(n)));
            }
        };
    }

    private Instant requireInstant(String value) {
        return instant(value, clock.getZone()).orElseThrow(() -> new IllegalStateException(texts.note(Note.NOT_A_DATE)));
    }

    /** I massimi si possono confrontare solo dopo la conversione in istanti. */
    private Optional<Instant> latestEpoch(QualityRule rule) throws Exception {
        String sql = ReadOnlySql.require(QualitySql.epochMaxima(rule, quote, EPOCH_MILLIS_THRESHOLD), flavor);
        return reader.query(sql, 1).rows().stream().flatMap(List::stream).filter(Objects::nonNull)
                .map(this::requireInstant).max(Comparator.naturalOrder());
    }

    /**
     * L'istante più recente fra i testi della colonna, letti dal più grande fino a {@link #DATES_LIMIT}. Quelli
     * che non sono date si saltano: possono solo far sembrare i dati più vecchi.
     */
    private Instant latest(QualityRule rule, Instant max) throws Exception {
        String sql = ReadOnlySql.require(QualitySql.dates(rule, quote), flavor);
        return reader.query(sql, DATES_LIMIT).rows().stream().map(List::getFirst).filter(v -> v != null && !v.isBlank())
                .flatMap(v -> instant(v, clock.getZone()).stream()).reduce(max, (a, b) -> a.isAfter(b) ? a : b);
    }

    private Outcome counted(String sql, Note what) throws Exception {
        TextRows rows = reader.query(sql, 1);
        String value = rows.rows().isEmpty() ? null : rows.rows().getFirst().getFirst();
        if (value == null) {
            throw new IllegalStateException(texts.note(Note.NO_COUNT));
        }
        long n = new java.math.BigDecimal(value.strip()).longValue();
        return new Outcome(n, n == 0 ? texts.note(Note.NO_VIOLATIONS) : texts.note(what, String.valueOf(n)));
    }

    /**
     * Legge come istante il testo di una data dato da un driver: ISO con o
     * senza fuso, data e ora separate da uno spazio, sola data, o un numero
     * (secondi dal 1970, o millisecondi da cento miliardi in valore assoluto). Senza
     * fuso vale quello dato.
     */
    static Optional<Instant> instant(String text, ZoneId zone) {
        String t = ExactValues.upToNanos(text.strip());
        try {
            double n = Double.parseDouble(t);
            double milliseconds = Math.abs(n) >= EPOCH_MILLIS_THRESHOLD ? n : n * 1000;
            return Optional.of(Instant.ofEpochMilli((long) milliseconds));
        } catch (NumberFormatException e) {
            // non è un numero: si prova come data
        }
        try {
            return Optional.of(OffsetDateTime.parse(t, OFFSET).toInstant());
        } catch (DateTimeParseException e) {
            // senza fuso
        }
        try {
            return Optional.of(LocalDateTime.parse(t, LOCAL).atZone(zone).toInstant());
        } catch (DateTimeParseException e) {
            // senza ora
        }
        try {
            return Optional.of(LocalDate.parse(t).atStartOfDay(zone).toInstant());
        } catch (DateTimeParseException e) {
            return Optional.empty();
        }
    }
}
