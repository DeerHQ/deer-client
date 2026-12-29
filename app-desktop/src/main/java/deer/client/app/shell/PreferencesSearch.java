package deer.client.app.shell;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.control.ComboBox;
import javafx.scene.control.Labeled;
import javafx.scene.control.ScrollPane;
import javafx.scene.control.Tab;
import javafx.scene.control.TabPane;
import javafx.scene.control.TextInputControl;
import javafx.scene.control.Tooltip;

/**
 * La ricerca nelle preferenze: restano le sezioni che contengono il testo
 * cercato (nel titolo, in un'etichetta, in una casella, in un suggerimento)
 * e i controlli che corrispondono si evidenziano. Vale per tutte le pagine,
 * anche quelle aggiunte da altre parti dell'applicazione, perché guarda i
 * nodi e non un elenco scritto a mano.
 */
public final class PreferencesSearch {
    /** La classe di stile dei controlli che corrispondono. */
    public static final String MATCH = "prefs-match";
    private final PreferencesSections sections;

    /** La ricerca in queste sezioni. */
    public PreferencesSearch(PreferencesSections sections) {
        this.sections = sections;
    }

    /**
     * Filtra le sezioni e evidenzia i controlli.
     *
     * @return quanti controlli corrispondono
     */
    public int apply(String query) {
        String q = query == null ? "" : query.strip().toLowerCase(Locale.ROOT);
        List<PreferencesSections.Section> keep = new ArrayList<>();
        int matches = 0;
        for (PreferencesSections.Section section : sections.all()) {
            List<Node> hits = new ArrayList<>();
            clear(section.content());
            boolean title = !q.isEmpty() && section.title().toLowerCase(Locale.ROOT).contains(q);
            if (!q.isEmpty()) {
                collect(section.content(), q, hits, true);
            }
            hits.forEach(n -> n.getStyleClass().add(MATCH));
            matches += hits.size();
            if (q.isEmpty() || title || !hits.isEmpty()) {
                keep.add(section);
            }
        }
        sections.keepOnly(keep);
        return matches;
    }

    /** Le sezioni rimaste: per le prove. */
    public List<PreferencesSections.Section> visibleSections() {
        return sections.listed();
    }

    /** Il testo di un nodo che conta per la ricerca. */
    static String text(Node n) {
        StringBuilder s = new StringBuilder();
        if (n instanceof Labeled l && l.getText() != null) {
            s.append(l.getText()).append(' ');
        }
        if (n instanceof TextInputControl t && t.getPromptText() != null) {
            s.append(t.getPromptText()).append(' ');
        }
        if (n instanceof ComboBox<?> c && c.getPromptText() != null) {
            s.append(c.getPromptText()).append(' ');
        }
        if (n instanceof javafx.scene.control.Control c) {
            Tooltip tip = c.getTooltip();
            if (tip != null && tip.getText() != null) {
                s.append(tip.getText()).append(' ');
            }
        }
        if (n.getAccessibleText() != null) {
            s.append(n.getAccessibleText());
        }
        return s.toString().toLowerCase(Locale.ROOT);
    }

    private static void collect(Node n, String q, List<Node> out, boolean sectionRoot) {
        // Le sezioni non selezionate si possono aprire dall'elenco dei risultati.
        if (n == null || (!sectionRoot && !n.isVisible())) {
            return;
        }
        if (text(n).contains(q)) {
            out.add(n);
        }
        if (n instanceof ScrollPane sp) {
            collect(sp.getContent(), q, out, false);
        } else if (n instanceof TabPane tp) {
            for (Tab t : tp.getTabs()) {
                collect(t.getContent(), q, out, false);
            }
        } else if (n instanceof Parent p && !(n instanceof ComboBox<?>)) {
            for (Node c : p.getChildrenUnmodifiable()) {
                collect(c, q, out, false);
            }
        }
    }

    private static void clear(Node n) {
        if (n == null) {
            return;
        }
        n.getStyleClass().remove(MATCH);
        if (n instanceof ScrollPane sp) {
            clear(sp.getContent());
        } else if (n instanceof TabPane tp) {
            for (Tab t : tp.getTabs()) {
                clear(t.getContent());
            }
        } else if (n instanceof Parent p) {
            for (Node c : p.getChildrenUnmodifiable()) {
                clear(c);
            }
        }
    }
}
