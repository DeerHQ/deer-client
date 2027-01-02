package deer.client.app.admin;

import java.util.function.Consumer;

/** Un'apertura nell'editor che sa anche portare il cursore a una riga. */
public interface LineEditor extends Consumer<String> {
    void openAt(String text, int line);
}
