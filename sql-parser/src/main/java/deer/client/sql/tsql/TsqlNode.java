package deer.client.sql.tsql;

import java.util.ArrayList;
import java.util.List;

/**
 * Un nodo dell'albero di uno script T-SQL.
 *
 * @param kind che cos'è
 * @param start la posizione del primo carattere nello script
 * @param end la posizione dopo l'ultimo carattere
 * @param text il nome, l'operatore o il valore del nodo; vuoto se non ne ha
 * @param children i nodi contenuti, nell'ordine del testo
 */
public record TsqlNode(Kind kind, int start, int end, String text, List<TsqlNode> children) {
    public enum Kind {
        SCRIPT, BATCH,
        // istruzioni
        SELECT, INSERT, UPDATE, DELETE, MERGE, CREATE_TABLE, ALTER_TABLE, CREATE_INDEX, VIEW, PROCEDURE, FUNCTION,
        TRIGGER, TYPE, DROP, TRUNCATE, BLOCK, IF, WHILE, TRY, CATCH, CURSOR, TRANSACTION, EXEC, DECLARE, SET,
        PERMISSION, RETURN, PRINT, THROW, LABEL, OTHER,
        /** Una forma che l'analizzatore non conosce: non è un errore. */
        UNKNOWN,
        /** Un'istruzione con un errore certo. */
        INVALID,
        // clausole
        CTE, SELECT_ITEM, INTO, FROM, TABLE, JOIN, APPLY, PIVOT, WHERE, GROUP_BY, HAVING, ORDER_BY, OVER, OUTPUT,
        FOR, OPTION, HINT, ASSIGNMENT, VALUES, WHEN, COLUMN,
        // espressioni
        BINARY, UNARY, PREDICATE, CALL, CASE, SUBQUERY, LIST, LITERAL, VARIABLE, NAME
    }

    /** Questo nodo e tutti quelli contenuti di una certa specie, nell'ordine del testo. */
    public List<TsqlNode> all(Kind wanted) {
        List<TsqlNode> found = new ArrayList<>();
        collect(wanted, found);
        return found;
    }

    private void collect(Kind wanted, List<TsqlNode> found) {
        if (kind == wanted) {
            found.add(this);
        }
        for (TsqlNode child : children) {
            child.collect(wanted, found);
        }
    }
}
