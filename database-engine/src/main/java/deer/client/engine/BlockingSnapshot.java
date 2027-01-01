package deer.client.engine;

import java.util.OptionalInt;

/**
 * Una lettura delle attese, fatta sulla connessione laterale.
 *
 * @param denied il motivo per cui il server non le ha date; vuoto se le ha date
 * @param self la sessione dell'editor
 * @param progress la percentuale di avanzamento, solo se il server la conosce
 */
public record BlockingSnapshot(String denied, String self, WaitGraph graph, OptionalInt progress) {}
