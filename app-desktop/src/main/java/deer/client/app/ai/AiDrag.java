package deer.client.app.ai;

import deer.client.core.ConnectionProfile;
import deer.client.db.MetaKind;
import deer.client.db.MetaNode;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import javafx.scene.input.ClipboardContent;
import javafx.scene.input.DataFormat;
import javafx.scene.input.Dragboard;

/**
 * Il trascinamento di tabelle e viste dal navigator al pannello AI: il
 * navigator mette nel trascinamento la connessione e l'oggetto (mai dati),
 * il pannello li legge e aggiunge la struttura al contesto.
 */
public final class AiDrag {
    /** Il formato del trascinamento. */
    public static final DataFormat FORMAT = format();

    private AiDrag() {}

    private static DataFormat format() {
        DataFormat existing = DataFormat.lookupMimeType("application/x-deer-client-object");
        return existing != null ? existing : new DataFormat("application/x-deer-client-object");
    }

    /**
     * Un oggetto trascinato.
     *
     * @param profileId la connessione
     * @param node l'oggetto
     */
    public record Dragged(String profileId, MetaNode node) {}

    /** Vero se l'oggetto si può trascinare nel pannello: tabelle e viste. */
    public static boolean draggable(MetaNode node) {
        return node != null && (node.kind() == MetaKind.TABLE || node.kind() == MetaKind.VIEW
                || node.kind() == MetaKind.MATERIALIZED_VIEW);
    }

    /** Mette gli oggetti nel trascinamento, con il nome qualificato come testo per gli altri programmi. */
    public static void put(ClipboardContent content, ConnectionProfile profile, List<MetaNode> nodes) {
        StringBuilder data = new StringBuilder();
        StringBuilder text = new StringBuilder();
        for (MetaNode n : nodes) {
            if (!draggable(n)) {
                continue;
            }
            data.append(String.join("\t", profile.id(), n.kind().name(), nz(n.catalog()), nz(n.schema()),
                    n.name())).append('\n');
            text.append(text.isEmpty() ? "" : ", ").append(n.qualifiedName());
        }
        if (!data.isEmpty()) {
            content.put(FORMAT, data.toString());
            content.putString(text.toString());
        }
    }

    /** Gli oggetti trascinati, se ce ne sono. */
    public static List<Dragged> read(Dragboard board) {
        Object data = board.hasContent(FORMAT) ? board.getContent(FORMAT) : null;
        return data instanceof String s ? parse(s) : List.of();
    }

    /** Legge il testo del trascinamento. */
    static List<Dragged> parse(String data) {
        List<Dragged> out = new ArrayList<>();
        for (String line : data.split("\n")) {
            String[] f = line.split("\t", -1);
            if (f.length != 5) {
                continue;
            }
            Optional<MetaKind> kind = kind(f[1]);
            if (kind.isEmpty()) {
                continue;
            }
            out.add(new Dragged(f[0], new MetaNode(kind.get(), f[4], f[2].isEmpty() ? null : f[2],
                    f[3].isEmpty() ? null : f[3], null, null, "", false)));
        }
        return out;
    }

    private static Optional<MetaKind> kind(String name) {
        try {
            return Optional.of(MetaKind.valueOf(name));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static String nz(String s) {
        return s == null ? "" : s.replace('\t', ' ').replace('\n', ' ');
    }
}
