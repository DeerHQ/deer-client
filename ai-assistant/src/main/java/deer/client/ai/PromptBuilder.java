package deer.client.ai;

import java.util.List;

/**
 * Costruisce i prompt dai metadati scelti. Il testo prodotto è esattamente
 * quello che parte: l'anteprima lo mostra uguale. Le righe di dati entrano
 * solo se {@link SchemaContext#includeRows()} è vero, e solo per le tabelle
 * scelte.
 */
public final class PromptBuilder {
    /** Le righe di esempio al massimo per tabella. */
    public static final int MAX_SAMPLE_ROWS = 5;
    /** I caratteri al massimo di un valore di esempio. */
    public static final int MAX_VALUE_CHARS = 80;

    private final String answerLanguage;

    /**
     * @param answerLanguage la lingua delle spiegazioni, per esempio {@code Italian}
     */
    public PromptBuilder(String answerLanguage) {
        this.answerLanguage = answerLanguage == null || answerLanguage.isBlank() ? "English" : answerLanguage;
    }

    /** Il prompt che chiede una query a partire da una richiesta in linguaggio naturale. */
    public AiPrompt generate(SchemaContext context, String request) {
        String system = "You write SQL for the " + context.dialect() + " dialect. "
                + "Use only the tables and columns described in the schema the user gives you; "
                + "if the request needs something that is not there, say so in an SQL comment. "
                + "Reply with exactly one SQL statement inside a ```sql code block and nothing else. "
                + "Comments inside the SQL are in " + answerLanguage + ". "
                + "The statement is not executed automatically: the user reviews it first.";
        String user = schema(context) + "\n\nRequest:\n" + (request == null ? "" : request.strip());
        return new AiPrompt(system, user, AiPrompt.DEFAULT_MAX_TOKENS);
    }

    /** Il prompt che chiede di spiegare una query. */
    public AiPrompt explain(SchemaContext context, String sql) {
        String system = "You explain SQL queries written in the " + context.dialect() + " dialect to a database user. "
                + "Answer in " + answerLanguage + ", concisely: what the query returns, how it filters, joins and "
                + "groups, and any correctness or performance concern. Use the schema only as context. "
                + "Do not rewrite the query unless it is wrong.";
        String user = schema(context) + "\n\nQuery:\n```sql\n" + (sql == null ? "" : sql.strip()) + "\n```";
        return new AiPrompt(system, user, AiPrompt.DEFAULT_MAX_TOKENS);
    }

    /** La lingua delle risposte, per esempio {@code Italian}. */
    public String answerLanguage() {
        return answerLanguage;
    }

    /**
     * Le istruzioni della conversazione nel pannello AI.
     *
     * @param dialect il nome del dialetto della connessione
     * @param context il contesto scelto dall'utente (tabelle, file), già come testo; vuoto se non c'è
     * @param tools vero se il modello può chiedere di usare gli strumenti
     */
    public String chatSystem(String dialect, String context, boolean tools) {
        StringBuilder s = new StringBuilder("You are the SQL assistant of Deer Client, a desktop database client. ")
                .append("The connection uses the ").append(dialect == null || dialect.isBlank() ? "SQL" : dialect)
                .append(" dialect. Answer in ").append(answerLanguage).append(", concisely. ")
                .append("Put every SQL statement in a ```sql code block. You never run SQL: the user reviews ")
                .append("and runs it, so never claim that a statement was executed. ")
                .append("Use only the tables and columns you are given; if something is missing, say so.");
        if (tools) {
            s.append(" You may call the tools to read table structures, to read a few sample rows (the user ")
                    .append("must allow each call) or to propose a query; call a tool only when it helps.");
        }
        if (context != null && !context.isBlank()) {
            s.append("\n\nContext chosen by the user:\n").append(context.strip());
        }
        return s.toString();
    }

    /**
     * Il prompt di una richiesta scritta nell'editor come {@code -- @ai}: la
     * risposta è una sola istruzione, che diventa una proposta.
     *
     * @param context il contesto scelto dall'utente come testo; vuoto se non c'è
     */
    public AiPrompt inline(String dialect, String context, String request) {
        String system = "You write SQL for the " + (dialect == null || dialect.isBlank() ? "SQL" : dialect)
                + " dialect inside a SQL editor. Reply with exactly one SQL statement inside a ```sql code block "
                + "and nothing else. Comments inside the SQL are in " + answerLanguage + ". "
                + "The statement is a suggestion: the user accepts or rejects it, and runs it.";
        String user = (context == null || context.isBlank() ? "SQL dialect: " + dialect : context.strip())
                + "\n\nRequest:\n" + (request == null ? "" : request.strip());
        return new AiPrompt(system, user, AiPrompt.DEFAULT_MAX_TOKENS);
    }

    /** Il prompt che chiede di correggere un'istruzione fallita, dato l'errore del database. */
    public AiPrompt fixError(SchemaContext context, String sql, String error) {
        String system = "You fix SQL statements written in the " + context.dialect() + " dialect. "
                + "Given a statement, the error the database returned and the structure of the tables it uses, "
                + "reply with the corrected statement inside one ```sql code block, followed by one short "
                + "sentence in " + answerLanguage + " that says what was wrong. Change only what the error "
                + "requires. The fix is a suggestion: the user reviews it and runs it.";
        String user = schema(context) + "\n\nStatement:\n```sql\n" + (sql == null ? "" : sql.strip())
                + "\n```\n\nError:\n" + (error == null ? "" : error.strip());
        return new AiPrompt(system, user, AiPrompt.DEFAULT_MAX_TOKENS);
    }

    /** Le modifiche al massimo che si chiedono per una query lenta. */
    public static final int MAX_PROPOSALS = 3;

    /**
     * Il prompt che chiede di rendere più veloce una query, con ciò che il
     * database ne sa. La risposta si legge con {@link ReplyParser#proposals}.
     *
     * @param plan il piano stimato, un passo per riga; vuoto se non si può leggere
     * @param tables righe e indici delle tabelle lette; vuoto se non si sanno
     */
    public AiPrompt optimize(SchemaContext context, String sql, String plan, String tables) {
        String system = "You make SQL queries written in the " + context.dialect() + " dialect faster. "
                + "Answer in " + answerLanguage + ". First say in a few plain sentences why the query is slow, "
                + "referring to the execution plan if there is one. Then propose at most " + MAX_PROPOSALS
                + " alternative changes, the most useful first: a rewritten query or a CREATE INDEX statement. "
                + "Before each one write one sentence with its reason, then exactly one statement inside a "
                + "```sql code block. A rewritten query must return the same columns and the same rows as the "
                + "original, duplicates and NULLs included, must be complete, and keeps bind parameters as they are. Do not propose an index that "
                + "already exists. Use only the tables and columns you are given. If the query is already fine, "
                + "say so and write no code block. Nothing is executed: the user reviews every change.";
        StringBuilder user = new StringBuilder(schema(context)).append("\n\nQuery:\n```sql\n")
                .append(sql == null ? "" : sql.strip()).append("\n```");
        if (tables != null && !tables.isBlank()) {
            user.append("\n\nRows and indexes:\n").append(tables.strip());
        }
        user.append("\n\nEstimated execution plan:\n")
                .append(plan == null || plan.isBlank() ? "not available" : plan.strip());
        return new AiPrompt(system, user.toString(), AiPrompt.DEFAULT_MAX_TOKENS);
    }

    /**
     * Il prompt che chiede di spiegare un oggetto del database dal suo DDL.
     *
     * @param kind il tipo di oggetto, per esempio {@code TABLE}
     * @param name il nome con lo schema
     * @param ddl la definizione
     * @param references gli oggetti che lo usano o che usa, una riga ciascuno; vuoto se non ce ne sono
     */
    public AiPrompt describeObject(String dialect, String kind, String name, String ddl, String references) {
        String system = "You explain database objects written in the " + dialect + " dialect. Answer in "
                + answerLanguage + ". Start with one sentence of at most 200 characters that says what the object "
                + "is for (it may become the object's COMMENT), then a short explanation of its columns or "
                + "logic, keys and relations. Do not invent business meaning that the names do not suggest.";
        StringBuilder user = new StringBuilder("Object: ").append(kind).append(' ').append(name)
                .append("\n\nDefinition:\n```sql\n").append(ddl == null ? "" : ddl.strip()).append("\n```");
        if (references != null && !references.isBlank()) {
            user.append("\n\nReferences:\n").append(references.strip());
        }
        return new AiPrompt(system, user.toString(), AiPrompt.DEFAULT_MAX_TOKENS);
    }

    /** Il contesto dello schema, come testo: dialetto, tabelle, colonne, chiavi e, col consenso, righe. */
    public static String schema(SchemaContext context) {
        StringBuilder out = new StringBuilder();
        out.append("SQL dialect: ").append(context.dialect()).append('\n');
        if (context.tables().isEmpty()) {
            out.append("Schema: no tables selected.");
            return out.toString();
        }
        out.append("Schema:");
        for (SchemaContext.Table t : context.tables()) {
            out.append("\n\n");
            note(out, "", t.note());
            out.append(t.view() ? "VIEW " : "TABLE ").append(t.qualifiedName()).append(" (");
            for (int i = 0; i < t.columns().size(); i++) {
                SchemaContext.Column c = t.columns().get(i);
                out.append(i == 0 ? "\n" : ",\n");
                note(out, "  ", c.note());
                out.append("  ").append(c.name()).append(' ').append(c.type());
                if (!c.nullable()) {
                    out.append(" NOT NULL");
                }
            }
            if (!t.primaryKey().isEmpty()) {
                out.append(",\n  PRIMARY KEY (").append(String.join(", ", t.primaryKey())).append(')');
            }
            for (SchemaContext.ForeignKey fk : t.foreignKeys()) {
                out.append(",\n  FOREIGN KEY (").append(String.join(", ", fk.columns())).append(") REFERENCES ")
                        .append(fk.refTable()).append(" (").append(String.join(", ", fk.refColumns())).append(')');
            }
            out.append("\n)");
            SchemaContext.Rows rows = context.includeRows() ? context.samples().get(t.qualifiedName()) : null;
            if (rows != null && !rows.rows().isEmpty()) {
                List<List<String>> some = rows.rows().subList(0, Math.min(MAX_SAMPLE_ROWS, rows.rows().size()));
                out.append("\nSample rows of ").append(t.qualifiedName()).append(" (").append(some.size())
                        .append("):\n  ").append(String.join(" | ", rows.columns()));
                for (List<String> r : some) {
                    out.append("\n  ").append(String.join(" | ", r.stream().map(PromptBuilder::value).toList()));
                }
            }
        }
        return out.toString();
    }

    /** I caratteri al massimo di una nota sugli oggetti nel contesto. */
    public static final int MAX_NOTE_CHARS = 600;

    /**
     * Una nota scritta dall'utente su una tabella o colonna, come commento SQL
     * sopra la riga: una riga {@code --} per riga di testo, accorciata.
     */
    private static void note(StringBuilder out, String indent, String note) {
        if (note == null || note.isBlank()) {
            return;
        }
        String text = note.strip();
        if (text.length() > MAX_NOTE_CHARS) {
            text = text.substring(0, MAX_NOTE_CHARS - 1).strip() + "…";
        }
        boolean first = true;
        for (String line : text.split("\\R")) {
            if (!line.isBlank()) {
                out.append(indent).append(first ? "-- note: " : "--   ").append(line.strip()).append('\n');
                first = false;
            }
        }
    }

    private static String value(String v) {
        if (v == null) {
            return "NULL";
        }
        String one = v.replace('\n', ' ').replace('\r', ' ');
        return one.length() > MAX_VALUE_CHARS ? one.substring(0, MAX_VALUE_CHARS - 1) + "…" : one;
    }
}
