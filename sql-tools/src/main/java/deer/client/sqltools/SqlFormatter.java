package deer.client.sqltools;

import deer.client.sql.SqlFlavor;
import deer.client.sql.SqlLexer;
import deer.client.sql.Token;
import deer.client.sql.TokenType;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;

/**
 * Formatta il testo SQL nello stile di DBeaver: parole chiave maiuscole, una
 * clausola per riga con il contenuto rientrato, una colonna per riga, le
 * condizioni {@code AND}/{@code OR} su righe nuove, sottoquery e {@code CASE}
 * rientrati.
 *
 * <p>Il formatter lavora sui token del {@link SqlLexer} e cambia soltanto gli
 * spazi tra un token e l'altro e le maiuscole delle parole chiave: stringhe,
 * identificatori tra virgolette, commenti e stringhe dollar-quoted restano
 * identici, e i token significativi restano nello stesso ordine. I blocchi
 * procedurali ({@code BEGIN ... END}, {@code DECLARE}, {@code DO} e i
 * {@code CREATE FUNCTION/PROCEDURE/TRIGGER/PACKAGE/TYPE BODY}) restano come
 * sono scritti. Le istruzioni di uno script restano separate da una riga
 * vuota. La formattazione è idempotente: formattare un testo già formattato
 * non lo cambia.
 */
public final class SqlFormatter {
    private static final Set<String> FUNCTION_KEYWORDS = Set.of("LEFT", "RIGHT", "REPLACE", "ROW", "IF", "ANY", "SOME");
    private static final Set<String> NON_OPERAND_KEYWORDS = Set.of("END", "NULL", "TRUE", "FALSE");
    private static final Set<String> NAME_KEYWORDS = Set.of("INTO", "TABLE", "VIEW");
    private static final Set<String> NAME_CONTINUE = Set.of("IF", "NOT", "EXISTS", "ONLY");
    private static final Set<String> JOIN_PREFIX = Set.of("NATURAL", "LEFT", "RIGHT", "FULL", "INNER", "CROSS",
            "OUTER");
    private static final Set<String> COMMA_BREAK = Set.of("SELECT", "FROM", "JOIN", "GROUP BY", "ORDER BY", "SET",
            "VALUES", "WITH");
    private static final Set<String> CONDITION_CLAUSES = Set.of("WHERE", "HAVING", "ON");
    private static final Set<String> QUERY_STARTS = Set.of("SELECT", "WITH", "INSERT", "UPDATE", "DELETE", "MERGE",
            "VALUES", "EXPLAIN");
    private static final Set<String> SUBQUERY_STARTS = Set.of("SELECT", "WITH", "VALUES");
    private static final Set<String> PROCEDURAL_OBJECTS = Set.of("FUNCTION", "PROCEDURE", "PACKAGE", "TRIGGER");
    private static final Set<String> PLAIN_OBJECTS = Set.of("TABLE", "VIEW", "INDEX", "SCHEMA", "SEQUENCE",
            "UNIQUE", "DATABASE", "USER", "ROLE", "MATERIALIZED", "TEMP", "TEMPORARY", "GLOBAL", "LOCAL");
    private static final Set<String> TRANSACTION_BEGIN = Set.of("TRANSACTION", "WORK", "ISOLATION", "READ",
            "DEFERRABLE", "NOT");
    private static final Set<String> END_SUFFIXES = Set.of("IF", "LOOP", "WHILE", "REPEAT", "FOR");
    private static final String OPERATOR_CHARS = "+-*/%=<>!|&^~:@#";

    private final FormatOptions options;
    /** Chi formatta i blocchi procedurali, o {@code null} per lasciarli come sono. */
    private final java.util.function.BiFunction<String, Integer, String> blocks;

    /** Un formatter con le opzioni predefinite, {@link FormatOptions#DEFAULT}. */
    public SqlFormatter() {
        this(FormatOptions.DEFAULT);
    }

    /**
     * Un formatter con le opzioni date.
     *
     * @param options le opzioni
     */
    public SqlFormatter(FormatOptions options) {
        this(options, null);
    }

    /** Con chi formatta un blocco: riceve il testo e la posizione in cui comincia. */
    SqlFormatter(FormatOptions options, java.util.function.BiFunction<String, Integer, String> blocks) {
        this.options = Objects.requireNonNull(options, "options");
        this.blocks = blocks;
    }

    /**
     * Le opzioni di questo formatter.
     *
     * @return le opzioni
     */
    public FormatOptions options() {
        return options;
    }

    /**
     * Formatta un testo SQL, anche con più istruzioni.
     *
     * @param sql il testo
     * @param flavor il dialetto, che decide che cosa è una stringa, un
     *     identificatore o un terminatore
     * @return il testo formattato; termina con un a capo solo se il testo dato terminava così
     */
    public String format(String sql, SqlFlavor flavor) {
        List<Token> tokens = new SqlLexer(flavor).tokenize(sql);
        List<Statement> statements = split(tokens, flavor);
        StringBuilder out = new StringBuilder(sql.length() + sql.length() / 4);
        for (Statement s : statements) {
            if (!out.isEmpty()) {
                out.append("\n\n");
            }
            out.append(formatStatement(sql, s, flavor));
        }
        boolean trailingNewline = !tokens.isEmpty() && tokens.getLast().type() == TokenType.WHITESPACE
                && tokens.getLast().text().endsWith("\n");
        if (!out.isEmpty() && trailingNewline) {
            out.append('\n');
        }
        return out.toString();
    }

    // --- Divisione in istruzioni ---------------------------------------------------------------

    /** Un'istruzione: token non bianchi, terminatore e commenti sulla riga del terminatore. */
    private static final class Statement {
        final List<Token> tokens = new ArrayList<>();
        final List<Boolean> ownLine = new ArrayList<>();
        final List<Token> trailing = new ArrayList<>();
        String terminator;
        boolean procedural;
        int depth;
        final List<String> head = new ArrayList<>();
        String lastWord;
    }

    private static List<Statement> split(List<Token> tokens, SqlFlavor flavor) {
        List<Statement> out = new ArrayList<>();
        Statement cur = new Statement();
        Statement closed = null;
        boolean newline = true;
        for (int i = 0; i < tokens.size(); i++) {
            Token t = tokens.get(i);
            if (t.type() == TokenType.WHITESPACE) {
                if (t.text().indexOf('\n') >= 0) {
                    newline = true;
                    closed = null;
                }
                continue;
            }
            boolean strayDivision = flavor.slashTerminator() && t.type() == TokenType.OPERATOR
                    && t.text().equals("/");
            if (closed != null && (t.type() == TokenType.COMMENT || strayDivision)) {
                closed.trailing.add(t);
                continue;
            }
            closed = null;
            if (t.type() == TokenType.SLASH_TERMINATOR) {
                cur.terminator = t.text();
                out.add(cur);
                cur = new Statement();
                newline = false;
                continue;
            }
            if (t.type() == TokenType.SEMICOLON
                    && (!cur.procedural || (!flavor.slashTerminator() && cur.depth <= 0))) {
                cur.terminator = ";";
                out.add(cur);
                closed = cur;
                cur = new Statement();
                newline = false;
                continue;
            }
            cur.ownLine.add(newline || cur.tokens.isEmpty());
            cur.tokens.add(t);
            newline = false;
            trackProcedural(cur, tokens, i, flavor);
        }
        if (!cur.tokens.isEmpty()) {
            out.add(cur);
        }
        return out;
    }

    private static void trackProcedural(Statement s, List<Token> tokens, int i, SqlFlavor flavor) {
        Token t = tokens.get(i);
        if (t.type() != TokenType.KEYWORD && t.type() != TokenType.IDENTIFIER) {
            if (s.head.isEmpty() && t.type() != TokenType.COMMENT) {
                s.head.add("");
            }
            return;
        }
        String word = t.text().toUpperCase(Locale.ROOT);
        if (s.head.size() < 6) {
            s.head.add(word);
            if (!s.procedural) {
                s.procedural = startsProcedural(s.head, tokens, i, flavor);
            }
        }
        if (!s.procedural) {
            return;
        }
        boolean afterEnd = "END".equals(s.lastWord);
        s.lastWord = word;
        if (word.equals("BEGIN") || (word.equals("CASE") && !afterEnd)) {
            s.depth++;
        } else if (word.equals("END") && s.depth > 0) {
            Token next = nextSignificant(tokens, i);
            boolean suffix = next != null && END_SUFFIXES.contains(next.text().toUpperCase(Locale.ROOT));
            if (!suffix) {
                s.depth--;
            }
        }
    }

    private static boolean startsProcedural(List<String> head, List<Token> tokens, int i, SqlFlavor flavor) {
        String first = head.getFirst();
        if (head.size() == 1) {
            if (first.equals("BEGIN")) {
                Token next = nextSignificant(tokens, i);
                boolean transaction = !flavor.slashTerminator() && (next == null
                        || next.type() == TokenType.SEMICOLON
                        || TRANSACTION_BEGIN.contains(next.text().toUpperCase(Locale.ROOT)));
                return !transaction;
            }
            return first.equals("DECLARE") || first.equals("DO");
        }
        if (!first.equals("CREATE")) {
            return false;
        }
        if (head.size() >= 2 && PLAIN_OBJECTS.contains(head.get(1))) {
            return false;
        }
        String last = head.getLast();
        return PROCEDURAL_OBJECTS.contains(last)
                || (last.equals("BODY") && head.get(head.size() - 2).equals("TYPE"));
    }

    private static Token nextSignificant(List<Token> tokens, int i) {
        for (int j = i + 1; j < tokens.size(); j++) {
            if (tokens.get(j).significant()) {
                return tokens.get(j);
            }
        }
        return null;
    }

    // --- Formattazione di un'istruzione --------------------------------------------------------

    private String formatStatement(String sql, Statement s, SqlFlavor flavor) {
        StringBuilder out = new StringBuilder();
        boolean lineComment = false;
        if (!s.tokens.isEmpty()) {
            if (s.procedural) {
                String raw = sql.substring(s.tokens.getFirst().start(), s.tokens.getLast().end());
                out.append(blocks == null ? raw : blocks.apply(raw, s.tokens.getFirst().start()));
                Token last = s.tokens.getLast();
                lineComment = last.type() == TokenType.COMMENT && isLineComment(last.text());
            } else {
                List<Atom> atoms = atoms(sql, s);
                Printer p = new Printer(options, atoms, flavor.slashTerminator(), flavor.batches());
                p.run();
                out.append(p.out);
                lineComment = atoms.getLast().lineComment();
            }
        }
        if (s.terminator != null) {
            if (!s.terminator.equals(";")) {
                if (!out.isEmpty()) {
                    out.append('\n');
                }
                // Lo «/» di Oracle o il GO di SQL Server valgono solo da soli sulla riga.
                out.append(s.terminator);
            } else {
                if (lineComment) {
                    out.append('\n');
                }
                out.append(';');
            }
        }
        for (Token c : s.trailing) {
            out.append(' ').append(c.text());
        }
        return out.toString();
    }

    /** Un elemento indivisibile della formattazione: un token, o più token che devono restare attaccati. */
    private static final class Atom {
        String text;
        TokenType type;
        final boolean comment;
        final boolean ownLine;
        /** Il primo token è sconosciuto: attaccato a quello prima si fonderebbe con lui. */
        boolean unknownStart;
        /** L'ultimo token è sconosciuto. */
        boolean unknownEnd;

        Atom(String text, TokenType type, boolean ownLine) {
            this.text = text;
            this.type = type;
            this.comment = type == TokenType.COMMENT;
            this.ownLine = ownLine;
        }

        String upper() {
            return type == TokenType.KEYWORD || type == TokenType.IDENTIFIER ? text.toUpperCase(Locale.ROOT) : "";
        }

        boolean is(String word) {
            return type == TokenType.KEYWORD && text.equalsIgnoreCase(word);
        }

        boolean isWord() {
            return type == TokenType.KEYWORD || type == TokenType.IDENTIFIER;
        }

        boolean isOperator() {
            return type == TokenType.OPERATOR && OPERATOR_CHARS.indexOf(text.charAt(0)) >= 0;
        }

        boolean lineComment() {
            return comment && isLineComment(text);
        }
    }

    /** Un commento che finisce con la riga: {@code --}, o il {@code #} di MySQL. */
    private static boolean isLineComment(String comment) {
        return comment.startsWith("--") || comment.startsWith("#");
    }

    private static List<Atom> atoms(String sql, Statement s) {
        List<Token> t = s.tokens;
        List<Atom> atoms = new ArrayList<>();
        int i = 0;
        while (i < t.size()) {
            Token tok = t.get(i);
            boolean own = s.ownLine.get(i);
            if (SqlParameters.startsTemplate(sql, tok)) {
                int close = SqlParameters.templateEnd(t, i);
                if (close >= 0) {
                    atoms.add(new Atom(sql.substring(tok.start(), t.get(close).end()), TokenType.PARAMETER, own));
                    i = close + 1;
                    continue;
                }
            }
            int question = questionOperatorEnd(t, i);
            if (question > i + 1) {
                atoms.add(new Atom(sql.substring(tok.start(), t.get(question - 1).end()), TokenType.OPERATOR, own));
                i = question;
                continue;
            }
            if (isOperatorChar(tok)) {
                int j = i + 1;
                while (j < t.size() && isOperatorChar(t.get(j)) && t.get(j).start() == t.get(j - 1).end()) {
                    j++;
                }
                String op = sql.substring(tok.start(), t.get(j - 1).end());
                if (op.length() > 1 && (op.endsWith("-") || op.endsWith("+")) && !containsAny(op, "~!@#%^&|`?")) {
                    int cut = op.length() - 1;
                    while (cut > 0 && (op.charAt(cut - 1) == '-' || op.charAt(cut - 1) == '+')) {
                        cut--;
                    }
                    if (cut > 0) {
                        atoms.add(new Atom(op.substring(0, cut), TokenType.OPERATOR, own));
                        for (int k = cut; k < op.length(); k++) {
                            atoms.add(new Atom(op.substring(k, k + 1), TokenType.OPERATOR, false));
                        }
                        i = j;
                        continue;
                    }
                }
                atoms.add(new Atom(op, TokenType.OPERATOR, own));
                i = j;
                continue;
            }
            Atom a = new Atom(tok.text(), tok.type(), own);
            a.unknownStart = tok.type() == TokenType.UNKNOWN;
            a.unknownEnd = a.unknownStart;
            Atom prev = atoms.isEmpty() ? null : atoms.getLast();
            Token prevTok = i > 0 ? t.get(i - 1) : null;
            boolean adjacent = prevTok != null && prevTok.end() == tok.start();
            boolean glue = adjacent && prev != null && !prev.comment && !a.comment
                    && (tok.type() == TokenType.UNKNOWN || prevTok.type() == TokenType.UNKNOWN
                    || attached(prevTok, tok)
                    || (prev.type == TokenType.OPERATOR && (prev.text.endsWith("@") || prev.text.endsWith("#"))
                    && (a.isWord() || a.type == TokenType.NUMBER)));
            if (glue) {
                prev.text = prev.text + a.text;
                boolean number = a.type == TokenType.NUMBER || prev.type == TokenType.NUMBER;
                prev.type = a.type == TokenType.STRING ? TokenType.STRING
                        : number ? TokenType.NUMBER : TokenType.IDENTIFIER;
                prev.unknownEnd = a.unknownEnd;
            } else {
                atoms.add(a);
            }
            i++;
        }
        // Una parola chiave accanto a un punto è un nome: «t.limit», «comment.id».
        for (int k = 0; k < atoms.size(); k++) {
            Atom a = atoms.get(k);
            if (a.type == TokenType.KEYWORD && (isDot(atoms, k - 1) || isDot(atoms, k + 1))) {
                a.type = TokenType.IDENTIFIER;
            }
        }
        return atoms;
    }

    /**
     * Vero per due token attaccati che uno spazio cambierebbe: un numero con lettere che il lexer non
     * conosce ({@code 1.5f} in Oracle, il nome {@code 2024_ordini} in MySQL: con lo spazio le lettere
     * diventano un alias), un numero che comincia con il punto dopo un nome o dopo {@code $1}
     * ({@code t.1a} in MySQL, {@code $1.5} in SQL Server), e un nome che fa da prefisso a una stringa
     * ({@code _utf8'x'}).
     */
    private static boolean attached(Token before, Token token) {
        return switch (token.type()) {
            case IDENTIFIER -> before.type() == TokenType.NUMBER;
            case STRING -> before.type() == TokenType.IDENTIFIER;
            case NUMBER -> before.type() == TokenType.IDENTIFIER || before.type() == TokenType.QUOTED_IDENTIFIER
                    || (before.type() == TokenType.PARAMETER && before.text().startsWith("$"));
            default -> false;
        };
    }

    /**
     * Dopo l'ultimo token di un operatore di PostgreSQL che comincia con {@code ?}: {@code ?|} e
     * {@code ?&}, anche con il {@code ??} che il driver JDBC vuole. Altrove restituisce {@code i}: un
     * {@code ?} da solo è un parametro, anche in {@code ?||'x'}.
     */
    private static int questionOperatorEnd(List<Token> t, int i) {
        int j = i;
        while (j < t.size() && t.get(j).text().equals("?") && (j == i || touches(t, j))) {
            j++;
        }
        if (j == i) {
            return i;
        }
        boolean closed = j < t.size() && touches(t, j) && (t.get(j).text().equals("|") || t.get(j).text().equals("&"))
                && !(j + 1 < t.size() && touches(t, j + 1) && t.get(j + 1).text().equals(t.get(j).text()));
        return closed ? j + 1 : j;
    }

    /** Vero se il token {@code i} comincia dove finisce quello prima. */
    private static boolean touches(List<Token> t, int i) {
        return t.get(i).start() == t.get(i - 1).end();
    }

    private static boolean isDot(List<Atom> atoms, int k) {
        return k >= 0 && k < atoms.size() && atoms.get(k).text.equals(".");
    }

    private static boolean isOperatorChar(Token t) {
        return t.type() == TokenType.OPERATOR && OPERATOR_CHARS.indexOf(t.text().charAt(0)) >= 0;
    }

    private static boolean containsAny(String s, String chars) {
        for (int i = 0; i < s.length(); i++) {
            if (chars.indexOf(s.charAt(i)) >= 0) {
                return true;
            }
        }
        return false;
    }

    // --- Stampa ---------------------------------------------------------------------------------

    private enum FrameKind { QUERY, PAREN, CASE }

    /** Un livello di annidamento: una query (anche sottoquery), una parentesi o un CASE. */
    private static final class Frame {
        final FrameKind kind;
        final int base;
        final int closeIndent;
        final boolean subquery;
        boolean enabled;
        String clause = "";
        boolean betweenPending;
        int atoms;

        Frame(FrameKind kind, int base, int closeIndent, boolean subquery, boolean enabled) {
            this.kind = kind;
            this.base = base;
            this.closeIndent = closeIndent;
            this.subquery = subquery;
            this.enabled = enabled;
        }
    }

    private static final class Printer {
        final FormatOptions options;
        final List<Atom> atoms;
        final StringBuilder out = new StringBuilder();
        final Deque<Frame> frames = new ArrayDeque<>();
        int lineStart;
        boolean lineEmpty = true;
        /** Con le tabulazioni, i caratteri in più che il rientro della riga occupa a video. */
        int tabExtra;
        int curIndent;
        int baseIndent;
        int pendingBreak = -1;
        boolean forceNewline;
        boolean afterComment;
        boolean afterLineComment;
        boolean nameMode;
        Atom prev;
        boolean prevUnary;
        final boolean neverClauses;
        /** Nel dialetto con lo {@code /} terminatore, uno {@code /} da solo su una riga chiuderebbe l'istruzione. */
        final boolean slashTerminator;
        /** In SQL Server un {@code go} da solo su una riga chiuderebbe il lotto. */
        final boolean batches;

        Printer(FormatOptions options, List<Atom> atoms, boolean slashTerminator, boolean batches) {
            this.options = options;
            this.atoms = atoms;
            this.slashTerminator = slashTerminator;
            this.batches = batches;
            Atom first = firstWord(atoms);
            String start = first == null ? "" : first.upper();
            this.neverClauses = start.equals("GRANT") || start.equals("REVOKE");
            boolean enabled = !neverClauses && first != null
                    && (QUERY_STARTS.contains(start) && first.type == TokenType.KEYWORD
                    || start.equals("EXPLAIN") || first.text.equals("("));
            frames.push(new Frame(FrameKind.QUERY, 0, 0, false, enabled));
        }

        private static Atom firstWord(List<Atom> atoms) {
            for (Atom a : atoms) {
                if (!a.comment) {
                    return a;
                }
            }
            return null;
        }

        void run() {
            for (int i = 0; i < atoms.size(); i++) {
                Atom a = atoms.get(i);
                if (a.comment) {
                    comment(a);
                    continue;
                }
                i = atom(i);
            }
        }

        private void comment(Atom a) {
            if (a.ownLine) {
                if (!lineEmpty) {
                    newline(pendingBreak >= 0 ? pendingBreak : curIndent, false, true);
                }
                write(a.text);
                forceNewline = true;
            } else {
                if (!lineEmpty) {
                    out.append(' ');
                }
                write(a.text);
                if (a.lineComment()) {
                    forceNewline = true;
                }
            }
            afterComment = true;
            afterLineComment = a.lineComment();
        }

        /** Stampa l'elemento {@code i} e restituisce l'indice dell'ultimo elemento consumato. */
        private int atom(int i) {
            Atom a = atoms.get(i);
            Frame f = frames.peek();
            String u = a.upper();
            if (f.kind == FrameKind.QUERY && !f.enabled && !neverClauses && a.type == TokenType.KEYWORD
                    && frames.size() == 1 && (u.equals("SELECT") || (u.equals("WITH") && startsCte(i)))) {
                f.enabled = true;
                f.atoms = 0;
            }
            int consumed = -1;
            if (f.kind == FrameKind.QUERY && f.enabled && a.type == TokenType.KEYWORD) {
                consumed = clause(f, i, u);
            }
            if (consumed < 0) {
                consumed = i;
                plain(a, i);
            }
            f.atoms++;
            return consumed;
        }

        private boolean startsCte(int i) {
            Atom next = next(i, 1);
            Atom after = next(i, 2);
            if (next == null) {
                return false;
            }
            return next.is("RECURSIVE")
                    || (after != null && (after.is("AS") || after.text.equals("(")) && !next.text.equals("("));
        }

        /** Le clausole di una query; restituisce -1 se l'elemento non apre una clausola. */
        private int clause(Frame f, int i, String u) {
            boolean statementStart = f.atoms == 0 || (f.clause.equals("WITH") && prev != null && prev.text.equals(")"));
            switch (u) {
                case "SELECT":
                    return header(f, i, "SELECT", true, "DISTINCT", "ALL");
                case "FROM":
                    if (prev != null && prev.is("DISTINCT")) {
                        return -1;
                    }
                    return header(f, i, "FROM", true);
                case "WHERE":
                case "HAVING":
                    return header(f, i, u, true);
                case "GROUP":
                case "ORDER":
                    if (wordAt(i + 1, "BY")) {
                        return header(f, i, u + " BY", true, "BY");
                    }
                    return -1;
                case "LIMIT":
                case "OFFSET":
                case "RETURNING":
                    return header(f, i, u, false);
                case "FETCH": {
                    Atom next = next(i, 1);
                    if (next != null && (next.upper().equals("FIRST") || next.upper().equals("NEXT"))) {
                        return header(f, i, u, false);
                    }
                    return -1;
                }
                case "UNION":
                case "INTERSECT":
                case "EXCEPT":
                case "MINUS": {
                    int end = header(f, i, "UNION", false, "ALL", "DISTINCT");
                    pendingBreak = f.base;
                    return end;
                }
                case "VALUES":
                    return header(f, i, "VALUES", true);
                case "WITH":
                    if (f.atoms == 0) {
                        return header(f, i, "WITH", true, "RECURSIVE");
                    }
                    return -1;
                case "INSERT":
                case "MERGE":
                    if (statementStart) {
                        int end = header(f, i, u, false, "INTO");
                        nameMode = true;
                        return end;
                    }
                    return -1;
                case "UPDATE":
                    if (statementStart) {
                        return header(f, i, "UPDATE", false);
                    }
                    return -1;
                case "DELETE":
                    if (statementStart) {
                        return header(f, i, "DELETE", false, "FROM");
                    }
                    return -1;
                case "SET":
                    if (f.clause.equals("UPDATE") || (prev != null && prev.is("UPDATE"))) {
                        return header(f, i, "SET", true);
                    }
                    return -1;
                case "ON":
                    if (f.clause.equals("JOIN")) {
                        newline(f.base + joinShift() + 1, false, false);
                        emitWord(atoms.get(i));
                        f.clause = "ON";
                        f.betweenPending = false;
                        return i;
                    }
                    return -1;
                case "AND":
                case "OR":
                    if (CONDITION_CLAUSES.contains(f.clause)) {
                        if (u.equals("AND") && f.betweenPending) {
                            f.betweenPending = false;
                            return -1;
                        }
                        if (!options.conditionsOnNewLine()) {
                            return -1;
                        }
                        newline(f.base + 1 + (f.clause.equals("ON") ? joinShift() : 0), false, false);
                        emitWord(atoms.get(i));
                        return i;
                    }
                    return -1;
                case "BETWEEN":
                    f.betweenPending = true;
                    return -1;
                default:
                    if (JOIN_PREFIX.contains(u) || u.equals("JOIN")) {
                        return join(f, i);
                    }
                    return -1;
            }
        }

        /** Di quanti livelli rientrano le JOIN rispetto alla loro query. */
        private int joinShift() {
            return options.indentJoins() ? 1 : 0;
        }

        private int join(Frame f, int i) {
            if (!f.clause.equals("FROM") && !f.clause.equals("JOIN") && !f.clause.equals("ON")) {
                return -1;
            }
            int j = i;
            while (j < atoms.size() && atoms.get(j).type == TokenType.KEYWORD
                    && JOIN_PREFIX.contains(atoms.get(j).upper())) {
                j++;
            }
            if (j >= atoms.size() || !atoms.get(j).is("JOIN")) {
                return -1;
            }
            newline(f.base + joinShift(), false, false);
            for (int k = i; k <= j; k++) {
                emitWord(atoms.get(k));
            }
            f.clause = "JOIN";
            f.betweenPending = false;
            return j;
        }

        /**
         * Va a capo e stampa la parola chiave di una clausola con le parole che la
         * completano; con {@code block} il contenuto comincia sulla riga dopo.
         */
        private int header(Frame f, int i, String clause, boolean block, String... absorb) {
            newline(f.base, false, false);
            emitWord(atoms.get(i));
            int end = i;
            outer:
            while (end + 1 < atoms.size()) {
                Atom next = atoms.get(end + 1);
                for (String w : absorb) {
                    if (next.is(w)) {
                        end++;
                        emitWord(next);
                        continue outer;
                    }
                }
                break;
            }
            f.clause = clause;
            f.betweenPending = false;
            if (block) {
                pendingBreak = f.base + 1;
            }
            return end;
        }

        private boolean wordAt(int i, String word) {
            return i < atoms.size() && atoms.get(i).is(word);
        }

        /** L'elemento non commento {@code n} posizioni dopo {@code i}. */
        private Atom next(int i, int n) {
            int seen = 0;
            for (int j = i + 1; j < atoms.size(); j++) {
                if (!atoms.get(j).comment && ++seen == n) {
                    return atoms.get(j);
                }
            }
            return null;
        }

        /** Un elemento che non apre una clausola. */
        private void plain(Atom a, int i) {
            Frame f = frames.peek();
            String t = a.text;
            if (t.equals("(")) {
                Atom next = next(i, 1);
                boolean sub = next != null && next.type == TokenType.KEYWORD && SUBQUERY_STARTS.contains(next.upper());
                emit(a);
                if (sub) {
                    frames.push(new Frame(FrameKind.QUERY, curIndent + 1, curIndent, true, true));
                } else {
                    frames.push(new Frame(FrameKind.PAREN, curIndent, curIndent, false, false));
                }
                return;
            }
            if (t.equals(")")) {
                closeParen(a);
                return;
            }
            if (a.is("CASE")) {
                emit(a);
                frames.push(new Frame(FrameKind.CASE, curIndent, curIndent, false, false));
                return;
            }
            if (f.kind == FrameKind.CASE && (a.is("WHEN") || a.is("ELSE"))) {
                newline(f.base + 1, false, false);
                emitWord(a);
                return;
            }
            if (f.kind == FrameKind.CASE && a.is("END")) {
                frames.pop();
                newline(f.base, false, false);
                emitWord(a);
                return;
            }
            boolean listComma = t.equals(",") && f.kind == FrameKind.QUERY && f.enabled
                    && COMMA_BREAK.contains(f.clause);
            if (listComma && options.leadingCommas()) {
                // La virgola apre la riga dell'elemento dopo: «, b».
                newline(f.base + 1 + (f.clause.equals("JOIN") ? joinShift() : 0), false, false);
                emit(a);
                return;
            }
            emit(a);
            if (listComma) {
                pendingBreak = f.base + 1 + (f.clause.equals("JOIN") ? joinShift() : 0);
            }
        }

        private void closeParen(Atom a) {
            Frame target = null;
            for (Frame fr : frames) {
                if (fr.kind == FrameKind.PAREN || fr.subquery) {
                    target = fr;
                    break;
                }
            }
            if (target == null) {
                emit(a);
                return;
            }
            while (frames.peek() != target) {
                frames.pop();
            }
            frames.pop();
            if (target.subquery) {
                newline(target.closeIndent, false, false);
            }
            emit(a);
        }

        private void emitWord(Atom a) {
            emit(a);
        }

        /** Stampa un elemento con lo spazio giusto prima, andando a capo se serve. */
        private void emit(Atom a) {
            boolean division = slashTerminator && a.text.equals("/") || aloneGo(a);
            if (division && batches) {
                pendingBreak = -1;
            }
            if (pendingBreak >= 0 && !division) {
                newline(pendingBreak, false, false);
            } else if (forceNewline && !(division && !afterLineComment)) {
                newline(curIndent, false, false);
            }
            if (a.type == TokenType.STRING && a.ownLine && !lineEmpty && prev != null && prev.type == TokenType.STRING) {
                // Due stringhe di seguito sono una sola, ma in PostgreSQL solo se stanno su righe diverse.
                newline(baseIndent + 1, true, false);
            }
            boolean unary = isUnary(a);
            boolean space = !lineEmpty && (afterComment || needsSpace(a));
            if (space && !division && options.maxLineLength() > 0 && !isTight(a)
                    && column() + 1 + a.text.length() > options.maxLineLength() && column() > indentWidth(curIndent)) {
                newline(baseIndent + 1, true, false);
                space = false;
            }
            if (space) {
                out.append(' ');
            }
            write(text(a));
            updateNameMode(a);
            prev = a;
            prevUnary = unary;
            afterComment = false;
            afterLineComment = false;
        }

        /** Vero per un nome {@code go} che, messo a capo, resterebbe da solo sulla riga. */
        private boolean aloneGo(Atom a) {
            if (!batches || !a.text.equalsIgnoreCase("GO")) {
                return false;
            }
            int i = atoms.indexOf(a) + 1;
            String next = i < atoms.size() ? atoms.get(i).text : "";
            return !(next.equals(".") || next.equals("(") || next.equals(",") && !options.leadingCommas());
        }

        private static boolean startsWithOperator(Atom a) {
            return OPERATOR_CHARS.indexOf(a.text.charAt(0)) >= 0;
        }

        private boolean isTight(Atom a) {
            return a.text.equals(",") || a.text.equals(")") || a.text.equals("]") || a.text.equals(".");
        }

        private String text(Atom a) {
            if (a.type == TokenType.KEYWORD) {
                return options.keywordCase().apply(a.text);
            }
            if (a.type == TokenType.IDENTIFIER && !a.unknownStart && !a.unknownEnd) {
                return options.identifierCase().apply(a.text);
            }
            return a.text;
        }

        private void updateNameMode(Atom a) {
            if (a.type == TokenType.KEYWORD && NAME_KEYWORDS.contains(a.upper())) {
                nameMode = true;
            } else if (nameMode && !(a.type == TokenType.IDENTIFIER || a.type == TokenType.QUOTED_IDENTIFIER
                    || a.text.equals(".") || (a.type == TokenType.KEYWORD && NAME_CONTINUE.contains(a.upper())))) {
                nameMode = false;
            }
        }

        private boolean isUnary(Atom a) {
            if (!(a.text.equals("-") || a.text.equals("+"))) {
                return false;
            }
            if (prev == null) {
                return true;
            }
            String p = prev.text;
            if (p.equals("(") || p.equals(",") || p.equals("[") || prev.isOperator()) {
                return true;
            }
            return prev.type == TokenType.KEYWORD && !NON_OPERAND_KEYWORDS.contains(prev.upper());
        }

        private boolean needsSpace(Atom a) {
            if (prev == null) {
                return false;
            }
            String t = a.text;
            String p = prev.text;
            if (prev.unknownEnd || a.unknownStart) {
                return true;
            }
            if (prevUnary) {
                return startsWithOperator(a);
            }
            if (t.equals(",") || t.equals(")") || t.equals("]")) {
                return false;
            }
            if (t.equals(".")) {
                // «1 .» attaccato diventerebbe il numero «1.».
                return prev.type == TokenType.NUMBER || Character.isDigit(p.charAt(0));
            }
            if (p.equals(".")) {
                return a.type == TokenType.NUMBER || Character.isDigit(t.charAt(0));
            }
            if (p.equals("(") || p.equals("[")) {
                return false;
            }
            if (t.equals("::")) {
                // Attaccato a un altro operatore formerebbe un operatore diverso.
                return OPERATOR_CHARS.indexOf(p.charAt(p.length() - 1)) >= 0;
            }
            if (p.equals("::")) {
                return startsWithOperator(a);
            }
            if (t.equals("(")) {
                if (nameMode) {
                    return true;
                }
                if (prev.type == TokenType.IDENTIFIER || prev.type == TokenType.QUOTED_IDENTIFIER) {
                    return false;
                }
                return !(prev.type == TokenType.KEYWORD && FUNCTION_KEYWORDS.contains(prev.upper()));
            }
            if (t.equals("[")) {
                return !(prev.type == TokenType.IDENTIFIER || prev.type == TokenType.QUOTED_IDENTIFIER
                        || p.equals(")") || p.equals("]"));
            }
            return true;
        }

        private void write(String s) {
            if (lineEmpty) {
                if (options.useTabs()) {
                    out.append("\t".repeat(curIndent));
                    // Nella lunghezza della riga una tabulazione vale un rientro.
                    tabExtra = curIndent * (options.indent() - 1);
                } else {
                    out.append(" ".repeat(indentWidth(curIndent)));
                }
                lineEmpty = false;
            }
            out.append(s);
            int nl = s.lastIndexOf('\n');
            if (nl >= 0) {
                lineStart = out.length() - (s.length() - nl - 1);
                tabExtra = 0;
            }
        }

        private int column() {
            return out.length() - lineStart + tabExtra;
        }

        private int indentWidth(int level) {
            return level * options.indent();
        }

        private void newline(int indent, boolean wrap, boolean keepPending) {
            if (slashTerminator && !lineEmpty && out.substring(lineStart).strip().equals("/")) {
                return;
            }
            if (batches && !lineEmpty && out.substring(lineStart).strip().equalsIgnoreCase("GO")) {
                return;
            }
            if (!lineEmpty) {
                out.append('\n');
                lineStart = out.length();
                lineEmpty = true;
                tabExtra = 0;
            }
            curIndent = Math.max(0, indent);
            if (!wrap) {
                baseIndent = curIndent;
            }
            forceNewline = false;
            if (!keepPending) {
                pendingBreak = -1;
            }
        }
    }
}
