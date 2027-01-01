package deer.client.db;

/**
 * Un errore di compilazione che il motore tiene nel catalogo per un oggetto
 * creato ma non valido.
 *
 * @param line la riga nel testo mostrato, da 1; 0 se il motore non la dice
 * @param column la colonna, da 1; 0 se il motore non la dice
 * @param text il messaggio del motore
 */
public record CompileError(int line, int column, String text) {
    /** Normalizza una posizione mancante. */
    public CompileError {
        line = Math.max(0, line);
        column = Math.max(0, column);
        text = text == null ? "" : text.strip();
    }
}
