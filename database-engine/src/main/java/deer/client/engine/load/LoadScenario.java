package deer.client.engine.load;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Uno scenario di carico: impostazioni e transazioni pesate. Il file non contiene connessioni né password.
 * Con {@code parametri=} (un CSV o una query) i {@code ${colonna}} prendono i valori da una riga a caso.
 *
 * <pre>
 * utenti=10,50,100
 * durata=60
 * riscaldamento=10
 * pausa=100
 * massimo=100
 * modifiche=annulla
 * --- lettura peso=80
 * SELECT ...;
 * --- scrittura peso=20
 * UPDATE ...;
 * </pre>
 *
 * @param users gli utenti di ogni gradino
 * @param durationSeconds la durata di ogni gradino, dopo il riscaldamento
 * @param warmupSeconds il riscaldamento, che non entra nei risultati
 * @param pauseMillis la pausa di un utente fra due transazioni
 * @param maxSessions il tetto di sessioni
 * @param commit vero per confermare le modifiche, falso per annullarle
 * @param transactions le transazioni
 * @param parameters il CSV o la query dei valori, o {@code null}
 */
public record LoadScenario(List<Integer> users, int durationSeconds, int warmupSeconds, int pauseMillis,
        int maxSessions, boolean commit, List<Transaction> transactions,
        String parameters) {
    /** Il tetto oltre il quale non si va comunque. */
    public static final int HARD_LIMIT = 500;

    /** Una transazione: il peso e il testo. */
    public record Transaction(String name, int weight, String sql) {}

    /**
     * @param text il contenuto del file
     * @return lo scenario
     * @throws IllegalArgumentException con la riga che non si capisce
     */
    public static LoadScenario parse(String text) {
        List<Integer> users = List.of(1);
        int duration = 30;
        int warmup = 5;
        int pause = 0;
        int max = 100;
        boolean commit = false;
        String parameters = null;
        List<Transaction> transactions = new ArrayList<>();
        String name = null;
        int weight = 1;
        StringBuilder sql = new StringBuilder();
        for (String line : text.lines().toList()) {
            String t = line.strip();
            if (t.startsWith("---")) {
                add(transactions, name, weight, sql);
                name = t.substring(3).strip();
                weight = 1;
                int at = name.lastIndexOf("peso=");
                if (at >= 0) {
                    weight = number(name.substring(at + 5), t, 1);
                    name = name.substring(0, at).strip();
                }
                if (name.isEmpty()) {
                    name = "T" + (transactions.size() + 1);
                }
            } else if (name != null) {
                sql.append(line).append('\n');
            } else if (!t.isEmpty() && !t.startsWith("#")) {
                int equals = t.indexOf('=');
                if (equals < 0) {
                    throw new IllegalArgumentException(t);
                }
                String value = t.substring(equals + 1).strip();
                switch (t.substring(0, equals).strip().toLowerCase(Locale.ROOT)) {
                    case "parametri" -> parameters = value;
                    case "utenti" -> users = java.util.Arrays.stream(value.split(","))
                            .map(v -> number(v, t, 1)).toList();
                    case "durata" -> duration = number(value, t, 1);
                    case "riscaldamento" -> warmup = number(value, t, 0);
                    case "pausa" -> pause = number(value, t, 0);
                    case "massimo" -> max = number(value, t, 1);
                    case "modifiche" -> {
                        if (!value.equals("conferma") && !value.equals("annulla")) {
                            throw new IllegalArgumentException(t);
                        }
                        commit = value.equals("conferma");
                    }
                    default -> throw new IllegalArgumentException(t);
                }
            }
        }
        add(transactions, name, weight, sql);
        if (transactions.isEmpty()) {
            throw new IllegalArgumentException("---");
        }
        return new LoadScenario(users, duration, warmup, pause, Math.min(max, HARD_LIMIT), commit,
                List.copyOf(transactions), parameters);
    }

    private static int number(String value, String line, int min) {
        try {
            int n = Integer.parseInt(value.strip());
            if (n >= min) {
                return n;
            }
        } catch (NumberFormatException e) {
            // Sotto lo stesso messaggio.
        }
        throw new IllegalArgumentException(line);
    }

    private static void add(List<Transaction> out, String name, int weight, StringBuilder sql) {
        if (name != null) {
            if (sql.toString().isBlank()) {
                throw new IllegalArgumentException("--- " + name);
            }
            out.add(new Transaction(name, weight, sql.toString().strip()));
        }
        sql.setLength(0);
    }

    /** La transazione di un numero estratto fra 0 e {@link #totalWeight()} escluso. */
    Transaction pick(int draw) {
        int left = draw;
        for (Transaction t : transactions) {
            left -= t.weight();
            if (left < 0) {
                return t;
            }
        }
        return transactions.getLast();
    }

    int totalWeight() {
        return transactions.stream().mapToInt(Transaction::weight).sum();
    }
}
