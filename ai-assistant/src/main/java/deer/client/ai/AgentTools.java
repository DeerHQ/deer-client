package deer.client.ai;

import java.util.List;

/**
 * Gli strumenti che il modello può chiedere di usare nella conversazione.
 * Nessuno parte da solo: ogni chiamata si mostra all'utente, che la consente
 * o la rifiuta con un clic. Nessuno esegue SQL scritto dal modello.
 */
public final class AgentTools {
    /** Legge la struttura di una tabella o vista. */
    public static final String DESCRIBE_TABLE = "describe_table";
    /** Legge alcune righe di una tabella: sono dati, partono solo col consenso di quella chiamata. */
    public static final String SAMPLE_ROWS = "sample_rows";
    /** Propone una query all'utente, che la inserisce nell'editor se vuole. */
    public static final String PROPOSE_QUERY = "propose_query";
    /** Le righe al massimo di {@link #SAMPLE_ROWS}. */
    public static final int MAX_SAMPLE_ROWS = PromptBuilder.MAX_SAMPLE_ROWS;

    private AgentTools() {}

    /** Gli strumenti, come li vede il modello. */
    public static List<ToolSpec> specs() {
        String table = "{\"type\":\"object\",\"properties\":{"
                + "\"schema\":{\"type\":\"string\",\"description\":\"Schema name, empty if the database has none\"},"
                + "\"table\":{\"type\":\"string\",\"description\":\"Table or view name\"}";
        return List.of(
                new ToolSpec(DESCRIBE_TABLE, "Read the columns, types, nullability and keys of a table or view. "
                        + "The user must allow the call.", table + "},\"required\":[\"table\"]}"),
                new ToolSpec(SAMPLE_ROWS, "Read up to " + MAX_SAMPLE_ROWS + " rows of a table or view. These are "
                        + "real data: the user must allow each call and may refuse.", table
                        + ",\"limit\":{\"type\":\"integer\",\"description\":\"Rows to read, at most "
                        + MAX_SAMPLE_ROWS + "\"}},\"required\":[\"table\"]}"),
                new ToolSpec(PROPOSE_QUERY, "Show a SQL query to the user, who may insert it into the editor. "
                        + "The query is never executed by this tool.", "{\"type\":\"object\",\"properties\":{"
                        + "\"sql\":{\"type\":\"string\"},\"explanation\":{\"type\":\"string\"}},"
                        + "\"required\":[\"sql\"]}"));
    }
}
