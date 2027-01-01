package deer.client.app.features;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/** I conti sulle sessioni che non dipendono dall'interfaccia né dal database. */
public final class SessionActivity {
    private SessionActivity() {}

    /**
     * La differenza fra due letture di un contatore; {@code null} se manca una delle due. Un contatore
     * che scende (sessione riusata o azzerata) vale zero, mai un negativo.
     */
    public static BigDecimal delta(BigDecimal before, BigDecimal now) {
        return before == null || now == null ? null : now.subtract(before).max(BigDecimal.ZERO);
    }

    /** Il numero scritto nella cella, o {@code null} se non è un numero. */
    public static BigDecimal number(Object value) {
        if (value == null) {
            return null;
        }
        try {
            return new BigDecimal(value.toString().strip());
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** Dal valore più alto; chi non ha un numero va in fondo. */
    public static int descending(Object a, Object b) {
        BigDecimal x = number(a);
        BigDecimal y = number(b);
        if (x == null || y == null) {
            return x == null ? (y == null ? 0 : 1) : -1;
        }
        return y.compareTo(x);
    }

    /**
     * Le righe raggruppate: valore della colonna, numero di sessioni e somma di ogni colonna di
     * {@code sums}; la somma è {@code null} se nessuna riga del gruppo ha il dato.
     */
    public static List<List<Object>> group(List<List<Object>> rows, int by, List<Integer> sums) {
        Map<String, List<List<Object>>> groups = new LinkedHashMap<>();
        for (List<Object> r : rows) {
            groups.computeIfAbsent(SessionRows.cell(r, by), k -> new ArrayList<>()).add(r);
        }
        List<List<Object>> out = new ArrayList<>();
        groups.forEach((key, members) -> {
            List<Object> line = new ArrayList<>();
            line.add(key);
            line.add(members.size());
            for (int column : sums) {
                line.add(members.stream().map(r -> number(r.get(column))).filter(v -> v != null)
                        .reduce(BigDecimal::add).orElse(null));
            }
            out.add(line);
        });
        return out;
    }

    /**
     * Chi blocca: dalle righe identificatore, bloccata da, utente, programma, secondi della
     * transazione, una riga per ogni sessione che ne ferma altre, con identificatore, utente,
     * programma, durata, numero di sessioni ferme (anche indirettamente) e se è in testa alla catena.
     * Prima le teste, poi chi ne ferma di più.
     */
    public static List<Blocker> blockers(List<List<String>> rows) {
        Map<String, List<String>> blocked = new HashMap<>();
        Map<String, List<String>> byId = new LinkedHashMap<>();
        for (List<String> r : rows) {
            byId.put(r.get(0), r);
            if (r.get(1) != null && !r.get(1).equals(r.get(0))) {
                blocked.computeIfAbsent(r.get(1), k -> new ArrayList<>()).add(r.get(0));
            }
        }
        List<Blocker> out = new ArrayList<>();
        blocked.keySet().forEach(id -> {
            Set<String> stopped = new HashSet<>();
            List<String> next = new ArrayList<>(List.of(id));
            while (!next.isEmpty()) {
                for (String child : blocked.getOrDefault(next.removeLast(), List.of())) {
                    if (!child.equals(id) && stopped.add(child)) {
                        next.add(child);
                    }
                }
            }
            List<String> r = byId.get(id);
            out.add(new Blocker(id, r == null ? null : r.get(2), r == null ? null : r.get(3),
                    r == null ? null : r.get(4), stopped.size(), r == null || r.get(1) == null));
        });
        out.sort((a, b) -> a.head() != b.head() ? (a.head() ? -1 : 1)
                : a.stopped() != b.stopped() ? Integer.compare(b.stopped(), a.stopped()) : a.id().compareTo(b.id()));
        return out;
    }

    /** Una sessione che ne ferma altre. */
    public record Blocker(String id, String user, String program, String seconds, int stopped, boolean head) {}
}
