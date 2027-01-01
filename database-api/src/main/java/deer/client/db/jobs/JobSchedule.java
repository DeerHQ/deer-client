package deer.client.db.jobs;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalTime;
import java.util.List;
import java.util.Set;

/**
 * Una pianificazione. Gli orari sono quelli del server.
 *
 * @param id l'identificatore del server, vuoto per una nuova
 * @param every ogni quanti giorni, settimane o mesi
 * @param days i giorni della settimana, per {@link Kind#WEEKLY}
 * @param dayOfMonth il giorno del mese; per {@link Kind#MONTHLY_RELATIVE} il codice del giorno del motore
 * @param ordinal quale (primo, secondo… ultimo), solo per {@link Kind#MONTHLY_RELATIVE}
 * @param repeatSeconds ripetizione nella giornata, 0 se parte una volta
 * @param calendar l'espressione di calendario di Oracle, o il nome di una finestra
 * @param jobs i job che la usano
 */
public record JobSchedule(String id, String name, boolean enabled, Kind kind, int every, Set<DayOfWeek> days,
        int dayOfMonth, int ordinal, LocalDate startDate, LocalTime startTime, LocalDate endDate, LocalTime endTime,
        int repeatSeconds, String calendar, List<String> jobs) {

    /** I tipi di pianificazione. */
    public enum Kind {
        ONCE, DAILY, WEEKLY, MONTHLY, MONTHLY_RELATIVE, SERVICE_START, IDLE, CALENDAR
    }

    /** Copia gli insiemi e mette i valori mancanti. */
    public JobSchedule {
        id = id == null ? "" : id;
        name = name == null ? "" : name;
        every = Math.max(1, every);
        days = days == null ? Set.of() : Set.copyOf(days);
        startTime = startTime == null ? LocalTime.MIDNIGHT : startTime;
        endTime = endTime == null ? LocalTime.of(23, 59, 59) : endTime;
        calendar = calendar == null ? "" : calendar;
        jobs = jobs == null ? List.of() : List.copyOf(jobs);
    }

    /** Vero se cambia quando o come parte, non solo chi la usa. */
    public boolean differs(JobSchedule other) {
        return !withJobs(List.of()).equals(other.withJobs(List.of()));
    }

    private JobSchedule withJobs(List<String> users) {
        return new JobSchedule(id, name, enabled, kind, every, days, dayOfMonth, ordinal, startDate, startTime,
                endDate, endTime, repeatSeconds, calendar, users);
    }
}
