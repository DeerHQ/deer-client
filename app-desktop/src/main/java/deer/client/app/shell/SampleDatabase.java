package deer.client.app.shell;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Il database d'esempio del primo avvio, lo stesso che prepara
 * {@code scripts/smoke-home.py} per le prove: un negozio con tre clienti e
 * mille ordini. Qui c'è solo il testo SQL, che l'utente vede prima di
 * crearlo; lo esegue chi apre il database.
 */
public final class SampleDatabase {
    /** Il driver del database d'esempio: quello dei database in un file, che viaggia con l'applicazione. */
    public static final String DRIVER = "sqlite";
    /** Il nome del file. */
    public static final String FILE = "negozio.db";
    /** Quanti ordini. */
    public static final int ORDERS = 1000;
    /** Ordini per ogni INSERT. */
    static final int BATCH = 100;

    private SampleDatabase() {}

    /** Le istruzioni che creano le tabelle e i clienti, dalla risorsa {@code sample/negozio.sql}. */
    public static List<String> schema() {
        String text;
        try (InputStream in = SampleDatabase.class.getResourceAsStream("/deer/client/app/sample/negozio.sql")) {
            if (in == null) {
                throw new IllegalStateException("risorsa sample/negozio.sql mancante");
            }
            text = new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
        List<String> out = new ArrayList<>();
        StringBuilder cur = new StringBuilder();
        for (String line : text.split("\n")) {
            if (line.strip().startsWith("--") || line.isBlank()) {
                continue;
            }
            cur.append(line.strip()).append(' ');
            if (line.strip().endsWith(";")) {
                String st = cur.toString().strip();
                out.add(st.substring(0, st.length() - 1));
                cur.setLength(0);
            }
        }
        return out;
    }

    /** Gli INSERT degli ordini, {@link #BATCH} righe per istruzione: cliente a giro, importo crescente, un'ora per ordine. */
    public static List<String> orders() {
        List<String> out = new ArrayList<>();
        StringBuilder s = null;
        for (int i = 1; i <= ORDERS; i++) {
            if (s == null) {
                s = new StringBuilder("INSERT INTO ordini (cliente_id, importo, creato) VALUES ");
            } else {
                s.append(", ");
            }
            s.append('(').append(i % 3 + 1).append(", ").append(String.format(Locale.ROOT, "%.1f", i * 1.5))
                    .append(", '").append(String.format(Locale.ROOT, "2026-01-01T%02d:00", i % 24)).append("')");
            if (i % BATCH == 0 || i == ORDERS) {
                out.add(s.toString());
                s = null;
            }
        }
        return out;
    }

    /** Tutte le istruzioni, nell'ordine. */
    public static List<String> script() {
        List<String> all = new ArrayList<>(schema());
        all.addAll(orders());
        return all;
    }
}
