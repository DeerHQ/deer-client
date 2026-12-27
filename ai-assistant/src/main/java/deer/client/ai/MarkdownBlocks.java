package deer.client.ai;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Divide il testo di una risposta in paragrafi e blocchi di codice
 * ({@code ```lingua ... ```}), per mostrare i blocchi SQL con i loro pulsanti.
 * Un blocco aperto e non ancora chiuso (la risposta sta arrivando) è un
 * blocco anche lui.
 */
public final class MarkdownBlocks {
    private MarkdownBlocks() {}

    /**
     * Un pezzo della risposta.
     *
     * @param code vero per un blocco di codice
     * @param language la lingua del blocco, minuscola; vuota per il testo e per i blocchi senza lingua
     * @param text il contenuto, senza i delimitatori
     * @param closed falso per un blocco di codice non ancora chiuso
     */
    public record Block(boolean code, String language, String text, boolean closed) {
        /** Vero per un blocco SQL, o per un blocco senza lingua che sembra SQL. */
        public boolean sql() {
            if (!code) {
                return false;
            }
            if (language.endsWith("sql")) {
                return true;
            }
            if (!language.isEmpty()) {
                return false;
            }
            String first = text.stripLeading().toUpperCase(Locale.ROOT);
            for (String k : List.of("SELECT", "WITH", "INSERT", "UPDATE", "DELETE", "CREATE", "ALTER", "DROP",
                    "COMMENT", "EXPLAIN", "MERGE")) {
                if (first.startsWith(k)) {
                    return true;
                }
            }
            return false;
        }
    }

    /** I pezzi della risposta, nell'ordine. I paragrafi vuoti non ci sono. */
    public static List<Block> parse(String reply) {
        List<Block> out = new ArrayList<>();
        if (reply == null || reply.isEmpty()) {
            return out;
        }
        String[] lines = reply.split("\n", -1);
        StringBuilder text = new StringBuilder();
        StringBuilder code = null;
        String language = "";
        for (String raw : lines) {
            String line = raw.endsWith("\r") ? raw.substring(0, raw.length() - 1) : raw;
            String trimmed = line.strip();
            if (code == null && trimmed.startsWith("```")) {
                addText(out, text);
                code = new StringBuilder();
                language = trimmed.substring(3).strip().toLowerCase(Locale.ROOT);
                continue;
            }
            if (code != null && trimmed.equals("```")) {
                out.add(new Block(true, language, strip(code), true));
                code = null;
                language = "";
                continue;
            }
            StringBuilder target = code != null ? code : text;
            if (!target.isEmpty()) {
                target.append('\n');
            }
            target.append(line);
        }
        if (code != null) {
            out.add(new Block(true, language, strip(code), false));
        } else {
            addText(out, text);
        }
        return out;
    }

    /** I blocchi SQL della risposta. */
    public static List<String> sqlBlocks(String reply) {
        return parse(reply).stream().filter(Block::sql).map(Block::text).toList();
    }

    private static void addText(List<Block> out, StringBuilder text) {
        String t = text.toString().strip();
        if (!t.isEmpty()) {
            out.add(new Block(false, "", t, true));
        }
        text.setLength(0);
    }

    private static String strip(StringBuilder code) {
        String s = code.toString();
        // Solo le righe vuote ai lati: il rientro della prima riga resta.
        return s.replaceAll("^(\\s*\\n)+", "").stripTrailing();
    }
}
