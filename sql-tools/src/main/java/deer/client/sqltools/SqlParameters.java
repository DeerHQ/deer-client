package deer.client.sqltools;

import deer.client.core.ExplainedArgumentException;
import deer.client.core.Explanation;
import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlKeywords;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Trova e sostituisce i parametri di un testo SQL: {@code :nome}, {@code ?}
 * posizionali e {@code ${nome}}. Ignora ciò che sta in stringhe (anche
 * dollar-quoted), commenti e identificatori tra virgolette, i cast
 * PostgreSQL {@code ::tipo}, le assegnazioni PL/SQL {@code :=}, i record
 * {@code :new.} e {@code :old.} dei trigger Oracle, i due punti delle
 * strutture ({@code {'a':b}} e {@code JSON_OBJECT('a':b)}) e degli intervalli di
 * array ({@code [1:n]}), e gli operatori di PostgreSQL che contengono un
 * {@code ?}.
 */
public final class SqlParameters {
    /** I dialetti in cui nessuna impostazione del server fa della barra rovesciata un escape. */
    private static final Set<SqlFlavor> PLAIN_BACKSLASH = Set.of(SqlFlavor.SQLITE, SqlFlavor.ORACLE,
            SqlFlavor.SQLSERVER);
    /**
     * Parole che il lexer non conosce come chiave e dopo cui, staccato, viene
     * un valore: lì {@code ?} e {@code :nome} sono parametri.
     */
    private static final Set<String> BEFORE_VALUE = Set.of("DATE", "DIV", "ESCAPE", "FIRST", "GLOB", "GROUPS",
            "INTERVAL", "MOD", "NEXT", "OVERLAPS", "RANGE", "REGEXP", "RLIKE", "TIME", "TIMESTAMP", "TIMESTAMPTZ",
            "TOP", "VALUE", "XOR", "ZONE");
    /** Parole che aprono una sequenza JDBC, come in {@code {d :giorno}}. */
    private static final Set<String> JDBC_ESCAPES = Set.of("CALL", "D", "ESCAPE", "FN", "T", "TS");
    /** Parole chiave che sono un valore, o ne chiudono uno. */
    private static final Set<String> VALUE_KEYWORDS = Set.of("END", "FALSE", "NULL", "TRUE");
    /** Parole chiave con cui comincia un valore. */
    private static final Set<String> VALUE_STARTS = Set.of("CASE", "FALSE", "LEFT", "NULL", "REPLACE", "RIGHT",
            "TRUE");
    private static final Set<String> JSON_CONSTRUCTORS = Set.of("JSON_OBJECT", "JSON_OBJECTAGG");

    private SqlParameters() {}

    /**
     * Trova i parametri nell'ordine in cui compaiono.
     *
     * @param sql il testo SQL
     * @param flavor il dialetto, che decide che cosa è una stringa o un identificatore
     * @return i parametri trovati; i {@code ?} hanno per nome la loro posizione, a partire da {@code "1"}
     */
    public static List<Parameter> find(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql);
        List<Parameter> found = new ArrayList<>();
        Context context = new Context(tokens);
        int positional = 0;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (isBlank(t)) {
                continue;
            }
            if (t.type() == TokenType.PARAMETER) {
                boolean parameter = true;
                if (t.text().equals("?")) {
                    int end = flavor.dollarQuotes() ? context.questionOperatorEnd(sql, i) : i;
                    if (end > i) {
                        parameter = false;
                        i = end - 1;
                    } else {
                        positional++;
                        found.add(new Parameter(Integer.toString(positional), t.start(), t.end()));
                    }
                } else if (t.text().startsWith(":")) {
                    if (context.isSeparator(t)) {
                        parameter = false;
                    } else if (!isTriggerRecord(sql, t)) {
                        found.add(new Parameter(t.text().substring(1), t.start(), t.end()));
                    }
                }
                context.accept(i, parameter);
            } else {
                int close = startsTemplate(sql, t) ? templateEnd(tokens, i) : -1;
                if (close >= 0) {
                    Token last = tokens.get(close);
                    int start = t.end() - 1;
                    String name = sql.substring(start + 2, last.start());
                    found.add(new Parameter(name, start, last.end()));
                    i = close;
                }
                context.accept(i, close >= 0);
            }
        }
        return found;
    }

    /**
     * Sostituisce ogni parametro con il letterale SQL del suo valore. Uno stesso
     * nome ripetuto riceve lo stesso valore; i {@code ?} si cercano con la loro
     * posizione ({@code "1"}, {@code "2"}...).
     *
     * @param sql il testo SQL
     * @param flavor il dialetto
     * @param values i valori, per nome di parametro
     * @return il testo con i letterali al posto dei parametri
     * @throws IllegalArgumentException se manca il valore di un parametro, o se una
     *     stringa non si può scrivere in modo sicuro nel dialetto
     */
    public static String substitute(String sql, SqlFlavor flavor, Map<String, ParamValue> values) {
        return substituteWithOffsets(sql, flavor, values).sql();
    }

    /**
     * Sostituisce i parametri e conserva le posizioni dei letterali nel testo prodotto,
     * per riferire al testo originale le posizioni indicate dal database.
     */
    public static Substitution substituteWithOffsets(String sql, SqlFlavor flavor, Map<String, ParamValue> values) {
        List<Parameter> parameters = find(sql, flavor);
        if (parameters.isEmpty()) {
            return Substitution.unchanged(sql);
        }
        StringBuilder out = new StringBuilder(sql.length() + 16);
        List<Replacement> replacements = new ArrayList<>();
        int at = 0;
        for (Parameter p : parameters) {
            ParamValue value = values.get(p.name());
            if (value == null) {
                throw new IllegalArgumentException("Manca il valore del parametro " + p.name());
            }
            out.append(sql, at, p.start());
            int start = out.length();
            String literal = literal(value, flavor);
            if (!literal.isEmpty() && !out.isEmpty() && needsSpace(out.charAt(out.length() - 1), literal.charAt(0))) {
                out.append(' ');
            }
            out.append(literal);
            if (!literal.isEmpty() && p.end() < sql.length()
                    && needsSpace(literal.charAt(literal.length() - 1), sql.charAt(p.end()))) {
                out.append(' ');
            }
            if (!out.substring(start).equals(sql.substring(p.start(), p.end()))) {
                replacements.add(new Replacement(start, out.length(), p.start(), p.end()));
            }
            at = p.end();
        }
        out.append(sql, at, sql.length());
        return new Substitution(out.toString(), replacements);
    }

    private record Replacement(int start, int end, int originalStart, int originalEnd) {}

    public static final class Substitution {
        /** Un tratto nel testo originale, con il limite finale escluso. */
        public record Range(int start, int end) {}

        private final String sql;
        private final List<Replacement> replacements;

        private Substitution(String sql, List<Replacement> replacements) {
            this.sql = sql;
            this.replacements = List.copyOf(replacements);
        }

        public static Substitution unchanged(String sql) {
            return new Substitution(sql, List.of());
        }

        public String sql() {
            return sql;
        }

        public boolean changed() {
            return !replacements.isEmpty();
        }

        /** Un tratto dentro un letterale inserito indica tutto il suo parametro. */
        public Range originalRange(int start, int end) {
            return new Range(originalOffset(start, false), originalOffset(end, true));
        }

        private int originalOffset(int offset, boolean endOfRange) {
            int shift = 0;
            for (Replacement replacement : replacements) {
                if (offset < replacement.start() || endOfRange && offset == replacement.start()) {
                    break;
                }
                if (offset < replacement.end()) {
                    return endOfRange ? replacement.originalEnd() : replacement.originalStart();
                }
                shift = replacement.originalEnd() - replacement.end();
            }
            return offset + shift;
        }
    }

    /**
     * Il letterale SQL di un valore.
     *
     * @param value il valore
     * @param flavor il dialetto
     * @return il letterale: {@code NULL}, il numero (tra parentesi se ha un segno,
     *     perché non formi un commento con un {@code -} precedente), la stringa tra
     *     apici o il testo grezzo
     * @throws IllegalArgumentException se una stringa non si può scrivere in modo
     *     sicuro nel dialetto
     */
    public static String literal(ParamValue value, SqlFlavor flavor) {
        return switch (value) {
            case ParamValue.NullValue n -> "NULL";
            case ParamValue.NumberValue n -> n.text().startsWith("-") || n.text().startsWith("+")
                    ? "(" + n.text() + ")"
                    : n.text();
            case ParamValue.StringValue s -> quote(s.text(), flavor);
            case ParamValue.RawValue r -> r.text();
        };
    }

    private static String quote(String text, SqlFlavor flavor) {
        if (text.indexOf('\0') >= 0) {
            throw new ExplainedArgumentException(Explanation.of(SqlProblem.NULL_CHARACTER));
        }
        String doubled = text.replace("'", "''");
        // Dove la barra è un escape raddoppiare gli apici non basta, e una modalità del server che lo
        // spegne (NO_BACKSLASH_ESCAPES) da qui non si vede: si rifiuta sempre.
        if (flavor.backslashEscapes() && text.indexOf('\\') >= 0) {
            throw new ExplainedArgumentException(Explanation.of(SqlProblem.BACKSLASH));
        }
        // Altrove il server potrebbe leggerla lo stesso come escape (standard_conforming_strings spento,
        // un motore ignoto dietro il JDBC generico). Il letterale si chiude comunque nello stesso punto
        // se nessuna barra precede un apice, compreso quello di chiusura.
        if (!PLAIN_BACKSLASH.contains(flavor) && (text.contains("\\'") || text.endsWith("\\"))) {
            if (!flavor.dollarQuotes()) {
                throw new ExplainedArgumentException(Explanation.of(SqlProblem.BACKSLASH));
            }
            // In E'...' la barra è un escape qualunque sia l'impostazione del server.
            return "E'" + doubled.replace("\\", "\\\\") + "'";
        }
        return "'" + doubled + "'";
    }

    private static boolean isBlank(Token t) {
        return t.type() == TokenType.WHITESPACE || t.type() == TokenType.COMMENT;
    }

    /**
     * Che cosa c'è prima del token in esame. Un parametro è un valore, e un
     * valore non viene mai subito dopo un altro: lì {@code ?} è un operatore,
     * e i due punti separano una chiave o gli estremi di un intervallo.
     */
    private static final class Context {
        private final List<Token> tokens;
        /** Le parentesi aperte: {@code (}, {@code [}, {@code &#123;}, o {@code :} per quella di un costruttore JSON. */
        private final Deque<Character> groups = new ArrayDeque<>();
        /** L'ultimo token che non è spazio né commento, {@code null} all'inizio. */
        private Token last;
        /** Vero se con {@link #last} finisce un valore. */
        private boolean value;
        /** Vero se prima di {@link #last} finiva un valore. */
        private boolean valueBefore;

        Context(List<Token> tokens) {
            this.tokens = tokens;
        }

        /** Registra il token {@code i}; {@code parameter} se è, o chiude, un parametro. */
        void accept(int i, boolean parameter) {
            Token t = tokens.get(i);
            boolean ends = parameter || endsValue(t);
            if (!parameter) {
                switch (t.text()) {
                    case "(" -> groups.push(last != null
                            && JSON_CONSTRUCTORS.contains(last.text().toUpperCase(Locale.ROOT)) ? ':' : '(');
                    case "[", "{" -> groups.push(t.text().charAt(0));
                    case ")", "]", "}" -> groups.poll();
                    case ";" -> groups.clear();
                    default -> { }
                }
            }
            valueBefore = value;
            value = ends;
            last = t;
        }

        private boolean endsValue(Token t) {
            return switch (t.type()) {
                case STRING, NUMBER, QUOTED_IDENTIFIER -> true;
                case OPERATOR -> t.text().equals(")") || t.text().equals("]") || t.text().equals("}");
                case IDENTIFIER, KEYWORD -> last != null && (last.text().equals(".") || last.text().equals(":"))
                        || wordEndsValue(t.text());
                // I due punti di una struttura con la parola che li segue; un operatore con il «?».
                case PARAMETER -> t.text().startsWith(":") && wordEndsValue(t.text().substring(1));
                default -> false;
            };
        }

        private boolean wordEndsValue(String text) {
            String word = text.toUpperCase(Locale.ROOT);
            if (last != null && last.text().equals("{") && JDBC_ESCAPES.contains(word)) {
                return false;
            }
            return VALUE_KEYWORDS.contains(word) || !SqlKeywords.isKeyword(word) && !BEFORE_VALUE.contains(word);
        }

        /** Vero se i due punti di {@code t} separano una chiave dal valore, o gli estremi di un intervallo. */
        boolean isSeparator(Token t) {
            if (last == null || groups.isEmpty() || groups.peek() == '(') {
                return false;
            }
            // Attaccata ai due punti anche una parola chiave è un nome: {data:x, type:y}.
            return value || last.end() == t.start()
                    && (last.type() == TokenType.KEYWORD || last.type() == TokenType.IDENTIFIER);
        }

        /**
         * L'indice dopo i {@code ?} di un operatore di PostgreSQL che comincia al token {@code i}
         * ({@code ?}, {@code ?|}, {@code ?&}, {@code @?}, anche con il {@code ??} del driver JDBC),
         * o {@code i} se quel {@code ?} è un parametro.
         */
        int questionOperatorEnd(String sql, int i) {
            if (last == null) {
                return i;
            }
            Token t = tokens.get(i);
            boolean doubled = i + 1 < tokens.size() && tokens.get(i + 1).text().equals("?")
                    && (operatorGoesOn(sql, i + 1) || startsValue(sql, next(i + 1)));
            int end = doubled ? i + 2 : i + 1;
            if (last.text().equals("@") && last.end() == t.start() && valueBefore) {
                return end;
            }
            if (value) {
                return operatorGoesOn(sql, end - 1) || startsValue(sql, next(end - 1)) ? end : i;
            }
            // Dopo una parola chiave usata come nome di colonna: un parametro non ha mai un testo accanto.
            Token after = next(end - 1);
            boolean word = last.type() == TokenType.KEYWORD || last.type() == TokenType.IDENTIFIER;
            return word && after != null && (after.type() == TokenType.STRING || after.type() == TokenType.PARAMETER
                    && after.text().startsWith(":")) ? end : i;
        }

        /** Vero se attaccato al token {@code i} c'è un altro carattere dello stesso operatore. */
        private boolean operatorGoesOn(String sql, int i) {
            int at = tokens.get(i).end();
            return at < sql.length() && "|&#-".indexOf(sql.charAt(at)) >= 0 && !sql.startsWith("--", at);
        }

        private Token next(int i) {
            for (int j = i + 1; j < tokens.size(); j++) {
                if (!isBlank(tokens.get(j))) {
                    return tokens.get(j);
                }
            }
            return null;
        }

        private static boolean startsValue(String sql, Token t) {
            return t != null && switch (t.type()) {
                case STRING, NUMBER, QUOTED_IDENTIFIER, IDENTIFIER, PARAMETER -> true;
                case KEYWORD -> VALUE_STARTS.contains(t.text().toUpperCase(Locale.ROOT));
                case OPERATOR -> t.text().equals("(") || t.text().equals("[");
                default -> startsTemplate(sql, t);
            };
        }
    }

    private static boolean isTriggerRecord(String sql, Token t) {
        String name = t.text().substring(1).toLowerCase(Locale.ROOT);
        return (name.equals("new") || name.equals("old")) && t.end() < sql.length() && sql.charAt(t.end()) == '.';
    }

    /**
     * Vero se il token finisce con il {@code $} di un {@code ${nome}}: il {@code $}
     * da solo, o attaccato alla fine di un identificatore come in {@code x${nome}}.
     */
    static boolean startsTemplate(String sql, Token t) {
        return (t.type() == TokenType.UNKNOWN || t.type() == TokenType.IDENTIFIER)
                && t.text().endsWith("$") && sql.startsWith("{", t.end());
    }

    /**
     * Indice del token che chiude il {@code ${nome}} il cui {@code $} termina il
     * token {@code dollar}, o -1 se non è un parametro.
     */
    static int templateEnd(List<Token> tokens, int dollar) {
        int expected = tokens.get(dollar).end();
        boolean hasName = false;
        for (int j = dollar + 1; j < tokens.size(); j++) {
            Token t = tokens.get(j);
            if (t.start() != expected) {
                return -1;
            }
            expected = t.end();
            if (j == dollar + 1) {
                if (!t.text().equals("{")) {
                    return -1;
                }
                continue;
            }
            if (t.text().equals("}")) {
                return hasName ? j : -1;
            }
            boolean namePart = t.type() == TokenType.IDENTIFIER || t.type() == TokenType.KEYWORD
                    || t.type() == TokenType.NUMBER || t.text().equals(".") || t.text().equals("-");
            if (!namePart) {
                return -1;
            }
            hasName = true;
        }
        return -1;
    }

    /** Ai bordi di una sostituzione due parole possono fondersi e due segni meno aprire un commento. */
    private static boolean needsSpace(char left, char right) {
        return left == '-' && right == '-' || isWordChar(left) && isWordChar(right);
    }

    private static boolean isWordChar(char c) {
        return Character.isLetterOrDigit(c) || c == '_' || c == '$' || c == '#' || c == '\'';
    }
}
