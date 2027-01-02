package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;

/**
 * Un'area di strumenti del server (replica, code, oggetti): viste in schede,
 * con le azioni e gli avvisi che il dialetto dà per identificatore di vista.
 */
public record ToolArea(String id, Explanation title, List<ServerView> views) {
    /** Copia le viste. */
    public ToolArea {
        views = List.copyOf(views);
    }
}
