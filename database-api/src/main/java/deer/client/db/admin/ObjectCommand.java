package deer.client.db.admin;

import deer.client.core.Explanation;
import java.util.List;

/** Un'azione senza modulo su un oggetto, con le istruzioni da mostrare prima di eseguirle. */
public record ObjectCommand(Explanation label, List<AdminStatement> statements) {
    /** Copia le istruzioni. */
    public ObjectCommand {
        statements = List.copyOf(statements);
    }
}
