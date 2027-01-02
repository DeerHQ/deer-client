package deer.client.app.tools;

import deer.client.engine.TableSetCompare;
import deer.client.engine.TableSetCompare.Item;
import deer.client.engine.TableSetCompare.Outcome;
import deer.client.engine.TableSetCompare.Status;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

/**
 * Le tabelle già trovate uguali (o non confrontabili), su disco: la ripresa non le rilegge anche dopo aver
 * chiuso la finestra. Quelle diverse si rileggono, perché lo script vuole le righe. Nessun dato delle tabelle.
 */
final class CompareResume {

    private CompareResume() {}

    private static String key(String pair, Item i) {
        return pair + "|" + i.left().qualifiedName() + "|" + (i.right() == null ? "" : i.right().qualifiedName()) + "|"
                + i.selected() + "|" + i.keys() + "|" + Integer.toHexString(i.filter().hashCode()) + "|" + i.excluded()
                + "|" + i.tolerance() + "|" + i.seconds();
    }

    static void save(Path file, String pair, List<Outcome> outcomes) throws IOException {
        Properties p = new Properties();
        for (Outcome o : outcomes) {
            if (o.status() == Status.EQUAL || o.status() == Status.NOT_COMPARABLE) {
                p.setProperty(key(pair, o.item()),
                        o.status() + " " + o.leftRows() + " " + o.rightRows() + " " + o.readAt());
            }
        }
        try (OutputStream out = Files.newOutputStream(file)) {
            p.store(out, null);
        }
    }

    static List<Outcome> load(Path file, String pair, List<Item> items) throws IOException {
        List<Outcome> out = new ArrayList<>();
        if (!Files.exists(file)) {
            return out;
        }
        Properties p = new Properties();
        try (InputStream in = Files.newInputStream(file)) {
            p.load(in);
        }
        for (Item item : items) {
            String value = p.getProperty(key(pair, item));
            String[] f = value == null ? new String[0] : value.split(" ");
            if (f.length == 4) {
                out.add(new Outcome(item, TableSetCompare.Status.valueOf(f[0]), Long.parseLong(f[1]),
                        Long.parseLong(f[2]), null, null, null, Instant.parse(f[3])));
            }
        }
        return out;
    }
}
