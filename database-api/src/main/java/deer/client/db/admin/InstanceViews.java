package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;

/** Gli identificatori delle viste dell'istanza e la logica che non dipende dal motore. */
public final class InstanceViews {
    /** Stato delle repliche o dello standby. */
    public static final String REPLICAS = "instance.replicas";
    /** I cambi di log per giorno e ora: colonne DAY, HOUR, SWITCHES. */
    public static final String SWITCHES = "instance.switches";
    /** L'area di recupero: colonne NAME, LIMIT_MB, USED_MB, RECLAIMABLE_MB, MB_PER_HOUR. */
    public static final String RECOVERY = "instance.recovery";

    /** Da questa percentuale, tolto il recuperabile, l'area è quasi piena. */
    static final double NEARLY_FULL = 85;
    /** Sotto queste ore al riempimento si avvisa anche con l'area ancora larga. */
    static final double SOON_HOURS = 24;

    private InstanceViews() {}

    /** La riga come mappa, con i nomi delle colonne in maiuscolo. */
    public static Map<String, String> row(List<String> columns, List<String> values) {
        Map<String, String> out = new LinkedHashMap<>();
        for (int i = 0; i < columns.size() && i < values.size(); i++) {
            out.put(columns.get(i).toUpperCase(Locale.ROOT), values.get(i) == null ? "" : values.get(i));
        }
        return out;
    }

    /**
     * La griglia dei cambi di log: una riga per giorno, dal più recente, con il
     * totale e le 24 ore. Giorno e ora sono quelli dell'orologio del server, già
     * contati dalla query: nei giorni di cambio d'ora il totale resta giusto,
     * l'ora saltata resta vuota e quella ripetuta somma le due.
     *
     * @return le righe: giorno, totale, ore da 00 a 23
     */
    public static List<List<String>> grid(List<Map<String, String>> rows) {
        Map<String, long[]> days = new TreeMap<>(java.util.Comparator.reverseOrder());
        for (Map<String, String> r : rows) {
            int hour = (int) number(r.get("HOUR"));
            if (hour >= 0 && hour < 24) {
                days.computeIfAbsent(r.get("DAY"), d -> new long[24])[hour] += (long) number(r.get("SWITCHES"));
            }
        }
        List<List<String>> out = new ArrayList<>();
        days.forEach((day, hours) -> {
            List<String> line = new ArrayList<>();
            line.add(day);
            line.add(String.valueOf(java.util.Arrays.stream(hours).sum()));
            for (long n : hours) {
                line.add(n == 0 ? "" : String.valueOf(n));
            }
            out.add(line);
        });
        return out;
    }

    /** Gli avvisi dell'area di recupero: quasi piena, o piena tra poche ore. */
    public static List<Explanation> recoveryWarnings(List<Map<String, String>> rows) {
        List<Explanation> out = new ArrayList<>();
        for (Map<String, String> r : rows) {
            double limit = number(r.get("LIMIT_MB"));
            if (limit <= 0) {
                continue;
            }
            double taken = number(r.get("USED_MB")) - Math.max(0, number(r.get("RECLAIMABLE_MB")));
            double percent = 100 * taken / limit;
            double rate = number(r.get("MB_PER_HOUR"));
            double hours = rate > 0 ? Math.max(0, limit - taken) / rate : -1;
            if (percent >= NEARLY_FULL) {
                out.add(Explanation.of(InstanceText.RECOVERY_NEARLY_FULL, r.get("NAME"), Math.round(percent)));
            }
            if (hours >= 0 && hours < SOON_HOURS) {
                out.add(Explanation.of(InstanceText.RECOVERY_HOURS_LEFT, r.get("NAME"), Math.round(hours)));
            }
        }
        return out;
    }

    /** Il numero di una cella, 0 se vuota; accetta la virgola decimale. */
    public static double number(String value) {
        if (value == null || value.isBlank()) {
            return 0;
        }
        try {
            return Double.parseDouble(value.strip().replace(',', '.'));
        } catch (NumberFormatException e) {
            return 0;
        }
    }
}
