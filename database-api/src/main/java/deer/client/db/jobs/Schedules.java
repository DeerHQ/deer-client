package deer.client.db.jobs;

import java.time.DayOfWeek;
import java.time.Duration;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.time.temporal.TemporalAdjusters;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/** Le partenze di una pianificazione a orario e le sovrapposizioni fra job. */
public final class Schedules {
    private Schedules() {}

    /** Un'esecuzione prevista di un job. */
    public record Planned(String job, ZonedDateTime start, Duration duration) {}

    /** Due job che girano insieme a partire da un momento. */
    public record Overlap(String first, String second, ZonedDateTime from) {}

    /**
     * Le prossime partenze dopo {@code after}, nel fuso del server. Un orario
     * che il cambio dell'ora salta parte spostato in avanti. Vuota per i tipi
     * senza orario e per {@link JobSchedule.Kind#CALENDAR}, che calcola il server.
     */
    public static List<ZonedDateTime> next(JobSchedule s, ZonedDateTime after, int count) {
        List<ZonedDateTime> out = new ArrayList<>();
        if (!s.enabled() || s.startDate() == null || s.kind() == JobSchedule.Kind.SERVICE_START
                || s.kind() == JobSchedule.Kind.IDLE || s.kind() == JobSchedule.Kind.CALENDAR) {
            return out;
        }
        ZoneId zone = after.getZone();
        LocalDateTime from = after.toLocalDateTime();
        LocalDate day = from.toLocalDate().isAfter(s.startDate()) ? from.toLocalDate() : s.startDate();
        // Dieci anni bastano anche a un mensile ogni molti mesi, e fermano il ciclo se nulla corrisponde.
        LocalDate limit = day.plusYears(10);
        if (s.kind() == JobSchedule.Kind.ONCE) {
            ZonedDateTime once = s.startDate().atTime(s.startTime()).atZone(zone);
            return once.isAfter(after) ? List.of(once) : out;
        }
        for (; out.size() < count && !day.isAfter(limit); day = day.plusDays(1)) {
            if (s.endDate() != null && day.isAfter(s.endDate())) {
                break;
            }
            if (!matches(s, day)) {
                continue;
            }
            int from0 = s.startTime().toSecondOfDay();
            int to = s.repeatSeconds() > 0 ? s.endTime().toSecondOfDay() : from0;
            // Una fine prima dell'inizio scavalca la mezzanotte.
            if (to < from0) {
                to += 86_400;
            }
            for (int t = from0; t <= to && out.size() < count; t += Math.max(1, s.repeatSeconds())) {
                ZonedDateTime run = day.atStartOfDay().plusSeconds(t).atZone(zone);
                if (run.isAfter(after)) {
                    out.add(run);
                }
            }
        }
        return out;
    }

    private static boolean matches(JobSchedule s, LocalDate day) {
        LocalDate start = s.startDate();
        long months = ChronoUnit.MONTHS.between(start.withDayOfMonth(1), day.withDayOfMonth(1));
        return switch (s.kind()) {
            case DAILY -> ChronoUnit.DAYS.between(start, day) % s.every() == 0;
            // Le settimane cominciano la domenica, come nel motore.
            case WEEKLY -> s.days().contains(day.getDayOfWeek()) && ChronoUnit.WEEKS.between(
                    start.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY)),
                    day.with(TemporalAdjusters.previousOrSame(DayOfWeek.SUNDAY))) % s.every() == 0;
            case MONTHLY -> months % s.every() == 0 && day.getDayOfMonth() == s.dayOfMonth();
            case MONTHLY_RELATIVE -> months % s.every() == 0 && relative(s, day);
            default -> false;
        };
    }

    /** Codici: 1-7 da domenica a sabato, 8 giorno, 9 feriale, 10 fine settimana. */
    private static boolean relative(JobSchedule s, LocalDate day) {
        List<LocalDate> matching = day.withDayOfMonth(1).datesUntil(day.withDayOfMonth(1).plusMonths(1))
                .filter(d -> {
                    int code = d.getDayOfWeek().getValue() % 7 + 1;
                    return switch (s.dayOfMonth()) {
                        case 8 -> true;
                        case 9 -> code > 1 && code < 7;
                        case 10 -> code == 1 || code == 7;
                        default -> code == s.dayOfMonth();
                    };
                }).toList();
        int index = switch (s.ordinal()) {
            case 1 -> 0;
            case 2 -> 1;
            case 4 -> 2;
            case 8 -> 3;
            default -> matching.size() - 1;
        };
        return index >= 0 && index < matching.size() && matching.get(index).equals(day);
    }

    /** Le coppie di job diversi le cui esecuzioni previste si accavallano, una volta per coppia. */
    public static List<Overlap> overlaps(List<Planned> runs) {
        List<Planned> sorted = runs.stream().sorted(Comparator.comparing(Planned::start)).toList();
        List<Overlap> out = new ArrayList<>();
        for (int i = 0; i < sorted.size(); i++) {
            Planned a = sorted.get(i);
            // Senza una durata nota un'esecuzione occupa il suo minuto.
            ZonedDateTime end = a.start().plus(a.duration() == null || a.duration().toSeconds() < 60
                    ? Duration.ofMinutes(1) : a.duration());
            for (int j = i + 1; j < sorted.size() && sorted.get(j).start().isBefore(end); j++) {
                Planned b = sorted.get(j);
                if (!a.job().equals(b.job()) && out.stream().noneMatch(o -> o.first().equals(a.job())
                        && o.second().equals(b.job()) || o.first().equals(b.job()) && o.second().equals(a.job()))) {
                    out.add(new Overlap(a.job(), b.job(), b.start()));
                }
            }
        }
        return out;
    }
}
