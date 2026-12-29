package deer.client.analysis.schedule;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.format.DateTimeParseException;
import java.time.temporal.ChronoUnit;
import java.util.EnumSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.stream.Collectors;

/**
 * Quando parte un'attività pianificata: ogni giorno a un'ora, in alcuni
 * giorni della settimana a un'ora, ogni N minuti o con un'espressione cron.
 * Si salva in JSON così com'è.
 *
 * @param kind il tipo
 * @param time l'ora {@code HH:mm} per giornaliera e settimanale, vuota per gli altri
 * @param days i giorni della settimanale, vuoti per gli altri
 * @param minutes l'intervallo in minuti di «ogni N minuti», 0 per gli altri
 * @param cron l'espressione di cinque campi, vuota per gli altri
 */
public record Schedule(Kind kind, String time, List<DayOfWeek> days, int minutes, String cron) {
    /** Quanti cambi dell'ora futuri si guardano: due anni, dove ce ne sono due l'anno. */
    private static final int ZONE_CHANGES = 4;

    /** Il tipo di pianificazione. */
    public enum Kind {
        /** Ogni giorno all'ora data. */
        DAILY,
        /** Nei giorni della settimana dati, all'ora data. */
        WEEKLY,
        /** Ogni N minuti, allineati ai multipli di N dall'inizio del 1970. */
        EVERY_MINUTES,
        /** Con un'espressione cron. */
        CRON
    }

    /** Controlla i campi del tipo scelto. */
    public Schedule {
        Objects.requireNonNull(kind, "kind");
        time = time == null ? "" : time.strip();
        days = days == null || days.isEmpty() ? List.of() : List.copyOf(EnumSet.copyOf(days));
        cron = cron == null ? "" : cron.strip();
        switch (kind) {
            case DAILY -> parseTime(time);
            case WEEKLY -> {
                parseTime(time);
                if (days.isEmpty()) {
                    throw ScheduleProblem.NO_WEEKDAY.refuse();
                }
            }
            case EVERY_MINUTES -> {
                if (minutes < 1 || minutes > 7 * 24 * 60) {
                    throw ScheduleProblem.MINUTES_OUT_OF_RANGE.refuse(minutes);
                }
            }
            case CRON -> CronExpression.parse(cron);
        }
    }

    /** Ogni giorno all'ora data. */
    public static Schedule daily(LocalTime time) {
        return new Schedule(Kind.DAILY, format(time), List.of(), 0, "");
    }

    /** Nei giorni dati all'ora data. */
    public static Schedule weekly(List<DayOfWeek> days, LocalTime time) {
        return new Schedule(Kind.WEEKLY, format(time), days, 0, "");
    }

    /** Ogni N minuti. */
    public static Schedule everyMinutes(int minutes) {
        return new Schedule(Kind.EVERY_MINUTES, "", List.of(), minutes, "");
    }

    /** Con un'espressione cron. */
    public static Schedule cron(String expression) {
        return new Schedule(Kind.CRON, "", List.of(), 0, expression);
    }

    private static String format(LocalTime t) {
        return String.format(Locale.ROOT, "%02d:%02d", t.getHour(), t.getMinute());
    }

    private static LocalTime parseTime(String text) {
        try {
            return LocalTime.parse(text.length() == 4 ? "0" + text : text);
        } catch (DateTimeParseException e) {
            throw ScheduleProblem.BAD_TIME.refuse(text);
        }
    }

    /** L'ora di giornaliera e settimanale. */
    public LocalTime localTime() {
        return parseTime(time);
    }

    /**
     * L'espressione cron equivalente, quando esiste. «Ogni N minuti» conta
     * dall'epoca, in UTC, mentre cron conta dalla mezzanotte locale: si traduce
     * solo se nel fuso di chi esegue cron le due scadenze coincidono.
     *
     * @param zone il fuso in cui cron legge l'espressione
     */
    public java.util.Optional<String> asCron(java.time.ZoneId zone) {
        return switch (kind) {
            case DAILY -> java.util.Optional.of(localTime().getMinute() + " " + localTime().getHour() + " * * *");
            case WEEKLY -> java.util.Optional.of(localTime().getMinute() + " " + localTime().getHour() + " * * "
                    + days.stream().map(d -> String.valueOf(d.getValue() % 7)).collect(Collectors.joining(",")));
            case EVERY_MINUTES -> !alignedToMidnight(zone) ? java.util.Optional.empty()
                    : minutes < 60 && 60 % minutes == 0 ? java.util.Optional.of("*/" + minutes + " * * * *")
                    : minutes % 60 == 0 && minutes <= 24 * 60 && (24 * 60) % minutes == 0
                            ? java.util.Optional.of("0 " + (minutes == 24 * 60 ? "0" : "*/" + minutes / 60) + " * * *")
                            : java.util.Optional.empty();
            case CRON -> java.util.Optional.of(cron);
        };
    }

    /** Vero se la mezzanotte locale è una scadenza dell'intervallo, adesso e dopo i prossimi cambi dell'ora. */
    private boolean alignedToMidnight(java.time.ZoneId zone) {
        java.time.zone.ZoneRules rules = zone.getRules();
        java.time.Instant now = java.time.Instant.now();
        if (rules.getOffset(now).getTotalSeconds() % (minutes * 60L) != 0) {
            return false;
        }
        java.time.zone.ZoneOffsetTransition change = rules.nextTransition(now);
        for (int i = 0; i < ZONE_CHANGES && change != null; i++) {
            if (change.getOffsetAfter().getTotalSeconds() % (minutes * 60L) != 0) {
                return false;
            }
            change = rules.nextTransition(change.getInstant());
        }
        return true;
    }

    /**
     * La prossima esecuzione strettamente dopo {@code after}, nel fuso di {@code after}.
     *
     * @return l'istante, o {@code null} se non ce n'è (un cron impossibile)
     */
    public ZonedDateTime next(ZonedDateTime after) {
        return switch (kind) {
            case DAILY -> {
                ZonedDateTime t = on(after.toLocalDate(), after.getZone());
                yield t.isAfter(after) ? t : on(after.toLocalDate().plusDays(1), after.getZone());
            }
            case WEEKLY -> {
                for (int i = 0; i <= 7; i++) {
                    ZonedDateTime t = on(after.toLocalDate().plusDays(i), after.getZone());
                    if (days.contains(t.getDayOfWeek()) && t.isAfter(after)) {
                        yield t;
                    }
                }
                yield null;
            }
            case EVERY_MINUTES -> {
                long epochMinutes = Math.floorDiv(after.toEpochSecond(), 60);
                long next = Math.floorDiv(epochMinutes, minutes) * minutes + minutes;
                yield ZonedDateTime.ofInstant(java.time.Instant.ofEpochSecond(next * 60), after.getZone());
            }
            case CRON -> CronExpression.parse(cron).next(after);
        };
    }

    /** L'ora di giornaliera e settimanale in quel giorno: se il cambio dell'ora la ripete, la prima. */
    private ZonedDateTime on(LocalDate day, ZoneId zone) {
        return ZonedDateTime.of(day, localTime().truncatedTo(ChronoUnit.MINUTES), zone);
    }
}
