package deer.client.app.grid;

import deer.client.app.I18n;
import deer.client.app.widgets.ValueFormats;
import deer.client.app.widgets.ValueViewer;
import deer.client.db.DatabaseException;
import deer.client.db.ExecutionResult;
import deer.client.engine.BoundStatement;
import deer.client.engine.DataEditor;
import deer.client.engine.DatabaseSession;
import java.util.Map;
import java.util.concurrent.CompletableFuture;

/**
 * Rilegge per chiave il valore di una cella di cui la griglia ha solo la
 * dimensione o l'inizio. Un testo arriva intero, perché si può modificare; un
 * binario solo se è un'immagine o un PDF che si può disegnare, altrimenti basta
 * l'inizio in esadecimale; per scriverlo altrove arriva intero.
 */
public final class CellReader {
    private CellReader() {}

    /**
     * Legge il valore sulla connessione dei metadati, fuori dal thread JavaFX.
     * Finisce con {@link UnreachableValue} se la riga non si può ritrovare.
     *
     * @param column il nome della colonna nella tabella
     * @param key i valori delle colonne chiave della riga
     * @param whole vero per avere tutto il binario, come {@code byte[]}, e non ciò che serve a mostrarlo
     */
    public static CompletableFuture<Object> read(DatabaseSession session, DataEditor editor, String column,
            int jdbcType, Map<String, Object> key, boolean whole) {
        BoundStatement query;
        try {
            query = editor.valueQuery(column, key);
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(new UnreachableValue(e));
        }
        try {
            CompletableFuture<ExecutionResult.Rows> read = GridValues.isBinaryType(jdbcType) && !whole
                    ? session.metadata().selectBinary(query, ValueViewer.MAX_DRAWN_BYTES, ValueFormats::isDrawable)
                    : session.metadata().select(query, 1, true);
            return read.thenApply(found -> {
                if (found.rows().isEmpty()) {
                    throw new UnreachableValue(I18n.t("grid.lob.gone"));
                }
                return found.rows().getFirst().getFirst();
            });
        } catch (DatabaseException e) {
            return CompletableFuture.failedFuture(e);
        }
    }
}
