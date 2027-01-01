package deer.client.app.grid;

import deer.client.db.Aggregation;
import java.io.IOException;
import java.io.Reader;
import java.io.StringReader;
import java.io.StringWriter;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * La definizione di una pivot, per salvarla e riaprirla: le colonne per nome,
 * i valori con la loro funzione e dove si calcola. Non contiene dati.
 *
 * @param rows le colonne che fanno le righe
 * @param columns le colonne che fanno le colonne
 * @param measures i valori, almeno uno
 * @param onServer vero se si calcola sul database
 */
public record PivotSpec(List<String> rows, List<String> columns, List<Measure> measures, boolean onServer) {
    /** Un valore: la colonna, o {@code null} per contare le righe, e la funzione. */
    public record Measure(String column, Aggregation function) {}

    /** Copia le liste. */
    public PivotSpec {
        rows = List.copyOf(rows);
        columns = List.copyOf(columns);
        measures = List.copyOf(measures);
    }

    /** Il testo del file salvato. */
    public String write() {
        Properties p = new Properties();
        put(p, "row", rows);
        put(p, "column", columns);
        for (int i = 0; i < measures.size(); i++) {
            Measure m = measures.get(i);
            p.setProperty("measure." + i + ".function", m.function().name());
            if (m.column() != null) {
                p.setProperty("measure." + i + ".column", m.column());
            }
        }
        p.setProperty("onServer", Boolean.toString(onServer));
        StringWriter out = new StringWriter();
        try {
            p.store(out, "deer client pivot");
        } catch (IOException e) {
            throw new java.io.UncheckedIOException(e);
        }
        return out.toString();
    }

    /**
     * Legge un testo scritto da {@link #write}.
     *
     * @throws IOException se non è una pivot salvata
     */
    public static PivotSpec read(String text) throws IOException {
        Properties p = new Properties();
        try (Reader in = new StringReader(text)) {
            p.load(in);
        }
        List<Measure> measures = new ArrayList<>();
        for (int i = 0; p.containsKey("measure." + i + ".function"); i++) {
            try {
                measures.add(new Measure(p.getProperty("measure." + i + ".column"),
                        Aggregation.valueOf(p.getProperty("measure." + i + ".function"))));
            } catch (IllegalArgumentException e) {
                throw new IOException(p.getProperty("measure." + i + ".function"), e);
            }
        }
        if (measures.isEmpty()) {
            throw new IOException("measure");
        }
        return new PivotSpec(list(p, "row"), list(p, "column"), measures,
                Boolean.parseBoolean(p.getProperty("onServer")));
    }

    private static void put(Properties p, String key, List<String> values) {
        for (int i = 0; i < values.size(); i++) {
            p.setProperty(key + "." + i, values.get(i));
        }
    }

    private static List<String> list(Properties p, String key) {
        List<String> out = new ArrayList<>();
        for (int i = 0; p.containsKey(key + "." + i); i++) {
            out.add(p.getProperty(key + "." + i));
        }
        return out;
    }
}
