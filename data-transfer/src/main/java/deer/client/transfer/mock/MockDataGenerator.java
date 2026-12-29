package deer.client.transfer.mock;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.ExplainedStateException;
import deer.client.core.Explanation;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.NoSuchElementException;
import java.util.Set;
import java.util.SplittableRandom;

/**
 * Genera le righe dei dati di prova di una tabella, una colonna per
 * generatore. Con lo stesso seme le righe sono sempre le stesse: ogni colonna
 * ha il suo generatore casuale, ricavato dal seme e dalla posizione della
 * colonna, così cambiare il generatore di una colonna non cambia le altre.
 *
 * <p>I valori sono {@link Long} (interi e sequenze), {@link BigDecimal}
 * (decimali), {@link LocalDate} e {@link LocalDateTime}, {@link Boolean} e
 * {@link String}; le chiavi esterne sono i valori letti dalla tabella puntata.
 * Le colonne {@link GeneratorKind#SKIP} non fanno parte delle righe.
 */
public final class MockDataGenerator implements Iterator<List<Object>> {
    private static final int MAX_UNIQUE_ATTEMPTS = 2_000;
    private static final int MIN_EMAIL_LENGTH = 2 + WordLists.MAIL_DOMAINS.stream()
            .mapToInt(String::length).max().orElseThrow();

    private final List<MockColumn> columns;
    private final List<SplittableRandom> randoms = new ArrayList<>();
    private final List<RegexGenerator> regexes = new ArrayList<>();
    private final List<Set<Object>> seen = new ArrayList<>();
    private final List<long[]> sequences = new ArrayList<>();
    private final Map<String, ParentKeys> parentByColumn = new HashMap<>();
    private final Map<ParentKeys, SplittableRandom> parentRandoms = new IdentityHashMap<>();
    private final Map<ParentKeys, List<UniqueForeignColumn>> uniqueParents = new IdentityHashMap<>();
    private final long total;
    private long produced;

    private record UniqueForeignColumn(int column, int position) {}

    /**
     * @param columns tutte le colonne della tabella, anche quelle saltate
     * @param parents le chiavi delle tabelle puntate dalle chiavi esterne
     * @param seed il seme
     * @param rows quante righe generare
     * @throws IllegalArgumentException se un generatore non è valido (intervallo, espressione, chiave esterna vuota)
     */
    public MockDataGenerator(List<MockColumn> columns, List<ParentKeys> parents, long seed, long rows) {
        this.columns = columns.stream().filter(c -> c.spec().kind() != GeneratorKind.SKIP).toList();
        this.total = rows;
        for (ParentKeys p : parents) {
            for (String c : p.columns()) {
                parentByColumn.put(c.toLowerCase(Locale.ROOT), p);
            }
            parentRandoms.put(p, new SplittableRandom(mix(seed, -1 - parents.indexOf(p))));
        }
        for (int i = 0; i < this.columns.size(); i++) {
            MockColumn c = this.columns.get(i);
            GeneratorSpec s = c.spec();
            randoms.add(new SplittableRandom(mix(seed, i)));
            regexes.add(s.kind() == GeneratorKind.REGEX ? new RegexGenerator(s.pattern()) : null);
            seen.add(s.unique() ? new HashSet<>() : null);
            sequences.add(new long[] {s.kind() == GeneratorKind.SEQUENCE ? parseLong(s.from(), 1) : 0});
            validate(c);
            if (s.kind() == GeneratorKind.FOREIGN_KEY && s.unique()) {
                ParentKeys parent = parentByColumn.get(c.name().toLowerCase(Locale.ROOT));
                int position = indexOfIgnoreCase(parent.columns(), c.name());
                if (s.nullPercent() == 0 && rows > parent.tuples().stream().map(t -> t.get(position))
                        .distinct().count()) {
                    throw notEnoughParentKeys(i);
                }
                uniqueParents.computeIfAbsent(parent, p -> new ArrayList<>()).add(new UniqueForeignColumn(i, position));
            }
        }
    }

    /** Le colonne scritte, nell'ordine dei valori di ogni riga. */
    public List<String> columnNames() {
        return columns.stream().map(MockColumn::name).toList();
    }

    /** Le colonne scritte. */
    public List<MockColumn> columns() {
        return columns;
    }

    /** Le righe generate finora. */
    public long produced() {
        return produced;
    }

    @Override
    public boolean hasNext() {
        return produced < total;
    }

    @Override
    public List<Object> next() {
        if (!hasNext()) {
            throw new NoSuchElementException();
        }
        Map<ParentKeys, List<Object>> tuples = new IdentityHashMap<>();
        boolean[] nullKeys = new boolean[columns.size()];
        uniqueParents.forEach((parent, keys) -> {
            List<UniqueForeignColumn> active = new ArrayList<>(keys.size());
            for (UniqueForeignColumn key : keys) {
                int i = key.column();
                nullKeys[i] = isNull(columns.get(i).spec(), randoms.get(i));
                if (!nullKeys[i]) {
                    active.add(key);
                }
            }
            if (!active.isEmpty()) {
                tuples.put(parent, uniqueTuple(parent, active));
            }
        });
        List<Object> row = new ArrayList<>(columns.size());
        for (int i = 0; i < columns.size(); i++) {
            row.add(nullKeys[i] ? null : value(i, tuples));
        }
        produced++;
        return row;
    }

    /** Le prossime {@code n} righe (meno, se finiscono). */
    public List<List<Object>> take(int n) {
        List<List<Object>> out = new ArrayList<>();
        while (out.size() < n && hasNext()) {
            out.add(next());
        }
        return out;
    }

    private Object value(int i, Map<ParentKeys, List<Object>> tuples) {
        MockColumn c = columns.get(i);
        GeneratorSpec s = c.spec();
        SplittableRandom r = randoms.get(i);
        if (s.kind() == GeneratorKind.FOREIGN_KEY) {
            ParentKeys p = parentByColumn.get(c.name().toLowerCase(Locale.ROOT));
            if (!s.unique() && isNull(s, r)) {
                return null;
            }
            List<Object> tuple = tuples.computeIfAbsent(p, k -> k.tuples().get(parentRandoms.get(k)
                    .nextInt(k.tuples().size())));
            return tuple.get(indexOfIgnoreCase(p.columns(), c.name()));
        }
        if (isNull(s, r)) {
            return null;
        }
        Set<Object> used = seen.get(i);
        for (int attempt = 0; attempt < MAX_UNIQUE_ATTEMPTS; attempt++) {
            Object v = generate(i, c, s, r);
            if (used == null || v == null || used.add(v)) {
                return v;
            }
        }
        throw new ExplainedStateException(Explanation.of(MockProblem.NOT_ENOUGH_UNIQUE, c.name(), produced));
    }

    /** Sceglie una sola tupla padre per riga, anche per una chiave esterna composta. */
    private List<Object> uniqueTuple(ParentKeys parent, List<UniqueForeignColumn> keys) {
        List<List<Object>> candidates = parent.tuples();
        int start = parentRandoms.get(parent).nextInt(candidates.size());
        for (int i = 0; i < candidates.size(); i++) {
            List<Object> tuple = candidates.get((start + i) % candidates.size());
            if (keys.stream().noneMatch(k -> seen.get(k.column()).contains(tuple.get(k.position())))) {
                keys.forEach(k -> seen.get(k.column()).add(tuple.get(k.position())));
                return tuple;
            }
        }
        throw notEnoughParentKeys(keys.getFirst().column());
    }

    private ExplainedStateException notEnoughParentKeys(int column) {
        return new ExplainedStateException(
                Explanation.of(MockProblem.NOT_ENOUGH_PARENT_KEYS, columns.get(column).name(), total));
    }

    private static boolean isNull(GeneratorSpec spec, SplittableRandom random) {
        return spec.nullPercent() > 0 && random.nextInt(100) < spec.nullPercent();
    }

    private Object generate(int i, MockColumn c, GeneratorSpec s, SplittableRandom r) {
        String lang = s.language();
        return switch (s.kind()) {
            case SKIP, NULL, FOREIGN_KEY -> null;
            case SEQUENCE -> {
                long[] seq = sequences.get(i);
                long v = seq[0];
                seq[0] += s.step() == 0 ? 1 : s.step();
                yield v;
            }
            case INTEGER -> {
                long lo = parseLong(s.from(), 0);
                long hi = parseLong(s.to(), 1000);
                yield lo + r.nextLong(hi - lo + 1);
            }
            case DECIMAL -> {
                BigDecimal lo = parseDecimal(s.from(), BigDecimal.ZERO);
                BigDecimal hi = parseDecimal(s.to(), BigDecimal.valueOf(1000));
                int scale = Math.clamp(s.step(), 0, 10);
                BigDecimal span = hi.subtract(lo);
                yield lo.add(span.multiply(BigDecimal.valueOf(r.nextDouble()))).setScale(scale, RoundingMode.HALF_UP)
                        .min(hi.setScale(scale, RoundingMode.FLOOR)).max(lo.setScale(scale, RoundingMode.CEILING));
            }
            case DATE -> {
                LocalDate lo = parseDate(s.from(), LocalDate.of(2020, 1, 1));
                LocalDate hi = parseDate(s.to(), LocalDate.of(2026, 12, 31));
                yield lo.plusDays(r.nextLong(hi.toEpochDay() - lo.toEpochDay() + 1));
            }
            case DATETIME -> {
                LocalDateTime lo = parseDateTime(s.from(), LocalDateTime.of(2020, 1, 1, 0, 0));
                LocalDateTime hi = parseDateTime(s.to(), LocalDateTime.of(2026, 12, 31, 23, 59, 59));
                long seconds = java.time.Duration.between(lo, hi).toSeconds();
                yield lo.plusSeconds(r.nextLong(seconds + 1));
            }
            case BOOLEAN -> r.nextBoolean();
            case LIST -> {
                List<String> values = list(s.values());
                yield values.get(r.nextInt(values.size()));
            }
            case REGEX -> regexes.get(i).generate(r);
            case FIRST_NAME -> pick(WordLists.first(lang), r);
            case LAST_NAME -> pick(WordLists.last(lang), r);
            case FULL_NAME -> pick(WordLists.first(lang), r) + " " + pick(WordLists.last(lang), r);
            case CITY -> pick(WordLists.cities(lang), r);
            case STREET -> WordLists.english(lang) ? (1 + r.nextInt(250)) + " " + pick(WordLists.streets(lang), r)
                    : pick(WordLists.streets(lang), r) + " " + (1 + r.nextInt(250));
            case EMAIL -> email(pick(WordLists.first(lang), r), pick(WordLists.last(lang), r), r, c.size());
            case PHONE -> phone(WordLists.english(lang), r, c.size());
        };
    }

    private static String email(String first, String last, SplittableRandom r, int size) {
        String local = (ascii(first) + "." + ascii(last)).toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9.]", "");
        String number = Integer.toString(r.nextInt(100));
        String domain = "@" + pick(WordLists.MAIL_DOMAINS, r);
        if (size > 0) {
            int available = size - domain.length();
            number = number.substring(0, Math.min(available, number.length()));
            local = local.substring(0, Math.min(available - number.length(), local.length()));
        }
        return local + number + domain;
    }

    private static String phone(boolean english, SplittableRandom r, int size) {
        // L'intervallo 07700 900000-900999 è riservato alle finzioni: nessun numero vero.
        String formatted = english
                ? "+44 7700 900" + String.format(Locale.ROOT, "%03d", r.nextInt(1000))
                : "+39 3" + r.nextInt(10) + r.nextInt(10) + " " + String.format(Locale.ROOT, "%07d",
                        r.nextInt(10_000_000));
        if (size <= 0 || formatted.length() <= size) {
            return formatted;
        }
        String compact = formatted.replace(" ", "");
        if (compact.length() <= size) {
            return compact;
        }
        String national = compact.substring(3);
        return english ? "0" + national : national;
    }

    private static String ascii(String s) {
        return java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "");
    }

    private static <T> T pick(List<T> list, SplittableRandom r) {
        return list.get(r.nextInt(list.size()));
    }

    /** Controlla i parametri prima di generare, così l'errore arriva subito e dice quale colonna. */
    private void validate(MockColumn c) {
        GeneratorSpec s = c.spec();
        try {
            switch (s.kind()) {
                case INTEGER -> {
                    if (parseLong(s.from(), 0) > parseLong(s.to(), 1000)) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REVERSED_RANGE));
                    }
                }
                case DECIMAL -> {
                    BigDecimal lo = parseDecimal(s.from(), BigDecimal.ZERO);
                    BigDecimal hi = parseDecimal(s.to(), BigDecimal.valueOf(1000));
                    if (lo.compareTo(hi) > 0) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REVERSED_RANGE));
                    }
                    int scale = Math.clamp(s.step(), 0, 10);
                    if (lo.setScale(scale, RoundingMode.CEILING).compareTo(hi.setScale(scale, RoundingMode.FLOOR)) > 0) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.EMPTY_DECIMAL_RANGE));
                    }
                }
                case DATE -> {
                    if (parseDate(s.from(), LocalDate.of(2020, 1, 1)).isAfter(parseDate(s.to(),
                            LocalDate.of(2026, 12, 31)))) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REVERSED_RANGE));
                    }
                }
                case DATETIME -> {
                    if (parseDateTime(s.from(), LocalDateTime.of(2020, 1, 1, 0, 0)).isAfter(parseDateTime(s.to(),
                            LocalDateTime.of(2026, 12, 31, 23, 59, 59)))) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.REVERSED_RANGE));
                    }
                }
                case LIST -> {
                    if (list(s.values()).isEmpty()) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.EMPTY_LIST));
                    }
                }
                case EMAIL -> requireLength(c.size(), MIN_EMAIL_LENGTH);
                case PHONE -> requireLength(c.size(), WordLists.english(s.language()) ? 11 : 10);
                case FOREIGN_KEY -> {
                    ParentKeys p = parentByColumn.get(c.name().toLowerCase(Locale.ROOT));
                    if (p == null || p.tuples().isEmpty()) {
                        throw new ExplainedArgumentException(Explanation.of(MockProblem.NO_PARENT_ROWS));
                    }
                }
                default -> { }
            }
        } catch (IllegalArgumentException | DateTimeParseException e) {
            throw new ExplainedArgumentException(Explanation.of(MockProblem.IN_COLUMN, c.name(),
                    Explanation.detail(e)), e);
        }
    }

    private static void requireLength(int size, int minimum) {
        if (size > 0 && size < minimum) {
            throw new ExplainedArgumentException(Explanation.of(MockProblem.COLUMN_TOO_SHORT, minimum, size));
        }
    }

    /** I valori di una lista separata da virgole, senza spazi ai lati e senza quelli vuoti. */
    public static List<String> list(String values) {
        List<String> out = new ArrayList<>();
        for (String v : values.split(",")) {
            if (!v.isBlank()) {
                out.add(v.strip());
            }
        }
        return out;
    }

    private static long parseLong(String s, long fallback) {
        if (s.isBlank()) {
            return fallback;
        }
        try {
            return Long.parseLong(s.strip());
        } catch (NumberFormatException e) {
            throw new ExplainedArgumentException(Explanation.of(MockProblem.NOT_INTEGER, s), e);
        }
    }

    private static BigDecimal parseDecimal(String s, BigDecimal fallback) {
        if (s.isBlank()) {
            return fallback;
        }
        try {
            return new BigDecimal(s.strip());
        } catch (NumberFormatException e) {
            throw new ExplainedArgumentException(Explanation.of(MockProblem.NOT_NUMBER, s), e);
        }
    }

    private static LocalDate parseDate(String s, LocalDate fallback) {
        return s.isBlank() ? fallback : LocalDate.parse(s.strip().substring(0, Math.min(10, s.strip().length())));
    }

    private static LocalDateTime parseDateTime(String s, LocalDateTime fallback) {
        if (s.isBlank()) {
            return fallback;
        }
        String t = s.strip().replace(' ', 'T');
        return t.length() <= 10 ? LocalDate.parse(t).atTime(LocalTime.MIDNIGHT) : LocalDateTime.parse(t);
    }

    private static int indexOfIgnoreCase(List<String> list, String name) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i).equalsIgnoreCase(name)) {
                return i;
            }
        }
        return -1;
    }

    /** Il seme di una colonna: un mescolamento di seme e posizione (SplitMix64). */
    private static long mix(long seed, long index) {
        long z = seed + 0x9E3779B97F4A7C15L * (index + 1);
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }
}
