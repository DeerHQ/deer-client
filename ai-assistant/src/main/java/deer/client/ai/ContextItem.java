package deer.client.ai;

/**
 * Un elemento del contesto della conversazione che l'utente ha aggiunto, per
 * esempio trascinandolo nel pannello: la struttura di una tabella o vista, o
 * il contenuto di un file. Si vede come un'etichetta che si può togliere.
 *
 * @param kind che cosa è
 * @param label il nome mostrato sull'etichetta
 * @param text il testo che parte al provider
 */
public record ContextItem(Kind kind, String label, String text) {

    /** Che cosa è. */
    public enum Kind {
        /** La struttura di una tabella o vista: nomi, tipi, nullabilità e chiavi, senza righe. */
        TABLE,
        /** Il contenuto di un file di testo. */
        FILE
    }

    /** I caratteri al massimo del contenuto di un file: un file di testo da 1 MB ci sta tutto (ADR 0013). */
    public static final int MAX_FILE_CHARS = 1 << 20;

    /** Mai {@code null}; un file troppo lungo si tronca. */
    public ContextItem {
        label = label == null ? "" : label;
        text = text == null ? "" : text;
        if (kind == Kind.FILE && text.length() > MAX_FILE_CHARS) {
            text = text.substring(0, MAX_FILE_CHARS) + "\n[… truncated]";
        }
    }

    /** Una tabella del contesto, con il testo che {@link PromptBuilder#schema} darebbe per lei sola. */
    public static ContextItem table(String dialect, SchemaContext.Table table) {
        String text = PromptBuilder.schema(new SchemaContext(dialect, java.util.List.of(table), java.util.Map.of(),
                false));
        // Il dialetto è già nelle istruzioni: qui resta la tabella.
        int at = text.indexOf("\n\n");
        return new ContextItem(Kind.TABLE, table.qualifiedName(), at < 0 ? text : text.substring(at + 2));
    }

    /** Il testo del contesto, come parte nelle istruzioni. */
    public static String render(java.util.List<ContextItem> items) {
        StringBuilder out = new StringBuilder();
        for (ContextItem i : items) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            if (i.kind() == Kind.FILE) {
                out.append("File ").append(i.label()).append(":\n```\n").append(i.text().strip()).append("\n```");
            } else {
                out.append(i.text().strip());
            }
        }
        return out.toString();
    }
}
