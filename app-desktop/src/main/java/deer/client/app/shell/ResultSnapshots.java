package deer.client.app.shell;

import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.ObjectMapper;
import deer.client.core.JsonFileStore;
import deer.client.db.ColumnInfo;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.BigInteger;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Types;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * L'ultimo risultato di ogni editor, salvato in un file locale perché alla
 * riapertura l'editor lo mostri subito, come «risultato del …, non
 * aggiornato», finché non si riesegue la query. Si salva solo la prima
 * pagina, al massimo {@link #MAX_ROWS} righe e {@link #MAX_BYTES} byte; i
 * valori arrivano dalla griglia, quindi già mascherati, e si mascherano di
 * nuovo alla lettura con le regole di quel momento. Si tengono al massimo
 * {@link #MAX_FILES} risultati; i più vecchi di {@link #MAX_AGE_DAYS}
 * giorni si tolgono.
 */
public final class ResultSnapshots {
    /** Righe salvate al massimo. */
    public static final int MAX_ROWS = 200;
    /** Byte al massimo per un risultato. */
    public static final int MAX_BYTES = 256 * 1024;
    /** Risultati salvati al massimo. */
    public static final int MAX_FILES = 100;
    /** Giorni dopo i quali un risultato si toglie. */
    public static final int MAX_AGE_DAYS = 30;
    /** Caratteri al massimo per un valore. */
    public static final int MAX_VALUE_CHARS = 2000;
    private static final Pattern ID = Pattern.compile("[A-Za-z0-9-]{1,64}");
    /** I decimali si rileggono come {@link BigDecimal}: un {@code double} perderebbe cifre e scala. */
    private static final ObjectMapper JSON =
            JsonFileStore.newMapper().enable(DeserializationFeature.USE_BIG_DECIMAL_FOR_FLOATS);

    /** Un binario o un LOB salvato con {@link #simple}: il testo dei primi byte o solo quanti sono. */
    private static final Pattern SIZE_ONLY = Pattern.compile(
            "\\[\\d+ byte]|0x[0-9a-f]*… \\(\\d+ byte\\)|BLOB \\(\\d+ byte\\)|CLOB \\(\\d+ caratteri\\)");

    private final Path dir;

    /**
     * Un risultato salvato.
     *
     * @param savedAt quando
     * @param columns le colonne
     * @param rows le righe, con valori semplici (testo, numeri, booleani, null)
     * @param truncated vero se il risultato aveva più righe di quelle salvate
     * @param simulated vero per righe della simulazione, falso anche per i vecchi file senza indicazione
     */
    public record Snapshot(Instant savedAt, List<ColumnInfo> columns, List<List<Object>> rows, boolean truncated,
            boolean simulated) {}

    /** I risultati nella cartella {@code results} dei dati. */
    public ResultSnapshots(Path dataDir) {
        this.dir = dataDir.resolve("results");
    }

    /** Un identificativo nuovo per un editor. */
    public static String newId() {
        return java.util.UUID.randomUUID().toString();
    }

    /** Il file del risultato di un editor. */
    public Path path(String id) {
        return file(id);
    }

    private Path file(String id) {
        if (id == null || !ID.matcher(id).matches()) {
            throw new IllegalArgumentException("identificativo non valido");
        }
        return dir.resolve(id + ".json");
    }

    /**
     * Salva il risultato di un editor, ridotto se serve.
     *
     * @return il risultato come è stato salvato
     */
    public Snapshot save(String id, List<ColumnInfo> columns, List<List<Object>> rows, Instant when)
            throws IOException {
        return write(id, prepare(columns, rows, when));
    }

    /**
     * Il risultato com'è da salvare, senza toccare il disco: i valori della
     * griglia si copiano sul suo thread, poi {@link #write} gira fuori.
     */
    public static Snapshot prepare(List<ColumnInfo> columns, List<List<Object>> rows, Instant when) {
        return prepare(columns, rows, when, false);
    }

    /** La provenienza è quella del risultato, anche se la simulazione è già stata spenta. */
    public static Snapshot prepare(List<ColumnInfo> columns, List<List<Object>> rows, Instant when,
            boolean simulated) {
        List<List<Object>> simple = new ArrayList<>();
        for (List<Object> r : rows.subList(0, Math.min(rows.size(), MAX_ROWS))) {
            List<Object> out = new ArrayList<>(r.size());
            for (Object v : r) {
                out.add(simple(v));
            }
            simple.add(out);
        }
        boolean truncated = rows.size() > simple.size();
        return new Snapshot(when, List.copyOf(columns), simple, truncated, simulated);
    }

    /**
     * Scrive un risultato preparato, ridotto se supera {@link #MAX_BYTES}.
     *
     * @return il risultato come è stato salvato
     */
    public Snapshot write(String id, Snapshot s) throws IOException {
        List<List<Object>> simple = s.rows();
        byte[] bytes = JSON.writeValueAsBytes(s);
        while (bytes.length > MAX_BYTES && !simple.isEmpty()) {
            simple = new ArrayList<>(simple.subList(0, simple.size() / 2));
            s = new Snapshot(s.savedAt(), s.columns(), simple, true, s.simulated());
            bytes = JSON.writeValueAsBytes(s);
        }
        new JsonFileStore<>(file(id), Snapshot.class).write(s);
        prune();
        return s;
    }

    /** Un valore che si salva e si rilegge uguale: testo, numero, booleano o null. */
    static Object simple(Object v) {
        if (v == null || v instanceof String || v instanceof Boolean || v instanceof Integer || v instanceof Long
                || v instanceof Double || v instanceof BigDecimal || v instanceof BigInteger) {
            return v instanceof String s && s.length() > MAX_VALUE_CHARS ? s.substring(0, MAX_VALUE_CHARS) + "…" : v;
        }
        if (v instanceof Number n) {
            return n.toString();
        }
        if (v instanceof byte[] b) {
            return "[" + b.length + " byte]";
        }
        String s = String.valueOf(v);
        return s.length() > MAX_VALUE_CHARS ? s.substring(0, MAX_VALUE_CHARS) + "…" : s;
    }

    /** Vero se un valore riletto è stato salvato solo in parte, o al suo posto c'è la dimensione. */
    public static boolean isShortened(Object value) {
        return value instanceof String s && (s.length() == MAX_VALUE_CHARS + 1 && s.endsWith("…")
                || s.length() < 200 && SIZE_ONLY.matcher(s).matches());
    }

    /** Il risultato salvato di un editor, se c'è e si legge. */
    public Optional<Snapshot> read(String id) {
        if (id == null || id.isBlank() || !ID.matcher(id).matches()) {
            return Optional.empty();
        }
        try {
            Path file = file(id);
            if (!Files.exists(file)) {
                return Optional.empty();
            }
            return Optional.of(restoreTypes(JSON.readValue(file.toFile(), Snapshot.class)));
        } catch (IOException | RuntimeException e) {
            return Optional.empty();
        }
    }

    /** Nelle colonne in virgola mobile i valori tornano {@code double}, come li aveva letti il driver. */
    private static Snapshot restoreTypes(Snapshot s) {
        for (List<Object> row : s.rows()) {
            for (int i = 0; i < Math.min(row.size(), s.columns().size()); i++) {
                int type = s.columns().get(i).jdbcType();
                if (row.get(i) instanceof BigDecimal d
                        && (type == Types.REAL || type == Types.FLOAT || type == Types.DOUBLE)) {
                    row.set(i, d.doubleValue());
                }
            }
        }
        return s;
    }

    /** Toglie il risultato di un editor. */
    public void delete(String id) {
        if (id != null && ID.matcher(id).matches()) {
            try {
                Files.deleteIfExists(file(id));
            } catch (IOException e) {
                // Resta: lo toglierà la pulizia per età.
            }
        }
    }

    /** Toglie i risultati troppo vecchi e quelli oltre il numero massimo, dai più vecchi. */
    public void prune() throws IOException {
        if (!Files.isDirectory(dir)) {
            return;
        }
        List<Path> files;
        try (Stream<Path> s = Files.list(dir)) {
            files = new ArrayList<>(s.filter(p -> p.getFileName().toString().endsWith(".json")).toList());
        }
        files.sort(Comparator.comparingLong(ResultSnapshots::modified).reversed());
        long limit = System.currentTimeMillis() - MAX_AGE_DAYS * 24L * 3600 * 1000;
        for (int i = 0; i < files.size(); i++) {
            if (i >= MAX_FILES || modified(files.get(i)) < limit) {
                Files.deleteIfExists(files.get(i));
            }
        }
    }

    private static long modified(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (IOException e) {
            return 0;
        }
    }
}
