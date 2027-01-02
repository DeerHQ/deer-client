package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Una finestra di viste del server con una sua voce di menu. Le azioni e gli
 * avvisi si chiedono al dialetto con l'identificatore della vista, come per
 * l'istanza.
 *
 * @param id identificatore stabile
 * @param title il titolo, usato anche per la voce di menu
 * @param views le viste, una per scheda
 */
public record ServerPanel(String id, Explanation title, List<ServerView> views, String probe,
        Explanation absent) {
    /** Copia le viste. */
    public ServerPanel {
        views = List.copyOf(views);
    }

    /** Una finestra sempre disponibile. */
    public ServerPanel(String id, Explanation title, List<ServerView> views) {
        this(id, title, views, null, null);
    }

    /** La voce si spegne con {@code absent} se {@code probe} non trova righe. */
    public ServerPanel onlyWith(String probe, Explanation absent) {
        return new ServerPanel(id, title, views, probe, absent);
    }
}
