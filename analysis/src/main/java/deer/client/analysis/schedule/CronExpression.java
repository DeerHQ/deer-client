package deer.client.analysis.schedule;

import java.time.DayOfWeek;
import java.time.LocalDateTime;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.zone.ZoneOffsetTransition;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;

/**
 * Un'espressione cron di cinque campi: minuto, ora, giorno del mese, mese e
 * giorno della settimana, come in crontab. Ogni campo accetta {@code *},
 * valori, intervalli {@code a-b}, passi {@code *}{@code /n} e {@code a-b/n},
 * liste separate da virgole e i nomi inglesi di mesi e giorni ({@code JAN},
 * {@code MON}). La domenica è 0 o 7. Valgono anche {@code @hourly},
 * {@code @daily}, {@code @weekly}, {@code @monthly} e {@code @yearly}. Come
 * in crontab, se giorno del mese e giorno della settimana sono entrambi
 * ristretti basta che uno dei due corrisponda.
 */
public final class CronExpression {
    private static final Map<String, String> MACROS = Map.of("@hourly", "0 * * * *", "@daily", "0 0 * * *",
            "@midnight", "0 0 * * *", "@weekly", "0 0 * * 0", "@monthly", "0 0 1 * *", "@yearly", "0 0 1 1 *",
            "@annually", "0 0 1 1 *");
    private static final List<String> MONTHS = List.of("JAN", "FEB", "MAR", "APR", "MAY", "JUN", "JUL", "AUG", "SEP",
            "OCT", "NOV", "DEC");
    private static final List<String> DAYS = List.of("SUN", "MON", "TUE", "WED", "THU", "FRI", "SAT");
    /** Quanto avanti si cerca la prossima esecuzione, in anni: oltre, l'espressione non scatta mai. */
    private static final int HORIZON_YEARS = 5;

    private final String text;
    private final BitSet minutes;
    private final BitSet hours;
    private final BitSet daysOfMonth;
    private final BitSet months;
    private final BitSet daysOfWeek;
    private final boolean eitherDay;

    private CronExpression(String text, BitSet minutes, BitSet hours, BitSet daysOfMonth, BitSet months,
            BitSet daysOfWeek, boolean eitherDay) {
        this.text = text;
        this.minutes = minutes;
        this.hours = hours;
        this.daysOfMonth = daysOfMonth;
        this.months = months;
        this.daysOfWeek = daysOfWeek;
        this.eitherDay = eitherDay;
    }

    /**
     * Legge un'espressione.
     *
     * @throws IllegalArgumentException con un messaggio da mostrare se l'espressione non è valida
     */
    public static CronExpression parse(String expression) {
        Objects.requireNonNull(expression, "expression");
        String text = expression.strip().replaceAll("\\s+", " ");
        if (text.isEmpty()) {
            throw ScheduleProblem.CRON_EMPTY.refuse();
        }
        String expanded = text.startsWith("@") ? MACROS.get(text.toLowerCase(Locale.ROOT)) : text;
        if (expanded == null) {
            throw ScheduleProblem.CRON_UNKNOWN_MACRO.refuse(text);
        }
        String[] f = expanded.split(" ");
        if (f.length != 5) {
            throw ScheduleProblem.CRON_FIELD_COUNT.refuse(f.length, text);
        }
        BitSet dow = field(f[4], 0, 7, DAYS, CronField.DAY_OF_WEEK);
        if (dow.get(7)) {
            dow.set(0);
            dow.clear(7);
        }
        return new CronExpression(text, field(f[0], 0, 59, null, CronField.MINUTE),
                field(f[1], 0, 23, null, CronField.HOUR), field(f[2], 1, 31, null, CronField.DAY_OF_MONTH),
                field(f[3], 1, 12, MONTHS, CronField.MONTH), dow,
                !f[2].startsWith("*") && !f[4].startsWith("*"));
    }

    /** Vero se il testo è un'espressione valida. */
    public static boolean isValid(String expression) {
        try {
            parse(expression);
            return true;
        } catch (IllegalArgumentException e) {
            return false;
        }
    }

    private static BitSet field(String text, int min, int max, List<String> names, CronField what) {
        BitSet out = new BitSet(max + 1);
        for (String item : text.split(",", -1)) {
            if (item.isEmpty()) {
                throw ScheduleProblem.CRON_EMPTY_ITEM.refuse(what, text);
            }
            int step = 1;
            String range = item;
            int slash = item.indexOf('/');
            if (slash >= 0) {
                range = item.substring(0, slash);
                step = number(item.substring(slash + 1), 1, max, null, what);
            }
            int from;
            int to;
            if (range.equals("*")) {
                from = min;
                to = max;
            } else {
                int dash = range.indexOf('-');
                if (dash > 0) {
                    from = number(range.substring(0, dash), min, max, names, what);
                    to = number(range.substring(dash + 1), min, max, names, what);
                    if (to < from) {
                        throw ScheduleProblem.CRON_REVERSED_RANGE.refuse(what, item);
                    }
                } else {
                    from = number(range, min, max, names, what);
                    to = slash >= 0 ? max : from;
                }
            }
            for (int v = from; v <= to; v += step) {
                out.set(v);
            }
        }
        return out;
    }

    private static int number(String text, int min, int max, List<String> names, CronField what) {
        String t = text.strip().toUpperCase(Locale.ROOT);
        if (names != null) {
            int i = names.indexOf(t);
            if (i >= 0) {
                return names.size() == 12 ? i + 1 : i;
            }
        }
        int v;
        try {
            v = Integer.parseInt(t);
        } catch (NumberFormatException e) {
            throw ScheduleProblem.CRON_BAD_VALUE.refuse(what, text);
        }
        if (v < min || v > max) {
            throw ScheduleProblem.CRON_OUT_OF_RANGE.refuse(what, min, max, v);
        }
        return v;
    }

    /**
     * Il primo istante, a minuto intero, strettamente dopo {@code after} in
     * cui l'espressione scatta, nel fuso di {@code after}.
     *
     * @return l'istante, o {@code null} se non scatta nei prossimi cinque anni (per esempio il 31 febbraio)
     */
    public ZonedDateTime next(ZonedDateTime after) {
        LocalDateTime start = nextMinute(after.toLocalDateTime());
        LocalDateTime limit = start.plusYears(HORIZON_YEARS);
        LocalDateTime t = start;
        var instant = after.toInstant();
        ZoneOffsetTransition previous = after.getZone().getRules().previousTransition(instant.plusNanos(1));
        if (previous != null && previous.isGap()
                && instant.isBefore(previous.getInstant().plus(previous.getDuration()))) {
            // Nel tratto subito dopo il salto possono essere ancora future le scadenze spostate dall'ora saltata.
            t = nextMinute(after.toLocalDateTime().minus(previous.getDuration()));
        }
        ZonedDateTime next = null;
        while (t.isBefore(limit) && (next == null || t.isBefore(next.toLocalDateTime()))) {
            if (!months.get(t.getMonthValue())) {
                t = t.withDayOfMonth(1).truncatedTo(ChronoUnit.DAYS).plusMonths(1);
                continue;
            }
            if (!dayMatches(t)) {
                t = t.truncatedTo(ChronoUnit.DAYS).plusDays(1);
                continue;
            }
            if (!hours.get(t.getHour())) {
                t = t.truncatedTo(ChronoUnit.HOURS).plusHours(1);
                continue;
            }
            if (!minutes.get(t.getMinute())) {
                t = t.plusMinutes(1);
                continue;
            }
            // Senza scostamento preferito vale la prima delle due occorrenze: la seconda non è un'altra scadenza,
            // nemmeno se si conta da dentro l'ora ripetuta.
            ZonedDateTime z = ZonedDateTime.of(t, after.getZone());
            if (z.isAfter(after) && (next == null || z.isBefore(next))) {
                // Dopo un salto l'istante spostato può venire dopo un'altra scadenza dell'ora locale.
                next = z;
            }
            t = t.plusMinutes(1);
        }
        return next;
    }

    private static LocalDateTime nextMinute(LocalDateTime time) {
        return time.truncatedTo(ChronoUnit.MINUTES).plusMinutes(1);
    }

    private boolean dayMatches(LocalDateTime t) {
        boolean dom = daysOfMonth.get(t.getDayOfMonth());
        boolean dow = daysOfWeek.get(t.getDayOfWeek().getValue() % 7);
        if (eitherDay) {
            return dom || dow;
        }
        return dom && dow;
    }

    /** I minuti in cui scatta, in ordine. */
    public List<Integer> minutes() {
        return values(minutes);
    }

    /** Le ore in cui scatta, in ordine. */
    public List<Integer> hours() {
        return values(hours);
    }

    /** I giorni del mese (1-31), in ordine. */
    public List<Integer> daysOfMonth() {
        return values(daysOfMonth);
    }

    /** I mesi (1-12), in ordine. */
    public List<Integer> months() {
        return values(months);
    }

    /** I giorni della settimana, da lunedì a domenica. */
    public List<DayOfWeek> daysOfWeek() {
        List<DayOfWeek> out = new ArrayList<>();
        for (DayOfWeek d : DayOfWeek.values()) {
            if (daysOfWeek.get(d.getValue() % 7)) {
                out.add(d);
            }
        }
        return out;
    }

    /** I due campi sono in alternativa solo se nessuno dei due inizia con un asterisco. */
    public boolean daysAreAlternatives() {
        return eitherDay;
    }

    /** Il calendario deve riportare i giorni del mese anche per un passo dopo l'asterisco. */
    public boolean dayOfMonthRestricted() {
        return eitherDay || daysOfMonth.cardinality() < 31;
    }

    /** Il calendario deve riportare i giorni della settimana anche per un passo dopo l'asterisco. */
    public boolean dayOfWeekRestricted() {
        return eitherDay || daysOfWeek.cardinality() < 7;
    }

    private static List<Integer> values(BitSet set) {
        return set.stream().boxed().toList();
    }

    @Override
    public String toString() {
        return text;
    }
}
