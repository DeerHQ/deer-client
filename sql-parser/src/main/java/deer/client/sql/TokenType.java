package deer.client.sql;

/** Categoria di un token, usata per l'evidenziazione e per la divisione degli script. */
public enum TokenType {
    KEYWORD, IDENTIFIER, QUOTED_IDENTIFIER, STRING, NUMBER, COMMENT, OPERATOR, SEMICOLON, SLASH_TERMINATOR,
    PARAMETER, WHITESPACE, UNKNOWN
}
