package deer.client.sql;

/**
 * Un token: posizione nel testo, lunghezza e categoria.
 *
 * @param type categoria
 * @param start primo carattere
 * @param end posizione dopo l'ultimo carattere
 * @param text testo del token
 */
public record Token(TokenType type, int start, int end, String text) {
    public boolean significant() {
        return type != TokenType.WHITESPACE && type != TokenType.COMMENT;
    }
}
