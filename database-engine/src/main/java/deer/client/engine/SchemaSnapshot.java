package deer.client.engine;

import deer.client.db.MetaNode;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * La fotografia di uno o più schemi: il DDL di ogni oggetto, senza dati, in un file che si confronta anche
 * senza connessione. Il file porta la versione del formato e la data in cui è stato scritto.
 *
 * @param date quando è stata fatta, in formato ISO
 * @param objects chiave «TIPO schema.nome», valore il DDL
 */
public record SchemaSnapshot(String date, Map<String, String> objects) {
    static final String MAGIC = "deer-snapshot 1";

    /** Le differenze fra due fotografie, in ordine di chiave. */
    public record Difference(List<String> added, List<String> removed, List<String> changed) {
        public boolean none() {
            return added.isEmpty() && removed.isEmpty() && changed.isEmpty();
        }
    }

    public static SchemaSnapshot of(String date, Collection<SchemaScript.Item> items) {
        Map<String, String> objects = new LinkedHashMap<>();
        for (SchemaScript.Item item : items) {
            MetaNode n = item.node();
            String table = n.triggerTable() == null ? "" : " (" + n.triggerTable() + ")";
            objects.put(n.kind() + " " + n.qualifiedName().replaceAll("\\R", " ") + table, item.ddl().strip());
        }
        return new SchemaSnapshot(date, objects);
    }

    /** Ogni oggetto è preceduto dal numero di caratteri del suo testo: il contenuto non va protetto. */
    public void write(Path file) throws IOException {
        StringBuilder out = new StringBuilder(MAGIC).append('\n').append(date).append('\n');
        objects.forEach((key, ddl) -> out.append(ddl.length()).append(' ').append(key).append('\n').append(ddl)
                .append('\n'));
        Files.writeString(file, out, StandardCharsets.UTF_8);
    }

    /** @throws IOException se il file non si legge o non è una fotografia di questo formato */
    public static SchemaSnapshot read(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        int first = text.indexOf('\n');
        int second = text.indexOf('\n', first + 1);
        if (first < 0 || second < 0 || !text.substring(0, first).equals(MAGIC)) {
            throw new IOException(file.getFileName() + ": " + MAGIC + "?");
        }
        Map<String, String> objects = new LinkedHashMap<>();
        int at = second + 1;
        try {
            while (at < text.length()) {
                int end = text.indexOf('\n', at);
                String head = text.substring(at, end);
                int space = head.indexOf(' ');
                int length = Integer.parseInt(head.substring(0, space));
                objects.put(head.substring(space + 1), text.substring(end + 1, end + 1 + length));
                at = end + length + 2;
            }
        } catch (RuntimeException e) {
            throw new IOException(file.getFileName() + ": " + MAGIC + "?", e);
        }
        return new SchemaSnapshot(text.substring(first + 1, second), objects);
    }

    /** Che cosa è cambiato da questa fotografia a quella più nuova. */
    public Difference compare(SchemaSnapshot newer) {
        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        var keys = new TreeSet<>(objects.keySet());
        keys.addAll(newer.objects.keySet());
        for (String key : keys) {
            String before = objects.get(key);
            String after = newer.objects.get(key);
            if (before == null) {
                added.add(key);
            } else if (after == null) {
                removed.add(key);
            } else if (!before.replace("\r", "").equals(after.replace("\r", ""))) {
                changed.add(key);
            }
        }
        return new Difference(added, removed, changed);
    }
}
