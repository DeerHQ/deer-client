package deer.client.sql;

/**
 * Un problema trovato da {@link TsqlChecker}. Il messaggio lo compone l'interfaccia dal codice.
 *
 * @param start la posizione del primo carattere nello script
 * @param end la posizione dopo l'ultimo carattere
 * @param code il codice del problema
 * @param detail il nome o il simbolo a cui si riferisce
 */
public record TsqlProblem(int start, int end, Code code, String detail) {
    /** Che cosa non torna. Tutti sono errori certi tranne {@link #UNRECOGNIZED}. */
    public enum Code {
        UNTERMINATED_STRING, UNTERMINATED_COMMENT, UNTERMINATED_NAME, UNOPENED_PAREN, UNCLOSED_PAREN,
        END_WITHOUT_BEGIN, MISSING_END, MISSING_CATCH, EMPTY_BLOCK, EXPECTED_ITEM, EXPECTED_VALUE,
        EXPECTED_AFTER, EXPECTED_BY, EXPECTED_ASSIGNMENT, EXPECTED_VARIABLE, EXPECTED_TYPE, EXPECTED_VALUES,
        MUST_BE_FIRST, UNDECLARED, OTHER_BATCH, DECLARED_TWICE, UNKNOWN_TEMP_COLUMN, SYNTAX_EXPECTED, SYNTAX_VALUE, UNRECOGNIZED
    }

    /** Vero se il server rifiuterebbe di sicuro il testo. */
    public boolean certain() {
        return code != Code.UNRECOGNIZED;
    }
}
