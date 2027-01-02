package deer.client.sqltools.editing;

/** Una query come stringa di un linguaggio, e la query ricavata dal codice che la contiene. */
public final class CodeStrings {
    /** I linguaggi offerti. */
    public enum Language {
        JAVA("Java"), CSHARP("C#"), PYTHON("Python"), JAVASCRIPT("JavaScript");

        private final String label;

        Language(String label) {
            this.label = label;
        }

        public String label() {
            return label;
        }
    }

    private CodeStrings() {}

    /** Una stringa per riga, unite come si fa in quel linguaggio. */
    public static String toCode(String sql, Language language) {
        String[] lines = sql.split("\n", -1);
        StringBuilder out = new StringBuilder(language == Language.PYTHON ? "(" : "");
        for (int i = 0; i < lines.length; i++) {
            boolean last = i == lines.length - 1;
            if (i > 0) {
                out.append(language == Language.PYTHON ? "\n " : " +\n");
            }
            out.append('"').append(lines[i].replace("\\", "\\\\").replace("\"", "\\\"").replace("\r", "\\r")
                    .replace("\t", "\\t")).append(last ? "" : "\\n").append('"');
        }
        return out.append(language == Language.PYTHON ? ")" : "").toString();
    }

    /**
     * Il testo delle stringhe trovate nel codice, unite. Nomi, operatori e commenti fra una stringa e
     * l'altra si ignorano.
     *
     * @return la query; vuota se non ci sono stringhe
     */
    public static String fromCode(String code) {
        StringBuilder out = new StringBuilder();
        int i = 0;
        int n = code.length();
        while (i < n) {
            char c = code.charAt(i);
            if (code.startsWith("//", i) || c == '#') {
                int end = code.indexOf('\n', i);
                i = end < 0 ? n : end;
            } else if (code.startsWith("/*", i)) {
                int end = code.indexOf("*/", i + 2);
                i = end < 0 ? n : end + 2;
            } else if (code.startsWith("\"\"\"", i) || code.startsWith("'''", i)) {
                int end = code.indexOf(code.substring(i, i + 3), i + 3);
                end = end < 0 ? n : end;
                unescape(code.substring(i + 3, end).replaceFirst("^\\r?\\n", "").stripIndent(), out);
                i = end + 3;
            } else if (c == '@' && i + 1 < n && code.charAt(i + 1) == '"') {
                // Stringa testuale di C#: le virgolette si raddoppiano.
                i += 2;
                while (i < n && (code.charAt(i) != '"' || i + 1 < n && code.charAt(i + 1) == '"')) {
                    out.append(code.charAt(i));
                    i += code.charAt(i) == '"' ? 2 : 1;
                }
                i++;
            } else if (c == '"' || c == '\'' || c == '`') {
                int end = i + 1;
                while (end < n && code.charAt(end) != c) {
                    end += code.charAt(end) == '\\' ? 2 : 1;
                }
                unescape(code.substring(i + 1, Math.min(end, n)), out);
                i = end + 1;
            } else {
                i++;
            }
        }
        return out.toString();
    }

    private static void unescape(String s, StringBuilder out) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c != '\\' || i + 1 == s.length()) {
                out.append(c);
                continue;
            }
            char next = s.charAt(++i);
            switch (next) {
                case 'n' -> out.append('\n');
                case 'r' -> out.append('\r');
                case 't' -> out.append('\t');
                case '\\', '"', '\'', '`' -> out.append(next);
                default -> out.append('\\').append(next);
            }
        }
    }
}
