package deer.client.engine.project;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

/** Gli oggetti che un file SQL crea e quelli che nomina, letti dai token. */
public final class SqlObjects {
    private static final Set<String> KINDS = Set.of("table", "view", "procedure", "proc", "function", "sequence",
            "trigger", "synonym", "type");

    private SqlObjects() {}

    /**
     * Un nome in un file.
     *
     * @param database il database o il server, vuoto di solito
     * @param schema lo schema, vuoto se non scritto
     * @param name il nome
     * @param line la riga, da 1
     */
    public record Name(String database, String schema, String name, int line) {
        public String shown() {
            return schema.isEmpty() ? name : schema + "." + name;
        }
    }

    /** Ciò che un file crea e ciò che usa. */
    public record Facts(List<Name> declared, List<Name> references) {}

    private static List<Token> significant(String text, SqlFlavor flavor) {
        return new SqlLexer(flavor).tokenize(text).stream().filter(Token::significant).toList();
    }

    private static String word(List<Token> t, int i) {
        return i >= 0 && i < t.size() ? t.get(i).text().toLowerCase(Locale.ROOT) : "";
    }

    private static boolean isName(Token t) {
        if (t.type() == TokenType.IDENTIFIER || t.type() == TokenType.QUOTED_IDENTIFIER) {
            return true;
        }
        // Le parentesi quadre possono arrivare come un token di altro tipo.
        return t.text().startsWith("[") && t.text().endsWith("]");
    }

    private static String plain(String s) {
        if (s.length() > 1 && (s.startsWith("[") || s.startsWith("\"") || s.startsWith("`"))) {
            return s.substring(1, s.length() - 1);
        }
        return s;
    }

    public static Facts read(String text, SqlFlavor flavor) {
        List<Token> t = significant(text, flavor);
        int[] starts = text.lines().count() == 0 ? new int[0] : lineStarts(text);
        List<Name> declared = new ArrayList<>();
        List<Name> references = new ArrayList<>();
        // Alias, CTE e cursori: nomi che non sono oggetti del database.
        Set<String> local = new HashSet<>(Set.of("inserted", "deleted"));
        for (int i = 0; i < t.size(); i++) {
            String w = word(t, i);
            if (w.equals("as") && word(t, i + 1).equals("(") && i > 0 && isName(t.get(i - 1))) {
                local.add(plain(word(t, i - 1)));
            }
            if (w.equals("cursor") && i > 0) {
                local.add(plain(word(t, i - 1)));
            }
            if (w.equals("create") || w.equals("alter") && !word(t, i + 1).equals("table")) {
                int j = i + 1;
                if (word(t, j).equals("or")) {
                    j += 2;
                }
                if (KINDS.contains(word(t, j))) {
                    j++;
                    if (word(t, j).equals("if")) {
                        j += 3;
                    }
                    Name n = name(t, j, starts);
                    if (n != null) {
                        declared.add(n);
                    }
                }
                continue;
            }
            boolean from = w.equals("from") || w.equals("join");
            boolean table = from || w.equals("references") || w.equals("into") || w.equals("update")
                    || w.equals("exec") || w.equals("execute");
            if (w.equals("table") && word(t, i - 1).equals("alter") || w.equals("on") && isIndexOrTrigger(t, i)) {
                table = true;
            }
            if (!table || word(t, i - 1).equals("distinct")) {
                continue;
            }
            Name n = name(t, i + 1, starts);
            if (n == null) {
                continue;
            }
            int after = end(t, i + 1);
            if (from) {
                int alias = word(t, after).equals("as") ? after + 1 : after;
                if (alias < t.size() && isName(t.get(alias))) {
                    local.add(plain(word(t, alias)));
                }
                // «FROM funzione(…)» senza schema è quasi sempre una funzione del motore.
                if (word(t, after).equals("(") && n.schema().isEmpty()) {
                    continue;
                }
            }
            references.add(n);
        }
        references.removeIf(n -> n.schema().isEmpty() && local.contains(n.name().toLowerCase(Locale.ROOT)));
        return new Facts(declared, references);
    }

    private static boolean isIndexOrTrigger(List<Token> t, int on) {
        for (int i = on - 1; i >= Math.max(0, on - 12); i--) {
            String w = word(t, i);
            if (w.equals("index") || w.equals("trigger")) {
                return true;
            }
            if (w.equals(";") || w.equals("join") || w.equals("references") || w.equals("delete")
                    || w.equals("update")) {
                return false;
            }
        }
        return false;
    }

    private static Name name(List<Token> t, int i, int[] starts) {
        if (i >= t.size() || !isName(t.get(i))) {
            return null;
        }
        List<String> parts = new ArrayList<>();
        parts.add(plain(t.get(i).text()));
        int j = i + 1;
        while (word(t, j).equals(".") && j + 1 < t.size()) {
            boolean empty = word(t, j + 1).equals(".");
            parts.add(empty ? "" : plain(t.get(j + 1).text()));
            j += empty ? 1 : 2;
        }
        String last = parts.getLast();
        if (last.startsWith("#") || last.startsWith("@")) {
            return null;
        }
        String schema = parts.size() > 1 ? parts.get(parts.size() - 2) : "";
        String database = parts.size() > 2 ? parts.getFirst() : "";
        int line = java.util.Arrays.binarySearch(starts, t.get(i).start());
        return new Name(database, schema, last, line >= 0 ? line + 1 : -line - 1);
    }

    private static int end(List<Token> t, int i) {
        int j = i + 1;
        while (word(t, j).equals(".")) {
            j += word(t, j + 1).equals(".") ? 1 : 2;
        }
        return j;
    }

    private static int[] lineStarts(String text) {
        List<Integer> out = new ArrayList<>(List.of(0));
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) == '\n') {
                out.add(i + 1);
            }
        }
        return out.stream().mapToInt(Integer::intValue).toArray();
    }

    /**
     * Il testo ridotto a ciò che conta per un confronto: senza commenti, spazi,
     * separatori, parentesi quadre o virgolette intorno ai nomi e maiuscole
     * fuori dalle stringhe.
     */
    public static String normalized(String text, SqlFlavor flavor) {
        StringBuilder out = new StringBuilder();
        for (Token token : significant(text, flavor)) {
            String s = token.text();
            if (s.equals(";") || s.equalsIgnoreCase("go")) {
                continue;
            }
            out.append(token.type() == TokenType.STRING ? s : plain(s).toLowerCase(Locale.ROOT)).append(' ');
        }
        return out.toString().strip();
    }
}
